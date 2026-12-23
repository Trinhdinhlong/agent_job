package com.copilot.vlance.service;

import com.copilot.vlance.config.LogMasker;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.AuditLogEntity;
import com.copilot.vlance.repository.AuditLogRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Append-only Audit Log service:
 * - Scrubs secrets/tokens from beforeJson, afterJson, and details via LogMasker BEFORE DB insert.
 * - Automatically computes SHA-256 `beforeHash` and `afterHash` when before/after payloads are present.
 */
@Service
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;

    public AuditLogService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    public AuditLogEntity record(String actor, String action, String targetType, String targetId, String details) {
        return recordWithDiff(actor, action, targetType, targetId, null, null, details);
    }

    public AuditLogEntity recordWithDiff(String actor,
                                         String action,
                                         String targetType,
                                         String targetId,
                                         String beforeJson,
                                         String afterJson,
                                         String details) {
        return recordWithHashes(actor, resolveActorType(actor), action, targetType, targetId,
                sha256Nullable(beforeJson), sha256Nullable(afterJson), beforeJson, afterJson, details);
    }

    public AuditLogEntity recordWithHashes(String actor,
                                           String actorType,
                                           String action,
                                           String targetType,
                                           String targetId,
                                           String beforeHash,
                                           String afterHash,
                                           String beforeJson,
                                           String afterJson,
                                           String details) {
        return recordWithContext(actor, actorType, action, targetType, targetId,
                beforeHash, afterHash, beforeJson, afterJson, details, null, null);
    }

    public AuditLogEntity recordWithContext(String actor,
                                            String actorType,
                                            String action,
                                            String targetType,
                                            String targetId,
                                            String beforeHash,
                                            String afterHash,
                                            String beforeJson,
                                            String afterJson,
                                            String details,
                                            String requestIp,
                                            String userAgent) {
        AuditLogEntity entity = new AuditLogEntity();
        entity.setTenantId(TenantContext.currentTenantId());
        entity.setActor((actor == null || actor.isBlank()) ? "system" : actor);
        entity.setActorType((actorType == null || actorType.isBlank()) ? "SYSTEM" : actorType);
        entity.setAction(action);
        entity.setTargetType((targetType == null || targetType.isBlank()) ? "SYSTEM" : targetType);
        entity.setTargetId((targetId == null || targetId.isBlank()) ? "0" : targetId);
        entity.setBeforeHash(beforeHash);
        entity.setAfterHash(afterHash);
        // Secret scrubbing before insert (append-only)
        entity.setBeforeJson(LogMasker.mask(beforeJson));
        entity.setAfterJson(LogMasker.mask(afterJson));
        entity.setDetails(LogMasker.mask(details));
        entity.setRequestIp(requestIp == null ? null : requestIp.substring(0, Math.min(64, requestIp.length())));
        entity.setUserAgent(userAgent == null ? null : userAgent.substring(0, Math.min(255, userAgent.length())));
        return auditLogRepository.save(entity);
    }

    public Page<AuditLogEntity> list(String action, Pageable pageable) {
        if (action != null && !action.isBlank()) {
            return auditLogRepository.findByActionOrderByCreatedAtDesc(action.trim(), pageable);
        }
        return auditLogRepository.findAllByOrderByCreatedAtDesc(pageable);
    }

    public long countByAction(String action) {
        return auditLogRepository.countByAction(action);
    }

    private String resolveActorType(String actor) {
        if (actor == null || actor.isBlank() || "system".equalsIgnoreCase(actor)) return "SYSTEM";
        if ("telegram".equalsIgnoreCase(actor)) return "TELEGRAM";
        return "ADMIN_UI";
    }

    public static String sha256Nullable(String content) {
        if (content == null || content.isEmpty()) {
            return null;
        }
        return sha256(content);
    }

    public static String sha256(String content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
