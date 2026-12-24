package com.copilot.vlance.ai;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.RetryExecutor;
import com.copilot.vlance.domain.JobEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service("geminiLlmService")
public class GeminiLlmService implements LlmService {

    private static final Logger log = LoggerFactory.getLogger(GeminiLlmService.class);
    private static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final CopilotProperties properties;
    private final PromptBuilder promptBuilder;
    private final RetryExecutor retryExecutor;

    public GeminiLlmService(RestClient restClient,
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
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", properties.getLlm().getTemperature());
        generationConfig.put("responseMimeType", "application/json");
        generationConfig.put("responseSchema", buildScoringSchema());

        String text = callGemini(
                promptBuilder.systemPromptForScoring(),
                promptBuilder.userPromptForScoring(job, skillProfileSummary),
                generationConfig
        );
        try {
            return objectMapper.readValue(promptBuilder.stripJsonFences(text), JobScoreResult.class).normalized();
        } catch (Exception ex) {
            log.error("[Gemini] Failed to parse JobScoreResult JSON: {}", ex.getMessage());
            throw new IllegalStateException("Gemini returned invalid JSON for JobScoreResult", ex);
        }
    }

    @Override
    public String draftProposal(JobEntity job, String skillProfileSummary, String userInstruction) {
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", Math.min(0.6, properties.getLlm().getTemperature() + 0.15));

        return callGemini(
                promptBuilder.systemPromptForDrafting(job),
                promptBuilder.userPromptForDrafting(job, skillProfileSummary, userInstruction),
                generationConfig
        ).trim();
    }

    @Override
    public ReplyAnalysisResult analyzeClientReply(String clientMessage, String skillProfileSummary) {
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", properties.getLlm().getTemperature());
        generationConfig.put("responseMimeType", "application/json");
        generationConfig.put("responseSchema", buildReplySchema());

        String text = callGemini(
                promptBuilder.systemPromptForClientReply(),
                promptBuilder.userPromptForClientReply(clientMessage, skillProfileSummary),
                generationConfig
        );
        try {
            return objectMapper.readValue(promptBuilder.stripJsonFences(text), ReplyAnalysisResult.class).normalized();
        } catch (Exception ex) {
            log.error("[Gemini] Failed to parse ReplyAnalysisResult JSON: {}", ex.getMessage());
            throw new IllegalStateException("Gemini returned invalid JSON for ReplyAnalysisResult", ex);
        }
    }

    @Override
    public DeliveryPlanResult generateDeliveryPlan(JobEntity job, String skillProfileSummary) {
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", properties.getLlm().getTemperature());
        generationConfig.put("responseMimeType", "application/json");

        String text = callGemini(
                promptBuilder.systemPromptForDeliveryPlan(),
                promptBuilder.userPromptForDeliveryPlan(job, skillProfileSummary),
                generationConfig
        );
        try {
            return objectMapper.readValue(promptBuilder.stripJsonFences(text), DeliveryPlanResult.class).normalized();
        } catch (Exception ex) {
            log.error("[Gemini] Failed to parse DeliveryPlanResult JSON: {}", ex.getMessage());
            throw new IllegalStateException("Gemini returned invalid JSON for DeliveryPlanResult", ex);
        }
    }

    @Override
    public String chat(String systemPrompt, String userMessage) {
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", 0.5);
        return callGemini(systemPrompt, userMessage, generationConfig).trim();
    }

    @Override
    public String chatWithImage(String systemPrompt, String userMessage, byte[] imageBytes, String mimeType) {
        if (imageBytes == null || imageBytes.length == 0) {
            return chat(systemPrompt, userMessage);
        }
        CopilotProperties.Llm cfg = properties.getLlm();
        String baseUrl = (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) ? DEFAULT_BASE_URL : cfg.getBaseUrl();
        String override = LlmServiceRouter.currentModelOverride();
        String model = (override != null && !override.isBlank())
                ? override
                : ((cfg.getModel() == null || cfg.getModel().isBlank()) ? "gemini-3.1-flash-lite" : cfg.getModel());
        String url = String.format("%s/models/%s:generateContent?key=%s", baseUrl, model, cfg.getApiKey());

        String b64 = java.util.Base64.getEncoder().encodeToString(imageBytes);
        String safeMime = (mimeType == null || mimeType.isBlank()) ? "image/jpeg" : mimeType;

        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(
                        Map.of("text", userMessage == null || userMessage.isBlank() ? "Phân tích chi tiết hình ảnh này." : userMessage),
                        Map.of("inlineData", Map.of("mimeType", safeMime, "data", b64))
                ))),
                "generationConfig", Map.of("temperature", 0.35)
        );

        String responseBody = retryExecutor.executeWithRetry("gemini.vision", () ->
                restClient.post()
                        .uri(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(body)
                        .exchange((req, res) -> {
                            byte[] rawBytes = res.getBody() == null ? new byte[0] : res.getBody().readAllBytes();
                            String txt = new String(rawBytes, java.nio.charset.StandardCharsets.UTF_8);
                            if (res.getStatusCode().isError()) {
                                throw new org.springframework.web.client.HttpServerErrorException(
                                        res.getStatusCode(),
                                        "Gemini Vision HTTP " + res.getStatusCode().value() + ": "
                                                + txt.substring(0, Math.min(200, txt.length()))
                                );
                            }
                            return txt;
                        }));

        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode textNode = root.path("candidates").path(0).path("content").path("parts").path(0).path("text");
            if (textNode.isMissingNode() || textNode.asText().isBlank()) {
                throw new IllegalStateException("Empty vision response from Gemini API");
            }
            return textNode.asText().trim();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed reading Gemini Vision response: " + ex.getMessage(), ex);
        }
    }

    @Override
    public WebResearchResult researchWithWebSearch(String systemPrompt, String query) {
        CopilotProperties.Llm cfg = properties.getLlm();
        String baseUrl = (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) ? DEFAULT_BASE_URL : cfg.getBaseUrl();
        String override = LlmServiceRouter.currentModelOverride();
        String model = (override != null && !override.isBlank())
                ? override
                : ((cfg.getModel() == null || cfg.getModel().isBlank()) ? "gemini-3.1-flash-lite" : cfg.getModel());
        String url = String.format("%s/models/%s:generateContent?key=%s", baseUrl, model, cfg.getApiKey());

        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", 0.3);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))));
        body.put("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", query)))));
        body.put("tools", List.of(Map.of("google_search", Map.of())));
        body.put("generationConfig", generationConfig);

        String responseBody = retryExecutor.executeWithRetry("gemini.googleSearch", () ->
                restClient.post()
                        .uri(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(body)
                        .exchange((req, res) -> {
                            byte[] rawBytes = res.getBody() == null ? new byte[0] : res.getBody().readAllBytes();
                            String txt = new String(rawBytes, java.nio.charset.StandardCharsets.UTF_8);
                            if (res.getStatusCode().isError()) {
                                throw new org.springframework.web.client.HttpServerErrorException(
                                        res.getStatusCode(),
                                        "Gemini Search HTTP " + res.getStatusCode().value() + ": "
                                                + txt.substring(0, Math.min(200, txt.length()))
                                );
                            }
                            return txt;
                        }));

        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode candidate = root.path("candidates").path(0);
            StringBuilder textBuilder = new StringBuilder();
            for (JsonNode part : candidate.path("content").path("parts")) {
                String t = part.path("text").asText("");
                if (!t.isBlank()) {
                    if (!textBuilder.isEmpty()) textBuilder.append("\n");
                    textBuilder.append(t);
                }
            }
            List<WebSource> sources = new java.util.ArrayList<>();
            java.util.Set<String> seenUrls = new java.util.HashSet<>();
            for (JsonNode chunk : candidate.path("groundingMetadata").path("groundingChunks")) {
                JsonNode web = chunk.path("web");
                String uri = web.path("uri").asText("").trim();
                String title = web.path("title").asText("").trim();
                if (!uri.isBlank() && seenUrls.add(uri)) {
                    sources.add(new WebSource(title.isBlank() ? uri : title, uri));
                }
            }
            String answer = textBuilder.toString().trim();
            if (answer.isBlank()) {
                throw new IllegalStateException("Empty grounded response from Gemini Search");
            }
            return new WebResearchResult(answer, sources);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed parsing Gemini Search response: " + ex.getMessage(), ex);
        }
    }

    @Override
    public String providerName() {
        return "gemini";
    }

    private String callGemini(String systemPrompt, String userPrompt, Map<String, Object> generationConfig) {
        CopilotProperties.Llm cfg = properties.getLlm();
        String baseUrl = (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) ? DEFAULT_BASE_URL : cfg.getBaseUrl();
        String override = LlmServiceRouter.currentModelOverride();
        String model = (override != null && !override.isBlank())
                ? override
                : ((cfg.getModel() == null || cfg.getModel().isBlank()) ? "gemini-2.5-flash" : cfg.getModel());
        String url = String.format("%s/models/%s:generateContent?key=%s", baseUrl, model, cfg.getApiKey());

        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userPrompt)))),
                "generationConfig", generationConfig
        );

        String responseBody = retryExecutor.executeWithRetry("gemini.generateContent", () ->
                restClient.post()
                        .uri(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(body)
                        .exchange((req, res) -> {
                            byte[] rawBytes = res.getBody() == null ? new byte[0] : res.getBody().readAllBytes();
                            String txt = new String(rawBytes, java.nio.charset.StandardCharsets.UTF_8);
                            if (res.getStatusCode().isError()) {
                                throw new org.springframework.web.client.HttpServerErrorException(
                                        res.getStatusCode(),
                                        "Gemini HTTP " + res.getStatusCode().value() + ": " + txt.substring(0, Math.min(200, txt.length()))
                                );
                            }
                            return txt;
                        }));

        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode textNode = root.path("candidates").path(0).path("content").path("parts").path(0).path("text");
            if (textNode.isMissingNode() || textNode.asText().isBlank()) {
                throw new IllegalStateException("Empty candidate response from Gemini API");
            }
            return textNode.asText();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed reading Gemini API response: " + ex.getMessage(), ex);
        }
    }

    private Map<String, Object> buildScoringSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("skillMatchScore", Map.of("type", "INTEGER"));
        props.put("scopeClarityScore", Map.of("type", "INTEGER"));
        props.put("effortBudgetScore", Map.of("type", "INTEGER"));
        props.put("riskScore", Map.of("type", "INTEGER"));
        props.put("totalScore", Map.of("type", "INTEGER"));
        props.put("aiReasoning", Map.of("type", "STRING"));
        return Map.of(
                "type", "OBJECT",
                "properties", props,
                "required", List.of("skillMatchScore", "scopeClarityScore", "effortBudgetScore", "riskScore", "totalScore", "aiReasoning")
        );
    }

    private Map<String, Object> buildReplySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("intent", Map.of("type", "STRING", "enum", List.of("CLARIFICATION", "PRICE_NEGOTIATION", "SCOPE_CREEP", "TIMELINE", "GENERAL")));
        props.put("isScopeCreep", Map.of("type", "BOOLEAN"));
        props.put("riskReason", Map.of("type", "STRING"));
        props.put("suggestedReply", Map.of("type", "STRING"));
        return Map.of(
                "type", "OBJECT",
                "properties", props,
                "required", List.of("intent", "isScopeCreep", "riskReason", "suggestedReply")
        );
    }
}
