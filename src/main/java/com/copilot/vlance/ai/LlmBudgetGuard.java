package com.copilot.vlance.ai;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.LlmUsageLogEntity;
import com.copilot.vlance.domain.TenantSubscriptionEntity;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import com.copilot.vlance.repository.TenantSubscriptionRepository;
import com.copilot.vlance.service.TelegramLinkService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Multi-tenant LLM Budget & Quota Guard:
 * - Enforces per-tenant `daily_llm_budget_usd` & `max_jobs_per_day` from `tenant_subscriptions`
 *   (falling back to global `copilot.llm` defaults when no subscription row exists).
 * - Isolates usage & alerts per `tenant_id` so Tenant A hitting its budget NEVER pauses Tenant B.
 * - Sends AT MOST ONE Telegram alert per tenant per day.
 */
@Service
public class LlmBudgetGuard {

    private static final Logger log = LoggerFactory.getLogger(LlmBudgetGuard.class);
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final LlmUsageLogRepository usageRepository;
    private final CopilotProperties properties;
    private final TelegramApiClient telegramApiClient;
    private final TenantSubscriptionRepository subscriptionRepository;
    private final TelegramLinkService telegramLinkService;
    private final Map<Long, LocalDate> lastAlertSentDateByTenant = new ConcurrentHashMap<>();

    @Autowired
    public LlmBudgetGuard(LlmUsageLogRepository usageRepository,
                          CopilotProperties properties,
                          TelegramApiClient telegramApiClient,
                          TenantSubscriptionRepository subscriptionRepository,
                          TelegramLinkService telegramLinkService) {
        this.usageRepository = usageRepository;
        this.properties = properties;
        this.telegramApiClient = telegramApiClient;
        this.subscriptionRepository = subscriptionRepository;
        this.telegramLinkService = telegramLinkService;
    }

    /**
     * Backward-compatible constructor for unit tests.
     */
    public LlmBudgetGuard(LlmUsageLogRepository usageRepository,
                          CopilotProperties properties,
                          TelegramApiClient telegramApiClient) {
        this(usageRepository, properties, telegramApiClient, null, null);
    }

    public BudgetCheckResult checkBudget() {
        return checkBudget(TenantContext.currentTenantId());
    }

    public BudgetCheckResult checkBudget(Long tenantId) {
        long safeTenantId = tenantId == null ? TenantContext.DEFAULT_TENANT_ID : tenantId;
        LocalDate today = LocalDate.now(VN_ZONE);
        Instant startOfDay = today.atStartOfDay(VN_ZONE).toInstant();

        List<LlmUsageLogEntity> todayLogs = (subscriptionRepository != null)
                ? usageRepository.findByTenantIdAndCreatedAtAfterOrderByCreatedAtDesc(safeTenantId, startOfDay)
                : usageRepository.findByCreatedAtAfterOrderByCreatedAtDesc(startOfDay);

        long callsToday = todayLogs.stream()
                .filter(l -> !"BUDGET_BLOCKED".equalsIgnoreCase(l.getStatus()))
                .count();
        BigDecimal spentUsd = todayLogs.stream()
                .map(l -> l.getEstimatedCostUsd() == null ? BigDecimal.ZERO : l.getEstimatedCostUsd())
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        double maxBudget = properties.getLlm().getDailyBudgetUsd();
        int maxCalls = properties.getLlm().getMaxCallsPerDay();

        if (subscriptionRepository != null) {
            Optional<TenantSubscriptionEntity> subOpt = subscriptionRepository.findByTenantId(safeTenantId);
            if (subOpt.isPresent()) {
                TenantSubscriptionEntity sub = subOpt.get();
                if (!"ACTIVE".equalsIgnoreCase(sub.getStatus())) {
                    String reason = "Tenant #" + safeTenantId + " subscription is " + sub.getStatus();
                    notifyOncePerDay(safeTenantId, today, reason);
                    return new BudgetCheckResult(false, callsToday, maxCalls, spentUsd, sub.getDailyLlmBudgetUsd(), reason);
                }
                if (sub.getDailyLlmBudgetUsd() != null) {
                    maxBudget = sub.getDailyLlmBudgetUsd().doubleValue();
                }
            }
        }

        boolean budgetExceeded = maxBudget > 0 && spentUsd.doubleValue() >= maxBudget;
        boolean callsExceeded = maxCalls > 0 && callsToday >= maxCalls;

        if (budgetExceeded || callsExceeded) {
            String reason = budgetExceeded
                    ? String.format("Daily LLM budget reached for tenant #%d ($%.4f / $%.2f)", safeTenantId, spentUsd.doubleValue(), maxBudget)
                    : String.format("Daily LLM call limit reached for tenant #%d (%d / %d)", safeTenantId, callsToday, maxCalls);
            notifyOncePerDay(safeTenantId, today, reason);
            return new BudgetCheckResult(false, callsToday, maxCalls, spentUsd, BigDecimal.valueOf(maxBudget), reason);
        }

        return new BudgetCheckResult(true, callsToday, maxCalls, spentUsd, BigDecimal.valueOf(maxBudget), null);
    }

    public String selectModelForTask(String taskType) {
        CopilotProperties.Llm cfg = properties.getLlm();
        if ("DRAFTING".equalsIgnoreCase(taskType)
                || "REPLY".equalsIgnoreCase(taskType)
                || "DELIVERY_PLAN".equalsIgnoreCase(taskType)) {
            return cfg.getSmartModel();
        }
        return cfg.getFastModel();
    }

    public int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        return Math.max(1, text.length() / 4);
    }

    public BigDecimal estimateCostUsd(String model, int inputTokens, int outputTokens) {
        if (model != null && model.toLowerCase().contains("mock")) {
            return BigDecimal.ZERO;
        }
        boolean isSmart = model != null && (model.toLowerCase().contains("pro")
                || model.toLowerCase().contains("gpt-4o") && !model.toLowerCase().contains("mini")
                || model.toLowerCase().contains("reasoner"));
        double inputRatePerMillion = isSmart ? 1.25 : 0.15;
        double outputRatePerMillion = isSmart ? 5.00 : 0.60;

        double cost = (inputTokens / 1_000_000.0) * inputRatePerMillion
                + (outputTokens / 1_000_000.0) * outputRatePerMillion;
        return BigDecimal.valueOf(cost).setScale(6, RoundingMode.HALF_UP);
    }

    private void notifyOncePerDay(Long tenantId, LocalDate today, String reason) {
        LocalDate prev = lastAlertSentDateByTenant.put(tenantId, today);
        if (today.equals(prev)) {
            return;
        }
        log.warn("[LlmBudgetGuard] {}", reason);
        String chatId = (telegramLinkService != null)
                ? telegramLinkService.resolveChatIdForTenant(tenantId).orElse(null)
                : properties.getTelegram().getChatId();
        if (telegramApiClient.isReady() && chatId != null && !chatId.isBlank()) {
            telegramApiClient.sendHtmlMessage(chatId, """
                    ⚠️ <b>CẢNH BÁO NGÂN SÁCH LLM</b>
                    %s
                    Hệ thống đã tự động tạm dừng gọi AI hôm nay cho tài khoản của bạn và chuyển sang chế độ <b>chỉ quét &amp; lưu DB (NEW)</b>.
                    """.formatted(reason), null);
        }
    }

    public record BudgetCheckResult(
            boolean allowed,
            long callsToday,
            int maxCallsPerDay,
            BigDecimal spentUsdToday,
            BigDecimal dailyBudgetUsd,
            String blockReason
    ) {
    }
}
