package com.copilot.vlance;

import com.copilot.vlance.ai.LlmBudgetGuard;
import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.LlmUsageLogEntity;
import com.copilot.vlance.domain.SubscriptionPlan;
import com.copilot.vlance.domain.TenantSubscriptionEntity;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.BillingOrderRepository;
import com.copilot.vlance.repository.FeedbackEventRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import com.copilot.vlance.repository.TenantSubscriptionRepository;
import com.copilot.vlance.service.BillingService;
import com.copilot.vlance.service.TelegramLinkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:phase8_mt_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "copilot.scheduler-enabled=false",
        "copilot.telegram.enabled=false",
        "copilot.llm.provider=mock",
        "copilot.admin.auth-enabled=true",
        "copilot.admin.api-key=p8-admin-key",
        "copilot.billing.webhook-secret=p8-billing-secret"
})
class Phase8MultiTenantTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private FeedbackEventRepository feedbackRepository;

    @Autowired
    private TenantSubscriptionRepository subscriptionRepository;

    @Autowired
    private BillingOrderRepository billingOrderRepository;

    @Autowired
    private LlmUsageLogRepository usageLogRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private LlmBudgetGuard llmBudgetGuard;

    @Autowired
    private TelegramLinkService telegramLinkService;

    @BeforeEach
    void setUp() {
        feedbackRepository.deleteAll();
        jobRepository.deleteAll();
        billingOrderRepository.deleteAll();
        subscriptionRepository.deleteAll();
        usageLogRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM audit_logs");
    }

    @Test
    void tenantIsolation_preventsTenantAFromReadingOrModifyingTenantBJobsAndFeedback() throws Exception {
        JobEntity jobA = saveJob(101L, "mt-job-1", "Tenant A Job");
        JobEntity jobB = saveJob(202L, "mt-job-1", "Tenant B Job"); // Same externalId allowed across different tenants!

        FeedbackEventEntity fbA = saveFeedback(101L, jobA, FeedbackAction.APPLIED);
        FeedbackEventEntity fbB = saveFeedback(202L, jobB, FeedbackAction.REJECTED_PRICE_LOW);

        // 1. Tenant A only sees Tenant A's jobs
        mockMvc.perform(get("/api/admin/jobs")
                        .header("X-Admin-Key", "p8-admin-key")
                        .header("X-Tenant-Id", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].title").value("Tenant A Job"));

        // 2. Tenant A CANNOT modify Tenant B's job -> 404 Not Found
        mockMvc.perform(patch("/api/admin/jobs/" + jobB.getId() + "/status")
                        .header("X-Admin-Key", "p8-admin-key")
                        .header("X-Tenant-Id", "101")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REJECTED\",\"feedback\":\"HACK\"}"))
                .andExpect(status().isNotFound());
        assertThat(jobRepository.findById(jobB.getId()).orElseThrow().getStatus()).isEqualTo(JobStatus.NOTIFIED);

        // 3. Tenant A only sees Tenant A's feedback_events
        mockMvc.perform(get("/api/admin/memory/few-shot")
                        .header("X-Admin-Key", "p8-admin-key")
                        .header("X-Tenant-Id", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(fbA.getId()));

        // 4. Tenant A CANNOT exclude Tenant B's feedback_event -> 404 Not Found
        mockMvc.perform(patch("/api/admin/memory/few-shot/" + fbB.getId() + "/exclude")
                        .header("X-Admin-Key", "p8-admin-key")
                        .header("X-Tenant-Id", "101")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"excluded\":true}"))
                .andExpect(status().isNotFound());
        assertThat(feedbackRepository.findById(fbB.getId()).orElseThrow().isExcludedFromFewShot()).isFalse();
    }

    @Test
    void billingWebhook_verifiesSignatureAndEnforcesIdempotencyOnDuplicateDelivery() throws Exception {
        String rawPayload = """
                {
                  "tenantId": 101,
                  "idempotencyKey": "sepay-tx-20261223-001",
                  "provider": "SEPAY",
                  "plan": "PRO",
                  "amount": 499000,
                  "currency": "VND",
                  "externalTxId": "TX998877"
                }
                """;
        String validSig = BillingService.computeHmacSha256Hex(rawPayload, "p8-billing-secret");

        // 1. Invalid signature -> 401 Unauthorized
        mockMvc.perform(post("/api/billing/webhook")
                        .header("X-Billing-Signature", "invalid-sig")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawPayload))
                .andExpect(status().isUnauthorized());

        // 2. First valid delivery -> upgrades Tenant 101 to PRO (+30 days)
        mockMvc.perform(post("/api/billing/webhook")
                        .header("X-Billing-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.subscription.plan").value("PRO"))
                .andExpect(jsonPath("$.subscription.status").value("ACTIVE"));

        Instant firstExpiry = subscriptionRepository.findByTenantId(101L).orElseThrow().getExpiresAt();
        long auditsAfterFirst = auditLogRepository.countByAction("SUBSCRIPTION_UPGRADED");

        // 3. Duplicate delivery with same idempotencyKey -> ignored cleanly (only upgraded ONCE!)
        mockMvc.perform(post("/api/billing/webhook")
                        .header("X-Billing-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        assertThat(billingOrderRepository.count()).isEqualTo(1);
        assertThat(subscriptionRepository.findByTenantId(101L).orElseThrow().getExpiresAt()).isEqualTo(firstExpiry);
        assertThat(auditLogRepository.countByAction("SUBSCRIPTION_UPGRADED")).isEqualTo(auditsAfterFirst);
    }

    @Test
    void llmBudgetGuard_isolatesTenantsSoTenantABudgetCapDoesNotBlockTenantB() {
        TenantSubscriptionEntity subA = new TenantSubscriptionEntity();
        subA.setTenantId(101L);
        subA.setPlan(SubscriptionPlan.FREE);
        subA.setDailyLlmBudgetUsd(new BigDecimal("0.2500"));
        subA.setStatus("ACTIVE");
        subscriptionRepository.save(subA);

        TenantSubscriptionEntity subB = new TenantSubscriptionEntity();
        subB.setTenantId(202L);
        subB.setPlan(SubscriptionPlan.PRO);
        subB.setDailyLlmBudgetUsd(new BigDecimal("5.0000"));
        subB.setStatus("ACTIVE");
        subscriptionRepository.save(subB);

        // Tenant A spends $0.30 (exceeds $0.25 FREE cap)
        LlmUsageLogEntity usageA = new LlmUsageLogEntity();
        usageA.setTenantId(101L);
        usageA.setTaskType("SCORING");
        usageA.setProvider("gemini");
        usageA.setModel("gemini-2.5-flash");
        usageA.setStatus("SUCCESS");
        usageA.setEstimatedCostUsd(new BigDecimal("0.300000"));
        usageA.setLatencyMs(100);
        usageLogRepository.save(usageA);

        // Tenant A is paused, Tenant B is completely unaffected!
        assertThat(llmBudgetGuard.checkBudget(101L).allowed()).isFalse();
        assertThat(llmBudgetGuard.checkBudget(202L).allowed()).isTrue();
    }

    @Test
    void telegramOneTimeOtpLinkingMapsChatToTenantAndConsumesOtp() {
        var otpRecord = telegramLinkService.generateOneTimeOtp(303L, "admin");
        String otp = otpRecord.getOtpToken();

        assertThat(telegramLinkService.verifyAndLink(otp, "777888999")).isPresent();
        assertThat(telegramLinkService.resolveTenantIdForChat("777888999")).contains(303L);

        // Reusing the same 1-time OTP must fail!
        assertThat(telegramLinkService.verifyAndLink(otp, "111222333")).isEmpty();
    }

    private JobEntity saveJob(Long tenantId, String externalId, String title) {
        JobEntity j = new JobEntity();
        j.setTenantId(tenantId);
        j.setSource(JobSource.VLANCE);
        j.setExternalId(externalId);
        j.setTitle(title);
        j.setUrl("https://www.vlance.vn/" + tenantId + "/" + externalId);
        j.setStatus(JobStatus.NOTIFIED);
        return jobRepository.save(j);
    }

    private FeedbackEventEntity saveFeedback(Long tenantId, JobEntity job, FeedbackAction action) {
        FeedbackEventEntity ev = new FeedbackEventEntity();
        ev.setTenantId(tenantId);
        ev.setJob(job);
        ev.setAction(action);
        return feedbackRepository.save(ev);
    }
}
