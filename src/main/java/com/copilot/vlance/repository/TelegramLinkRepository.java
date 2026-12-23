package com.copilot.vlance.repository;

import com.copilot.vlance.domain.TelegramLinkEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TelegramLinkRepository extends JpaRepository<TelegramLinkEntity, Long> {
    Optional<TelegramLinkEntity> findByTelegramChatIdAndActiveTrue(String telegramChatId);
    Optional<TelegramLinkEntity> findFirstByTenantIdAndActiveTrue(Long tenantId);
    Optional<TelegramLinkEntity> findByOtpTokenAndActiveFalse(String otpToken);
}
