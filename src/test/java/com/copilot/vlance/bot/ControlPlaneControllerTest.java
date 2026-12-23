package com.copilot.vlance.bot;

import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.PolicyProposalEntity;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.FeedbackEventRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.service.PolicyProposalService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "copilot.scheduler-enabled=false",
        "copilot.telegram.enabled=false",
        "copilot.llm.provider=mock",
        "copilot.admin.auth-enabled=true",
        "copilot.admin.username=admin",
        "copilot.admin.password=s3cr3t-pass",
        "copilot.admin.api-key=test-admin-key-123"
})
class ControlPlaneControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private FeedbackEventRepository feedbackRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private PolicyProposalService policyProposalService;

    private String basicAuthHeader() {
        return "Basic " + Base64.getEncoder().encodeToString("admin:s3cr3t-pass".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void protectsAdminEndpointsAndNeverExposesSecrets() throws Exception {
        // Unauthenticated -> 401
        mockMvc.perform(get("/api/admin/collector/health"))
                .andExpect(status().isUnauthorized());

        // Valid X-Admin-Key -> 200 & zero secret leakage
        String body = mockMvc.perform(get("/api/admin/collector/health")
                        .header("X-Admin-Key", "test-admin-key-123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("s3cr3t-pass").doesNotContain("test-admin-key-123");
    }

    @Test
    void triageEditedDraftPolicyApprovalAndGoldenEvalAllRecordAuditLogs() throws Exception {
        JobEntity job = new JobEntity();
        job.setSource(JobSource.VLANCE);
        job.setExternalId("cp-job-1");
        job.setTitle("Spring Boot Backend API");
        job.setUrl("https://www.vlance.vn/viec-lam-cp-1");
        job.setCurrency("VND");
        job.setBudgetRaw("6.000.000 VNĐ");
        job.setBudgetNormalizedVnd(6_000_000L);
        job.setTotalScore(85);
        job.setGuardrailPassed(true);
        job.setStatus(JobStatus.NOTIFIED);
        job.setProposalDraft("AI draft original");
        job = jobRepository.save(job);

        // 1. Paginated filter query
        mockMvc.perform(get("/api/admin/jobs")
                        .header("Authorization", basicAuthHeader())
                        .param("source", "VLANCE")
                        .param("minScore", "80")
                        .param("guardrailPassed", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].externalId").value("cp-job-1"));

        // 2. Save edited draft -> records EDITED_PROPOSAL + audit log
        mockMvc.perform(post("/api/admin/jobs/" + job.getId() + "/edited-draft")
                        .header("Authorization", basicAuthHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"editedDraft\":\"Chào anh/chị, mình triển khai Spring Boot + MySQL trong 7 ngày.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guardrailPassed").value(true));

        // 3. Toggle few-shot exclusion
        FeedbackEventEntity ev = feedbackRepository.findAll().stream()
                .filter(f -> f.getAction() == FeedbackAction.EDITED_PROPOSAL)
                .findFirst().orElseThrow();
        mockMvc.perform(patch("/api/admin/memory/few-shot/" + ev.getId() + "/exclude")
                        .header("Authorization", basicAuthHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"excluded\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.excludedFromFewShot").value(true));

        // 4. Approve Policy Proposal -> creates backup snapshot + increments version
        PolicyProposalEntity proposal = policyProposalService.upsertPendingProposal("magento", 3, "Repeated wrong tech");
        mockMvc.perform(post("/api/admin/policy/proposals/" + proposal.getId() + "/approve")
                        .header("Authorization", basicAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.backupSnapshot").isNotEmpty());

        // 5. Run Golden Set Eval (15 cases via /api/admin/eval-run) -> 100% accuracy & 100% guardrail pass
        mockMvc.perform(post("/api/admin/eval-run")
                        .header("Authorization", basicAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCases").value(15))
                .andExpect(jsonPath("$.passedCases").value(15))
                .andExpect(jsonPath("$.decisionAccuracy").value(100.0))
                .andExpect(jsonPath("$.guardrailPassRate").value(100.0));

        mockMvc.perform(get("/api/admin/usage/daily")
                        .header("Authorization", basicAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCalls").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        mockMvc.perform(get("/api/admin/kpi-summary")
                        .header("Authorization", basicAuthHeader())
                        .param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.windowDays").value(7))
                .andExpect(jsonPath("$.jobsBySource.ALL.fetched").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.llmCost.circuitBreakerTripped").value(false));

        assertThat(auditLogRepository.countByAction("PROPOSAL_EDIT")).isGreaterThanOrEqualTo(1);
        assertThat(auditLogRepository.countByAction("POLICY_PROPOSAL_APPROVE")).isGreaterThanOrEqualTo(1);
        assertThat(auditLogRepository.countByAction("EVAL_RUN")).isGreaterThanOrEqualTo(1);
    }
}
