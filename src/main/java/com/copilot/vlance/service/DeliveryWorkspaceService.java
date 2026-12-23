package com.copilot.vlance.service;

import com.copilot.vlance.ai.DeliveryPlanResult;
import com.copilot.vlance.ai.LlmService;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Automates delivery kickoff when a job transitions to `IN_PROGRESS`:
 * 1. Calls smartModel to decompose requirements into 2-4 milestones with acceptance criteria & out-of-scope boundaries.
 * 2. Generates local sandbox workspace (`SPEC.md`, `DELIVERY_CHECKLIST.md`, `README.md`, `.gitignore`, `docker-compose.yml`).
 * 3. Strictly enforces Path Traversal protection: only `[a-zA-Z0-9_-]` allowed, normalized path must stay inside `root-dir`.
 */
@Service
public class DeliveryWorkspaceService {

    private static final Logger log = LoggerFactory.getLogger(DeliveryWorkspaceService.class);
    private static final Pattern SAFE_SEGMENT_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]+$");

    private final JobRepository jobRepository;
    private final JobMilestoneRepository milestoneRepository;
    private final JobWorkspaceRepository workspaceRepository;
    private final LlmService llmService;
    private final SkillProfileProperties skillProfile;
    private final CopilotProperties properties;
    private final AuditLogService auditLogService;
    private final ContactGuardRegex contactGuard;

    public DeliveryWorkspaceService(JobRepository jobRepository,
                                    JobMilestoneRepository milestoneRepository,
                                    JobWorkspaceRepository workspaceRepository,
                                    LlmService llmService,
                                    SkillProfileProperties skillProfile,
                                    CopilotProperties properties,
                                    AuditLogService auditLogService,
                                    ContactGuardRegex contactGuard) {
        this.jobRepository = jobRepository;
        this.milestoneRepository = milestoneRepository;
        this.workspaceRepository = workspaceRepository;
        this.llmService = llmService;
        this.skillProfile = skillProfile;
        this.properties = properties;
        this.auditLogService = auditLogService;
        this.contactGuard = contactGuard;
    }

    @Transactional
    public DeliveryKickoffResult startJob(Long jobId) {
        return startJobDelivery(jobId, "system");
    }

    @Transactional
    public DeliveryKickoffResult startJobDelivery(Long jobId, String actor) {
        JobEntity job = jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Job not found: " + jobId));

        Path rootDir = Path.of(properties.getWorkspace().getRootDir());
        Path workspaceDir = resolveSafeWorkspaceDir(rootDir, job.getSource(), job.getExternalId());

        // 1. Decompose into 2-4 milestones via smartModel
        DeliveryPlanResult plan = llmService.generateDeliveryPlan(job, skillProfile.toPromptSummary()).normalized();

        // 2. Persist milestones (reuse if already created)
        List<JobMilestoneEntity> milestones = milestoneRepository.findByJobIdOrderByIdAsc(jobId);
        if (milestones.isEmpty()) {
            milestones = new ArrayList<>();
            Instant cursor = Instant.now();
            for (DeliveryPlanResult.PlannedMilestone pm : plan.milestones()) {
                int days = Math.max(1, pm.estimatedDays());
                cursor = cursor.plus(Duration.ofDays(days));

                JobMilestoneEntity m = new JobMilestoneEntity();
                m.setJob(job);
                m.setTitle(pm.title());
                m.setAcceptanceCriteria(pm.acceptanceCriteria());
                m.setDueDate(cursor);
                m.setStatus(MilestoneStatus.TODO);
                milestones.add(milestoneRepository.save(m));
            }
        }

        // 3. Render documents & write local sandbox files (NEVER pushes code remotely)
        String specMd = renderSpecMd(job, plan, milestones);
        String checklistMd = renderDeliveryChecklistMd(job, plan);
        writeSandboxFiles(workspaceDir, job, plan, specMd, checklistMd);

        // 4. Persist or update JobWorkspaceEntity
        JobWorkspaceEntity workspace = workspaceRepository.findByJobId(jobId).orElseGet(JobWorkspaceEntity::new);
        workspace.setJob(job);
        workspace.setLocalPath(workspaceDir.toString());
        workspace.setTechStack(plan.techStack());
        workspace.setSpecMd(specMd);
        workspace.setChecklistMd(checklistMd);
        workspace = workspaceRepository.save(workspace);

        // 5. Transition job status to IN_PROGRESS
        job.setStatus(JobStatus.IN_PROGRESS);
        jobRepository.save(job);

        if (auditLogService != null) {
            auditLogService.record(actor, "START_JOB_DELIVERY", "JOB", String.valueOf(jobId),
                    "Created workspace at " + workspaceDir + " with " + milestones.size() + " milestones");
        }

        log.info("[Delivery] Job #{} started delivery -> workspace={}, milestones={}",
                jobId, workspaceDir, milestones.size());
        return new DeliveryKickoffResult(job, workspace, milestones, plan);
    }

    /**
     * Strict Path Traversal defense:
     * Rejects any `externalId` containing `..`, `/`, `\`, or null bytes, and validates
     * that the resulting normalized absolute path stays strictly inside `rootDir`.
     */
    public Path resolveSafeWorkspaceDir(Path rootDir, JobSource source, String externalId) {
        if (source == null || externalId == null || externalId.isBlank()) {
            throw new IllegalArgumentException("Source and externalId are required for workspace path");
        }
        if (externalId.contains("..") || externalId.contains("/") || externalId.contains("\\") || externalId.indexOf('\0') >= 0) {
            throw new SecurityException("Path traversal detected in externalId: " + externalId);
        }

        String sanitizedId = externalId.replaceAll("[^a-zA-Z0-9_-]", "");
        if (sanitizedId.isBlank() || !SAFE_SEGMENT_PATTERN.matcher(sanitizedId).matches()) {
            throw new SecurityException("Unsafe externalId after sanitization: " + externalId);
        }

        String folderName = source.name().toLowerCase(Locale.ROOT) + "-" + sanitizedId;
        Path normalizedRoot = rootDir.toAbsolutePath().normalize();
        Path resolved = normalizedRoot.resolve(folderName).normalize();

        if (!resolved.startsWith(normalizedRoot) || resolved.equals(normalizedRoot)) {
            throw new SecurityException("Resolved workspace path escapes root-dir: " + resolved);
        }
        return resolved;
    }

    @Transactional
    public JobMilestoneEntity updateMilestone(Long milestoneId,
                                              MilestoneStatus status,
                                              String evidenceUrl,
                                              String actor) {
        JobMilestoneEntity m = milestoneRepository.findById(milestoneId)
                .orElseThrow(() -> new IllegalArgumentException("Milestone not found: " + milestoneId));
        if (status != null) {
            m.setStatus(status);
        }
        if (evidenceUrl != null) {
            m.setEvidenceUrl(evidenceUrl.trim());
        }
        m = milestoneRepository.save(m);

        if (auditLogService != null) {
            auditLogService.record(actor, "MILESTONE_UPDATE", "MILESTONE", String.valueOf(milestoneId),
                    "status=" + m.getStatus() + (m.getEvidenceUrl() == null ? "" : ", evidence=" + m.getEvidenceUrl()));
        }
        return m;
    }

    public List<WorkspaceWithMilestones> listAllWorkspaces() {
        return workspaceRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(ws -> new WorkspaceWithMilestones(ws, milestoneRepository.findByJobIdOrderByIdAsc(ws.getJob().getId())))
                .toList();
    }

    public Optional<JobWorkspaceEntity> findWorkspaceByJobId(Long jobId) {
        return workspaceRepository.findByJobId(jobId);
    }

    private void writeSandboxFiles(Path dir, JobEntity job, DeliveryPlanResult plan, String specMd, String checklistMd) {
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("SPEC.md"), specMd, StandardCharsets.UTF_8);
            Files.writeString(dir.resolve("DELIVERY_CHECKLIST.md"), checklistMd, StandardCharsets.UTF_8);
            Files.writeString(dir.resolve("README.md"), renderStarterReadme(job, plan), StandardCharsets.UTF_8);
            Files.writeString(dir.resolve(".gitignore"), renderStarterGitignore(), StandardCharsets.UTF_8);

            if (plan.techStack().toLowerCase(Locale.ROOT).contains("docker")
                    || plan.techStack().toLowerCase(Locale.ROOT).contains("mysql")
                    || plan.techStack().toLowerCase(Locale.ROOT).contains("spring")) {
                Files.writeString(dir.resolve("docker-compose.yml"), renderStarterDockerCompose(job), StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Failed creating local sandbox workspace at " + dir + ": " + ex.getMessage(), ex);
        }
    }

    private String renderSpecMd(JobEntity job, DeliveryPlanResult plan, List<JobMilestoneEntity> milestones) {
        StringBuilder sb = new StringBuilder();
        sb.append("# SPEC — ").append(job.getTitle()).append("\n\n");
        sb.append("- **Platform:** ").append(job.getSource()).append(" (`").append(job.getExternalId()).append("`)\n");
        sb.append("- **Budget:** ").append(job.getBudgetRaw()).append("\n");
        sb.append("- **Tech Stack:** ").append(plan.techStack()).append("\n");
        sb.append("- **Original URL:** ").append(job.getUrl()).append("\n\n");

        sb.append("## 1. Tóm tắt yêu cầu\n").append(plan.summary()).append("\n\n");

        sb.append("## 2. Milestones & Tiêu chí nghiệm thu (Acceptance Criteria)\n");
        for (JobMilestoneEntity m : milestones) {
            sb.append("### ").append(m.getTitle()).append("\n");
            sb.append("- **Due:** ").append(m.getDueDate()).append("\n");
            sb.append("- **Acceptance Criteria:** ").append(m.getAcceptanceCriteria()).append("\n\n");
        }

        sb.append("## 3. OUT_OF_SCOPE (Chống Scope-Creep)\n");
        for (String item : plan.outOfScope()) {
            sb.append("- ").append(item).append("\n");
        }

        sb.append("\n## 4. Rủi ro & Câu hỏi cần chốt lại với khách\n");
        for (String risk : plan.clientRisksToClarify()) {
            sb.append("- ").append(risk).append("\n");
        }
        return sb.toString();
    }

    private String renderDeliveryChecklistMd(JobEntity job, DeliveryPlanResult plan) {
        return """
                # DELIVERY CHECKLIST — %s

                Tech Stack: %s

                ## Pre-Delivery Verification
                - [ ] Toàn bộ unit test & integration test pass 100%% (`mvn test` / `npm test`)
                - [ ] Build sạch không lỗi (`mvn package` / `docker compose build`)
                - [ ] Không có API key, password, token, hoặc file `.env` lọt vào source code
                - [ ] Kiểm tra đủ Acceptance Criteria của từng milestone trong `SPEC.md`
                - [ ] Quay video demo ngắn (2–3 phút) thể hiện các luồng chính & đính kèm `evidence_url`
                - [ ] Cập nhật `README.md` kèm hướng dẫn chạy local & deploy rõ ràng
                - [ ] Xác nhận bàn giao & lưu bằng chứng nghiệm thu ngay trên khung chat nền tảng
                """.formatted(job.getTitle(), plan.techStack());
    }

    private String renderStarterReadme(JobEntity job, DeliveryPlanResult plan) {
        return """
                # %s

                - Source: %s (`%s`)
                - Tech Stack: %s

                Xem chi tiết phạm vi & tiêu chí nghiệm thu trong `SPEC.md` và danh sách kiểm tra trước bàn giao trong `DELIVERY_CHECKLIST.md`.
                """.formatted(job.getTitle(), job.getSource(), job.getExternalId(), plan.techStack());
    }

    private String renderStarterGitignore() {
        return """
                target/
                build/
                node_modules/
                .env
                .idea/
                *.iml
                *.log
                """;
    }

    private String renderStarterDockerCompose(JobEntity job) {
        return """
                # Starter docker-compose.yml for %s
                services:
                  db:
                    image: mysql:8.0
                    environment:
                      MYSQL_DATABASE: app_db
                      MYSQL_ROOT_PASSWORD: root
                    ports:
                      - "3306:3306"
                """.formatted(job.getTitle());
    }

    @Transactional
    public JobWorkspaceEntity updateWorkspace(Long jobId, WorkspaceStatus newStatus, String deliveryNotes, String actor) {
        JobWorkspaceEntity ws = workspaceRepository.findByJobId(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found for job: " + jobId));

        if (deliveryNotes != null && !deliveryNotes.isBlank()) {
            ContactGuardRegex.GuardResult guard = contactGuard.check(deliveryNotes);
            if (!guard.passed()) {
                auditLogService.record(actor == null ? "admin" : actor, "GUARDRAIL_BLOCK", "WORKSPACE", String.valueOf(ws.getId()),
                        "Blocked off-platform contact in delivery_notes: " + String.join(", ", guard.violations()));
                throw new IllegalStateException("ContactGuardRegex blocked delivery notes: " + String.join(", ", guard.violations()));
            }
        }

        String beforeJson = "{\"status\":\"" + ws.getWorkspaceStatus() + "\"}";
        if (newStatus != null) {
            ws.setWorkspaceStatus(newStatus);
            if (newStatus == WorkspaceStatus.COMPLETED && ws.getJob() != null) {
                ws.getJob().setStatus(JobStatus.DELIVERED);
                jobRepository.save(ws.getJob());
            }
        }
        if (deliveryNotes != null) {
            ws.setDeliveryNotes(deliveryNotes);
        }
        ws = workspaceRepository.save(ws);

        auditLogService.recordWithDiff(actor == null ? "admin" : actor, "WORKSPACE_UPDATE", "WORKSPACE", String.valueOf(ws.getId()),
                beforeJson,
                "{\"status\":\"" + ws.getWorkspaceStatus() + "\",\"hasNotes\":" + (ws.getDeliveryNotes() != null) + "}",
                "Updated delivery workspace for job #" + jobId + " -> " + ws.getWorkspaceStatus());
        return ws;
    }

    @Transactional
    public JobMilestoneEntity addMilestone(Long jobId, String title, String acceptanceCriteria, Instant dueDate, String actor) {
        JobEntity job = jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Job not found: " + jobId));

        String combined = (title == null ? "" : title) + " " + (acceptanceCriteria == null ? "" : acceptanceCriteria);
        ContactGuardRegex.GuardResult guard = contactGuard.check(combined);
        if (!guard.passed()) {
            auditLogService.record(actor == null ? "admin" : actor, "GUARDRAIL_BLOCK", "MILESTONE", String.valueOf(jobId),
                    "Blocked contact in milestone fields: " + String.join(", ", guard.violations()));
            throw new IllegalStateException("ContactGuardRegex blocked milestone content: " + String.join(", ", guard.violations()));
        }

        JobMilestoneEntity m = new JobMilestoneEntity();
        m.setJob(job);
        m.setTitle(title == null ? "Milestone" : title.trim());
        m.setAcceptanceCriteria(acceptanceCriteria);
        m.setDueDate(dueDate == null ? Instant.now().plus(Duration.ofDays(3)) : dueDate);
        m.setStatus(MilestoneStatus.TODO);
        m = milestoneRepository.save(m);

        auditLogService.record(actor == null ? "admin" : actor, "MILESTONE_CREATE", "MILESTONE", String.valueOf(m.getId()),
                "Created milestone '" + m.getTitle() + "' for job #" + jobId);
        return m;
    }

    public double computeProgressPercent(List<JobMilestoneEntity> milestones) {
        if (milestones == null || milestones.isEmpty()) {
            return 0.0;
        }
        long done = milestones.stream().filter(m -> m.getStatus() == MilestoneStatus.DONE).count();
        return Math.round((done * 1000.0) / milestones.size()) / 10.0;
    }

    public HandoffSummary buildClientHandoffSummary(Long jobId) {
        JobWorkspaceEntity ws = workspaceRepository.findByJobId(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found for job: " + jobId));
        List<JobMilestoneEntity> milestones = milestoneRepository.findByJobIdOrderByIdAsc(jobId);
        double progressPct = computeProgressPercent(milestones);

        StringBuilder sb = new StringBuilder();
        sb.append("Cập nhật tiến độ bàn giao — ").append(ws.getJob().getTitle()).append("\n");
        sb.append("- Trạng thái: ").append(ws.getWorkspaceStatus()).append(" | Tiến độ: ").append(progressPct).append("%\n");
        sb.append("- Danh sách milestone:\n");
        for (JobMilestoneEntity m : milestones) {
            String check = m.getStatus() == MilestoneStatus.DONE ? "[x]" : "[ ]";
            sb.append("  ").append(check).append(" ").append(m.getTitle()).append(" (").append(m.getStatus()).append(")\n");
        }
        if (ws.getDeliveryNotes() != null && !ws.getDeliveryNotes().isBlank()) {
            sb.append("- Ghi chú bàn giao: ").append(ws.getDeliveryNotes()).append("\n");
        }
        sb.append("Mọi trao đổi và nghiệm thu xin vui lòng phản hồi trực tiếp trên khung chat nền tảng.");

        String summaryText = sb.toString();
        ContactGuardRegex.GuardResult guard = contactGuard.check(summaryText);
        return new HandoffSummary(jobId, ws.getWorkspaceStatus(), progressPct, summaryText, guard.passed(), guard.violations());
    }

    public record DeliveryKickoffResult(
            JobEntity job,
            JobWorkspaceEntity workspace,
            List<JobMilestoneEntity> milestones,
            DeliveryPlanResult plan
    ) {
    }

    public record WorkspaceWithMilestones(
            JobWorkspaceEntity workspace,
            List<JobMilestoneEntity> milestones
    ) {
    }

    public record HandoffSummary(
            Long jobId,
            WorkspaceStatus workspaceStatus,
            double progressPercent,
            String summaryText,
            boolean guardrailPassed,
            List<String> guardrailViolations
    ) {
    }
}
