package com.copilot.vlance.ai;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.LlmUsageLogEntity;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Primary LlmService router with:
 * - Fast/Smart model selection (`SCORING` -> fastModel, `DRAFTING`/`REPLY` -> smartModel)
 * - LlmBudgetGuard enforcement (daily budget USD + max calls/day)
 * - Per-call token & cost telemetry in `llm_usage_logs`
 */
@Primary
@Service
public class LlmServiceRouter implements LlmService {

    private static final Logger log = LoggerFactory.getLogger(LlmServiceRouter.class);
    private static final ThreadLocal<String> ACTIVE_MODEL_OVERRIDE = new ThreadLocal<>();

    private final CopilotProperties properties;
    private final LlmService geminiService;
    private final LlmService openAiCompatibleService;
    private final LlmService mockService;
    private final LlmUsageLogRepository usageLogRepository;
    private final LlmBudgetGuard budgetGuard;

    public LlmServiceRouter(
            CopilotProperties properties,
            @Qualifier("geminiLlmService") LlmService geminiService,
            @Qualifier("openAiCompatibleLlmService") LlmService openAiCompatibleService,
            @Qualifier("mockLlmService") LlmService mockService,
            LlmUsageLogRepository usageLogRepository,
            LlmBudgetGuard budgetGuard) {
        this.properties = properties;
        this.geminiService = geminiService;
        this.openAiCompatibleService = openAiCompatibleService;
        this.mockService = mockService;
        this.usageLogRepository = usageLogRepository;
        this.budgetGuard = budgetGuard;
    }

    public static String currentModelOverride() {
        return ACTIVE_MODEL_OVERRIDE.get();
    }

    @Override
    public JobScoreResult scoreJob(JobEntity job, String skillProfileSummary) {
        LlmService delegate = resolve();
        String model = budgetGuard.selectModelForTask("SCORING");
        int inputTokens = budgetGuard.estimateTokens(
                (job.getTitle() == null ? "" : job.getTitle()) + " "
                        + (job.getDescription() == null ? "" : job.getDescription()) + " " + skillProfileSummary);
        return metered(job.getId(), "SCORING", delegate.providerName(), model, inputTokens,
                () -> delegate.scoreJob(job, skillProfileSummary),
                res -> budgetGuard.estimateTokens(res.aiReasoning()) + 40);
    }

    @Override
    public String draftProposal(JobEntity job, String skillProfileSummary, String userInstruction) {
        LlmService delegate = resolve();
        String model = budgetGuard.selectModelForTask("DRAFTING");
        int inputTokens = budgetGuard.estimateTokens(
                (job.getDescription() == null ? "" : job.getDescription()) + " " + skillProfileSummary + " " + userInstruction);
        return metered(job.getId(), "DRAFTING", delegate.providerName(), model, inputTokens,
                () -> delegate.draftProposal(job, skillProfileSummary, userInstruction),
                budgetGuard::estimateTokens);
    }

    @Override
    public ReplyAnalysisResult analyzeClientReply(String clientMessage, String skillProfileSummary) {
        LlmService delegate = resolve();
        String model = budgetGuard.selectModelForTask("REPLY");
        int inputTokens = budgetGuard.estimateTokens(clientMessage + " " + skillProfileSummary);
        return metered(null, "REPLY", delegate.providerName(), model, inputTokens,
                () -> delegate.analyzeClientReply(clientMessage, skillProfileSummary),
                res -> budgetGuard.estimateTokens(res.suggestedReply() + " " + res.riskReason()) + 30);
    }

    @Override
    public DeliveryPlanResult generateDeliveryPlan(JobEntity job, String skillProfileSummary) {
        LlmService delegate = resolve();
        String model = budgetGuard.selectModelForTask("DELIVERY_PLAN");
        int inputTokens = budgetGuard.estimateTokens(
                (job.getTitle() == null ? "" : job.getTitle()) + " "
                        + (job.getDescription() == null ? "" : job.getDescription()) + " " + skillProfileSummary);
        return metered(job.getId(), "DELIVERY_PLAN", delegate.providerName(), model, inputTokens,
                () -> delegate.generateDeliveryPlan(job, skillProfileSummary),
                res -> budgetGuard.estimateTokens(res.summary()) + 120);
    }

    @Override
    public String chat(String systemPrompt, String userMessage) {
        LlmService delegate = resolve();
        String model = budgetGuard.selectModelForTask("CHAT");
        int inputTokens = budgetGuard.estimateTokens(systemPrompt + " " + userMessage);
        return metered(null, "CHAT", delegate.providerName(), model, inputTokens,
                () -> delegate.chat(systemPrompt, userMessage),
                budgetGuard::estimateTokens);
    }

    @Override
    public String chatWithImage(String systemPrompt, String userMessage, byte[] imageBytes, String mimeType) {
        LlmService delegate = resolve();
        String model = budgetGuard.selectModelForTask("CHAT");
        int inputTokens = budgetGuard.estimateTokens(systemPrompt + " " + userMessage) + 300;
        return metered(null, "VISION_CHAT", delegate.providerName(), model, inputTokens,
                () -> delegate.chatWithImage(systemPrompt, userMessage, imageBytes, mimeType),
                budgetGuard::estimateTokens);
    }

    @Override
    public WebResearchResult researchWithWebSearch(String systemPrompt, String query) {
        LlmService delegate = resolve();
        String model = budgetGuard.selectModelForTask("CHAT");
        int inputTokens = budgetGuard.estimateTokens(systemPrompt + " " + query);
        return metered(null, "WEB_RESEARCH", delegate.providerName(), model, inputTokens,
                () -> delegate.researchWithWebSearch(systemPrompt, query),
                res -> budgetGuard.estimateTokens(res.answer()) + 80);
    }

    @Override
    public String providerName() {
        return resolve().providerName();
    }

    private <T> T metered(Long jobId,
                          String taskType,
                          String provider,
                          String model,
                          int inputTokens,
                          Supplier<T> action,
                          java.util.function.ToIntFunction<T> outputTokenEstimator) {
        LlmBudgetGuard.BudgetCheckResult budget = budgetGuard.checkBudget();
        if (!budget.allowed()) {
            saveUsage(jobId, taskType, provider, model, 0, 0, BigDecimal.ZERO, 0, "BUDGET_BLOCKED", budget.blockReason());
            throw new BudgetExceededException(budget.blockReason());
        }

        long start = System.currentTimeMillis();
        ACTIVE_MODEL_OVERRIDE.set(model);
        try {
            T result = action.get();
            int outputTokens = outputTokenEstimator.applyAsInt(result);
            BigDecimal cost = "mock".equalsIgnoreCase(provider)
                    ? BigDecimal.ZERO
                    : budgetGuard.estimateCostUsd(model, inputTokens, outputTokens);
            saveUsage(jobId, taskType, provider, model, inputTokens, outputTokens, cost,
                    System.currentTimeMillis() - start, "SUCCESS", null);
            return result;
        } catch (RuntimeException ex) {
            saveUsage(jobId, taskType, provider, model, inputTokens, 0, BigDecimal.ZERO,
                    System.currentTimeMillis() - start, "FAILED", ex.getMessage());
            throw ex;
        } finally {
            ACTIVE_MODEL_OVERRIDE.remove();
        }
    }

    private void saveUsage(Long jobId, String taskType, String provider, String model,
                           int inputTokens, int outputTokens, BigDecimal costUsd,
                           long latencyMs, String status, String error) {
        try {
            LlmUsageLogEntity logEntity = new LlmUsageLogEntity();
            logEntity.setTenantId(TenantContext.currentTenantId());
            logEntity.setJobId(jobId);
            logEntity.setTaskType(taskType);
            logEntity.setProvider(provider);
            logEntity.setModel(model == null ? "unknown" : model);
            logEntity.setInputTokens(inputTokens);
            logEntity.setOutputTokens(outputTokens);
            logEntity.setEstimatedCostUsd(costUsd == null ? BigDecimal.ZERO : costUsd);
            logEntity.setLatencyMs(latencyMs);
            logEntity.setStatus(status);
            logEntity.setErrorMessage(error != null && error.length() > 480 ? error.substring(0, 480) : error);
            usageLogRepository.save(logEntity);
        } catch (Exception ignored) {
            // Never break main flow on telemetry error
        }
    }

    private LlmService resolve() {
        String provider = properties.getLlm().getProvider();
        String apiKey = properties.getLlm().getApiKey();
        if (provider == null || provider.isBlank() || "mock".equalsIgnoreCase(provider)) {
            return mockService;
        }
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("[LlmRouter] Provider '{}' configured without API key; falling back to MockLlmService.", provider);
            return mockService;
        }
        return switch (provider.toLowerCase(Locale.ROOT).trim()) {
            case "gemini" -> geminiService;
            case "openai", "deepseek" -> openAiCompatibleService;
            default -> mockService;
        };
    }

    public static class BudgetExceededException extends RuntimeException {
        public BudgetExceededException(String message) {
            super(message);
        }
    }
}
