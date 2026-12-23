package com.copilot.vlance.config;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.domain.ActorType;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.repository.ConfigVersionRepository;
import com.copilot.vlance.service.AuditLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Concurrency-safe, immutable, atomic rollback service for `skill-profile.yaml` (DB <-> Disk <-> Memory).
 *
 * Acquires a per-configKey ReentrantLock OUTSIDE the database transaction so that
 * TransactionTemplate commits BEFORE releasing the lock (prevents uk_single_active_config race conditions).
 */
@Service
public class ConfigRollbackService {

    private static final Logger log = LoggerFactory.getLogger(ConfigRollbackService.class);

    private final ConfigVersionRepository configVersionRepository;
    private final SkillProfileYamlValidator yamlValidator;
    private final AtomicFileWriter atomicFileWriter;
    private final SkillProfileHolder skillProfileHolder;
    private final SkillProfileProperties skillProfileProperties;
    private final AuditLogService auditLogService;
    private final TelegramApiClient telegramApiClient;
    private final CopilotProperties copilotProperties;
    private final TransactionTemplate transactionTemplate;

    private final ConcurrentHashMap<String, ReentrantLock> locksByConfigKey = new ConcurrentHashMap<>();
    private volatile long lockTimeoutSeconds = 10L;
    private volatile Path policyOutputDir = Path.of("data", "policy-backups");

    public ConfigRollbackService(ConfigVersionRepository configVersionRepository,
                                 SkillProfileYamlValidator yamlValidator,
                                 AtomicFileWriter atomicFileWriter,
                                 SkillProfileHolder skillProfileHolder,
                                 SkillProfileProperties skillProfileProperties,
                                 AuditLogService auditLogService,
                                 TelegramApiClient telegramApiClient,
                                 CopilotProperties copilotProperties,
                                 PlatformTransactionManager transactionManager) {
        this.configVersionRepository = configVersionRepository;
        this.yamlValidator = yamlValidator;
        this.atomicFileWriter = atomicFileWriter;
        this.skillProfileHolder = skillProfileHolder;
        this.skillProfileProperties = skillProfileProperties;
        this.auditLogService = auditLogService;
        this.telegramApiClient = telegramApiClient;
        this.copilotProperties = copilotProperties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public void setPolicyOutputDir(Path dir) {
        this.policyOutputDir = dir;
    }

    public Path getPolicyOutputDir() {
        return this.policyOutputDir;
    }

    public void setLockTimeoutSeconds(long seconds) {
        this.lockTimeoutSeconds = Math.max(1L, seconds);
    }

    public ReentrantLock getLock(String configKey) {
        String key = normalizeConfigKey(configKey);
        if (!key.contains(":")) {
            key = TenantContext.currentTenantId() + ":" + key;
        }
        return locksByConfigKey.computeIfAbsent(key, k -> new ReentrantLock(true));
    }

    /**
     * Executes an action serialized by the per-configKey ReentrantLock with timeout.
     * Shared by both PolicyProposalService (approve) and ConfigRollbackService (rollback).
     */
    public <T> T executeWithLock(String configKey, Supplier<T> action) {
        String key = normalizeConfigKey(configKey);
        ReentrantLock lock = getLock(key);
        boolean acquired = false;
        try {
            acquired = lock.tryLock(lockTimeoutSeconds, TimeUnit.SECONDS);
            if (!acquired) {
                throw new ConfigLockException("Another configuration operation is currently in progress for '" + key + "'");
            }
            return action.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ConfigLockException("Interrupted while waiting for config lock on '" + key + "'");
        } finally {
            if (acquired) {
                lock.unlock();
            }
        }
    }

    public ConfigVersionEntity rollbackToVersion(String configKey,
                                                 Long targetVersionId,
                                                 String actor,
                                                 ActorType actorType,
                                                 String requestIp,
                                                 String userAgent) {
        return rollbackToVersion(configKey, targetVersionId, actor, actorType, requestIp, userAgent, null);
    }

    public ConfigVersionEntity rollbackToVersion(String configKey,
                                                 Long targetVersionId,
                                                 String actor,
                                                 ActorType actorType,
                                                 String requestIp,
                                                 String userAgent,
                                                 String reason) {
        String normalizedKey = normalizeConfigKey(configKey);
        Long tenantId = TenantContext.currentTenantId();
        String safeActor = (actor == null || actor.isBlank()) ? "system" : actor.trim();
        ActorType safeActorType = actorType == null ? ActorType.ADMIN_UI : actorType;

        return executeWithLock(tenantId + ":" + normalizedKey, () -> transactionTemplate.execute(status -> {
            // 1. Find target version strictly scoped to current tenant & configKey
            ConfigVersionEntity target = configVersionRepository
                    .findByIdAndTenantIdAndConfigKey(targetVersionId, tenantId, normalizedKey)
                    .orElseThrow(() -> new ConfigVersionNotFoundException(
                            "Config version #" + targetVersionId + " not found for tenant #" + tenantId + " configKey='" + normalizedKey + "'"));

            // 2. Verify SHA-256 integrity
            String computedSha = ConfigChecksumUtil.sha256Hex(target.getContentYaml());
            if (!ConfigChecksumUtil.matches(target.getContentYaml(), target.getContentSha256())) {
                throw new ConfigValidationException("Integrity check failed for config_version #" + targetVersionId
                        + ": content_sha256 mismatch");
            }

            // 3. Validate YAML schema safely
            SkillProfileYamlValidator.ValidatedProfile validated = yamlValidator.validate(target.getContentYaml());

            // 4. Snapshot current ACTIVE version for this tenant
            Optional<ConfigVersionEntity> currentActiveOpt = configVersionRepository
                    .findFirstByTenantIdAndConfigKeyAndStatus(tenantId, normalizedKey, "ACTIVE");
            String beforeHash = currentActiveOpt.map(ConfigVersionEntity::getContentSha256).orElse(null);
            String beforeJson = currentActiveOpt
                    .map(c -> "{\"versionNumber\":" + c.getVersionNumber()
                            + ",\"versionId\":" + c.getId()
                            + ",\"sha256\":\"" + c.getContentSha256() + "\"}")
                    .orElse(null);

            // 5. Mark current ACTIVE as ROLLED_BACK and flush BEFORE inserting new ACTIVE (avoids uk_single_active_config)
            if (currentActiveOpt.isPresent()) {
                ConfigVersionEntity current = currentActiveOpt.get();
                current.setStatus("ROLLED_BACK");
                configVersionRepository.saveAndFlush(current);
            }

            // 6. Create new immutable ACTIVE version v(max + 1) for this tenant
            int nextVersionNum = configVersionRepository
                    .findTopByTenantIdAndConfigKeyOrderByVersionNumberDesc(tenantId, normalizedKey)
                    .map(v -> v.getVersionNumber() + 1)
                    .orElse(1);

            String summary = "Rollback to v" + target.getVersionNumber() + " (id=" + target.getId() + ")"
                    + (reason != null && !reason.isBlank() ? " — " + reason.trim() : "");
            if (summary.length() > 500) {
                summary = summary.substring(0, 500);
            }

            ConfigVersionEntity newActive = new ConfigVersionEntity();
            newActive.setTenantId(tenantId);
            newActive.setConfigKey(normalizedKey);
            newActive.setVersionNumber(nextVersionNum);
            newActive.setContentYaml(target.getContentYaml());
            newActive.setContentSha256(computedSha);
            newActive.setBlacklistedKeywordsCsv(String.join(",", validated.blacklistedKeywords()));
            newActive.setChangeSummary(summary);
            newActive.setStatus("ACTIVE");
            newActive.setRollbackFromId(target.getId());
            newActive.setCreatedBy(safeActor);
            newActive.setApprovedBy(safeActor);
            newActive.setApprovedAt(Instant.now());
            newActive = configVersionRepository.saveAndFlush(newActive);

            // 7. Atomic file write to disk (throws ConfigApplyException -> rolls back DB tx)
            Path targetFile = resolveTargetFile(normalizedKey);
            atomicFileWriter.write(targetFile, target.getContentYaml());

            // 8. Hot-reload in-memory SkillProfileHolder & SkillProfileProperties
            SkillProfileHolder.Snapshot previousSnapshot = skillProfileHolder.get();
            try {
                applyToMemory(nextVersionNum, computedSha, validated);
            } catch (RuntimeException memEx) {
                skillProfileHolder.update(previousSnapshot);
                alertTelegramFailure(normalizedKey, targetVersionId, memEx.getMessage());
                throw new ConfigApplyException("In-memory reload failed after rollback: " + memEx.getMessage(), memEx);
            }

            // 9. Append-only audit log (secrets scrubbed by AuditLogService)
            String afterJson = "{\"versionNumber\":" + newActive.getVersionNumber()
                    + ",\"versionId\":" + newActive.getId()
                    + ",\"rollbackFromId\":" + target.getId()
                    + ",\"sha256\":\"" + computedSha + "\"}";
            auditLogService.recordWithContext(
                    safeActor,
                    safeActorType.name(),
                    "POLICY_ROLLBACK",
                    "CONFIG_VERSION",
                    String.valueOf(newActive.getId()),
                    beforeHash,
                    computedSha,
                    beforeJson,
                    afterJson,
                    summary,
                    requestIp,
                    userAgent
            );

            return newActive;
        }));
    }

    public Path resolveTargetFile(String configKey) {
        String key = normalizeConfigKey(configKey);
        String safeFileName = key.replaceAll("[^a-zA-Z0-9._-]", "_");
        return policyOutputDir.resolve(safeFileName);
    }

    public void applyToMemory(int versionNumber, String sha256, SkillProfileYamlValidator.ValidatedProfile validated) {
        skillProfileProperties.setCoreSkills(new ArrayList<>(validated.coreSkills()));
        skillProfileProperties.setAdjacentSkills(new ArrayList<>(validated.adjacentSkills()));
        skillProfileProperties.setBlacklistedKeywords(new ArrayList<>(validated.blacklistedKeywords()));
        skillProfileProperties.setMinBudgetVnd(validated.minBudgetVnd());
        skillProfileProperties.setUsdToVndRate(validated.usdToVndRate());
        skillProfileProperties.setScoreThresholdNotify(validated.scoreThresholdNotify());
        skillProfileProperties.setScoreThresholdDraft(validated.scoreThresholdDraft());
        skillProfileProperties.setAllowNegotiableBudget(validated.allowNegotiableBudget());
        skillProfileHolder.update(SkillProfileHolder.fromValidated(versionNumber, sha256, validated));
    }

    private String normalizeConfigKey(String configKey) {
        return (configKey == null || configKey.isBlank())
                ? ConfigVersionEntity.DEFAULT_CONFIG_KEY
                : configKey.trim();
    }

    private void alertTelegramFailure(String configKey, Long targetVersionId, String error) {
        log.error("[ConfigRollbackService] Rollback failed for {} -> version #{}: {}", configKey, targetVersionId, error);
        String chatId = copilotProperties.getTelegram().getChatId();
        if (telegramApiClient != null && telegramApiClient.isReady() && chatId != null && !chatId.isBlank()) {
            telegramApiClient.sendHtmlMessage(chatId,
                    "⚠️ <b>POLICY ROLLBACK FAILED</b> (" + configKey + " #" + targetVersionId + "): " + error
                            + " — Đã giữ nguyên snapshot cũ.", null);
        }
    }
}
