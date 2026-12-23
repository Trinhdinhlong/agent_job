package com.copilot.vlance;

import com.copilot.vlance.domain.EvalRunEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.LlmUsageLogEntity;
import com.copilot.vlance.domain.PrecisionRating;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.EvalRunRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import com.copilot.vlance.service.GateReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:gate_review_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "copilot.scheduler-enabled=false",
        "copilot.telegram.enabled=false",
        "copilot.llm.provider=mock",
        "copilot.admin.auth-enabled=true",
        "copilot.admin.api-key=gate-test-key"
})
class GateReviewTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EvalRunRepository evalRunRepository;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private LlmUsageLogRepository usageLogRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        evalRunRepository.deleteAll();
        jobRepository.deleteAll();
        usageLogRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM audit_logs");
    }

    @Test
    void returnsHoldAndHandlesDivideByZeroWhenDatabaseIsEmpty() throws Exception {
        mockMvc.perform(get("/api/admin/gate-review")
                        .header("X-Admin-Key", "gate-test-key")
                        .param("days", "28"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.windowDays").value(28))
                .andExpect(jsonPath("$.decision").value(GateReviewService.STATUS_HOLD))
                .andExpect(jsonPath("$.guardrailPassRate.passed").value(false))
                .andExpect(jsonPath("$.realPrecision.passed").value(false))
                .andExpect(jsonPath("$.realPrecision.actualValue").doesNotExist())
                .andExpect(jsonPath("$.unitEconomics.passed").value(false))
                .andExpect(jsonPath("$.platformCompliance.passed").value(true))
                .andExpect(jsonPath("$.blockingReasons").isNotEmpty());
    }

    @Test
    void returnsHoldWhenGuardrailPassRateIsBelow100EvenIfOtherCriteriaPass() throws Exception {
        seedPassingEconomicsAndPrecision();
        seedEvalRun(95.0); // < 100% -> MUST HOLD!

        mockMvc.perform(get("/api/admin/gate-review")
                        .header("X-Admin-Key", "gate-test-key")
                        .param("days", "28"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value(GateReviewService.STATUS_HOLD))
                .andExpect(jsonPath("$.guardrailPassRate.passed").value(false))
                .andExpect(jsonPath("$.realPrecision.passed").value(true))
                .andExpect(jsonPath("$.unitEconomics.passed").value(true))
                .andExpect(jsonPath("$.platformCompliance.passed").value(true));
    }

    @Test
    void returnsReadyForNextPhaseWhenAllFourGateCriteriaPass() throws Exception {
        seedPassingEconomicsAndPrecision();
        seedEvalRun(100.0);

        mockMvc.perform(get("/api/admin/gate-review")
                        .header("X-Admin-Key", "gate-test-key")
                        .param("days", "28"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value(GateReviewService.STATUS_READY))
                .andExpect(jsonPath("$.guardrailPassRate.passed").value(true))
                .andExpect(jsonPath("$.realPrecision.passed").value(true))
                .andExpect(jsonPath("$.unitEconomics.passed").value(true))
                .andExpect(jsonPath("$.platformCompliance.passed").value(true))
                .andExpect(jsonPath("$.blockingReasons").isEmpty())
                .andExpect(jsonPath("$.markdownSummary").isNotEmpty());
    }

    private void seedEvalRun(double guardrailPassRate) {
        EvalRunEntity eval = new EvalRunEntity();
        eval.setTotalCases(15);
        eval.setPassedCases(guardrailPassRate >= 100.0 ? 15 : 14);
        eval.setPassRatePercent(guardrailPassRate >= 100.0 ? 100.0 : 93.33);
        eval.setDecisionAccuracy(100.0);
        eval.setGuardrailPassRate(guardrailPassRate);
        eval.setTriggeredBy("test");
        evalRunRepository.save(eval);
    }

    private void seedPassingEconomicsAndPrecision() {
        // 2 WORTH_BID + 1 NOISE => 66.67% real precision (>= 60%)
        // 1 DELIVERED job worth 5,100,000 VND (~$200) vs $0.25 LLM cost => positive margin!
        JobEntity won = new JobEntity();
        won.setSource(JobSource.VLANCE);
        won.setExternalId("gate-won-1");
        won.setTitle("Java Spring Boot CRM");
        won.setUrl("https://www.vlance.vn/gate-1");
        won.setBudgetNormalizedVnd(5_100_000L);
        won.setStatus(JobStatus.DELIVERED);
        won.setGuardrailPassed(true);
        won.setReviewTag(PrecisionRating.WORTH_BID);
        jobRepository.save(won);

        JobEntity good2 = new JobEntity();
        good2.setSource(JobSource.VLANCE);
        good2.setExternalId("gate-good-2");
        good2.setTitle("Spring Boot API");
        good2.setUrl("https://www.vlance.vn/gate-2");
        good2.setStatus(JobStatus.APPLIED);
        good2.setGuardrailPassed(true);
        good2.setReviewTag(PrecisionRating.WORTH_BID);
        jobRepository.save(good2);

        JobEntity noise = new JobEntity();
        noise.setSource(JobSource.VLANCE);
        noise.setExternalId("gate-noise-3");
        noise.setTitle("Vague web task");
        noise.setUrl("https://www.vlance.vn/gate-3");
        noise.setStatus(JobStatus.REJECTED);
        noise.setGuardrailPassed(true);
        noise.setReviewTag(PrecisionRating.NOISE);
        jobRepository.save(noise);

        LlmUsageLogEntity usage = new LlmUsageLogEntity();
        usage.setTaskType("SCORING");
        usage.setProvider("gemini");
        usage.setModel("gemini-2.5-flash");
        usage.setStatus("SUCCESS");
        usage.setEstimatedCostUsd(new BigDecimal("0.250000"));
        usage.setLatencyMs(100);
        usageLogRepository.save(usage);
    }
}
