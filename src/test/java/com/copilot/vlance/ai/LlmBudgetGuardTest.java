package com.copilot.vlance.ai;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.LlmUsageLogEntity;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LlmBudgetGuardTest {

    @Mock
    private LlmUsageLogRepository usageRepository;

    @Mock
    private TelegramApiClient telegramApiClient;

    private CopilotProperties properties;
    private LlmBudgetGuard budgetGuard;

    @BeforeEach
    void setUp() {
        properties = new CopilotProperties();
        properties.getLlm().setDailyBudgetUsd(1.00);
        properties.getLlm().setMaxCallsPerDay(10);
        properties.getLlm().setFastModel("gemini-2.5-flash");
        properties.getLlm().setSmartModel("gemini-2.5-pro");
        properties.getTelegram().setEnabled(true);
        properties.getTelegram().setChatId("999888");

        budgetGuard = new LlmBudgetGuard(usageRepository, properties, telegramApiClient);
    }

    @Test
    void blocksWhenDailyBudgetExceededAndAlertsTelegramOnlyOncePerDay() {
        LlmUsageLogEntity expensiveLog = new LlmUsageLogEntity();
        expensiveLog.setStatus("SUCCESS");
        expensiveLog.setEstimatedCostUsd(new BigDecimal("1.050000"));
        when(usageRepository.findByCreatedAtAfterOrderByCreatedAtDesc(any(Instant.class)))
                .thenReturn(List.of(expensiveLog));
        when(telegramApiClient.isReady()).thenReturn(true);

        // Check 3 times on the same day
        LlmBudgetGuard.BudgetCheckResult first = budgetGuard.checkBudget();
        LlmBudgetGuard.BudgetCheckResult second = budgetGuard.checkBudget();
        LlmBudgetGuard.BudgetCheckResult third = budgetGuard.checkBudget();

        assertThat(first.allowed()).isFalse();
        assertThat(first.blockReason()).contains("Daily LLM budget reached");
        assertThat(second.allowed()).isFalse();
        assertThat(third.allowed()).isFalse();

        // Must send AT MOST ONE Telegram alert per day!
        verify(telegramApiClient, times(1)).sendHtmlMessage(anyString(), anyString(), isNull());
    }

    @Test
    void blocksWhenMaxCallsPerDayExceeded() {
        properties.getLlm().setMaxCallsPerDay(2);
        LlmUsageLogEntity l1 = new LlmUsageLogEntity();
        l1.setStatus("SUCCESS");
        l1.setEstimatedCostUsd(new BigDecimal("0.010000"));
        LlmUsageLogEntity l2 = new LlmUsageLogEntity();
        l2.setStatus("SUCCESS");
        l2.setEstimatedCostUsd(new BigDecimal("0.010000"));

        when(usageRepository.findByCreatedAtAfterOrderByCreatedAtDesc(any(Instant.class)))
                .thenReturn(List.of(l1, l2));
        when(telegramApiClient.isReady()).thenReturn(false);

        LlmBudgetGuard.BudgetCheckResult result = budgetGuard.checkBudget();
        assertThat(result.allowed()).isFalse();
        assertThat(result.blockReason()).contains("Daily LLM call limit reached");
    }

    @Test
    void routesFastModelForScoringAndSmartModelForDraftingAndReply() {
        assertThat(budgetGuard.selectModelForTask("SCORING")).isEqualTo("gemini-2.5-flash");
        assertThat(budgetGuard.selectModelForTask("DRAFTING")).isEqualTo("gemini-2.5-pro");
        assertThat(budgetGuard.selectModelForTask("REPLY")).isEqualTo("gemini-2.5-pro");
    }
}
