package com.copilot.vlance.service;

import com.copilot.vlance.config.ConfigChecksumUtil;
import com.copilot.vlance.config.ConfigRollbackService;
import com.copilot.vlance.config.SkillProfileHolder;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.SearchGoalEntity;
import com.copilot.vlance.domain.SearchGoalStatus;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.ConfigVersionRepository;
import com.copilot.vlance.repository.SearchGoalRepository;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:goal_planner_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "copilot.telegram.enabled=false",
        "copilot.telegram.chat-id=555123456",
        "copilot.scheduler-enabled=false",
        "copilot.admin.api-key=goal-test-admin-key"
})
class GoalPlannerServiceTest {

    private static final String ACTIVE_YAML = """
            skill-profile:
              core_skills:
                - Java
                - Spring Boot
              adjacent_skills:
                - Docker
                - Telegram bot
              blacklisted_keywords:
                - logo
              min_budget_vnd: 1000000
              usd_to_vnd_rate: 25500
              score_threshold_notify: 55
              score_threshold_draft: 75
            """;

    @Autowired
    private GoalPlannerService goalPlannerService;

    @Autowired
    private ConfigRollbackService configRollbackService;

    @Autowired
    private SearchGoalRepository goalRepository;

    @Autowired
    private ConfigVersionRepository configVersionRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private SkillProfileHolder skillProfileHolder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        configRollbackService.setPolicyOutputDir(tempDir);
        goalRepository.deleteAll();
        configVersionRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM audit_logs");
    }

    @Test
    void createGoal_andAdaptOnZeroStreakAndNoise_createsDraftWithoutTouchingActiveConfig() throws Exception {
        Path diskFile = tempDir.resolve(ConfigVersionEntity.DEFAULT_CONFIG_KEY);
        Files.writeString(diskFile, ACTIVE_YAML, StandardCharsets.UTF_8);

        ConfigVersionEntity activeV1 = new ConfigVersionEntity();
        activeV1.setTenantId(1L);
        activeV1.setConfigKey(ConfigVersionEntity.DEFAULT_CONFIG_KEY);
        activeV1.setVersionNumber(1);
        activeV1.setContentYaml(ACTIVE_YAML);
        activeV1.setContentSha256(ConfigChecksumUtil.sha256Hex(ACTIVE_YAML));
        activeV1.setChangeSummary("Active baseline");
        activeV1.setStatus("ACTIVE");
        activeV1.setCreatedBy("system");
        activeV1.setApprovedBy("system");
        activeV1.setApprovedAt(Instant.now());
        activeV1 = configVersionRepository.saveAndFlush(activeV1);

        SkillProfileHolder.Snapshot snapshotBefore = skillProfileHolder.get();

        // 1. Create /goal via API
        mockMvc.perform(post("/api/admin/goals")
                        .header("X-Admin-Key", "goal-test-admin-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"goalText\":\"Tìm job Java Spring Boot microservice trên Freelancer >= 200 USD\",\"ttlDays\":7,\"maxAdaptationsPerDay\":3}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.ttlDays").value(7));

        SearchGoalEntity goal = goalRepository.findAll().get(0);
        assertEquals(SearchGoalStatus.ACTIVE, goal.getStatus());
        assertTrue(goal.getGeneratedQueriesJson().contains("java"));

        // 2. Adapt on 0-job streak -> broadens queries & expands plannedMaxPages
        GoalPlannerService.AdaptationResult r1 = goalPlannerService.adaptStrategy(
                goal.getId(), 2, 0.0, 0, false, "planner", "127.0.0.1", "JUnit");
        assertEquals(3, r1.goal().getPlannedMaxPages());
        assertTrue(r1.reason().contains("0-job streak"));
        assertTrue(r1.queries().contains("backend-api"));

        // 3. Adapt on high NOISE with proposeConfigDraft=true -> creates DRAFT only, ACTIVE & disk untouched!
        GoalPlannerService.AdaptationResult r2 = goalPlannerService.adaptStrategy(
                goal.getId(), 0, 55.0, 10, true, "planner", "127.0.0.1", "JUnit");
        assertNotNull(r2.createdDraftVersionId());
        assertEquals(2, r2.goal().getPlannedMaxPages());

        ConfigVersionEntity reloadedActive = configVersionRepository.findById(activeV1.getId()).orElseThrow();
        assertEquals("ACTIVE", reloadedActive.getStatus());

        ConfigVersionEntity proposedDraft = configVersionRepository.findById(r2.createdDraftVersionId()).orElseThrow();
        assertEquals("DRAFT", proposedDraft.getStatus());
        assertNull(proposedDraft.getApprovedBy());
        assertNull(proposedDraft.getApprovedAt());

        // Disk file & in-memory SkillProfileHolder MUST remain 100% untouched
        assertEquals(ACTIVE_YAML, Files.readString(diskFile, StandardCharsets.UTF_8));
        assertEquals(snapshotBefore, skillProfileHolder.get());

        // Append-only audit logs recorded GOAL_PLAN_UPDATED
        assertTrue(auditLogRepository.countByAction("GOAL_PLAN_UPDATED") >= 3);
    }

    @Test
    void adaptStrategy_enforcesDailyAdaptationCap_returns429OnExceed() throws Exception {
        SearchGoalEntity goal = goalPlannerService.createGoal(
                "Tìm job Spring Boot Docker", 7, 2, "opsadmin", "127.0.0.1", "JUnit");

        // 1st and 2nd adaptations succeed
        mockMvc.perform(post("/api/admin/goals/" + goal.getId() + "/adapt")
                        .header("X-Admin-Key", "goal-test-admin-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"zeroJobStreak\":2,\"noiseRatePct\":0,\"lastFoundJobs\":0,\"proposeConfigDraft\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/admin/goals/" + goal.getId() + "/adapt")
                        .header("X-Admin-Key", "goal-test-admin-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"zeroJobStreak\":3,\"noiseRatePct\":0,\"lastFoundJobs\":0,\"proposeConfigDraft\":false}"))
                .andExpect(status().isOk());

        // 3rd adaptation on same day MUST be blocked with 429 Too Many Requests!
        mockMvc.perform(post("/api/admin/goals/" + goal.getId() + "/adapt")
                        .header("X-Admin-Key", "goal-test-admin-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"zeroJobStreak\":4,\"noiseRatePct\":0,\"lastFoundJobs\":0,\"proposeConfigDraft\":false}"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void telegramGoalCommand_respectsAllowedChatIdWhitelist() throws Exception {
        // Unauthorized chatId=999888777 -> dropped, no goal created
        mockMvc.perform(post("/api/telegram/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"update_id\":7001,\"message\":{\"message_id\":1,\"chat\":{\"id\":999888777},\"text\":\"/goal unauthorized goal\"}}"))
                .andExpect(status().isOk());
        assertEquals(0, goalRepository.count());

        // Allowed chatId=555123456 -> creates ACTIVE goal
        mockMvc.perform(post("/api/telegram/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"update_id\":7002,\"message\":{\"message_id\":2,\"chat\":{\"id\":555123456},\"text\":\"/goal Java Spring Boot Freelancer USD\"}}"))
                .andExpect(status().isOk());
        List<SearchGoalEntity> goals = goalRepository.findAll();
        assertEquals(1, goals.size());
        assertEquals(SearchGoalStatus.ACTIVE, goals.get(0).getStatus());
    }
}
