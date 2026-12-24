package com.copilot.vlance.bot;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.RetryExecutor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
public class TelegramApiClient {

    private static final Logger log = LoggerFactory.getLogger(TelegramApiClient.class);
    private static final String TELEGRAM_API_BASE = "https://api.telegram.org/bot";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final CopilotProperties properties;
    private final RetryExecutor retryExecutor;

    public TelegramApiClient(RestClient restClient,
                             ObjectMapper objectMapper,
                             CopilotProperties properties,
                             RetryExecutor retryExecutor) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.retryExecutor = retryExecutor;
    }

    public boolean isReady() {
        CopilotProperties.Telegram cfg = properties.getTelegram();
        return cfg.isEnabled() && cfg.getBotToken() != null && !cfg.getBotToken().isBlank();
    }

    public Optional<Long> sendHtmlMessage(String chatId, String htmlText, List<List<Map<String, String>>> inlineKeyboard) {
        return sendHtmlMessageWithToken(properties.getTelegram().getBotToken(), chatId, htmlText, inlineKeyboard);
    }

    /**
     * Sends a message using the exact employee's dedicated bot token if configured
     * (e.g. fl_scout, fl_writer, fl_dev, fl_qa, fb_pm, fb_analyst, fb_content, fb_growth),
     * falling back cleanly to the department PM bot (Hana for FACEBOOK, Roxy for FREELANCE).
     */
    public Optional<Long> sendHtmlMessageForAgent(String agentCode, String department, String chatId, String htmlText) {
        CopilotProperties.Telegram cfg = properties.getTelegram();
        String token = null;
        if (agentCode != null && cfg.getAgentTokens() != null) {
            token = cfg.getAgentTokens().get(agentCode.trim().toLowerCase());
        }
        if (token == null || token.isBlank()) {
            return sendHtmlMessageForDepartment(department, chatId, htmlText);
        }
        return sendHtmlMessageWithToken(token, chatId, htmlText, null);
    }

    /**
     * Sends a message using the department's dedicated bot token (Roxy for FREELANCE, Hana for FACEBOOK).
     * Falls back cleanly to the primary bot token if Hana's dedicated token is not configured yet.
     */
    public Optional<Long> sendHtmlMessageForDepartment(String department, String chatId, String htmlText) {
        CopilotProperties.Telegram cfg = properties.getTelegram();
        String token = cfg.getBotToken();
        if ("FACEBOOK".equalsIgnoreCase(department)
                && cfg.getHanaBotToken() != null && !cfg.getHanaBotToken().isBlank()) {
            token = cfg.getHanaBotToken();
        }
        return sendHtmlMessageWithToken(token, chatId, htmlText, null);
    }

    public Optional<Long> sendHtmlMessageWithToken(String botToken, String chatId, String htmlText,
                                                   List<List<Map<String, String>>> inlineKeyboard) {
        if (!properties.getTelegram().isEnabled() || botToken == null || botToken.isBlank()
                || chatId == null || chatId.isBlank()) {
            log.debug("[Telegram] Skipping sendHtmlMessage because Telegram is disabled or token/chatId is missing.");
            return Optional.empty();
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chat_id", chatId);
        payload.put("text", truncate(htmlText, 4000));
        payload.put("parse_mode", "HTML");
        payload.put("disable_web_page_preview", true);
        if (inlineKeyboard != null && !inlineKeyboard.isEmpty()) {
            payload.put("reply_markup", Map.of("inline_keyboard", inlineKeyboard));
        }

        String endpoint = TELEGRAM_API_BASE + botToken + "/sendMessage";
        try {
            String response = retryExecutor.executeWithRetry("telegram.sendMessage", () ->
                    restClient.post()
                            .uri(endpoint)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(payload)
                            .retrieve()
                            .body(String.class));
            JsonNode root = objectMapper.readTree(response);
            if (root.path("ok").asBoolean(false)) {
                return Optional.of(root.path("result").path("message_id").asLong());
            }
            log.warn("[Telegram] sendMessage returned ok=false: {}", response);
        } catch (Exception ex) {
            log.error("[Telegram] sendMessage failed: {}", ex.getMessage());
        }
        return Optional.empty();
    }

    public void answerCallbackQuery(String callbackQueryId, String text) {
        if (!isReady() || callbackQueryId == null || callbackQueryId.isBlank()) {
            return;
        }
        Map<String, Object> payload = Map.of(
                "callback_query_id", callbackQueryId,
                "text", truncate(text == null ? "OK" : text, 180)
        );
        try {
            restClient.post()
                    .uri(apiUrl("answerCallbackQuery"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ex) {
            log.warn("[Telegram] answerCallbackQuery failed: {}", ex.getMessage());
        }
    }

    public JsonNode getUpdates(long offset, int timeoutSeconds) {
        return getUpdatesWithToken(properties.getTelegram().getBotToken(), offset, timeoutSeconds);
    }

    public JsonNode getUpdatesWithToken(String botToken, long offset, int timeoutSeconds) {
        if (!properties.getTelegram().isEnabled() || botToken == null || botToken.isBlank()) {
            return objectMapper.createArrayNode();
        }
        String url = String.format("%s%s/getUpdates?offset=%d&timeout=%d",
                TELEGRAM_API_BASE, botToken, offset, timeoutSeconds);
        try {
            String response = restClient.get()
                    .uri(url)
                    .retrieve()
                    .body(String.class);
            JsonNode root = objectMapper.readTree(response);
            if (root.path("ok").asBoolean(false)) {
                return root.path("result");
            }
        } catch (Exception ex) {
            log.warn("[Telegram] getUpdates failed: {}", ex.getMessage());
        }
        return objectMapper.createArrayNode();
    }

    public byte[] downloadFileBytes(String botToken, String fileId) {
        if (!properties.getTelegram().isEnabled() || botToken == null || botToken.isBlank()
                || fileId == null || fileId.isBlank()) {
            return null;
        }
        try {
            String metaUrl = TELEGRAM_API_BASE + botToken + "/getFile?file_id=" + fileId;
            String metaResp = restClient.get().uri(metaUrl).retrieve().body(String.class);
            JsonNode root = objectMapper.readTree(metaResp);
            String filePath = root.path("result").path("file_path").asText("");
            if (!root.path("ok").asBoolean(false) || filePath.isBlank()) {
                return null;
            }
            String fileUrl = "https://api.telegram.org/file/bot" + botToken + "/" + filePath;
            return restClient.get().uri(fileUrl).exchange((req, res) ->
                    res.getStatusCode().isError() || res.getBody() == null ? null : res.getBody().readAllBytes());
        } catch (Exception ex) {
            log.warn("[Telegram] downloadFileBytes failed: {}", ex.getMessage());
            return null;
        }
    }

    private String apiUrl(String method) {
        return TELEGRAM_API_BASE + properties.getTelegram().getBotToken().trim() + "/" + method;
    }

    private String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text;
        }
        return text.substring(0, maxLen - 3) + "...";
    }
}
