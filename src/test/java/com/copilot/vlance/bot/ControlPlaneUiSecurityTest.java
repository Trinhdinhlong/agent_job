package com.copilot.vlance.bot;

import com.copilot.vlance.domain.AuditLogEntity;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.PolicyProposalEntity;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.ConfigVersionRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.service.AuditLogService;
import com.copilot.vlance.service.PolicyProposalService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:p5_ui_sec_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "copilot.scheduler-enabled=false",
        "copilot.telegram.enabled=false",
        "copilot.llm.provider=mock",
        "copilot.llm.api-key=AIzaSyUltraSecretKey999999999999",
        "copilot.telegram.bot-token=123456789:AAUltraSecretTelegramToken123456789",
        "copilot.admin.auth-enabled=true",
        "copilot.admin.username=opsadmin",
        "copilot.admin.password=ops-secret-pass"
})
class ControlPlaneUiSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private ConfigVersionRepository configVersionRepository;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private PolicyProposalService policyProposalService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String basicAuth() {
        return "Basic " + Base64.getEncoder().encodeToString("opsadmin:ops-secret-pass".getBytes(StandardCharsets.UTF_8));
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DELETE FROM audit_logs");
        configVersionRepository.deleteAll();
    }

    @Test
    void unauthenticatedRequestsToUiAndAdminApiReturn401() throws Exception {
        mockMvc.perform(get("/ui/jobs")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/ui/collectors")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/ui/guardrails")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/ui/policy")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/jobs")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/collectors/status")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/guardrails/events")).andExpect(status().isUnauthorized());
    }

    @Test
    void draftDiffPolicyApproveAndRollbackRecordAuditLogsWithActorAndNoSecretLeak() throws Exception {
        JobEntity job = new JobEntity();
        job.setSource(JobSource.VLANCE);
        job.setExternalId("ui-diff-1");
        job.setTitle("Spring Boot API");
        job.setUrl("https://www.vlance.vn/ui-diff-1");
        job.setStatus(JobStatus.NOTIFIED);
        job.setProposalDraft("Original AI draft");
        job = jobRepository.save(job);

        // 1. POST /api/admin/jobs/{id}/draft-diff
        String diffResp = mockMvc.perform(post("/api/admin/jobs/" + job.getId() + "/draft-diff")
                        .header("Authorization", basicAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"editedDraft\":\"Bản chào giá chuẩn sạch bằng Java Spring Boot.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guardrailPassed").value(true))
                .andReturn().getResponse().getContentAsString();
        assertNoSecrets(diffResp);

        // 2. Approve Policy Proposal -> creates config_versions + audit_logs with actor="opsadmin"
        PolicyProposalEntity proposal = policyProposalService.upsertPendingProposal("drupal", 3, "Repeated wrong tech");
        String approveResp = mockMvc.perform(post("/api/admin/policy/proposals/" + proposal.getId() + "/approve")
                        .header("Authorization", basicAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andReturn().getResponse().getContentAsString();
        assertNoSecrets(approveResp);

        List<ConfigVersionEntity> versions = configVersionRepository.findAllByOrderByVersionNumberDesc();
        assertThat(versions.size()).isGreaterThanOrEqualTo(2);
        ConfigVersionEntity baseline = versions.get(versions.size() - 1);

        // 3. Rollback to baseline config version
        mockMvc.perform(post("/api/admin/policy/rollback/" + baseline.getId())
                        .header("Authorization", basicAuth()))
                .andExpect(status().isOk());

        // Verify audit_logs recorded actor="opsadmin" with before_json & after_json
        List<AuditLogEntity> audits = auditLogRepository.findAll();
        assertThat(audits).anyMatch(a -> "PROPOSAL_EDIT".equals(a.getAction())
                && "opsadmin".equals(a.getActor()) && a.getBeforeJson() != null && a.getAfterJson() != null);
        assertThat(audits).anyMatch(a -> "POLICY_PROPOSAL_APPROVE".equals(a.getAction())
                && "opsadmin".equals(a.getActor()) && a.getBeforeJson() != null && a.getAfterJson() != null);
        assertThat(audits).anyMatch(a -> "POLICY_ROLLBACK".equals(a.getAction())
                && "opsadmin".equals(a.getActor()));
    }

    @Test
    void xssPayloadsInJobTitleDescriptionAndGuardrailLogsAreEscapedOnUi() throws Exception {
        String xss = "<script>alert(1)</script>";

        JobEntity xssJob = new JobEntity();
        xssJob.setSource(JobSource.VLANCE);
        xssJob.setExternalId("xss-job-999");
        xssJob.setTitle("Job XSS " + xss);
        xssJob.setDescription("Desc " + xss);
        xssJob.setUrl("https://www.vlance.vn/xss-999");
        xssJob.setStatus(JobStatus.NOTIFIED);
        jobRepository.save(xssJob);

        auditLogService.record("system", "GUARDRAIL_BLOCK", "REPLY", "999", "Blocked payload: " + xss);

        String jobsHtml = mockMvc.perform(get("/ui/jobs").header("Authorization", basicAuth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(jobsHtml).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(jobsHtml).doesNotContain(xss);
        assertNoSecrets(jobsHtml);

        String guardrailsHtml = mockMvc.perform(get("/ui/guardrails").header("Authorization", basicAuth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(guardrailsHtml).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(guardrailsHtml).doesNotContain(xss);
        assertNoSecrets(guardrailsHtml);
    }

    @Test
    void webControlPlane_jobsRejectFilter_auditFilters_policyDiffAndCsrfGuard() throws Exception {
        // 1. Seed rejected job with PRICE_LOW and verify /ui/jobs?rejectReason=PRICE_LOW
        JobEntity lowJob = new JobEntity();
        lowJob.setSource(JobSource.FREELANCER);
        lowJob.setExternalId("freelancer:ui-low-1");
        lowJob.setTitle("Cheap Job Filter Test");
        lowJob.setUrl("https://www.vn.freelancer.com/projects/ui-low-1");
        lowJob.setStatus(JobStatus.REJECTED);
        lowJob.setUserFeedback("PRICE_LOW");
        lowJob.setProposalDraft("Clean draft body");
        jobRepository.save(lowJob);

        String jobsHtml = mockMvc.perform(get("/ui/jobs")
                        .param("rejectReason", "PRICE_LOW")
                        .header("Authorization", basicAuth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(jobsHtml).contains("Cheap Job Filter Test");
        assertThat(jobsHtml).contains("Copy Draft");
        assertThat(jobsHtml).doesNotContain("auto-bid");
        assertThat(jobsHtml).doesNotContain("auto-apply");
        assertNoSecrets(jobsHtml);

        // 2. CSRF Guard: browser cookie without matching X-CSRF-Token -> 403; with matching token -> 201
        Cookie csrfCookie = new Cookie("XSRF-TOKEN", "test-csrf-token-123456");
        String draftBody = "{\"blacklisted_keywords_add\":[\"wix\"],\"change_summary\":\"UI CSRF Draft\"}";
        mockMvc.perform(post("/api/admin/policy/drafts/week2")
                        .header("Authorization", basicAuth())
                        .cookie(csrfCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(draftBody))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/admin/policy/drafts/week2")
                        .header("Authorization", basicAuth())
                        .cookie(csrfCookie)
                        .header("X-CSRF-Token", "test-csrf-token-123456")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(draftBody))
                .andExpect(status().isCreated());

        // 3. /ui/audit read-only filter by action & actor shows before_hash / after_hash
        String auditHtml = mockMvc.perform(get("/ui/audit")
                        .param("action", "POLICY_DRAFT_CREATE")
                        .param("actor", "opsadmin")
                        .param("days", "7")
                        .header("Authorization", basicAuth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(auditHtml).contains("POLICY_DRAFT_CREATE");
        assertThat(auditHtml).contains("before_hash / after_hash");
        assertNoSecrets(auditHtml);

        // 4. /ui/policy shows SHA OK, DRAFT form, Approve & Activate, and /ui/policy/diff renders YAML diff
        String policyHtml = mockMvc.perform(get("/ui/policy")
                        .header("Authorization", basicAuth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(policyHtml).contains("SHA OK");
        assertThat(policyHtml).contains("Approve &amp; Activate");
        assertThat(policyHtml).contains("createDraftForm");
        assertNoSecrets(policyHtml);

        List<ConfigVersionEntity> versions = configVersionRepository.findAllByOrderByVersionNumberDesc();
        Long latestId = versions.get(0).getId();
        String diffHtml = mockMvc.perform(get("/ui/policy/diff")
                        .param("fromId", String.valueOf(latestId))
                        .param("toId", String.valueOf(latestId))
                        .header("Authorization", basicAuth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(diffHtml).contains("Line-by-Line Escaped YAML Diff");
        assertThat(diffHtml).contains("VALID");
        assertNoSecrets(diffHtml);
    }

    private void assertNoSecrets(String content) {
        assertThat(content)
                .doesNotContain("AIzaSyUltraSecretKey999999999999")
                .doesNotContain("AAUltraSecretTelegramToken123456789")
                .doesNotContain("ops-secret-pass");
    }
}
