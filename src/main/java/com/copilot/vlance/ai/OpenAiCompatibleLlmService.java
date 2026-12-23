package com.copilot.vlance.ai;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.RetryExecutor;
import com.copilot.vlance.domain.JobEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service("openAiCompatibleLlmService")
public class OpenAiCompatibleLlmService implements LlmService {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleLlmService.class);
    private static final String OPENAI_URL = "https://api.openai.com/v1/chat/completions";
    private static final String DEEPSEEK_URL = "https://api.deepseek.com/v1/chat/completions";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final CopilotProperties properties;
    private final PromptBuilder promptBuilder;
    private final RetryExecutor retryExecutor;

    public OpenAiCompatibleLlmService(RestClient restClient,
                                      ObjectMapper objectMapper,
                                      CopilotProperties properties,
                                      PromptBuilder promptBuilder,
                                      RetryExecutor retryExecutor) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.promptBuilder = promptBuilder;
        this.retryExecutor = retryExecutor;
    }

    @Override
    public JobScoreResult scoreJob(JobEntity job, String skillProfileSummary) {
        String text = callChatCompletion(
                promptBuilder.systemPromptForScoring(),
                promptBuilder.userPromptForScoring(job, skillProfileSummary),
                true
        );
        try {
            return objectMapper.readValue(promptBuilder.stripJsonFences(text), JobScoreResult.class).normalized();
        } catch (Exception ex) {
            log.error("[{}] Failed to parse JobScoreResult JSON: {}", providerName(), ex.getMessage());
            throw new IllegalStateException("LLM returned invalid JSON for JobScoreResult", ex);
        }
    }

    @Override
    public String draftProposal(JobEntity job, String skillProfileSummary, String userInstruction) {
        return callChatCompletion(
                promptBuilder.systemPromptForDrafting(job),
                promptBuilder.userPromptForDrafting(job, skillProfileSummary, userInstruction),
                false
        ).trim();
    }

    @Override
    public ReplyAnalysisResult analyzeClientReply(String clientMessage, String skillProfileSummary) {
        String text = callChatCompletion(
                promptBuilder.systemPromptForClientReply(),
                promptBuilder.userPromptForClientReply(clientMessage, skillProfileSummary),
                true
        );
        try {
            return objectMapper.readValue(promptBuilder.stripJsonFences(text), ReplyAnalysisResult.class).normalized();
        } catch (Exception ex) {
            log.error("[{}] Failed to parse ReplyAnalysisResult JSON: {}", providerName(), ex.getMessage());
            throw new IllegalStateException("LLM returned invalid JSON for ReplyAnalysisResult", ex);
        }
    }

    @Override
    public DeliveryPlanResult generateDeliveryPlan(JobEntity job, String skillProfileSummary) {
        String text = callChatCompletion(
                promptBuilder.systemPromptForDeliveryPlan(),
                promptBuilder.userPromptForDeliveryPlan(job, skillProfileSummary),
                true
        );
        try {
            return objectMapper.readValue(promptBuilder.stripJsonFences(text), DeliveryPlanResult.class).normalized();
        } catch (Exception ex) {
            log.error("[{}] Failed to parse DeliveryPlanResult JSON: {}", providerName(), ex.getMessage());
            throw new IllegalStateException("LLM returned invalid JSON for DeliveryPlanResult", ex);
        }
    }

    @Override
    public String chat(String systemPrompt, String userMessage) {
        return callChatCompletion(systemPrompt, userMessage, false).trim();
    }

    @Override
    public String providerName() {
        String configured = properties.getLlm().getProvider();
        return configured == null ? "openai" : configured.toLowerCase(Locale.ROOT);
    }

    private String callChatCompletion(String systemPrompt, String userPrompt, boolean jsonMode) {
        CopilotProperties.Llm cfg = properties.getLlm();
        boolean isDeepSeek = "deepseek".equalsIgnoreCase(cfg.getProvider());

        String endpoint = (cfg.getBaseUrl() != null && !cfg.getBaseUrl().isBlank())
                ? cfg.getBaseUrl()
                : (isDeepSeek ? DEEPSEEK_URL : OPENAI_URL);

        String defaultModel = isDeepSeek ? "deepseek-chat" : "gpt-4o-mini";
        String override = LlmServiceRouter.currentModelOverride();
        String model = (override != null && !override.isBlank())
                ? override
                : ((cfg.getModel() != null && !cfg.getModel().isBlank()) ? cfg.getModel() : defaultModel);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("temperature", cfg.getTemperature());
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        ));
        if (jsonMode) {
            body.put("response_format", Map.of("type", "json_object"));
        }

        String responseBody = retryExecutor.executeWithRetry(providerName() + ".chatCompletions", () ->
                restClient.post()
                        .uri(endpoint)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + cfg.getApiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .body(String.class));

        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode contentNode = root.path("choices").path(0).path("message").path("content");
            if (contentNode.isMissingNode() || contentNode.asText().isBlank()) {
                throw new IllegalStateException("Empty response content from " + providerName());
            }
            return contentNode.asText();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed reading " + providerName() + " response: " + ex.getMessage(), ex);
        }
    }
}
