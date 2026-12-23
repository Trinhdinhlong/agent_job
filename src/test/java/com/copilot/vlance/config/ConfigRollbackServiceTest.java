package com.copilot.vlance.config;

import com.copilot.vlance.domain.ActorType;
import com.copilot.vlance.domain.AuditLogEntity;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.ConfigVersionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:config_rollback_svc_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "copilot.telegram.enabled=false",
        "copilot.scheduler-enabled=false",
        "copilot.admin.api-key=test-rollback-admin-key"
})
class ConfigRollbackServiceTest {

    private static final String CONFIG_KEY = ConfigVersionEntity.DEFAULT_CONFIG_KEY;

    private static final String VALID_YAML_V1 = """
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

    private static final String VALID_YAML_V2 = """
            skill-profile:
              core_skills:
                - Java
                - Spring Boot
              adjacent_skills:
                - Docker
              blacklisted_keywords:
                - logo
                - figma
                - wordpress
              min_budget_vnd: 1500000
              usd_to_vnd_rate: 25500
              score_threshold_notify: 60
              score_threshold_draft: 80
            """;

    @Autowired
    private ConfigRollbackService rollbackService;

    @Autowired
    private ConfigVersionRepository configVersionRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private SkillProfileHolder skillProfileHolder;

    @Autowired
    private SkillProfileProperties skillProfileProperties;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @TempDir
    Path tempDir;

    private List<String> originalBlacklist;

    @BeforeEach
    void setUp() {
        originalBlacklist = new ArrayList<>(skillProfileProperties.getBlacklistedKeywords());
        rollbackService.setPolicyOutputDir(tempDir);
        rollbackService.setLockTimeoutSeconds(10L);
        jdbcTemplate.execute("DELETE FROM audit_logs");
        configVersionRepository.deleteAll();
    }

    @AfterEach
    void tearDown() {
        rollbackService.setLockTimeoutSeconds(10L);
        skillProfileProperties.setBlacklistedKeywords(originalBlacklist);
        skillProfileHolder.update(SkillProfileHolder.fromProperties(1, "", skillProfileProperties));
    }

    @Test
    void rollback_validVersion_createsNewActiveVersion_andWritesAuditLog() throws Exception {
        ConfigVersionEntity v1 = saveVersion(1, VALID_YAML_V1, "SUPERSEDED");
        ConfigVersionEntity v2 = saveVersion(2, VALID_YAML_V2, "ACTIVE");

        ConfigVersionEntity v3 = rollbackService.rollbackToVersion(
                CONFIG_KEY, v1.getId(), "ops-admin", ActorType.ADMIN_UI, "10.0.0.5", "JUnit/5", "Revert bad blacklist");

        assertEquals(3, v3.getVersionNumber());
        assertEquals("ACTIVE", v3.getStatus());
        assertEquals(v1.getId(), v3.getRollbackFromId());
        assertEquals("ops-admin", v3.getApprovedBy());
        assertNotNull(v3.getApprovedAt());

        ConfigVersionEntity oldActive = configVersionRepository.findById(v2.getId()).orElseThrow();
        assertEquals("ROLLED_BACK", oldActive.getStatus());

        // Disk file written atomically with exact v1 YAML
        Path diskFile = tempDir.resolve(CONFIG_KEY);
        assertTrue(Files.exists(diskFile));
        assertEquals(VALID_YAML_V1, Files.readString(diskFile, StandardCharsets.UTF_8));

        // Memory holder updated
        assertEquals(3, skillProfileHolder.getActiveVersionNumber());
        assertEquals(v1.getContentSha256(), skillProfileHolder.getActiveSha256());
        assertEquals(1000000L, skillProfileHolder.get().minBudgetVnd());

        // Audit log recorded with hashes, IP, User-Agent
        List<AuditLogEntity> logs = auditLogRepository
                .findByActionOrderByCreatedAtDesc("POLICY_ROLLBACK", PageRequest.of(0, 10))
                .getContent();
        assertEquals(1, logs.size());
        AuditLogEntity audit = logs.get(0);
        assertEquals("ops-admin", audit.getActor());
        assertEquals("ADMIN_UI", audit.getActorType());
        assertEquals("CONFIG_VERSION", audit.getTargetType());
        assertEquals(String.valueOf(v3.getId()), audit.getTargetId());
        assertEquals(v2.getContentSha256(), audit.getBeforeHash());
        assertEquals(v1.getContentSha256(), audit.getAfterHash());
        assertEquals("10.0.0.5", audit.getRequestIp());
        assertEquals("JUnit/5", audit.getUserAgent());
    }

    @Test
    void rollback_tamperedChecksum_throwsAndDoesNotModifyFile() throws Exception {
        Path diskFile = tempDir.resolve(CONFIG_KEY);
        Files.writeString(diskFile, VALID_YAML_V2, StandardCharsets.UTF_8);

        ConfigVersionEntity tampered = saveVersion(1, VALID_YAML_V1, "SUPERSEDED");
        tampered.setContentYaml(VALID_YAML_V1 + "  # tampered\n");
        tampered = configVersionRepository.save(tampered);
        ConfigVersionEntity active = saveVersion(2, VALID_YAML_V2, "ACTIVE");

        Long tamperedId = tampered.getId();
        assertThrows(ConfigValidationException.class, () -> rollbackService.rollbackToVersion(
                CONFIG_KEY, tamperedId, "ops-admin", ActorType.ADMIN_UI, "127.0.0.1", "JUnit"));

        // Disk and DB ACTIVE remain untouched
        assertEquals(VALID_YAML_V2, Files.readString(diskFile, StandardCharsets.UTF_8));
        assertEquals("ACTIVE", configVersionRepository.findById(active.getId()).orElseThrow().getStatus());
        assertEquals(2, configVersionRepository.count());
        assertEquals(0, auditLogRepository.countByAction("POLICY_ROLLBACK"));
    }

    @Test
    void rollback_invalidYamlSchema_throwsAndRollsBackTx() throws Exception {
        Path diskFile = tempDir.resolve(CONFIG_KEY);
        Files.writeString(diskFile, VALID_YAML_V2, StandardCharsets.UTF_8);

        String missingCoreSkillsYaml = """
                skill-profile:
                  core_skills: []
                  min_budget_vnd: 1000000
                  score_threshold_notify: 55
                  score_threshold_draft: 75
                """;
        ConfigVersionEntity badSchema = saveVersion(1, missingCoreSkillsYaml, "SUPERSEDED");
        ConfigVersionEntity active = saveVersion(2, VALID_YAML_V2, "ACTIVE");

        Long badId = badSchema.getId();
        assertThrows(ConfigValidationException.class, () -> rollbackService.rollbackToVersion(
                CONFIG_KEY, badId, "ops-admin", ActorType.ADMIN_UI, "127.0.0.1", "JUnit"));

        // DB and disk untouched
        assertEquals(VALID_YAML_V2, Files.readString(diskFile, StandardCharsets.UTF_8));
        assertEquals("ACTIVE", configVersionRepository.findById(active.getId()).orElseThrow().getStatus());
        assertEquals(2, configVersionRepository.count());
        assertEquals(0, auditLogRepository.countByAction("POLICY_ROLLBACK"));
    }

    @Test
    void rollback_concurrentRequests_serializedByLock() throws Exception {
        ConfigVersionEntity v1 = saveVersion(1, VALID_YAML_V1, "SUPERSEDED");
        saveVersion(2, VALID_YAML_V2, "ACTIVE");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ConfigVersionEntity> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return rollbackService.rollbackToVersion(
                        CONFIG_KEY, v1.getId(), "admin-A", ActorType.ADMIN_UI, "10.0.0.1", "Agent-A", "concurrent-1");
            });
            Future<ConfigVersionEntity> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return rollbackService.rollbackToVersion(
                        CONFIG_KEY, v1.getId(), "admin-B", ActorType.ADMIN_UI, "10.0.0.2", "Agent-B", "concurrent-2");
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            ConfigVersionEntity r1 = f1.get(15, TimeUnit.SECONDS);
            ConfigVersionEntity r2 = f2.get(15, TimeUnit.SECONDS);

            assertNotEquals(r1.getVersionNumber(), r2.getVersionNumber());

            List<ConfigVersionEntity> all = configVersionRepository.findAllByOrderByVersionNumberDesc();
            assertEquals(4, all.size());
            long activeCount = all.stream().filter(v -> "ACTIVE".equals(v.getStatus())).count();
            assertEquals(1, activeCount, "Exactly one ACTIVE version must exist after concurrent rollbacks");

            assertEquals(2, auditLogRepository.countByAction("POLICY_ROLLBACK"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rollbackEndpoint_maps404_422_and409Properly() throws Exception {
        // 404 Not Found
        mockMvc.perform(post("/api/admin/policy/rollback/99999")
                        .header("X-Admin-Key", "test-rollback-admin-key"))
                .andExpect(status().isNotFound());

        // 422 Unprocessable Entity (tampered checksum)
        ConfigVersionEntity tampered = saveVersion(1, VALID_YAML_V1, "SUPERSEDED");
        tampered.setContentSha256("deadbeef".repeat(8));
        tampered = configVersionRepository.save(tampered);

        mockMvc.perform(post("/api/admin/policy/rollback/" + tampered.getId())
                        .header("X-Admin-Key", "test-rollback-admin-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"test-tamper\"}"))
                .andExpect(status().isUnprocessableEntity());

        // 409 Conflict when lock is held by another thread
        rollbackService.setLockTimeoutSeconds(1L);
        ReentrantLock lock = rollbackService.getLock(CONFIG_KEY);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> {
            lock.lock();
            try {
                locked.countDown();
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                lock.unlock();
            }
        });
        holder.start();
        try {
            assertTrue(locked.await(5, TimeUnit.SECONDS));
            mockMvc.perform(post("/api/admin/policy/rollback/" + tampered.getId())
                            .header("X-Admin-Key", "test-rollback-admin-key"))
                    .andExpect(status().isConflict());
        } finally {
            release.countDown();
            holder.join(5000);
        }
    }

    private ConfigVersionEntity saveVersion(int versionNumber, String yaml, String status) {
        ConfigVersionEntity entity = new ConfigVersionEntity();
        entity.setConfigKey(CONFIG_KEY);
        entity.setVersionNumber(versionNumber);
        entity.setContentYaml(yaml);
        entity.setContentSha256(ConfigChecksumUtil.sha256Hex(yaml));
        entity.setBlacklistedKeywordsCsv("logo,figma");
        entity.setChangeSummary("Seed v" + versionNumber);
        entity.setStatus(status);
        entity.setCreatedBy("seed");
        entity.setApprovedBy("seed");
        entity.setApprovedAt(Instant.now());
        return configVersionRepository.save(entity);
    }
}
