package com.copilot.vlance.config;

import com.copilot.vlance.domain.ActorType;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.EvalRunEntity;
import com.copilot.vlance.eval.EvalRunnerService;
import com.copilot.vlance.repository.ConfigVersionRepository;
import com.copilot.vlance.service.AuditLogService;
import com.fasterxml.jackson.annotation.JsonAlias;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Creates immutable `DRAFT` versions in `config_versions` (e.g. Week 2 tuning from Dogfooding report).
 *
 * Strict guarantees:
 * - NEVER activates the draft (`status = DRAFT`, `approved_by = null`, `approved_at = null`).
 * - NEVER touches `skill-profile.yaml` on disk or `SkillProfileHolder` in memory.
 * - Serializes version_number allocation with `ConfigRollbackService`'s per-configKey `ReentrantLock`
 *   wrapping `TransactionTemplate` so concurrent requests never collide on `uk_config_version`.
 */
@Service
public class ConfigDraftService {

    private final ConfigVersionRepository configVersionRepository;
    private final ConfigRollbackService configRollbackService;
    private final SkillProfileYamlValidator yamlValidator;
    private final AtomicFileWriter atomicFileWriter;
    private final SkillProfileHolder skillProfileHolder;
    private final SkillProfileProperties skillProfileProperties;
    private final EvalRunnerService evalRunnerService;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactionTemplate;

    public ConfigDraftService(ConfigVersionRepository configVersionRepository,
                              ConfigRollbackService configRollbackService,
                              SkillProfileYamlValidator yamlValidator,
                              AtomicFileWriter atomicFileWriter,
                              SkillProfileHolder skillProfileHolder,
                              SkillProfileProperties skillProfileProperties,
                              EvalRunnerService evalRunnerService,
                              AuditLogService auditLogService,
                              PlatformTransactionManager transactionManager) {
        this.configVersionRepository = configVersionRepository;
        this.configRollbackService = configRollbackService;
        this.yamlValidator = yamlValidator;
        this.atomicFileWriter = atomicFileWriter;
        this.skillProfileHolder = skillProfileHolder;
        this.skillProfileProperties = skillProfileProperties;
        this.evalRunnerService = evalRunnerService;
        this.auditLogService = auditLogService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public ConfigVersionEntity createWeek2Draft(Week2DraftRequest req,
                                                String actor,
                                                ActorType actorType,
                                                String requestIp,
                                                String userAgent) {
        if (req == null) {
            throw new ConfigValidationException("Draft request payload must not be null");
        }
        String configKey = (req.configKey() == null || req.configKey().isBlank())
                ? ConfigVersionEntity.DEFAULT_CONFIG_KEY
                : req.configKey().trim();
        Long tenantId = TenantContext.currentTenantId();
        String safeActor = (actor == null || actor.isBlank()) ? "system" : actor.trim();
        ActorType safeActorType = actorType == null ? ActorType.ADMIN_UI : actorType;

        return configRollbackService.executeWithLock(tenantId + ":" + configKey, () -> transactionTemplate.execute(status -> {
            // 1. Load current ACTIVE version for this tenant
            Optional<ConfigVersionEntity> currentActiveOpt = configVersionRepository
                    .findFirstByTenantIdAndConfigKeyAndStatus(tenantId, configKey, "ACTIVE");

            SkillProfileYamlValidator.ValidatedProfile baseProfile;
            String beforeHash;
            String beforeJson;
            if (currentActiveOpt.isPresent()) {
                ConfigVersionEntity active = currentActiveOpt.get();
                baseProfile = yamlValidator.validate(active.getContentYaml());
                beforeHash = active.getContentSha256();
                beforeJson = "{\"versionNumber\":" + active.getVersionNumber()
                        + ",\"versionId\":" + active.getId()
                        + ",\"status\":\"ACTIVE\""
                        + ",\"sha256\":\"" + active.getContentSha256() + "\"}";
            } else {
                SkillProfileHolder.Snapshot snap = skillProfileHolder.get();
                String snapYaml = renderYaml(
                        snap.coreSkills(),
                        snap.adjacentSkills(),
                        snap.blacklistedKeywords(),
                        snap.minBudgetVnd(),
                        snap.usdToVndRate(),
                        snap.scoreThresholdNotify(),
                        snap.scoreThresholdDraft(),
                        snap.allowNegotiableBudget()
                );
                baseProfile = yamlValidator.validate(snapYaml);
                beforeHash = ConfigChecksumUtil.sha256Hex(snapYaml);
                beforeJson = "{\"versionNumber\":" + snap.version()
                        + ",\"status\":\"MEMORY_BASELINE\""
                        + ",\"sha256\":\"" + beforeHash + "\"}";
            }

            // 2. Apply Week 2 tuning onto a copy (never mutates ACTIVE or core_skills)
            Set<String> mergedBlacklist = new LinkedHashSet<>();
            for (String kw : baseProfile.blacklistedKeywords()) {
                if (kw != null && !kw.isBlank()) {
                    mergedBlacklist.add(kw.trim().toLowerCase(Locale.ROOT));
                }
            }
            if (req.blacklistedKeywordsAdd() != null) {
                for (String kw : req.blacklistedKeywordsAdd()) {
                    if (kw != null && !kw.isBlank()) {
                        mergedBlacklist.add(kw.trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
            List<String> finalBlacklist = new ArrayList<>(mergedBlacklist);

            long minBudgetVnd = req.minBudgetVnd() != null ? req.minBudgetVnd() : baseProfile.minBudgetVnd();
            int notifyThreshold = req.scoreThresholdNotify() != null
                    ? req.scoreThresholdNotify()
                    : baseProfile.scoreThresholdNotify();
            int draftThreshold = req.scoreThresholdDraft() != null
                    ? req.scoreThresholdDraft()
                    : baseProfile.scoreThresholdDraft();

            String draftYaml = renderYaml(
                    baseProfile.coreSkills(),
                    baseProfile.adjacentSkills(),
                    finalBlacklist,
                    minBudgetVnd,
                    baseProfile.usdToVndRate(),
                    notifyThreshold,
                    draftThreshold,
                    baseProfile.allowNegotiableBudget()
            );

            // 3. Validate candidate YAML (throws ConfigValidationException -> 422, nothing saved)
            yamlValidator.validate(draftYaml);

            // 4. Compute SHA-256 and next monotonic version_number for this tenant
            String afterHash = ConfigChecksumUtil.sha256Hex(draftYaml);
            int nextVersionNum = configVersionRepository
                    .findTopByTenantIdAndConfigKeyOrderByVersionNumberDesc(tenantId, configKey)
                    .map(v -> v.getVersionNumber() + 1)
                    .orElse(1);

            String summary = (req.changeSummary() == null || req.changeSummary().isBlank())
                    ? "Week 2 DRAFT tuning"
                    : req.changeSummary().trim();
            if (summary.length() > 500) {
                summary = summary.substring(0, 500);
            }

            // 5. Persist DRAFT only (approvedBy = null, approvedAt = null, rollbackFromId = null)
            ConfigVersionEntity draft = new ConfigVersionEntity();
            draft.setTenantId(tenantId);
            draft.setConfigKey(configKey);
            draft.setVersionNumber(nextVersionNum);
            draft.setContentYaml(draftYaml);
            draft.setContentSha256(afterHash);
            draft.setBlacklistedKeywordsCsv(String.join(",", finalBlacklist));
            draft.setChangeSummary(summary);
            draft.setSourceProposalId(req.sourceProposalId());
            draft.setStatus("DRAFT");
            draft.setRollbackFromId(null);
            draft.setCreatedBy(safeActor);
            draft.setApprovedBy(null);
            draft.setApprovedAt(null);
            draft = configVersionRepository.saveAndFlush(draft);

            // 6. Append-only audit log (secrets scrubbed by AuditLogService)
            String excludedIdsStr = req.fewShotExcludeIds() == null ? "[]"
                    : "[" + req.fewShotExcludeIds().stream().map(String::valueOf).collect(Collectors.joining(",")) + "]";
            String afterJson = "{\"versionNumber\":" + draft.getVersionNumber()
                    + ",\"versionId\":" + draft.getId()
                    + ",\"status\":\"DRAFT\""
                    + ",\"minBudgetVnd\":" + minBudgetVnd
                    + ",\"scoreThresholdNotify\":" + notifyThreshold
                    + ",\"scoreThresholdDraft\":" + draftThreshold
                    + ",\"fewShotExcludeIds\":" + excludedIdsStr
                    + ",\"sha256\":\"" + afterHash + "\"}";

            auditLogService.recordWithContext(
                    safeActor,
                    safeActorType.name(),
                    "POLICY_DRAFT_CREATE",
                    "CONFIG_VERSION",
                    String.valueOf(draft.getId()),
                    beforeHash,
                    afterHash,
                    beforeJson,
                    afterJson,
                    summary,
                    requestIp,
                    userAgent
            );

            return draft;
        }));
    }

    /**
     * Approves and activates an existing DRAFT `config_versions` entry safely:
     * 1. Acquires per-configKey ReentrantLock (409 Conflict if busy).
     * 2. Verifies DRAFT exists, SHA-256 matches `content_yaml`, and YAML/thresholds pass validation (422 if failed).
     * 3. Runs mandatory Golden Set Eval gate (`guardrailPassRate == 100%`, no `decisionAccuracy` regression).
     * 4. In one transaction: marks old ACTIVE as SUPERSEDED + flush(), promotes DRAFT to ACTIVE (approved_by/at).
     * 5. Writes `skill-profile.yaml` atomically, hot-reloads SkillProfileHolder, and writes append-only POLICY_APPROVE audit.
     */
    public ActivationResult approveAndActivateDraft(String configKey,
                                                    Long draftVersionId,
                                                    String actor,
                                                    ActorType actorType,
                                                    String requestIp,
                                                    String userAgent) {
        String normalizedKey = (configKey == null || configKey.isBlank())
                ? ConfigVersionEntity.DEFAULT_CONFIG_KEY
                : configKey.trim();
        String safeActor = (actor == null || actor.isBlank()) ? "system" : actor.trim();
        ActorType safeActorType = actorType == null ? ActorType.ADMIN_UI : actorType;

        return configRollbackService.executeWithLock(normalizedKey, () -> {
            // 1. Pre-validate target DRAFT without mutating DB/file/memory
            ConfigVersionEntity preCheck = configVersionRepository.findByIdAndConfigKey(draftVersionId, normalizedKey)
                    .orElseThrow(() -> new ConfigVersionNotFoundException(
                            "Config version #" + draftVersionId + " not found for configKey='" + normalizedKey + "'"));
            if (!"DRAFT".equals(preCheck.getStatus())) {
                throw new ConfigValidationException("Config version #" + draftVersionId
                        + " is not in DRAFT status (current=" + preCheck.getStatus() + ")");
            }

            String computedSha = ConfigChecksumUtil.sha256Hex(preCheck.getContentYaml());
            if (!ConfigChecksumUtil.matches(preCheck.getContentYaml(), preCheck.getContentSha256())) {
                throw new ConfigValidationException("Integrity check failed for DRAFT #" + draftVersionId
                        + ": content_sha256 mismatch");
            }

            SkillProfileYamlValidator.ValidatedProfile validated = yamlValidator.validate(preCheck.getContentYaml());

            // 2. Mandatory Golden Set Eval gate (evaluate candidate profile, then restore until commit)
            Double baselineAccuracy = evalRunnerService.getLatest()
                    .map(EvalRunEntity::getDecisionAccuracy)
                    .orElse(null);

            EvalRunEntity evalRun = evaluateCandidateSafely(validated, safeActor);
            if (evalRun.getGuardrailPassRate() < 100.0) {
                throw new ConfigValidationException("Golden Set Eval gate failed: guardrailPassRate="
                        + evalRun.getGuardrailPassRate() + "% (must be 100%)");
            }
            if (baselineAccuracy != null && evalRun.getDecisionAccuracy() < baselineAccuracy) {
                throw new ConfigValidationException("Golden Set Eval gate failed: decisionAccuracy regressed from "
                        + baselineAccuracy + "% to " + evalRun.getDecisionAccuracy() + "%");
            }

            // 3. Atomic DB transition + disk write + memory hot-reload + append-only audit log
            return transactionTemplate.execute(status -> {
                ConfigVersionEntity draft = configVersionRepository.findByIdAndConfigKey(draftVersionId, normalizedKey)
                        .orElseThrow(() -> new ConfigVersionNotFoundException(
                                "Config version #" + draftVersionId + " not found"));

                Optional<ConfigVersionEntity> currentActiveOpt = configVersionRepository
                        .findFirstByConfigKeyAndStatus(normalizedKey, "ACTIVE");

                Long previousActiveVersionId = currentActiveOpt.map(ConfigVersionEntity::getId).orElse(null);
                String beforeHash = currentActiveOpt.map(ConfigVersionEntity::getContentSha256).orElse(null);
                String beforeJson = currentActiveOpt
                        .map(c -> "{\"versionNumber\":" + c.getVersionNumber()
                                + ",\"versionId\":" + c.getId()
                                + ",\"status\":\"ACTIVE\""
                                + ",\"sha256\":\"" + c.getContentSha256() + "\"}")
                        .orElse(null);

                // Flush SUPERSEDED before promoting DRAFT -> ACTIVE (avoids uk_single_active_config)
                if (currentActiveOpt.isPresent()) {
                    ConfigVersionEntity oldActive = currentActiveOpt.get();
                    oldActive.setStatus("SUPERSEDED");
                    configVersionRepository.saveAndFlush(oldActive);
                }

                draft.setStatus("ACTIVE");
                draft.setApprovedBy(safeActor);
                draft.setApprovedAt(Instant.now());
                draft = configVersionRepository.saveAndFlush(draft);

                // Atomic file write (throws ConfigApplyException -> rolls back DB tx)
                atomicFileWriter.write(configRollbackService.resolveTargetFile(normalizedKey), draft.getContentYaml());

                // Hot-reload in-memory SkillProfileHolder & SkillProfileProperties
                SkillProfileHolder.Snapshot previousSnapshot = skillProfileHolder.get();
                try {
                    configRollbackService.applyToMemory(draft.getVersionNumber(), computedSha, validated);
                } catch (RuntimeException memEx) {
                    skillProfileHolder.update(previousSnapshot);
                    throw new ConfigApplyException("In-memory reload failed during activation: " + memEx.getMessage(), memEx);
                }

                String afterJson = "{\"versionNumber\":" + draft.getVersionNumber()
                        + ",\"versionId\":" + draft.getId()
                        + ",\"previousActiveVersionId\":" + previousActiveVersionId
                        + ",\"status\":\"ACTIVE\""
                        + ",\"evalGuardrailPassRate\":" + evalRun.getGuardrailPassRate()
                        + ",\"evalDecisionAccuracy\":" + evalRun.getDecisionAccuracy()
                        + ",\"sha256\":\"" + computedSha + "\"}";

                auditLogService.recordWithContext(
                        safeActor,
                        safeActorType.name(),
                        "POLICY_APPROVE",
                        "CONFIG_VERSION",
                        String.valueOf(draft.getId()),
                        beforeHash,
                        computedSha,
                        beforeJson,
                        afterJson,
                        "Approved & activated DRAFT v" + draft.getVersionNumber()
                                + " (eval guardrail=" + evalRun.getGuardrailPassRate()
                                + "%, accuracy=" + evalRun.getDecisionAccuracy() + "%)",
                        requestIp,
                        userAgent
                );

                return new ActivationResult(
                        draft,
                        previousActiveVersionId,
                        evalRun.getGuardrailPassRate(),
                        evalRun.getDecisionAccuracy()
                );
            });
        });
    }

    private EvalRunEntity evaluateCandidateSafely(SkillProfileYamlValidator.ValidatedProfile candidate, String actor) {
        List<String> prevCore = new ArrayList<>(skillProfileProperties.getCoreSkills());
        List<String> prevAdj = new ArrayList<>(skillProfileProperties.getAdjacentSkills());
        List<String> prevBlack = new ArrayList<>(skillProfileProperties.getBlacklistedKeywords());
        long prevBudget = skillProfileProperties.getMinBudgetVnd();
        long prevUsd = skillProfileProperties.getUsdToVndRate();
        int prevNotify = skillProfileProperties.getScoreThresholdNotify();
        int prevDraft = skillProfileProperties.getScoreThresholdDraft();
        boolean prevNeg = skillProfileProperties.isAllowNegotiableBudget();

        try {
            skillProfileProperties.setCoreSkills(new ArrayList<>(candidate.coreSkills()));
            skillProfileProperties.setAdjacentSkills(new ArrayList<>(candidate.adjacentSkills()));
            skillProfileProperties.setBlacklistedKeywords(new ArrayList<>(candidate.blacklistedKeywords()));
            skillProfileProperties.setMinBudgetVnd(candidate.minBudgetVnd());
            skillProfileProperties.setUsdToVndRate(candidate.usdToVndRate());
            skillProfileProperties.setScoreThresholdNotify(candidate.scoreThresholdNotify());
            skillProfileProperties.setScoreThresholdDraft(candidate.scoreThresholdDraft());
            skillProfileProperties.setAllowNegotiableBudget(candidate.allowNegotiableBudget());
            return evalRunnerService.runGoldenEvaluation(actor);
        } finally {
            // Always restore prior in-memory properties before commit decision
            skillProfileProperties.setCoreSkills(prevCore);
            skillProfileProperties.setAdjacentSkills(prevAdj);
            skillProfileProperties.setBlacklistedKeywords(prevBlack);
            skillProfileProperties.setMinBudgetVnd(prevBudget);
            skillProfileProperties.setUsdToVndRate(prevUsd);
            skillProfileProperties.setScoreThresholdNotify(prevNotify);
            skillProfileProperties.setScoreThresholdDraft(prevDraft);
            skillProfileProperties.setAllowNegotiableBudget(prevNeg);
        }
    }

    public record ActivationResult(
            ConfigVersionEntity activeVersion,
            Long previousActiveVersionId,
            double evalGuardrailPassRate,
            double evalDecisionAccuracy
    ) {
    }

    private String renderYaml(List<String> coreSkills,
                              List<String> adjacentSkills,
                              List<String> blacklist,
                              long minBudgetVnd,
                              long usdRate,
                              int notifyThreshold,
                              int draftThreshold,
                              boolean allowNegotiable) {
        StringBuilder sb = new StringBuilder();
        sb.append("skill-profile:\n");
        sb.append("  core_skills:\n");
        for (String s : coreSkills) sb.append("    - ").append(s).append("\n");
        sb.append("  adjacent_skills:\n");
        for (String s : adjacentSkills) sb.append("    - ").append(s).append("\n");
        sb.append("  blacklisted_keywords:\n");
        for (String s : blacklist) sb.append("    - ").append(s).append("\n");
        sb.append("  min_budget_vnd: ").append(minBudgetVnd).append("\n");
        sb.append("  usd_to_vnd_rate: ").append(usdRate).append("\n");
        sb.append("  score_threshold_notify: ").append(notifyThreshold).append("\n");
        sb.append("  score_threshold_draft: ").append(draftThreshold).append("\n");
        sb.append("  allow_negotiable_budget: ").append(allowNegotiable).append("\n");
        return sb.toString();
    }

    public record Week2DraftRequest(
            @JsonAlias("config_key") String configKey,
            @JsonAlias("blacklisted_keywords_add") List<String> blacklistedKeywordsAdd,
            @JsonAlias("min_budget_vnd") Long minBudgetVnd,
            @JsonAlias("score_threshold_notify") Integer scoreThresholdNotify,
            @JsonAlias("score_threshold_draft") Integer scoreThresholdDraft,
            @JsonAlias("few_shot_exclude_ids") List<Long> fewShotExcludeIds,
            @JsonAlias("change_summary") String changeSummary,
            @JsonAlias("source_proposal_id") Long sourceProposalId
    ) {
    }
}
