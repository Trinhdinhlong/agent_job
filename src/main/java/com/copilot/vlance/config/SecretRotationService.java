package com.copilot.vlance.config;

import com.copilot.vlance.domain.ActorType;
import com.copilot.vlance.service.AuditLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Zero-downtime secret rotation helper (`ADMIN_API_KEY` dual-key, `LLM_API_KEY`, `TELEGRAM_BOT_TOKEN`).
 *
 * Security guarantees:
 * - NEVER logs or returns raw secret values.
 * - Uses SHA-256 short fingerprint for audit traceability.
 * - Records every rotation in append-only `audit_logs` (`SECRET_ROTATED`).
 */
@Service
public class SecretRotationService {

    private static final Logger log = LoggerFactory.getLogger(SecretRotationService.class);

    private final CopilotProperties properties;
    private final AuditLogService auditLogService;

    public SecretRotationService(CopilotProperties properties, AuditLogService auditLogService) {
        this.properties = properties;
        this.auditLogService = auditLogService;
    }

    public RotationReceipt rotateSecret(String secretName,
                                        String newValue,
                                        String actor,
                                        String requestIp,
                                        String userAgent) {
        if (secretName == null || secretName.isBlank()) {
            throw new IllegalArgumentException("secretName is required");
        }
        if (newValue == null || newValue.trim().length() < 8) {
            throw new IllegalArgumentException("New secret value must be at least 8 characters");
        }

        String key = secretName.trim().toUpperCase();
        String trimmedNew = newValue.trim();
        String beforeHash;
        String afterHash = ConfigChecksumUtil.sha256Hex(trimmedNew);

        switch (key) {
            case "ADMIN_API_KEY" -> {
                String prev = properties.getAdmin().getApiKey();
                beforeHash = (prev == null || prev.isBlank()) ? null : ConfigChecksumUtil.sha256Hex(prev);
                // Dual-key grace window: previous key stays valid until next rotation or clear
                properties.getAdmin().setApiKeyPrevious(prev == null ? "" : prev);
                properties.getAdmin().setApiKey(trimmedNew);
            }
            case "LLM_API_KEY" -> {
                String prev = properties.getLlm().getApiKey();
                beforeHash = (prev == null || prev.isBlank()) ? null : ConfigChecksumUtil.sha256Hex(prev);
                properties.getLlm().setApiKey(trimmedNew);
            }
            case "TELEGRAM_BOT_TOKEN" -> {
                String prev = properties.getTelegram().getBotToken();
                beforeHash = (prev == null || prev.isBlank()) ? null : ConfigChecksumUtil.sha256Hex(prev);
                properties.getTelegram().setBotToken(trimmedNew);
            }
            default -> throw new IllegalArgumentException("Unsupported rotatable secret: " + key
                    + " (allowed: ADMIN_API_KEY, LLM_API_KEY, TELEGRAM_BOT_TOKEN)");
        }

        log.info("[SecretRotation] Rotated {} by actor={} (fingerprint={}...)", key, actor, afterHash.substring(0, 10));

        auditLogService.recordWithContext(
                actor == null ? "admin" : actor,
                ActorType.ADMIN_UI.name(),
                "SECRET_ROTATED",
                "SECRET",
                key,
                beforeHash,
                afterHash,
                "{\"secret\":\"" + key + "\",\"dualKeyGrace\":" + "ADMIN_API_KEY".equals(key) + "}",
                "{\"secret\":\"" + key + "\",\"fingerprint\":\"" + afterHash.substring(0, 12) + "\"}",
                "Zero-downtime rotation completed for " + key,
                requestIp,
                userAgent
        );

        return new RotationReceipt(key, afterHash.substring(0, 12), "ADMIN_API_KEY".equals(key), "ROTATED");
    }

    public record RotationReceipt(
            String secretName,
            String newFingerprintPrefix,
            boolean dualKeyGraceActive,
            String status
    ) {
    }
}
