package com.copilot.vlance.service;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.config.AtomicFileWriter;
import com.copilot.vlance.config.ConfigChecksumUtil;
import com.copilot.vlance.config.ConfigRollbackService;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.SkillProfileHolder;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.config.SkillProfileYamlValidator;
import com.copilot.vlance.domain.ActorType;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.PolicyProposalEntity;
import com.copilot.vlance.repository.ConfigVersionRepository;
import com.copilot.vlance.repository.PolicyProposalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Manages Weekly Policy Digest proposals and shares the per-configKey lock + atomic write pipeline
 * with {@link ConfigRollbackService}.
 */
@Service
public class PolicyProposalService {

    private static final Logger log = LoggerFactory.getLogger(PolicyProposalService.class);

    private final PolicyProposalRepository proposalRepository;
    private final ConfigVersionRepository configVersionRepository;
    private final SkillProfileProperties skillProfile;
    private final SkillProfileHolder skillProfileHolder;
    private final SkillProfileYamlValidator yamlValidator;
    private final AtomicFileWriter atomicFileWriter;
    private final ConfigRollbackService configRollbackService;
    private final AuditLogService auditLogService;
    private final TelegramApiClient telegramApiClient;
    private final CopilotProperties properties;
    private final TransactionTemplate transactionTemplate;

    public PolicyProposalService(PolicyProposalRepository proposalRepository,
                                 ConfigVersionRepository configVersionRepository,
                                 SkillProfileProperties skillProfile,
                                 SkillProfileHolder skillProfileHolder,
                                 SkillProfileYamlValidator yamlValidator,
                                 AtomicFileWriter atomicFileWriter,
                                 ConfigRollbackService configRollbackService,
                                 AuditLogService auditLogService,
                                 TelegramApiClient telegramApiClient,
                                 CopilotProperties properties,
                                 PlatformTransactionManager transactionManager) {
        this.proposalRepository = proposalRepository;
        this.configVersionRepository = configVersionRepository;
        this.skillProfile = skillProfile;
        this.skillProfileHolder = skillProfileHolder;
        this.yamlValidator = yamlValidator;
        this.atomicFileWriter = atomicFileWriter;
        this.configRollbackService = configRollbackService;
        this.auditLogService = auditLogService;
        this.telegramApiClient = telegramApiClient;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public void setPolicyOutputDir(Path dir) {
        configRollbackService.setPolicyOutputDir(dir);
    }

    public List<PolicyProposalEntity> listAll() {
        return proposalRepository.findAllByOrderByCreatedAtDesc();
    }

    public List<ConfigVersionEntity> listConfigVersions() {
        return configVersionRepository.findAllByOrderByVersionNumberDesc();
    }

    public Map<String, Object> getCurrentPolicyView() {
        SkillProfileHolder.Snapshot snap = skillProfileHolder.get();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("policyVersion", snap.version());
        view.put("policySha256", snap.sha256());
        view.put("coreSkills", snap.coreSkills());
        view.put("adjacentSkills", snap.adjacentSkills());
        view.put("blacklistedKeywords", snap.blacklistedKeywords());
        view.put("minBudgetVnd", snap.minBudgetVnd());
        view.put("usdToVndRate", snap.usdToVndRate());
        view.put("scoreThresholdNotify", snap.scoreThresholdNotify());
        view.put("scoreThresholdDraft", snap.scoreThresholdDraft());
        view.put("allowNegotiableBudget", snap.allowNegotiableBudget());
        return view;
    }

    @Transactional
    public PolicyProposalEntity upsertPendingProposal(String keyword, int occurrenceCount, String reason) {
        String clean = keyword.toLowerCase(Locale.ROOT).trim();
        return proposalRepository.findFirstByProposedKeywordIgnoreCaseAndStatus(clean, "PENDING")
                .map(existing -> {
                    existing.setOccurrenceCount(Math.max(existing.getOccurrenceCount(), occurrenceCount));
                    return proposalRepository.save(existing);
                })
                .orElseGet(() -> {
                    PolicyProposalEntity proposal = new PolicyProposalEntity();
                    proposal.setProposedKeyword(clean);
                    proposal.setOccurrenceCount(occurrenceCount);
                    proposal.setSourceReason(reason);
                    proposal.setStatus("PENDING");
                    return proposalRepository.save(proposal);
                });
    }

    public PolicyProposalEntity approveProposal(Long id, String actor) {
        String configKey = ConfigVersionEntity.DEFAULT_CONFIG_KEY;
        try {
            return configRollbackService.executeWithLock(configKey, () -> transactionTemplate.execute(status -> {
                PolicyProposalEntity proposal = proposalRepository.findById(id)
                        .orElseThrow(() -> new IllegalArgumentException("Policy proposal not found: " + id));
                if (!"PENDING".equals(proposal.getStatus())) {
                    throw new IllegalStateException("Proposal #" + id + " is already " + proposal.getStatus());
                }

                ConfigVersionEntity currentActive = ensureBaselineVersion();
                String beforeYaml = currentActive.getContentYaml();
                String beforeHash = currentActive.getContentSha256();
                String beforeCsv = String.join(",", skillProfile.getBlacklistedKeywords());

                List<String> updatedBlacklist = new ArrayList<>(skillProfile.getBlacklistedKeywords());
                String kw = proposal.getProposedKeyword().toLowerCase(Locale.ROOT).trim();
                if (updatedBlacklist.stream().noneMatch(k -> k.equalsIgnoreCase(kw))) {
                    updatedBlacklist.add(kw);
                }

                int nextVersion = nextVersionNumber();
                String newYaml = renderSkillProfileYaml(
                        skillProfile.getCoreSkills(),
                        skillProfile.getAdjacentSkills(),
                        updatedBlacklist,
                        skillProfile.getMinBudgetVnd(),
                        skillProfile.getUsdToVndRate(),
                        skillProfile.getScoreThresholdNotify(),
                        skillProfile.getScoreThresholdDraft(),
                        skillProfile.isAllowNegotiableBudget()
                );

                SkillProfileYamlValidator.ValidatedProfile validated = yamlValidator.validate(newYaml);
                String afterHash = ConfigChecksumUtil.sha256Hex(newYaml);

                // Flush SUPERSEDED before inserting new ACTIVE (uk_single_active_config safety)
                currentActive.setStatus("SUPERSEDED");
                configVersionRepository.saveAndFlush(currentActive);

                ConfigVersionEntity created = new ConfigVersionEntity();
                created.setConfigKey(configKey);
                created.setVersionNumber(nextVersion);
                created.setContentYaml(newYaml);
                created.setContentSha256(afterHash);
                created.setBlacklistedKeywordsCsv(String.join(",", updatedBlacklist));
                created.setChangeSummary("Approved keyword '" + kw + "' (proposal #" + id + ")");
                created.setSourceProposalId(id);
                created.setStatus("ACTIVE");
                created.setCreatedBy(actor);
                created.setApprovedBy(actor);
                created.setApprovedAt(Instant.now());
                created = configVersionRepository.saveAndFlush(created);

                // Atomic write to disk
                atomicFileWriter.write(configRollbackService.resolveTargetFile(configKey), newYaml);

                // Hot-reload memory
                configRollbackService.applyToMemory(nextVersion, afterHash, validated);

                proposal.setStatus("APPROVED");
                proposal.setPolicyVersion(nextVersion);
                proposal.setBackupSnapshot(beforeYaml);
                proposal.setReviewedBy(actor);
                proposal.setReviewedAt(Instant.now());
                proposal = proposalRepository.save(proposal);

                String afterCsv = String.join(",", updatedBlacklist);
                auditLogService.recordWithHashes(actor, ActorType.ADMIN_UI.name(), "POLICY_PROPOSAL_APPROVE",
                        "CONFIG_VERSION", String.valueOf(created.getId()),
                        beforeHash, afterHash,
                        "{\"blacklistedKeywords\":\"" + beforeCsv + "\"}",
                        "{\"blacklistedKeywords\":\"" + afterCsv + "\",\"version\":" + nextVersion + "}",
                        "Approved adding '" + kw + "' to blacklisted_keywords (policy v" + nextVersion + ")");
                return proposal;
            }));
        } catch (RuntimeException ex) {
            alertHotReloadFailure("APPROVE #" + id, ex.getMessage());
            throw ex;
        }
    }

    public ConfigVersionEntity rollbackToVersion(Long targetVersionId, String actor) {
        return configRollbackService.rollbackToVersion(
                ConfigVersionEntity.DEFAULT_CONFIG_KEY, targetVersionId, actor, ActorType.ADMIN_UI, null, null);
    }

    @Transactional
    public PolicyProposalEntity rejectProposal(Long id, String actor) {
        PolicyProposalEntity proposal = proposalRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Policy proposal not found: " + id));
        if (!"PENDING".equals(proposal.getStatus())) {
            throw new IllegalStateException("Proposal #" + id + " is already " + proposal.getStatus());
        }

        proposal.setStatus("REJECTED");
        proposal.setReviewedBy(actor);
        proposal.setReviewedAt(Instant.now());
        proposal = proposalRepository.save(proposal);

        auditLogService.record(actor, "POLICY_PROPOSAL_REJECT", "POLICY_PROPOSAL", String.valueOf(id),
                "Rejected keyword proposal '" + proposal.getProposedKeyword() + "'");
        return proposal;
    }

    public void validateYamlSchema(String yamlContent) {
        yamlValidator.validate(yamlContent);
    }

    private ConfigVersionEntity ensureBaselineVersion() {
        return configVersionRepository
                .findFirstByConfigKeyAndStatus(ConfigVersionEntity.DEFAULT_CONFIG_KEY, "ACTIVE")
                .orElseGet(() -> {
                    String baselineYaml = renderSkillProfileYaml(
                            skillProfile.getCoreSkills(),
                            skillProfile.getAdjacentSkills(),
                            skillProfile.getBlacklistedKeywords(),
                            skillProfile.getMinBudgetVnd(),
                            skillProfile.getUsdToVndRate(),
                            skillProfile.getScoreThresholdNotify(),
                            skillProfile.getScoreThresholdDraft(),
                            skillProfile.isAllowNegotiableBudget()
                    );
                    ConfigVersionEntity v1 = new ConfigVersionEntity();
                    v1.setConfigKey(ConfigVersionEntity.DEFAULT_CONFIG_KEY);
                    v1.setVersionNumber(nextVersionNumber());
                    v1.setContentYaml(baselineYaml);
                    v1.setContentSha256(ConfigChecksumUtil.sha256Hex(baselineYaml));
                    v1.setBlacklistedKeywordsCsv(String.join(",", skillProfile.getBlacklistedKeywords()));
                    v1.setChangeSummary("Initial baseline policy");
                    v1.setStatus("ACTIVE");
                    v1.setCreatedBy("system");
                    v1.setApprovedBy("system");
                    v1.setApprovedAt(Instant.now());
                    return configVersionRepository.saveAndFlush(v1);
                });
    }

    private int nextVersionNumber() {
        return configVersionRepository.findTopByConfigKeyOrderByVersionNumberDesc(ConfigVersionEntity.DEFAULT_CONFIG_KEY)
                .map(v -> v.getVersionNumber() + 1)
                .orElse(1);
    }

    private String renderSkillProfileYaml(List<String> coreSkills,
                                          List<String> adjacentSkills,
                                          List<String> blacklist,
                                          long minBudgetVnd,
                                          long usdRate,
                                          int notifyThreshold,
                                          int draftThreshold,
                                          boolean allowNegotiable) {
        StringBuilder sb = new StringBuilder();
        sb.append("skill-profile:\n");
        sb.append("  core-skills:\n");
        for (String s : coreSkills) sb.append("    - ").append(s).append("\n");
        sb.append("  adjacent-skills:\n");
        for (String s : adjacentSkills) sb.append("    - ").append(s).append("\n");
        sb.append("  blacklisted-keywords:\n");
        for (String s : blacklist) sb.append("    - ").append(s).append("\n");
        sb.append("  min-budget-vnd: ").append(minBudgetVnd).append("\n");
        sb.append("  usd-to-vnd-rate: ").append(usdRate).append("\n");
        sb.append("  score-threshold-notify: ").append(notifyThreshold).append("\n");
        sb.append("  score-threshold-draft: ").append(draftThreshold).append("\n");
        sb.append("  allow-negotiable-budget: ").append(allowNegotiable).append("\n");
        return sb.toString();
    }

    private void alertHotReloadFailure(String operation, String error) {
        log.error("[PolicyProposalService] {} failed (keeping previous snapshot): {}", operation, error);
        String chatId = properties.getTelegram().getChatId();
        if (telegramApiClient != null && telegramApiClient.isReady() && chatId != null && !chatId.isBlank()) {
            telegramApiClient.sendHtmlMessage(chatId,
                    "⚠️ <b>POLICY RELOAD FAILED</b> (" + operation + "): " + error + " — Đã giữ nguyên snapshot cũ.", null);
        }
    }
}
