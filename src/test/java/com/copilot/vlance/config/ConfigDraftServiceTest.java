package com.copilot.vlance.config;

import com.copilot.vlance.domain.ActorType;
import com.copilot.vlance.domain.AuditLogEntity;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.EvalRunEntity;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.ConfigVersionRepository;
import com.copilot.vlance.repository.EvalRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
        "spring.datasource.url=jdbc:h2:mem:config_draft_svc_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "copilot.telegram.enabled=false",
        "copilot.scheduler-enabled=false",
        "copilot.admin.api-key=week2-draft-test-key"
})
class ConfigDraftServiceTest {

    private static final String CONFIG_KEY = ConfigVersionEntity.DEFAULT_CONFIG_KEY;

    private static final String WEEK1_ACTIVE_YAML = """
            skill-profile:
              core_skills:
                - Java
                - Spring Boot
              adjacent_skills:
                - Docker
              blacklisted_keywords:
                - logo
                - figma
              min_budget_vnd: 1000000
              usd_to_vnd_rate: 25500
              score_threshold_notify: 55
              score_threshold_draft: 75
            """;

    @Autowired
    private ConfigDraftService configDraftService;

    @Autowired
    private ConfigRollbackService configRollbackService;

    @Autowired
    private ConfigVersionRepository configVersionRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private EvalRunRepository evalRunRepository;

    @Autowired
    private SkillProfileHolder skillProfileHolder;

    @Autowired
    private SkillProfileProperties skillProfileProperties;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        configRollbackService.setPolicyOutputDir(tempDir);
        jdbcTemplate.execute("DELETE FROM audit_logs");
        evalRunRepository.deleteAll();
        configVersionRepository.deleteAll();
    }

    @Test
    void createWeek2Draft_validInput_savesDraftWithoutTouchingActiveOrFile() throws Exception {
        Path diskFile = tempDir.resolve(CONFIG_KEY);
        Files.writeString(diskFile, WEEK1_ACTIVE_YAML, StandardCharsets.UTF_8);

        ConfigVersionEntity activeV1 = seedActiveV1();
        SkillProfileHolder.Snapshot snapshotBefore = skillProfileHolder.get();

        String payload = """
                {
                  "blacklisted_keywords_add": ["WordPress", "shopify", "wordpress"],
                  "min_budget_vnd": 1500000,
                  "score_threshold_notify": 60,
                  "score_threshold_draft": 80,
                  "few_shot_exclude_ids": [12, 34],
                  "change_summary": "Week 2 tuning from Dogfooding report",
                  "source_proposal_id": 7
                }
                """;

        mockMvc.perform(post("/api/admin/policy/drafts/week2")
                        .header("X-Admin-Key", "week2-draft-test-key")
                        .header("User-Agent", "JUnit-Week2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version_number").value(2))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.approved_by").doesNotExist())
                .andExpect(jsonPath("$.approved_at").doesNotExist())
                .andExpect(jsonPath("$.content_sha256").isNotEmpty());

        // 1. Old v1 MUST remain ACTIVE
        ConfigVersionEntity reloadedV1 = configVersionRepository.findById(activeV1.getId()).orElseThrow();
        assertEquals("ACTIVE", reloadedV1.getStatus());

        // 2. New v2 MUST be DRAFT with approvedBy=null, approvedAt=null, rollbackFromId=null
        List<ConfigVersionEntity> all = configVersionRepository.findAllByOrderByVersionNumberDesc();
        assertEquals(2, all.size());
        ConfigVersionEntity draftV2 = all.get(0);
        assertEquals("DRAFT", draftV2.getStatus());
        assertNull(draftV2.getApprovedBy());
        assertNull(draftV2.getApprovedAt());
        assertNull(draftV2.getRollbackFromId());
        assertEquals(7L, draftV2.getSourceProposalId());
        assertTrue(draftV2.getContentYaml().contains("wordpress"));
        assertTrue(draftV2.getContentYaml().contains("shopify"));
        assertTrue(draftV2.getContentYaml().contains("Java")); // core_skills preserved

        // 3. Disk file & in-memory SkillProfileHolder MUST NOT be touched
        assertEquals(WEEK1_ACTIVE_YAML, Files.readString(diskFile, StandardCharsets.UTF_8));
        assertEquals(snapshotBefore, skillProfileHolder.get());

        // 4. Append-only audit log recorded
        List<AuditLogEntity> logs = auditLogRepository
                .findByActionOrderByCreatedAtDesc("POLICY_DRAFT_CREATE", PageRequest.of(0, 5))
                .getContent();
        assertEquals(1, logs.size());
        AuditLogEntity audit = logs.get(0);
        assertEquals("CONFIG_VERSION", audit.getTargetType());
        assertEquals(String.valueOf(draftV2.getId()), audit.getTargetId());
        assertEquals(activeV1.getContentSha256(), audit.getBeforeHash());
        assertEquals(draftV2.getContentSha256(), audit.getAfterHash());
        assertEquals("JUnit-Week2", audit.getUserAgent());

        // 5. Policy Studio UI displays DRAFT badge and Approve & Activate button
        mockMvc.perform(get("/ui/policy")
                        .header("X-Admin-Key", "week2-draft-test-key"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("DRAFT")))
                .andExpect(content().string(containsString("Approve &amp; Activate")));
    }

    @Test
    void createWeek2Draft_invalidThresholds_returns422AndNoAudit() throws Exception {
        seedActiveV1();

        String invalidPayload = """
                {
                  "scoreThresholdNotify": 85,
                  "scoreThresholdDraft": 70,
                  "changeSummary": "Invalid notify > draft"
                }
                """;

        mockMvc.perform(post("/api/admin/policy/drafts/week2")
                        .header("X-Admin-Key", "week2-draft-test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidPayload))
                .andExpect(status().isUnprocessableEntity());

        assertEquals(1, configVersionRepository.count());
        assertEquals(0, auditLogRepository.countByAction("POLICY_DRAFT_CREATE"));
    }

    @Test
    void createWeek2Draft_concurrentCalls_noDuplicateVersionNumber() throws Exception {
        seedActiveV1();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ConfigVersionEntity> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return configDraftService.createWeek2Draft(
                        new ConfigDraftService.Week2DraftRequest(
                                CONFIG_KEY, List.of("seo"), 1200000L, 58, 78, List.of(), "Concurrent draft A", null),
                        "admin-A", ActorType.ADMIN_UI, "10.0.0.1", "Agent-A");
            });
            Future<ConfigVersionEntity> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return configDraftService.createWeek2Draft(
                        new ConfigDraftService.Week2DraftRequest(
                                CONFIG_KEY, List.of("ads"), 1300000L, 60, 80, List.of(), "Concurrent draft B", null),
                        "admin-B", ActorType.ADMIN_UI, "10.0.0.2", "Agent-B");
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            ConfigVersionEntity d1 = f1.get(15, TimeUnit.SECONDS);
            ConfigVersionEntity d2 = f2.get(15, TimeUnit.SECONDS);

            assertNotEquals(d1.getVersionNumber(), d2.getVersionNumber());
            assertEquals("DRAFT", d1.getStatus());
            assertEquals("DRAFT", d2.getStatus());
            assertEquals(3, configVersionRepository.count());
            assertEquals(2, auditLogRepository.countByAction("POLICY_DRAFT_CREATE"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void approveActivate_validDraft_switchesActiveWritesFileReloadsMemoryAndAudits() throws Exception {
        Path diskFile = tempDir.resolve(CONFIG_KEY);
        Files.writeString(diskFile, WEEK1_ACTIVE_YAML, StandardCharsets.UTF_8);

        ConfigVersionEntity activeV1 = seedActiveV1();
        ConfigVersionEntity draftV2 = configDraftService.createWeek2Draft(
                new ConfigDraftService.Week2DraftRequest(
                        CONFIG_KEY, List.of("shopify"), 1000000L, 55, 75, List.of(), "Week 2 candidate", null),
                "admin-draft", ActorType.ADMIN_UI, "10.0.0.1", "JUnit");

        mockMvc.perform(post("/api/admin/policy/versions/" + draftV2.getId() + "/approve-activate")
                        .header("X-Admin-Key", "week2-draft-test-key")
                        .header("User-Agent", "JUnit-Activate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version_number").value(2))
                .andExpect(jsonPath("$.previousActiveVersionId").value(activeV1.getId()))
                .andExpect(jsonPath("$.evalGuardrailPassRate").value(100.0))
                .andExpect(jsonPath("$.approved_by").isNotEmpty())
                .andExpect(jsonPath("$.approved_at").isNotEmpty());

        // Old v1 -> SUPERSEDED, v2 -> ACTIVE
        assertEquals("SUPERSEDED", configVersionRepository.findById(activeV1.getId()).orElseThrow().getStatus());
        ConfigVersionEntity reloadedV2 = configVersionRepository.findById(draftV2.getId()).orElseThrow();
        assertEquals("ACTIVE", reloadedV2.getStatus());
        assertNotNull(reloadedV2.getApprovedBy());
        assertNotNull(reloadedV2.getApprovedAt());

        // Disk & memory hot-reloaded
        assertEquals(reloadedV2.getContentYaml(), Files.readString(diskFile, StandardCharsets.UTF_8));
        assertEquals(2, skillProfileHolder.getActiveVersionNumber());
        assertEquals(reloadedV2.getContentSha256(), skillProfileHolder.getActiveSha256());
        assertTrue(skillProfileHolder.get().blacklistedKeywords().contains("shopify"));

        // Append-only POLICY_APPROVE audit log
        List<AuditLogEntity> approveLogs = auditLogRepository
                .findByActionOrderByCreatedAtDesc("POLICY_APPROVE", PageRequest.of(0, 5))
                .getContent();
        assertEquals(1, approveLogs.size());
        assertEquals(activeV1.getContentSha256(), approveLogs.get(0).getBeforeHash());
        assertEquals(reloadedV2.getContentSha256(), approveLogs.get(0).getAfterHash());
        assertEquals("JUnit-Activate", approveLogs.get(0).getUserAgent());
    }

    @Test
    void approveActivate_tamperedSha256_returns422AndKeepsOldActive() throws Exception {
        Path diskFile = tempDir.resolve(CONFIG_KEY);
        Files.writeString(diskFile, WEEK1_ACTIVE_YAML, StandardCharsets.UTF_8);

        ConfigVersionEntity activeV1 = seedActiveV1();
        ConfigVersionEntity draftV2 = configDraftService.createWeek2Draft(
                new ConfigDraftService.Week2DraftRequest(
                        CONFIG_KEY, List.of("shopify"), 1000000L, 55, 75, List.of(), "Tampered draft", null),
                "admin-draft", ActorType.ADMIN_UI, "10.0.0.1", "JUnit");
        draftV2.setContentYaml(draftV2.getContentYaml() + "# tampered\n");
        configVersionRepository.saveAndFlush(draftV2);

        mockMvc.perform(post("/api/admin/policy/versions/" + draftV2.getId() + "/approve-activate")
                        .header("X-Admin-Key", "week2-draft-test-key"))
                .andExpect(status().isUnprocessableEntity());

        assertEquals("ACTIVE", configVersionRepository.findById(activeV1.getId()).orElseThrow().getStatus());
        assertEquals("DRAFT", configVersionRepository.findById(draftV2.getId()).orElseThrow().getStatus());
        assertEquals(WEEK1_ACTIVE_YAML, Files.readString(diskFile, StandardCharsets.UTF_8));
        assertEquals(0, auditLogRepository.countByAction("POLICY_APPROVE"));
    }

    @Test
    void approveActivate_evalAccuracyRegression_blocksActivationAndKeepsOldActive() throws Exception {
        Path diskFile = tempDir.resolve(CONFIG_KEY);
        Files.writeString(diskFile, WEEK1_ACTIVE_YAML, StandardCharsets.UTF_8);

        ConfigVersionEntity activeV1 = seedActiveV1();

        // Seed a high baseline EvalRun (100% decisionAccuracy)
        EvalRunEntity baseline = new EvalRunEntity();
        baseline.setTotalCases(15);
        baseline.setPassedCases(15);
        baseline.setPassRatePercent(100.0);
        baseline.setDecisionAccuracy(100.0);
        baseline.setGuardrailPassRate(100.0);
        baseline.setTriggeredBy("baseline");
        evalRunRepository.save(baseline);

        // Candidate DRAFT with absurd min_budget_vnd causes all ACCEPT golden cases to fail -> accuracy regression!
        ConfigVersionEntity badDraft = configDraftService.createWeek2Draft(
                new ConfigDraftService.Week2DraftRequest(
                        CONFIG_KEY, List.of(), 999_000_000L, 55, 75, List.of(), "Too strict budget", null),
                "admin-draft", ActorType.ADMIN_UI, "10.0.0.1", "JUnit");

        mockMvc.perform(post("/api/admin/policy/versions/" + badDraft.getId() + "/approve-activate")
                        .header("X-Admin-Key", "week2-draft-test-key"))
                .andExpect(status().isUnprocessableEntity());

        assertEquals("ACTIVE", configVersionRepository.findById(activeV1.getId()).orElseThrow().getStatus());
        assertEquals("DRAFT", configVersionRepository.findById(badDraft.getId()).orElseThrow().getStatus());
        assertEquals(WEEK1_ACTIVE_YAML, Files.readString(diskFile, StandardCharsets.UTF_8));
        assertEquals(0, auditLogRepository.countByAction("POLICY_APPROVE"));
    }

    @Test
    void approveActivate_concurrentRequests_neverBreaksSingleActiveConfig() throws Exception {
        seedActiveV1();
        ConfigVersionEntity draftV2 = configDraftService.createWeek2Draft(
                new ConfigDraftService.Week2DraftRequest(
                        CONFIG_KEY, List.of("wordpress"), 1000000L, 55, 75, List.of(), "Draft A", null),
                "admin", ActorType.ADMIN_UI, "10.0.0.1", "JUnit");
        ConfigVersionEntity draftV3 = configDraftService.createWeek2Draft(
                new ConfigDraftService.Week2DraftRequest(
                        CONFIG_KEY, List.of("shopify"), 1000000L, 55, 75, List.of(), "Draft B", null),
                "admin", ActorType.ADMIN_UI, "10.0.0.2", "JUnit");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ConfigDraftService.ActivationResult> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return configDraftService.approveAndActivateDraft(
                        CONFIG_KEY, draftV2.getId(), "admin-A", ActorType.ADMIN_UI, "10.0.0.1", "Agent-A");
            });
            Future<ConfigDraftService.ActivationResult> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return configDraftService.approveAndActivateDraft(
                        CONFIG_KEY, draftV3.getId(), "admin-B", ActorType.ADMIN_UI, "10.0.0.2", "Agent-B");
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            ConfigDraftService.ActivationResult r1 = f1.get(20, TimeUnit.SECONDS);
            ConfigDraftService.ActivationResult r2 = f2.get(20, TimeUnit.SECONDS);
            assertNotNull(r1.activeVersion());
            assertNotNull(r2.activeVersion());

            List<ConfigVersionEntity> all = configVersionRepository.findAllByOrderByVersionNumberDesc();
            long activeCount = all.stream().filter(v -> "ACTIVE".equals(v.getStatus())).count();
            assertEquals(1, activeCount, "Exactly 1 ACTIVE config must exist after concurrent activations");
            assertEquals(2, auditLogRepository.countByAction("POLICY_APPROVE"));
        } finally {
            pool.shutdownNow();
        }
    }

    private ConfigVersionEntity seedActiveV1() {
        ConfigVersionEntity v1 = new ConfigVersionEntity();
        v1.setConfigKey(CONFIG_KEY);
        v1.setVersionNumber(1);
        v1.setContentYaml(WEEK1_ACTIVE_YAML);
        v1.setContentSha256(ConfigChecksumUtil.sha256Hex(WEEK1_ACTIVE_YAML));
        v1.setBlacklistedKeywordsCsv("logo,figma");
        v1.setChangeSummary("Week 1 baseline ACTIVE");
        v1.setStatus("ACTIVE");
        v1.setCreatedBy("system");
        v1.setApprovedBy("system");
        v1.setApprovedAt(Instant.now());
        return configVersionRepository.saveAndFlush(v1);
    }
}
