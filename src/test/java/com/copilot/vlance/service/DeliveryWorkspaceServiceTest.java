package com.copilot.vlance.service;

import com.copilot.vlance.ai.MockLlmService;
import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobMilestoneEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.JobWorkspaceEntity;
import com.copilot.vlance.domain.MilestoneStatus;
import com.copilot.vlance.domain.WorkspaceStatus;
import com.copilot.vlance.filter.ContactGuardRegex;
import com.copilot.vlance.repository.JobMilestoneRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.repository.JobWorkspaceRepository;
import com.copilot.vlance.scheduler.MilestoneReminderScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeliveryWorkspaceServiceTest {

    @TempDir
    Path tempDir;

    @Mock
    private JobRepository jobRepository;

    @Mock
    private JobMilestoneRepository milestoneRepository;

    @Mock
    private JobWorkspaceRepository workspaceRepository;

    @Mock
    private TelegramApiClient telegramApiClient;

    @Mock
    private AuditLogService auditLogService;

    private CopilotProperties properties;
    private DeliveryWorkspaceService service;

    @BeforeEach
    void setUp() {
        properties = new CopilotProperties();
        properties.getWorkspace().setRootDir(tempDir.toString());

        service = new DeliveryWorkspaceService(
                jobRepository,
                milestoneRepository,
                workspaceRepository,
                new MockLlmService(),
                new SkillProfileProperties(),
                properties,
                auditLogService,
                new ContactGuardRegex()
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "../../etc",
            "../windows/system32",
            "foo/bar",
            "foo\\bar",
            "..\\..\\secret",
            "job\0evil"
    })
    void blocksPathTraversalAttempts(String maliciousExternalId) {
        assertThatThrownBy(() -> service.resolveSafeWorkspaceDir(tempDir, JobSource.VLANCE, maliciousExternalId))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("Path traversal");
    }

    @Test
    void generatesSpecAndDeliveryChecklistInsideTempDirWithMilestones() throws Exception {
        JobEntity job = new JobEntity();
        job.setId(77L);
        job.setSource(JobSource.VLANCE);
        job.setExternalId("job-77001");
        job.setTitle("Xây dựng REST API Spring Boot + MySQL + Docker");
        job.setUrl("https://www.vlance.vn/viec-lam-77001");
        job.setBudgetRaw("10.000.000 VNĐ");
        job.setSkills("Java, Spring Boot, MySQL, Docker");
        job.setDescription("Xây dựng hệ thống REST API có JWT và Docker.");

        when(jobRepository.findById(77L)).thenReturn(Optional.of(job));
        when(milestoneRepository.findByJobIdOrderByIdAsc(77L)).thenReturn(List.of());
        when(milestoneRepository.save(any(JobMilestoneEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(workspaceRepository.findByJobId(77L)).thenReturn(Optional.empty());
        when(workspaceRepository.save(any(JobWorkspaceEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(jobRepository.save(any(JobEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        DeliveryWorkspaceService.DeliveryKickoffResult result = service.startJobDelivery(77L, "admin");

        Path expectedDir = tempDir.toAbsolutePath().normalize().resolve("vlance-job-77001");
        assertThat(result.job().getStatus()).isEqualTo(JobStatus.IN_PROGRESS);
        assertThat(result.milestones()).hasSizeBetween(2, 4);
        assertThat(Path.of(result.workspace().getLocalPath())).isEqualTo(expectedDir);

        Path specFile = expectedDir.resolve("SPEC.md");
        Path checklistFile = expectedDir.resolve("DELIVERY_CHECKLIST.md");
        assertThat(Files.exists(specFile)).isTrue();
        assertThat(Files.exists(checklistFile)).isTrue();
        assertThat(Files.exists(expectedDir.resolve("README.md"))).isTrue();
        assertThat(Files.exists(expectedDir.resolve(".gitignore"))).isTrue();
        assertThat(Files.exists(expectedDir.resolve("docker-compose.yml"))).isTrue();

        String specContent = Files.readString(specFile);
        String checklistContent = Files.readString(checklistFile);
        assertThat(specContent).contains("OUT_OF_SCOPE").contains("Milestone 1");
        assertThat(checklistContent).contains("DELIVERY CHECKLIST").contains("evidence_url");
    }

    @Test
    void milestoneReminderDetectsDueSoonAndStalledTodoMilestones() {
        JobEntity job = new JobEntity();
        job.setId(88L);
        job.setTitle("Backend Microservice");

        JobMilestoneEntity dueSoon = new JobMilestoneEntity();
        dueSoon.setId(1L);
        dueSoon.setJob(job);
        dueSoon.setTitle("Milestone 1: Setup");
        dueSoon.setStatus(MilestoneStatus.IN_PROGRESS);
        dueSoon.setCreatedAt(Instant.now().minus(Duration.ofDays(1)));
        dueSoon.setDueDate(Instant.now().plus(Duration.ofHours(20))); // within 48h

        JobMilestoneEntity stalledTodo = new JobMilestoneEntity();
        stalledTodo.setId(2L);
        stalledTodo.setJob(job);
        stalledTodo.setTitle("Milestone 2: Core API");
        stalledTodo.setStatus(MilestoneStatus.TODO);
        stalledTodo.setCreatedAt(Instant.now().minus(Duration.ofDays(6)));
        stalledTodo.setDueDate(Instant.now().plus(Duration.ofDays(4))); // 60% elapsed, still TODO

        when(milestoneRepository.findByStatusNot(MilestoneStatus.DONE)).thenReturn(List.of(dueSoon, stalledTodo));
        when(telegramApiClient.isReady()).thenReturn(false);

        MilestoneReminderScheduler scheduler = new MilestoneReminderScheduler(milestoneRepository, telegramApiClient, properties);
        MilestoneReminderScheduler.ReminderReport report = scheduler.checkAndSendReminders();

        assertThat(report.activeChecked()).isEqualTo(2);
        assertThat(report.alerts()).hasSize(2);
    }

    @Test
    void milestoneCrud_progressPercent_handoffSummary_andContactGuardBlocking() {
        JobEntity job = new JobEntity();
        job.setId(99L);
        job.setSource(JobSource.FREELANCER);
        job.setExternalId("freelancer:job-99");
        job.setTitle("Spring Boot Microservice");
        job.setStatus(JobStatus.IN_PROGRESS);

        JobWorkspaceEntity ws = new JobWorkspaceEntity();
        ws.setId(10L);
        ws.setJob(job);
        ws.setLocalPath(tempDir.resolve("freelancer-job-99").toString());
        ws.setWorkspaceStatus(WorkspaceStatus.IN_PROGRESS);

        when(jobRepository.findById(99L)).thenReturn(Optional.of(job));
        when(workspaceRepository.findByJobId(99L)).thenReturn(Optional.of(ws));
        when(workspaceRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(milestoneRepository.save(any())).thenAnswer(inv -> {
            JobMilestoneEntity m = inv.getArgument(0);
            if (m.getId() == null) m.setId(501L);
            return m;
        });

        // 1. Add clean milestone -> succeeds
        JobMilestoneEntity m1 = service.addMilestone(99L, "Setup Docker & CI", "Build passes cleanly", null, "opsadmin");
        assertThat(m1.getStatus()).isEqualTo(MilestoneStatus.TODO);

        // 2. ContactGuardRegex blocks phone/Zalo in milestone & delivery notes
        assertThatThrownBy(() -> service.addMilestone(99L, "Call me 0912345678", "Zalo ib riêng", null, "opsadmin"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ContactGuardRegex");

        assertThatThrownBy(() -> service.updateWorkspace(99L, WorkspaceStatus.IN_REVIEW, "Add zalo 0987654321 để nhận file", "opsadmin"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ContactGuardRegex");

        // 3. Valid workspace update & progress calculation + guarded handoff summary
        JobWorkspaceEntity updatedWs = service.updateWorkspace(99L, WorkspaceStatus.IN_REVIEW, "Hoàn thành API và unit test 100%.", "opsadmin");
        assertThat(updatedWs.getWorkspaceStatus()).isEqualTo(WorkspaceStatus.IN_REVIEW);

        JobMilestoneEntity m2 = new JobMilestoneEntity();
        m2.setId(502L);
        m2.setJob(job);
        m2.setTitle("Deploy Staging");
        m2.setStatus(MilestoneStatus.DONE);
        m1.setStatus(MilestoneStatus.TODO);
        when(milestoneRepository.findByJobIdOrderByIdAsc(99L)).thenReturn(List.of(m1, m2));

        DeliveryWorkspaceService.HandoffSummary summary = service.buildClientHandoffSummary(99L);
        assertThat(summary.progressPercent()).isEqualTo(50.0);
        assertThat(summary.guardrailPassed()).isTrue();
        assertThat(summary.summaryText()).contains("50.0%").contains("[x] Deploy Staging").contains("[ ] Setup Docker & CI");
    }
}
