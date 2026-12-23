package com.copilot.vlance.bot;

import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class InlineKeyboardFactoryTest {

    private final InlineKeyboardFactory keyboardFactory = new InlineKeyboardFactory();
    private final TelegramMessageFormatter formatter = new TelegramMessageFormatter();

    @Test
    void createJobActionKeyboard_buildsThreeRequiredButtons() {
        List<List<Map<String, String>>> rows = keyboardFactory.createJobActionKeyboard(42L);

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).hasSize(1);
        assertThat(rows.get(0).get(0))
                .containsEntry("text", "✅ Đã copy & Gửi")
                .containsEntry("callback_data", "APPLIED:42");

        assertThat(rows.get(1)).hasSize(2);
        assertThat(rows.get(1).get(0))
                .containsEntry("text", "💸 Bỏ qua - Giá thấp")
                .containsEntry("callback_data", "REJECT_PRICE_LOW:42");
        assertThat(rows.get(1).get(1))
                .containsEntry("text", "🚫 Bỏ qua - Sai tech")
                .containsEntry("callback_data", "REJECT_WRONG_TECH:42");
    }

    @Test
    void formatJobAlert_showsConciseHeaderAndRedWarningWhenGuardrailFails() {
        JobEntity job = new JobEntity();
        job.setId(42L);
        job.setSource(JobSource.FREELANCER);
        job.setTitle("Java Spring Boot REST API");
        job.setUrl("https://www.vn.freelancer.com/projects/java/42");
        job.setCurrency("USD");
        job.setBudgetRaw("$200 USD");
        job.setBudgetNormalizedVnd(5_100_000L);
        job.setSkillMatchScore(36);
        job.setScopeClarityScore(20);
        job.setEffortBudgetScore(18);
        job.setRiskScore(12);
        job.setTotalScore(86);
        job.setAiReasoning("Khớp core skills Java/Spring Boot, ngân sách hợp lý.");
        job.setProposalDraft("Liên hệ zalo 0987654321 để trao đổi");
        job.setGuardrailPassed(false);

        String message = formatter.formatJobAlert(job);

        assertThat(message)
                .contains("[FREELANCER] Java Spring Boot REST API | $200 USD (~5.100.000 VNĐ) | 86/100")
                .contains("Khớp core skills Java/Spring Boot")
                .contains("https://www.vn.freelancer.com/projects/java/42")
                .contains("🔴 <b>CẢNH BÁO ĐỎ (GUARDRAIL FAILED):</b>");
    }
}
