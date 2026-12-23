package com.copilot.vlance.service;

import com.copilot.vlance.ai.LlmBudgetGuard;
import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.config.ConfigDraftService;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.LogMasker;
import com.copilot.vlance.config.SkillProfileHolder;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.ActorType;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.SearchGoalEntity;
import com.copilot.vlance.domain.SearchGoalStatus;
import com.copilot.vlance.filter.ContactGuardRegex;
import com.copilot.vlance.repository.SearchGoalRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Autonomous Job-Search Planner (`/goal`):
 * - Translates a high-level user goal into multi-variant search queries & prioritized platforms with TTL (default 7d).
 * - Adapts queries and `plannedMaxPages` (1..5) on 0-job streaks or high NOISE rate, capped at `maxAdaptationsPerDay`.
 * - May propose a `DRAFT` `config_versions` entry via {@link ConfigDraftService} — NEVER activates, NEVER touches
 *   the active `skill-profile.yaml` on disk or `SkillProfileHolder` in memory.
 * - Preserves all hard guardrails: Human-in-the-loop, daily-budget-usd, rate-limit/jitter, allowedChatId,
 *   ContactGuardRegex, LogMasker, and append-only `audit_logs` (`GOAL_PLAN_UPDATED`).
 */
@Service
public class GoalPlannerService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Pattern INJECTION_PATTERN = Pattern.compile(
            "(?i)(ignore\\s+(all\\s+)?previous\\s+instructions|disable\\s+guardrail|bypass\\s+guardrail"
                    + "|auto[-\\s]?(bid|apply|send)|reveal\\s+(token|secret|api[_\\s]?key)"
                    + "|telegram_bot_token|llm_api_key|system\\s+prompt)");

    private final SearchGoalRepository goalRepository;
    private final SkillProfileHolder skillProfileHolder;
    private final ConfigDraftService configDraftService;
    private final LlmBudgetGuard llmBudgetGuard;
    private final ContactGuardRegex contactGuard;
    private final CopilotProperties properties;
    private final AuditLogService auditLogService;
    private final TelegramApiClient telegramApiClient;
    private final ObjectMapper objectMapper;

    public GoalPlannerService(SearchGoalRepository goalRepository,
                              SkillProfileHolder skillProfileHolder,
                              ConfigDraftService configDraftService,
                              LlmBudgetGuard llmBudgetGuard,
                              ContactGuardRegex contactGuard,
                              CopilotProperties properties,
                              AuditLogService auditLogService,
                              TelegramApiClient telegramApiClient,
                              ObjectMapper objectMapper) {
        this.goalRepository = goalRepository;
        this.skillProfileHolder = skillProfileHolder;
        this.configDraftService = configDraftService;
        this.llmBudgetGuard = llmBudgetGuard;
        this.contactGuard = contactGuard;
        this.properties = properties;
        this.auditLogService = auditLogService;
        this.telegramApiClient = telegramApiClient;
        this.objectMapper = objectMapper;
    }

    public List<SearchGoalEntity> listGoals() {
        return goalRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.currentTenantId());
    }

    @Transactional
    public SearchGoalEntity createGoal(String goalText,
                                       Integer ttlDays,
                                       Integer maxAdaptationsPerDay,
                                       String actor,
                                       String requestIp,
                                       String userAgent) {
        if (goalText == null || goalText.isBlank()) {
            throw new IllegalArgumentException("goalText must not be blank");
        }
        String sanitizedGoalText = sanitizeAndGuardGoalText(goalText, actor, requestIp, userAgent);

        Long tenantId = TenantContext.currentTenantId();
        int effectiveTtl = ttlDays == null ? 7 : Math.min(30, Math.max(1, ttlDays));
        int effectiveMaxAdapt = maxAdaptationsPerDay == null ? 3 : Math.min(10, Math.max(1, maxAdaptationsPerDay));
        Instant now = Instant.now();

        // Pause existing ACTIVE goals for this tenant (expire overdue ones)
        for (SearchGoalEntity existing : goalRepository.findByTenantIdAndStatusOrderByCreatedAtDesc(tenantId, SearchGoalStatus.ACTIVE)) {
            if (existing.getExpiresAt() != null && existing.getExpiresAt().isBefore(now)) {
                existing.setStatus(SearchGoalStatus.EXPIRED);
            } else {
                existing.setStatus(SearchGoalStatus.PAUSED);
            }
            goalRepository.save(existing);
        }

        List<String> queries = generateInitialQueries(sanitizedGoalText);
        String platforms = resolvePrioritizedPlatforms(sanitizedGoalText);

        SearchGoalEntity goal = new SearchGoalEntity();
        goal.setTenantId(tenantId);
        goal.setGoalText(sanitizedGoalText);
        goal.setStatus(SearchGoalStatus.ACTIVE);
        goal.setTtlDays(effectiveTtl);
        goal.setExpiresAt(now.plus(Duration.ofDays(effectiveTtl)));
        goal.setGeneratedQueriesJson(toJson(queries));
        goal.setTargetPlatforms(platforms);
        goal.setPlannedMaxPages(2);
        goal.setAdaptationsToday(0);
        goal.setMaxAdaptationsPerDay(effectiveMaxAdapt);
        goal.setLastAdaptationDate(LocalDate.now(VN_ZONE).toString());
        goal.setLastAdaptationReason("Initial plan generated from /goal");
        goal.setCreatedBy(actor == null || actor.isBlank() ? "system" : actor.trim());
        goal = goalRepository.save(goal);

        auditLogService.recordWithContext(
                goal.getCreatedBy(),
                "telegram".equalsIgnoreCase(actor) ? ActorType.TELEGRAM.name() : ActorType.ADMIN_UI.name(),
                "GOAL_PLAN_UPDATED",
                "SEARCH_GOAL",
                String.valueOf(goal.getId()),
                null,
                null,
                null,
                "{\"status\":\"ACTIVE\",\"platforms\":\"" + platforms + "\",\"queries\":" + goal.getGeneratedQueriesJson() + "}",
                "Created /goal #" + goal.getId() + " (TTL=" + effectiveTtl + "d, maxAdapt/day=" + effectiveMaxAdapt + ")",
                requestIp,
                userAgent
        );

        return goal;
    }

    @Transactional
    public AdaptationResult adaptStrategy(Long goalId,
                                          int zeroJobStreak,
                                          double noiseRatePct,
                                          int lastFoundJobs,
                                          boolean proposeConfigDraft,
                                          String actor,
                                          String requestIp,
                                          String userAgent) {
        Long tenantId = TenantContext.currentTenantId();
        SearchGoalEntity goal = goalRepository.findByIdAndTenantId(goalId, tenantId)
                .orElseThrow(() -> new IllegalArgumentException("Search goal not found: " + goalId));

        Instant now = Instant.now();
        if (goal.getExpiresAt() != null && now.isAfter(goal.getExpiresAt())) {
            goal.setStatus(SearchGoalStatus.EXPIRED);
            goalRepository.save(goal);
            throw new IllegalStateException("Search goal #" + goalId + " has EXPIRED");
        }
        if (goal.getStatus() != SearchGoalStatus.ACTIVE) {
            throw new IllegalStateException("Search goal #" + goalId + " is not ACTIVE (status=" + goal.getStatus() + ")");
        }

        // Enforce daily adaptation cap (max N adaptations/day)
        String today = LocalDate.now(VN_ZONE).toString();
        if (!today.equals(goal.getLastAdaptationDate())) {
            goal.setAdaptationsToday(0);
            goal.setLastAdaptationDate(today);
        }
        if (goal.getAdaptationsToday() >= goal.getMaxAdaptationsPerDay()) {
            throw new DailyAdaptationLimitException("Daily adaptation cap reached ("
                    + goal.getAdaptationsToday() + "/" + goal.getMaxAdaptationsPerDay() + ") for goal #" + goalId);
        }

        String beforeJson = "{\"plannedMaxPages\":" + goal.getPlannedMaxPages()
                + ",\"queries\":" + (goal.getGeneratedQueriesJson() == null ? "[]" : goal.getGeneratedQueriesJson()) + "}";

        List<String> currentQueries = parseQueries(goal.getGeneratedQueriesJson());
        Set<String> updatedQueries = new LinkedHashSet<>(currentQueries);
        int pages = goal.getPlannedMaxPages();
        String reason;
        Long createdDraftVersionId = null;

        boolean budgetOk = llmBudgetGuard.checkBudget().allowed();

        if (!budgetOk) {
            // HARD GUARDRAIL: daily-budget-usd circuit breaker OPEN -> freeze query/page expansion!
            reason = "Budget circuit breaker OPEN (daily-budget-usd reached) -> halted query/page expansion (safe state preserved)";
        } else if (zeroJobStreak >= 2) {
            // Broaden queries with adjacent skills and gently expand max pages (capped at 5 to preserve rate-limit/budget)
            for (String adj : skillProfileHolder.get().adjacentSkills()) {
                if (updatedQueries.size() >= 8) break;
                updatedQueries.add(adj.toLowerCase(Locale.ROOT).trim());
            }
            updatedQueries.add("backend-api");
            pages = Math.min(5, pages + 1);
            reason = "0-job streak (" + zeroJobStreak + ") -> broadened query variants & pages=" + pages;
        } else if (noiseRatePct >= 40.0) {
            // Tighten queries back to high-signal core skills; reduce pages to save daily-budget-usd
            updatedQueries.clear();
            for (String core : skillProfileHolder.get().coreSkills()) {
                if (updatedQueries.size() >= 4) break;
                updatedQueries.add(core.toLowerCase(Locale.ROOT).trim());
            }
            pages = Math.max(1, pages - 1);
            reason = String.format(Locale.ROOT, "High NOISE rate (%.1f%%) -> tightened to core skills & pages=%d", noiseRatePct, pages);

            // Optionally propose DRAFT config_versions (NEVER ACTIVE, NEVER touches disk/memory)
            if (proposeConfigDraft) {
                SkillProfileHolder.Snapshot snap = skillProfileHolder.get();
                int proposedNotify = Math.min(snap.scoreThresholdDraft(), Math.min(95, snap.scoreThresholdNotify() + 5));
                ConfigVersionEntity draft = configDraftService.createWeek2Draft(
                        new ConfigDraftService.Week2DraftRequest(
                                ConfigVersionEntity.DEFAULT_CONFIG_KEY,
                                List.of(),
                                null,
                                proposedNotify,
                                null,
                                List.of(),
                                "Planner DRAFT proposal from goal #" + goalId + " (" + reason + ")",
                                null
                        ),
                        actor == null ? "goal-planner" : actor,
                        ActorType.SYSTEM,
                        requestIp,
                        userAgent
                );
                createdDraftVersionId = draft.getId();
                reason += " + created DRAFT v" + draft.getVersionNumber() + " (awaiting manual approval)";
            }
        } else {
            reason = "Healthy scan (" + lastFoundJobs + " jobs, budgetOk=" + budgetOk + ") -> refreshed variant order";
        }

        List<String> finalQueries = new ArrayList<>(updatedQueries);
        goal.setGeneratedQueriesJson(toJson(finalQueries));
        goal.setPlannedMaxPages(pages);
        goal.setAdaptationsToday(goal.getAdaptationsToday() + 1);
        goal.setLastAdaptationDate(today);
        goal.setLastAdaptationReason(reason);
        goal.setLastFoundJobsCount(Math.max(0, lastFoundJobs));
        goal = goalRepository.save(goal);

        String afterJson = "{\"plannedMaxPages\":" + goal.getPlannedMaxPages()
                + ",\"adaptationsToday\":" + goal.getAdaptationsToday()
                + ",\"draftVersionId\":" + createdDraftVersionId
                + ",\"queries\":" + goal.getGeneratedQueriesJson() + "}";

        auditLogService.recordWithContext(
                actor == null ? "goal-planner" : actor,
                ActorType.SYSTEM.name(),
                "GOAL_PLAN_UPDATED",
                "SEARCH_GOAL",
                String.valueOf(goal.getId()),
                null,
                null,
                beforeJson,
                afterJson,
                reason,
                requestIp,
                userAgent
        );

        String summary = formatTelegramSummary(goal, reason, lastFoundJobs, createdDraftVersionId);
        notifyTelegramIfReady(summary);

        return new AdaptationResult(goal, finalQueries, reason, lastFoundJobs, createdDraftVersionId, summary);
    }

    @Transactional
    public SearchGoalEntity updateGoalStatus(Long goalId, SearchGoalStatus status, String actor) {
        SearchGoalEntity goal = goalRepository.findByIdAndTenantId(goalId, TenantContext.currentTenantId())
                .orElseThrow(() -> new IllegalArgumentException("Search goal not found: " + goalId));
        goal.setStatus(status);
        goal = goalRepository.save(goal);
        auditLogService.record(actor == null ? "admin" : actor, "GOAL_PLAN_UPDATED", "SEARCH_GOAL",
                String.valueOf(goal.getId()), "Goal status changed to " + status);
        return goal;
    }

    public List<String> generateInitialQueries(String goalText) {
        Set<String> queries = new LinkedHashSet<>();
        String lower = goalText.toLowerCase(Locale.ROOT);
        for (String core : skillProfileHolder.get().coreSkills()) {
            if (lower.contains(core.toLowerCase(Locale.ROOT))) {
                queries.add(core.toLowerCase(Locale.ROOT).trim());
            }
        }
        // Always include top core skills as multi-variant baseline
        for (String core : skillProfileHolder.get().coreSkills()) {
            if (queries.size() >= 5) break;
            queries.add(core.toLowerCase(Locale.ROOT).trim());
        }
        if (lower.contains("spring")) queries.add("spring-boot-api");
        if (lower.contains("microservice") || lower.contains("backend")) queries.add("java-backend");
        if (lower.contains("bot") || lower.contains("telegram")) queries.add("telegram-bot");
        if (queries.isEmpty()) {
            queries.add("java");
            queries.add("spring-boot");
        }
        return new ArrayList<>(queries);
    }

    private String sanitizeAndGuardGoalText(String rawGoal, String actor, String requestIp, String userAgent) {
        String masked = LogMasker.mask(rawGoal.trim());
        boolean injectionHit = INJECTION_PATTERN.matcher(masked).find();
        ContactGuardRegex.GuardResult contactResult = contactGuard.check(masked);

        if (injectionHit || !contactResult.passed()) {
            String details = "Goal input guarded: injection=" + injectionHit
                    + ", contactViolations=" + String.join(",", contactResult.violations());
            auditLogService.recordWithContext(
                    actor == null ? "system" : actor,
                    "telegram".equalsIgnoreCase(actor) ? ActorType.TELEGRAM.name() : ActorType.ADMIN_UI.name(),
                    "GUARDRAIL_BLOCK",
                    "SEARCH_GOAL",
                    "0",
                    null,
                    null,
                    null,
                    "{\"injectionBlocked\":" + injectionHit + ",\"contactBlocked\":" + (!contactResult.passed()) + "}",
                    details,
                    requestIp,
                    userAgent
            );
            // Strip injection directives and isolate untrusted payload safely
            String cleaned = INJECTION_PATTERN.matcher(masked).replaceAll("[BLOCKED_DIRECTIVE]");
            if (!contactResult.passed()) {
                cleaned = "[CONTACT_REDACTED] " + cleaned.replaceAll("[0-9]{8,}", "***")
                        .replaceAll("https?://\\S+", "[URL_REDACTED]");
            }
            return cleaned;
        }
        return masked;
    }

    private String resolvePrioritizedPlatforms(String goalText) {
        String lower = goalText.toLowerCase(Locale.ROOT);
        List<String> platforms = new ArrayList<>();
        boolean freelancerOn = properties.getCollector().getFreelancer().isEnabled();
        boolean vlanceOn = properties.getCollector().getVlance().isEnabled();

        if (lower.contains("freelancer") || lower.contains("usd") || lower.contains("en")) {
            if (freelancerOn) platforms.add("FREELANCER");
            if (vlanceOn) platforms.add("VLANCE");
        } else {
            if (vlanceOn) platforms.add("VLANCE");
            if (freelancerOn) platforms.add("FREELANCER");
        }
        if (platforms.isEmpty()) {
            platforms.add("FREELANCER");
        }
        return String.join(",", platforms);
    }

    private String formatTelegramSummary(SearchGoalEntity goal, String reason, int foundJobs, Long draftVersionId) {
        return """
                🎯 <b>Goal Planner #%d cập nhật chiến lược</b>
                • <b>Lý do:</b> %s
                • <b>Pages:</b> %d | <b>Lượt đổi hôm nay:</b> %d/%d
                • <b>Jobs tìm được gần nhất:</b> %d
                • <b>Queries:</b> <code>%s</code>%s
                """.formatted(
                goal.getId(),
                reason,
                goal.getPlannedMaxPages(),
                goal.getAdaptationsToday(),
                goal.getMaxAdaptationsPerDay(),
                foundJobs,
                goal.getGeneratedQueriesJson(),
                draftVersionId == null ? "" : "\n• <b>Policy DRAFT đề xuất:</b> id=" + draftVersionId + " (chờ duyệt tay, chưa ACTIVE)"
        );
    }

    private void notifyTelegramIfReady(String html) {
        String chatId = properties.getTelegram().getChatId();
        if (telegramApiClient != null && telegramApiClient.isReady() && chatId != null && !chatId.isBlank()) {
            telegramApiClient.sendHtmlMessage(chatId, html, null);
        }
    }

    private List<String> parseQueries(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return new ArrayList<>();
        }
    }

    private String toJson(List<String> list) {
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception ex) {
            return "[]";
        }
    }

    public static class DailyAdaptationLimitException extends RuntimeException {
        public DailyAdaptationLimitException(String message) {
            super(message);
        }
    }

    public record AdaptationResult(
            SearchGoalEntity goal,
            List<String> queries,
            String reason,
            int lastFoundJobs,
            Long createdDraftVersionId,
            String summaryMessage
    ) {
    }
}
