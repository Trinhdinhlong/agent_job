package com.copilot.vlance.bot;

import com.copilot.vlance.config.CopilotProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
public class TelegramLongPollingRunner {

    private static final Logger log = LoggerFactory.getLogger(TelegramLongPollingRunner.class);

    private final TelegramApiClient apiClient;
    private final TelegramUpdateHandler updateHandler;
    private final CopilotProperties properties;
    private final AtomicLong nextOffset = new AtomicLong(0);
    private final AtomicLong hanaNextOffset = new AtomicLong(0);

    public TelegramLongPollingRunner(TelegramApiClient apiClient,
                                     TelegramUpdateHandler updateHandler,
                                     CopilotProperties properties) {
        this.apiClient = apiClient;
        this.updateHandler = updateHandler;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${copilot.telegram.polling-interval-ms:3000}")
    public void pollUpdates() {
        CopilotProperties.Telegram cfg = properties.getTelegram();
        if (!apiClient.isReady() || !"polling".equalsIgnoreCase(cfg.getMode())) {
            return;
        }

        pollBot(cfg.getBotToken(), nextOffset, null);

        if (cfg.getHanaBotToken() != null && !cfg.getHanaBotToken().isBlank()) {
            pollBot(cfg.getHanaBotToken(), hanaNextOffset, "FACEBOOK");
        }
    }

    private void pollBot(String botToken, AtomicLong offsetHolder, String forcedDepartment) {
        JsonNode updates = apiClient.getUpdatesWithToken(botToken, offsetHolder.get(), 2);
        if (updates == null || !updates.isArray()) {
            return;
        }
        for (JsonNode update : updates) {
            long updateId = update.path("update_id").asLong(-1);
            if (updateId >= 0) {
                offsetHolder.set(updateId + 1);
            }
            try {
                if (forcedDepartment != null) {
                    updateHandler.handleDepartmentBotUpdate(update, forcedDepartment);
                } else {
                    updateHandler.handleUpdate(update);
                }
            } catch (Exception ex) {
                log.error("[TelegramPolling] Error handling update {}: {}", updateId, ex.getMessage());
            }
        }
    }
}
