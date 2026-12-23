package com.copilot.vlance.scheduler;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.bot.TelegramMessageFormatter;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.repository.FeedbackEventRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.service.PolicyProposalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Weekly Policy Digest (every Monday morning + `POST /api/admin/digest-now`).
 * Summarizes 7-day `feedback_events` and suggests candidate keywords to add to
 * `blacklisted_keywords` in `skill-profile.yaml`.
 * SAFETY GUARANTEE: Strictly read-only on policy — NEVER modifies `skill-profile.yaml`.
 */
@Component
public class PolicyDigestScheduler {

    private static final Logger log = LoggerFactory.getLogger(PolicyDigestScheduler.class);

    private static final Set<String> STOPWORDS = Set.of(
            "the", "and", "for", "with", "need", "build", "make", "app", "web", "project", "developer",
            "cần", "làm", "xây", "dựng", "thiết", "kế", "ứng", "dụng", "cho", "của", "với", "tuyển", "người"
    );

    private final JobRepository jobRepository;
    private final FeedbackEventRepository feedbackRepository;
    private final SkillProfileProperties skillProfile;
    private final CopilotProperties properties;
    private final TelegramApiClient telegramApiClient;
    private final TelegramMessageFormatter formatter;
    private final PolicyProposalService policyProposalService;

    public PolicyDigestScheduler(JobRepository jobRepository,
                                 FeedbackEventRepository feedbackRepository,
                                 SkillProfileProperties skillProfile,
                                 CopilotProperties properties,
                                 TelegramApiClient telegramApiClient,
                                 TelegramMessageFormatter formatter,
                                 PolicyProposalService policyProposalService) {
        this.jobRepository = jobRepository;
        this.feedbackRepository = feedbackRepository;
        this.skillProfile = skillProfile;
        this.properties = properties;
        this.telegramApiClient = telegramApiClient;
        this.formatter = formatter;
        this.policyProposalService = policyProposalService;
    }

    @Scheduled(cron = "${copilot.digest-cron:0 0 8 * * MON}", zone = "Asia/Ho_Chi_Minh")
    public void runWeeklyDigest() {
        if (!properties.isSchedulerEnabled()) {
            return;
        }
        generateAndSendDigest();
    }

    public WeeklyDigestReport generateAndSendDigest() {
        Instant since = Instant.now().minus(Duration.ofDays(7));

        long totalScanned = jobRepository.countByCreatedAtAfter(since);
        long reachedThreshold = jobRepository.countByTotalScoreGreaterThanEqualAndCreatedAtAfter(
                skillProfile.getScoreThresholdNotify(), since);
        long applied = feedbackRepository.countByActionAndCreatedAtAfter(FeedbackAction.APPLIED, since);
        long rejectedPriceLow = feedbackRepository.countByActionAndCreatedAtAfter(FeedbackAction.REJECTED_PRICE_LOW, since);
        long rejectedWrongTech = feedbackRepository.countByActionAndCreatedAtAfter(FeedbackAction.REJECTED_WRONG_TECH, since);
        long editedProposal = feedbackRepository.countByActionAndCreatedAtAfter(FeedbackAction.EDITED_PROPOSAL, since);

        List<FeedbackEventEntity> wrongTechEvents = feedbackRepository
                .findByActionAndCreatedAtAfterOrderByCreatedAtDesc(FeedbackAction.REJECTED_WRONG_TECH, since);
        List<KeywordSuggestion> suggestions = extractBlacklistSuggestions(wrongTechEvents);

        // Materialize suggestions as PENDING PolicyProposals for human review in Policy Studio
        for (KeywordSuggestion s : suggestions) {
            policyProposalService.upsertPendingProposal(
                    s.keyword(), s.count(), "Repeated in REJECTED_WRONG_TECH (7d digest)");
        }

        WeeklyDigestReport report = new WeeklyDigestReport(
                since,
                Instant.now(),
                totalScanned,
                reachedThreshold,
                applied,
                rejectedPriceLow,
                rejectedWrongTech,
                editedProposal,
                suggestions,
                false
        );

        String chatId = properties.getTelegram().getChatId();
        boolean sent = false;
        if (telegramApiClient.isReady() && chatId != null && !chatId.isBlank()) {
            String html = formatter.formatWeeklyDigest(report);
            sent = telegramApiClient.sendHtmlMessage(chatId, html, null).isPresent();
        }

        log.info("[PolicyDigest] 7d summary: scanned={}, threshold={}, applied={}, priceLow={}, wrongTech={}, suggestions={}, telegramSent={}",
                totalScanned, reachedThreshold, applied, rejectedPriceLow, rejectedWrongTech, suggestions.size(), sent);

        return new WeeklyDigestReport(
                report.periodStart(),
                report.periodEnd(),
                report.totalJobsScanned(),
                report.jobsReachedThreshold(),
                report.appliedCount(),
                report.rejectedPriceLowCount(),
                report.rejectedWrongTechCount(),
                report.editedProposalCount(),
                report.suggestedBlacklistKeywords(),
                sent
        );
    }

    private List<KeywordSuggestion> extractBlacklistSuggestions(List<FeedbackEventEntity> wrongTechEvents) {
        if (wrongTechEvents.isEmpty()) {
            return List.of();
        }

        Set<String> alreadyBlacklisted = new HashSet<>();
        if (skillProfile.getBlacklistedKeywords() != null) {
            skillProfile.getBlacklistedKeywords().forEach(k -> alreadyBlacklisted.add(k.toLowerCase(Locale.ROOT).trim()));
        }
        Set<String> protectedCoreSkills = new HashSet<>();
        if (skillProfile.getCoreSkills() != null) {
            skillProfile.getCoreSkills().forEach(k -> protectedCoreSkills.add(k.toLowerCase(Locale.ROOT).trim()));
        }

        Map<String, Integer> freq = new HashMap<>();
        for (FeedbackEventEntity ev : wrongTechEvents) {
            JobEntity job = ev.getJob();
            if (job == null) {
                continue;
            }
            Set<String> seenInJob = new HashSet<>();
            // Prefer explicit skill tags first
            if (job.getSkills() != null && !job.getSkills().isBlank()) {
                for (String rawSkill : job.getSkills().split(",")) {
                    addCandidate(rawSkill, seenInJob, alreadyBlacklisted, protectedCoreSkills);
                }
            }
            // Fallback to title tokens when skills are empty
            if (seenInJob.isEmpty() && job.getTitle() != null) {
                for (String token : job.getTitle().split("[\\s,/|()]+")) {
                    if (token.length() >= 3) {
                        addCandidate(token, seenInJob, alreadyBlacklisted, protectedCoreSkills);
                    }
                }
            }
            for (String candidate : seenInJob) {
                freq.merge(candidate, 1, Integer::sum);
            }
        }

        return freq.entrySet().stream()
                .filter(e -> e.getValue() >= 2)
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(8)
                .map(e -> new KeywordSuggestion(e.getKey(), e.getValue()))
                .toList();
    }

    private void addCandidate(String raw,
                              Set<String> seenInJob,
                              Set<String> alreadyBlacklisted,
                              Set<String> protectedCoreSkills) {
        if (raw == null) return;
        String clean = raw.toLowerCase(Locale.ROOT).trim();
        if (clean.length() < 2 || STOPWORDS.contains(clean)
                || alreadyBlacklisted.contains(clean) || protectedCoreSkills.contains(clean)) {
            return;
        }
        seenInJob.add(clean);
    }

    public record KeywordSuggestion(String keyword, int count) {
    }

    public record WeeklyDigestReport(
            Instant periodStart,
            Instant periodEnd,
            long totalJobsScanned,
            long jobsReachedThreshold,
            long appliedCount,
            long rejectedPriceLowCount,
            long rejectedWrongTechCount,
            long editedProposalCount,
            List<KeywordSuggestion> suggestedBlacklistKeywords,
            boolean telegramSent
    ) {
    }
}
