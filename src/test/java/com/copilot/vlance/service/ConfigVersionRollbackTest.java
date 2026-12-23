package com.copilot.vlance.service;

import com.copilot.vlance.config.ConfigValidationException;
import com.copilot.vlance.config.SkillProfileHolder;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.AuditLogEntity;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.PolicyProposalEntity;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.ConfigVersionRepository;
import com.copilot.vlance.repository.PolicyProposalRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.TestPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:cfg_rollback_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "copilot.telegram.enabled=false",
        "copilot.scheduler-enabled=false"
})
class ConfigVersionRollbackTest {

    @Autowired
    private PolicyProposalService policyProposalService;

    @Autowired
    private ConfigVersionRepository configVersionRepository;

    @Autowired
    private PolicyProposalRepository proposalRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private SkillProfileProperties skillProfileProperties;

    @Autowired
    private SkillProfileHolder skillProfileHolder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @TempDir
    Path tempDir;

    private List<String> originalBlacklist;

    @BeforeEach
    void setUp() {
        originalBlacklist = new ArrayList<>(skillProfileProperties.getBlacklistedKeywords());
        policyProposalService.setPolicyOutputDir(tempDir);
        jdbcTemplate.execute("DELETE FROM audit_logs");
        configVersionRepository.deleteAll();
        proposalRepository.deleteAll();
    }

    @AfterEach
    void tearDown() {
        skillProfileProperties.setBlacklistedKeywords(originalBlacklist);
        skillProfileHolder.update(SkillProfileHolder.fromProperties(1, skillProfileProperties));
    }

    @Test
    void approveAndRollback_preservesHistoryWritesAtomicallyAndAuditsWithHashes() throws Exception {
        PolicyProposalEntity proposal = policyProposalService.upsertPendingProposal(
                "shopify-dropship", 4, "Repeated WRONG_TECH");

        // Approve -> creates v1 (SUPERSEDED) and v2 (ACTIVE)
        PolicyProposalEntity approved = policyProposalService.approveProposal(proposal.getId(), "admin-reviewer");
        assertEquals("APPROVED", approved.getStatus());
        assertEquals(2, approved.getPolicyVersion());
        assertTrue(skillProfileProperties.getBlacklistedKeywords().contains("shopify-dropship"));
        assertTrue(skillProfileHolder.get().blacklistedKeywords().contains("shopify-dropship"));

        List<ConfigVersionEntity> afterApprove = configVersionRepository.findAllByOrderByVersionNumberDesc();
        assertEquals(2, afterApprove.size());
        ConfigVersionEntity v2 = afterApprove.get(0);
        ConfigVersionEntity v1 = afterApprove.get(1);
        assertEquals("ACTIVE", v2.getStatus());
        assertEquals("SUPERSEDED", v1.getStatus());
        assertEquals(AuditLogService.sha256(v2.getContentYaml()), v2.getContentSha256());

        Path activeFile = tempDir.resolve("skill-profile.yaml");
        assertTrue(Files.exists(activeFile));
        assertEquals(v2.getContentSha256(),
                AuditLogService.sha256(Files.readString(activeFile, StandardCharsets.UTF_8)));

        // Rollback to v1 -> marks v2 as ROLLED_BACK, creates new ACTIVE v3 with rollbackFromId = v1.id
        ConfigVersionEntity v3 = policyProposalService.rollbackToVersion(v1.getId(), "admin-reviewer");
        assertEquals(3, v3.getVersionNumber());
        assertEquals("ACTIVE", v3.getStatus());
        assertEquals(v1.getId(), v3.getRollbackFromId());
        assertEquals(v1.getContentSha256(), v3.getContentSha256());

        ConfigVersionEntity reloadedV2 = configVersionRepository.findById(v2.getId()).orElseThrow();
        assertEquals("ROLLED_BACK", reloadedV2.getStatus());

        // Atomic file on disk & in-memory SkillProfileHolder restored
        String diskYaml = Files.readString(activeFile, StandardCharsets.UTF_8);
        assertEquals(v1.getContentSha256(), AuditLogService.sha256(diskYaml));
        assertFalse(skillProfileProperties.getBlacklistedKeywords().contains("shopify-dropship"));
        assertFalse(skillProfileHolder.get().blacklistedKeywords().contains("shopify-dropship"));
        assertEquals(3, skillProfileHolder.get().version());

        // Audit log contains POLICY_ROLLBACK with before_hash & after_hash
        List<AuditLogEntity> rollbackLogs = auditLogRepository
                .findByActionOrderByCreatedAtDesc("POLICY_ROLLBACK", PageRequest.of(0, 5))
                .getContent();
        assertEquals(1, rollbackLogs.size());
        AuditLogEntity logEntry = rollbackLogs.get(0);
        assertEquals("admin-reviewer", logEntry.getActor());
        assertEquals("ADMIN_UI", logEntry.getActorType());
        assertEquals(v2.getContentSha256(), logEntry.getBeforeHash());
        assertEquals(v1.getContentSha256(), logEntry.getAfterHash());
    }

    @Test
    void rollbackToVersion_blocksTamperedContentSha256() {
        ConfigVersionEntity tampered = new ConfigVersionEntity();
        tampered.setConfigKey(ConfigVersionEntity.DEFAULT_CONFIG_KEY);
        tampered.setVersionNumber(10);
        tampered.setContentYaml("skill-profile:\n  core-skills:\n    - Java\n  min-budget-vnd: 1000000\n"
                + "  score-threshold-notify: 55\n  score-threshold-draft: 75\n");
        tampered.setContentSha256("0000000000000000000000000000000000000000000000000000000000000000");
        tampered.setChangeSummary("Tampered test record");
        tampered.setStatus("SUPERSEDED");
        tampered.setCreatedBy("test");
        tampered = configVersionRepository.save(tampered);

        Long tamperedId = tampered.getId();
        ConfigValidationException ex = assertThrows(ConfigValidationException.class,
                () -> policyProposalService.rollbackToVersion(tamperedId, "admin"));
        assertTrue(ex.getMessage().contains("Integrity check failed"));
    }

    @Test
    void validateYamlSchema_rejectsMissingRequiredKeys() {
        assertThrows(ConfigValidationException.class, () -> policyProposalService.validateYamlSchema(""));
        assertThrows(ConfigValidationException.class, () -> policyProposalService.validateYamlSchema(
                "skill-profile:\n  core-skills: []\n  min-budget-vnd: 1000000\n"));
        assertThrows(ConfigValidationException.class, () -> policyProposalService.validateYamlSchema(
                "skill-profile:\n  core-skills:\n    - Java\n  min-budget-vnd: not-a-number\n"
                        + "  score-threshold-notify: 55\n  score-threshold-draft: 75\n"));
    }

    @Test
    void auditLogService_scrubsSecretsBeforeInsert() {
        String fakeGeminiKey = "AIzaSyD1234567890abcdefghijklmnopqrstuvwx";
        String fakeTelegramToken = "123456789:AAHfakeSecretToken_9876543210abcdef";

        AuditLogEntity saved = auditLogService.recordWithDiff(
                "admin",
                "POLICY_ROLLBACK",
                "CONFIG_VERSION",
                "99",
                "{\"note\":\"token=" + fakeTelegramToken + "\"}",
                "{\"note\":\"key=" + fakeGeminiKey + "\"}",
                "Bearer " + fakeGeminiKey
        );

        AuditLogEntity reloaded = auditLogRepository.findById(saved.getId()).orElseThrow();
        assertFalse(reloaded.getBeforeJson().contains(fakeTelegramToken));
        assertFalse(reloaded.getAfterJson().contains(fakeGeminiKey));
        assertFalse(reloaded.getDetails().contains(fakeGeminiKey));
        assertTrue(reloaded.getBeforeJson().contains("***REDACTED***"));
        assertTrue(reloaded.getAfterJson().contains("***REDACTED***"));
    }
}
