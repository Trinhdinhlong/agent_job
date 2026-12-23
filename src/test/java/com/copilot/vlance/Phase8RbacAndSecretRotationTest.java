package com.copilot.vlance;

import com.copilot.vlance.ai.LlmBudgetGuard;
import com.copilot.vlance.config.ConfigChecksumUtil;
import com.copilot.vlance.config.ConfigRollbackService;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.LlmUsageLogEntity;
import com.copilot.vlance.domain.SubscriptionPlan;
import com.copilot.vlance.domain.TenantSubscriptionEntity;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.ConfigVersionRepository;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import com.copilot.vlance.repository.TenantSubscriptionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:phase8_rbac_rot_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "copilot.telegram.enabled=false",
        "copilot.scheduler-enabled=false",
        "copilot.admin.api-key=primary-secret-key-v1"
})
class Phase8RbacAndSecretRotationTest {

    private static final String VALID_YAML = """
            skill-profile:
              core_skills:
                - Java
              min_budget_vnd: 1000000
              score_threshold_notify: 55
              score_threshold_draft: 75
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ConfigVersionRepository configVersionRepository;

    @Autowired
    private ConfigRollbackService configRollbackService;

    @Autowired
    private TenantSubscriptionRepository subscriptionRepository;

    @Autowired
    private LlmUsageLogRepository usageLogRepository;

    @Autowired
    private LlmBudgetGuard llmBudgetGuard;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        configRollbackService.setPolicyOutputDir(tempDir);
        configVersionRepository.deleteAll();
        subscriptionRepository.deleteAll();
        usageLogRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM audit_logs");
    }

    @Test
    void rbac_blocksViewerOnMutations_andBlocksOperatorOnPolicyAndSecretRotation() throws Exception {
        // VIEWER can GET, blocked 403 on POST
        mockMvc.perform(get("/api/admin/kpi-summary")
                        .header("X-Admin-Key", "primary-secret-key-v1")
                        .header("X-Admin-Role", "VIEWER"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/admin/policy/drafts/week2")
                        .header("X-Admin-Key", "primary-secret-key-v1")
                        .header("X-Admin-Role", "VIEWER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"change_summary\":\"viewer attempt\"}"))
                .andExpect(status().isForbidden());

        // OPERATOR can create DRAFT (201), but blocked 403 on rollback & secret rotation
        mockMvc.perform(post("/api/admin/policy/drafts/week2")
                        .header("X-Admin-Key", "primary-secret-key-v1")
                        .header("X-Admin-Role", "OPERATOR")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"change_summary\":\"operator draft\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/admin/policy/rollback/1")
                        .header("X-Admin-Key", "primary-secret-key-v1")
                        .header("X-Admin-Role", "OPERATOR"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/admin/ops/rotate-secret")
                        .header("X-Admin-Key", "primary-secret-key-v1")
                        .header("X-Admin-Role", "OPERATOR")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"secretName\":\"LLM_API_KEY\",\"newValue\":\"new-llm-key-123456\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void tenantIsolation_blocksCrossTenantConfigVersionRollback() throws Exception {
        ConfigVersionEntity tenantBVer = new ConfigVersionEntity();
        tenantBVer.setTenantId(202L);
        tenantBVer.setConfigKey(ConfigVersionEntity.DEFAULT_CONFIG_KEY);
        tenantBVer.setVersionNumber(1);
        tenantBVer.setContentYaml(VALID_YAML);
        tenantBVer.setContentSha256(ConfigChecksumUtil.sha256Hex(VALID_YAML));
        tenantBVer.setChangeSummary("Tenant B v1");
        tenantBVer.setStatus("ACTIVE");
        tenantBVer.setCreatedBy("tenant-b-owner");
        tenantBVer.setApprovedAt(Instant.now());
        tenantBVer = configVersionRepository.saveAndFlush(tenantBVer);

        // Tenant A (101) tries to rollback to Tenant B's version -> MUST get 404 Not Found!
        mockMvc.perform(post("/api/admin/policy/rollback/" + tenantBVer.getId())
                        .header("X-Admin-Key", "primary-secret-key-v1")
                        .header("X-Tenant-Id", "101")
                        .header("X-Admin-Role", "OWNER"))
                .andExpect(status().isNotFound());
    }

    @Test
    void quotaCap_tenantABudgetExceededDoesNotBlockTenantB() {
        TenantSubscriptionEntity subA = new TenantSubscriptionEntity();
        subA.setTenantId(301L);
        subA.setPlan(SubscriptionPlan.FREE);
        subA.setDailyLlmBudgetUsd(new BigDecimal("0.10"));
        subA.setMaxScansPerDay(10);
        subscriptionRepository.save(subA);

        TenantSubscriptionEntity subB = new TenantSubscriptionEntity();
        subB.setTenantId(302L);
        subB.setPlan(SubscriptionPlan.PRO);
        subB.setDailyLlmBudgetUsd(new BigDecimal("5.00"));
        subB.setMaxScansPerDay(100);
        subscriptionRepository.save(subB);

        LlmUsageLogEntity usageA = new LlmUsageLogEntity();
        usageA.setTenantId(301L);
        usageA.setTaskType("SCORING");
        usageA.setProvider("gemini");
        usageA.setModel("gemini-2.5-flash");
        usageA.setEstimatedCostUsd(new BigDecimal("0.15"));
        usageA.setStatus("SUCCESS");
        usageLogRepository.save(usageA);

        try {
            TenantContext.setTenantId(301L);
            assertFalse(llmBudgetGuard.checkBudget().allowed(), "Tenant A must be circuit-broken");

            TenantContext.setTenantId(302L);
            assertTrue(llmBudgetGuard.checkBudget().allowed(), "Tenant B must remain unaffected");
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void zeroDowntimeSecretRotation_supportsDualKeyGraceWindowAndNeverLeaksRawSecret() throws Exception {
        String newAdminKey = "rotated-admin-key-v2-ultra-secret";

        // Rotate ADMIN_API_KEY as OWNER -> response never contains raw secret
        mockMvc.perform(post("/api/admin/ops/rotate-secret")
                        .header("X-Admin-Key", "primary-secret-key-v1")
                        .header("X-Admin-Role", "OWNER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"secretName\":\"ADMIN_API_KEY\",\"newValue\":\"" + newAdminKey + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dualKeyGraceActive").value(true))
                .andExpect(jsonPath("$.status").value("ROTATED"))
                .andExpect(content().string(not(containsString(newAdminKey))));

        // BOTH old key (grace window) and new key work with zero downtime!
        mockMvc.perform(get("/api/admin/kpi-summary").header("X-Admin-Key", "primary-secret-key-v1"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/kpi-summary").header("X-Admin-Key", newAdminKey))
                .andExpect(status().isOk());

        // Audit log recorded SECRET_ROTATED without raw secret
        assertEquals(1, auditLogRepository.countByAction("SECRET_ROTATED"));
        auditLogRepository.findAll().forEach(a -> {
            assertFalse(a.getDetails() != null && a.getDetails().contains(newAdminKey));
            assertFalse(a.getAfterJson() != null && a.getAfterJson().contains(newAdminKey));
        });
    }
}
