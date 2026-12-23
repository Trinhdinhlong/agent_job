package com.copilot.vlance.service;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.TelegramLinkEntity;
import com.copilot.vlance.repository.TelegramLinkRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;

/**
 * One-time OTP Telegram linking service (`telegram_chat_id -> tenant_id`)
 * replacing single hardcoded chatId for multi-tenant SaaS while remaining
 * backward-compatible with single-tenant `copilot.telegram.chat-id`.
 */
@Service
public class TelegramLinkService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration OTP_TTL = Duration.ofMinutes(15);

    private final TelegramLinkRepository linkRepository;
    private final CopilotProperties properties;
    private final AuditLogService auditLogService;

    public TelegramLinkService(TelegramLinkRepository linkRepository,
                               CopilotProperties properties,
                               AuditLogService auditLogService) {
        this.linkRepository = linkRepository;
        this.properties = properties;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public TelegramLinkEntity generateOneTimeOtp(Long tenantId, String actor) {
        byte[] bytes = new byte[6];
        RANDOM.nextBytes(bytes);
        String otp = "LINK-" + HexFormat.of().formatHex(bytes).toUpperCase();

        TelegramLinkEntity link = new TelegramLinkEntity();
        link.setTenantId(tenantId);
        link.setOtpToken(otp);
        link.setExpiresAt(Instant.now().plus(OTP_TTL));
        link.setActive(false);
        link = linkRepository.save(link);

        if (auditLogService != null) {
            auditLogService.record(actor, "TELEGRAM_OTP_GENERATED", "TENANT", String.valueOf(tenantId),
                    "Generated 1-time Telegram link OTP (expires in 15m)");
        }
        return link;
    }

    @Transactional
    public Optional<TelegramLinkEntity> verifyAndLink(String otpToken, String telegramChatId) {
        if (otpToken == null || otpToken.isBlank() || telegramChatId == null || telegramChatId.isBlank()) {
            return Optional.empty();
        }
        Optional<TelegramLinkEntity> opt = linkRepository.findByOtpTokenAndActiveFalse(otpToken.trim());
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        TelegramLinkEntity link = opt.get();
        if (link.getExpiresAt() != null && Instant.now().isAfter(link.getExpiresAt())) {
            return Optional.empty();
        }

        // Deactivate any previous active link for this chatId
        linkRepository.findByTelegramChatIdAndActiveTrue(telegramChatId.trim()).ifPresent(prev -> {
            prev.setActive(false);
            prev.setTelegramChatId(null);
            linkRepository.save(prev);
        });

        link.setTelegramChatId(telegramChatId.trim());
        link.setOtpToken(null); // 1-time use: consume OTP immediately
        link.setLinkedAt(Instant.now());
        link.setActive(true);
        link = linkRepository.save(link);

        if (auditLogService != null) {
            auditLogService.record("telegram", "TELEGRAM_LINKED", "TENANT", String.valueOf(link.getTenantId()),
                    "Linked Telegram chatId to tenant #" + link.getTenantId());
        }
        return Optional.of(link);
    }

    public Optional<Long> resolveTenantIdForChat(String chatId) {
        if (chatId == null || chatId.isBlank()) {
            return Optional.empty();
        }
        Optional<TelegramLinkEntity> linked = linkRepository.findByTelegramChatIdAndActiveTrue(chatId.trim());
        if (linked.isPresent()) {
            return Optional.of(linked.get().getTenantId());
        }
        // Backward-compatible single-tenant fallback
        String configuredChatId = properties.getTelegram().getChatId();
        if (configuredChatId != null && !configuredChatId.isBlank() && configuredChatId.trim().equals(chatId.trim())) {
            return Optional.of(TenantContext.DEFAULT_TENANT_ID);
        }
        return Optional.empty();
    }

    public Optional<String> resolveChatIdForTenant(Long tenantId) {
        Optional<TelegramLinkEntity> linked = linkRepository.findFirstByTenantIdAndActiveTrue(tenantId);
        if (linked.isPresent() && linked.get().getTelegramChatId() != null) {
            return Optional.of(linked.get().getTelegramChatId());
        }
        if (Long.valueOf(TenantContext.DEFAULT_TENANT_ID).equals(tenantId)) {
            String fallback = properties.getTelegram().getChatId();
            if (fallback != null && !fallback.isBlank()) {
                return Optional.of(fallback.trim());
            }
        }
        return Optional.empty();
    }
}
