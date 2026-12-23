package com.copilot.vlance.service;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.bot.TelegramMessageFormatter;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.LogMasker;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.JobMilestoneEntity;
import com.copilot.vlance.domain.JobWorkspaceEntity;
import com.copilot.vlance.domain.MilestoneStatus;
import com.copilot.vlance.domain.WorkspaceStatus;
import com.copilot.vlance.repository.JobMilestoneRepository;
import com.copilot.vlance.repository.JobWorkspaceRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Coordinates the sandboxed Local Delivery Worker (`local-delivery-worker/`):
 * - Enforces explicit user permission toggle (default OFF).
 * - Queues confirmed jobs (`workspaces/<source>-<externalId>/`) for autonomous execution.
 * - Supports Pause -> Telegram Human Alert -> Resume (with optional QA fix notes).
 */
@Service
public class DeliveryWorkerControlService {

    private final AtomicBoolean allowed = new AtomicBoolean(false);
    private final AtomicReference<String> delegationMode = new AtomicReference<>("MANUAL");
    private final Deque<Long> jobQueue = new ArrayDeque<>();
    private final AtomicReference<Long> activeJobId = new AtomicReference<>(null);
    private final AtomicReference<String> status = new AtomicReference<>("IDLE");
    private final AtomicReference<String> pausedReason = new AtomicReference<>(null);
    private final AtomicReference<Long> pausedMilestoneId = new AtomicReference<>(null);
    private final AtomicReference<String> resumeNote = new AtomicReference<>(null);
    private final AtomicReference<String> approvalType = new AtomicReference<>(null);
    private final AtomicReference<String> approvalTarget = new AtomicReference<>(null);
    private final AtomicReference<String> approvalReason = new AtomicReference<>(null);
    private final AtomicReference<String> approvalDecision = new AtomicReference<>(null);
    private final AtomicReference<String> approvalNote = new AtomicReference<>(null);
    private final AtomicReference<String> lastLog = new AtomicReference<>("Sẵn sàng (đang tắt quyền tự làm việc)");
    private final AtomicReference<String> updatedBy = new AtomicReference<>("system");
    private final AtomicReference<Instant> updatedAt = new AtomicReference<>(Instant.now());
    private final AtomicReference<Instant> lastHeartbeatAt = new AtomicReference<>(null);
    private final AtomicReference<Instant> lastNeedWorkAlertAt = new AtomicReference<>(null);

    private final AuditLogService auditLogService;
    private final TelegramApiClient telegramApiClient;
    private final TelegramMessageFormatter formatter;
    private final CopilotProperties properties;
    private final JobWorkspaceRepository workspaceRepository;
    private final JobMilestoneRepository milestoneRepository;

    public DeliveryWorkerControlService(AuditLogService auditLogService,
                                        TelegramApiClient telegramApiClient,
                                        TelegramMessageFormatter formatter,
                                        CopilotProperties properties,
                                        JobWorkspaceRepository workspaceRepository,
                                        JobMilestoneRepository milestoneRepository) {
        this.auditLogService = auditLogService;
        this.telegramApiClient = telegramApiClient;
        this.formatter = formatter;
        this.properties = properties;
        this.workspaceRepository = workspaceRepository;
        this.milestoneRepository = milestoneRepository;
    }

    public synchronized Map<String, Object> getState() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowed", allowed.get());
        m.put("delegationMode", delegationMode.get());
        m.put("activeJobId", activeJobId.get());
        m.put("jobQueue", new ArrayList<>(jobQueue));
        m.put("status", status.get());
        m.put("pausedReason", pausedReason.get());
        m.put("pausedMilestoneId", pausedMilestoneId.get());
        m.put("resumeNote", resumeNote.get());
        m.put("approvalType", approvalType.get());
        m.put("approvalTarget", approvalTarget.get());
        m.put("approvalReason", approvalReason.get());
        m.put("approvalDecision", approvalDecision.get());
        m.put("approvalNote", approvalNote.get());
        m.put("lastLog", lastLog.get());
        m.put("updatedBy", updatedBy.get());
        m.put("updatedAt", updatedAt.get());
        m.put("lastHeartbeatAt", lastHeartbeatAt.get());
        return m;
    }

    public synchronized Map<String, Object> setPermission(boolean enable, String actor) {
        allowed.set(enable);
        if (!enable) {
            delegationMode.set("MANUAL");
            jobQueue.clear();
            status.set("IDLE");
            activeJobId.set(null);
            pausedReason.set(null);
            pausedMilestoneId.set(null);
            resumeNote.set(null);
            clearApprovalFields();
            lastLog.set("Đã thu hồi quyền nhượng quyền sử dụng máy tính");
        } else {
            lastLog.set("Đã bật quyền — chọn dự án hoặc bật Nhượng quyền tự làm lần lượt");
        }
        updatedBy.set(actor);
        updatedAt.set(Instant.now());
        auditLogService.record(actor, "DELIVERY_WORKER_PERMISSION", "WORKSPACE", "LOCAL_WORKER", "allowed=" + enable);
        return getState();
    }

    /**
     * Grants computer delegation: scans all confirmed workspaces with unfinished milestones,
     * queues them strictly sequentially (NEVER parallel), and starts the first one (or selectedJobId first).
     */
    public synchronized Map<String, Object> delegateComputer(boolean autoSequential, Long preferredJobId, String actor) {
        allowed.set(true);
        delegationMode.set(autoSequential ? "AUTO_SEQUENTIAL" : "MANUAL");
        jobQueue.clear();

        Long tenantId = TenantContext.currentTenantId();
        List<Long> unfinishedJobIds = new ArrayList<>();
        if (autoSequential) {
            List<JobWorkspaceEntity> allWs = workspaceRepository.findAllByOrderByCreatedAtDesc();
            for (JobWorkspaceEntity ws : allWs) {
                if (tenantId != null && ws.getTenantId() != null && !tenantId.equals(ws.getTenantId())) {
                    continue;
                }
                if (ws.getWorkspaceStatus() == WorkspaceStatus.COMPLETED) {
                    continue;
                }
                Long jId = ws.getJob().getId();
                List<JobMilestoneEntity> ms = milestoneRepository.findByJobIdOrderByIdAsc(jId);
                boolean hasPending = ms.isEmpty() || ms.stream().anyMatch(m -> m.getStatus() != MilestoneStatus.DONE);
                if (hasPending) {
                    unfinishedJobIds.add(jId);
                }
            }
        }

        if (preferredJobId != null) {
            unfinishedJobIds.remove(preferredJobId);
            unfinishedJobIds.add(0, preferredJobId);
        }

        boolean currentlyBusy = isBusyStatus(status.get()) && activeJobId.get() != null;
        if (currentlyBusy) {
            Long current = activeJobId.get();
            for (Long id : unfinishedJobIds) {
                if (!id.equals(current) && !jobQueue.contains(id)) {
                    jobQueue.addLast(id);
                }
            }
            lastLog.set("Đang làm tuần tự dự án #" + current + " (không chạy song song). Hàng đợi kế tiếp: " + jobQueue);
        } else if (!unfinishedJobIds.isEmpty()) {
            Long first = unfinishedJobIds.get(0);
            activeJobId.set(first);
            status.set("QUEUED");
            pausedReason.set(null);
            pausedMilestoneId.set(null);
            resumeNote.set(null);
            clearApprovalFields();
            for (int i = 1; i < unfinishedJobIds.size(); i++) {
                jobQueue.addLast(unfinishedJobIds.get(i));
            }
            lastLog.set("Đã nhận nhượng quyền (tuần tự 1 việc/lần): bắt đầu dự án #" + first
                    + (jobQueue.isEmpty() ? "" : ", kế tiếp: " + jobQueue));
        } else {
            activeJobId.set(null);
            status.set("IDLE");
            lastLog.set("Đã nhận nhượng quyền — hiện chưa có dự án nào còn đầu việc dở.");
        }

        updatedBy.set(actor);
        updatedAt.set(Instant.now());
        auditLogService.record(actor, "DELIVERY_WORKER_DELEGATE", "WORKSPACE", "LOCAL_WORKER",
                "mode=" + delegationMode.get() + ", active=" + activeJobId.get() + ", queue=" + jobQueue);

        sendTelegramDelegationSummary(activeJobId.get(), new ArrayList<>(jobQueue));
        return getState();
    }

    public synchronized boolean queueJob(Long jobId, String actor) {
        if (!allowed.get() || jobId == null) {
            return false;
        }
        // Strict non-parallel enforcement: if another job is active, enqueue instead of running in parallel
        if (isBusyStatus(status.get()) && activeJobId.get() != null && !activeJobId.get().equals(jobId)) {
            jobQueue.remove(jobId);
            jobQueue.addFirst(jobId);
            lastLog.set("Đang làm dự án #" + activeJobId.get() + " (không chạy song song) — đã xếp dự án #" + jobId + " lên vị trí kế tiếp.");
            updatedBy.set(actor);
            updatedAt.set(Instant.now());
            auditLogService.record(actor, "DELIVERY_WORKER_ENQUEUE_NEXT", "WORKSPACE", String.valueOf(jobId),
                    "active=" + activeJobId.get() + ", queue=" + jobQueue);
            return true;
        }

        jobQueue.remove(jobId);
        activeJobId.set(jobId);
        status.set("QUEUED");
        pausedReason.set(null);
        pausedMilestoneId.set(null);
        resumeNote.set(null);
        clearApprovalFields();
        lastLog.set("Đã giao dự án #" + jobId + " cho Local Delivery Worker (chạy tuần tự 1 việc)");
        updatedBy.set(actor);
        updatedAt.set(Instant.now());
        auditLogService.record(actor, "DELIVERY_WORKER_QUEUE", "WORKSPACE", String.valueOf(jobId), "status=QUEUED");
        return true;
    }

    /**
     * Called by worker after finishing the current job to pop the next sequential job (if any).
     */
    public synchronized Map<String, Object> advanceNext() {
        if (!allowed.get()) {
            activeJobId.set(null);
            status.set("IDLE");
            return getState();
        }
        Long nextId = jobQueue.pollFirst();
        if (nextId != null) {
            activeJobId.set(nextId);
            status.set("QUEUED");
            pausedReason.set(null);
            pausedMilestoneId.set(null);
            resumeNote.set(null);
            clearApprovalFields();
            lastLog.set("Hoàn tất việc trước — tự động chuyển sang dự án kế tiếp #" + nextId);
        } else {
            activeJobId.set(null);
            status.set("COMPLETED");
            lastLog.set("Đã hoàn tất toàn bộ dự án — hiện đang trống việc, cần nhận việc mới!");
            sendNeedNewWorkAlert("Bạn đã hoàn tất toàn bộ dự án trong hàng đợi và hiện đang trống việc.");
        }
        updatedAt.set(Instant.now());
        lastHeartbeatAt.set(Instant.now());
        return getState();
    }

    /**
     * Periodic check (every 2 hours, throttled to at most once every 6 hours):
     * If computer delegation is active and there are NO unfinished projects, notify user on Telegram to pick up new work.
     */
    @Scheduled(fixedDelayString = "${copilot.delivery.idle-reminder-ms:7200000}", initialDelay = 300000)
    public void checkIdleAndNotifyNeedWork() {
        if (!allowed.get() || activeJobId.get() != null) {
            return;
        }
        Instant lastAlert = lastNeedWorkAlertAt.get();
        if (lastAlert != null && Duration.between(lastAlert, Instant.now()).toHours() < 6) {
            return;
        }
        boolean hasUnfinished = workspaceRepository.findAllByOrderByCreatedAtDesc().stream()
                .filter(ws -> ws.getWorkspaceStatus() != WorkspaceStatus.COMPLETED)
                .anyMatch(ws -> {
                    List<JobMilestoneEntity> ms = milestoneRepository.findByJobIdOrderByIdAsc(ws.getJob().getId());
                    return ms.isEmpty() || ms.stream().anyMatch(m -> m.getStatus() != MilestoneStatus.DONE);
                });
        if (!hasUnfinished) {
            sendNeedNewWorkAlert("Hệ thống đang nhượng quyền nhưng hiện không còn dự án nào dở dang.");
        }
    }

    private void sendNeedNewWorkAlert(String contextLine) {
        String chatId = properties.getTelegram().getChatId();
        if (!telegramApiClient.isReady() || chatId == null || chatId.isBlank()) {
            return;
        }
        lastNeedWorkAlertAt.set(Instant.now());
        telegramApiClient.sendHtmlMessage(chatId,
                "<b>[ROXY BÁO CÁO — CẦN NHẬN VIỆC MỚI]</b>\n"
                        + "• Dạ Sếp, " + formatter.escape(contextLine) + "\n"
                        + "• Sếp dùng Chrome Extension quét vLance hoặc gõ <code>/list</code> để chọn kèo mới cho Roxy triển khai ạ!",
                null);
    }

    private boolean isBusyStatus(String st) {
        return "QUEUED".equals(st) || "RUNNING".equals(st)
                || "WAITING_APPROVAL".equals(st) || "PAUSED_FOR_HUMAN".equals(st) || "WAITING_QA".equals(st);
    }

    private void sendTelegramDelegationSummary(Long firstJobId, List<Long> queue) {
        if (firstJobId == null) {
            sendNeedNewWorkAlert("Bạn vừa bật nhượng quyền máy tính nhưng hiện chưa có dự án nào được xác nhận / còn đầu việc dở.");
            return;
        }
        String chatId = properties.getTelegram().getChatId();
        if (!telegramApiClient.isReady() || chatId == null || chatId.isBlank()) {
            return;
        }
        String body = "Bắt đầu dự án <code>#" + firstJobId + "</code>"
                + (queue.isEmpty() ? " (không còn việc nào khác trong hàng đợi)." : " → Kế tiếp lần lượt: <code>" + queue + "</code>.");
        telegramApiClient.sendHtmlMessage(chatId,
                "<b>[ROXY NHẬN NHƯỢNG QUYỀN MÁY TÍNH] Chế độ tuần tự (1 việc/lần, không song song)</b>\n• Dạ Sếp, em " + body
                        + "\n• Mọi thao tác thư mục/app em đều xin phép Sếp trước qua <code>/approve_worker</code> hoặc <code>/deny_worker</code> ạ.",
                null);
    }

    public Map<String, Object> pauseForHuman(Long jobId, Long milestoneId, String reason, String kind) {
        String safeReason = LogMasker.mask(reason == null || reason.isBlank() ? "Cần xác thực / kiểm tra từ bạn" : reason);
        String nextStatus = "QA".equalsIgnoreCase(kind) ? "WAITING_QA" : "PAUSED_FOR_HUMAN";
        if (jobId != null) {
            activeJobId.set(jobId);
        }
        pausedMilestoneId.set(milestoneId);
        pausedReason.set(safeReason);
        status.set(nextStatus);
        lastLog.set("Tạm dừng (" + nextStatus + "): " + safeReason);
        updatedAt.set(Instant.now());
        lastHeartbeatAt.set(Instant.now());
        auditLogService.record("local-worker", "DELIVERY_WORKER_PAUSE", "WORKSPACE",
                String.valueOf(activeJobId.get()), nextStatus + ": " + safeReason);

        sendTelegramAlert(nextStatus, activeJobId.get(), milestoneId, safeReason);
        return getState();
    }

    public Map<String, Object> resume(String note, String actor) {
        String safeNote = (note == null || note.isBlank()) ? null : LogMasker.mask(note.trim());
        pausedReason.set(null);
        resumeNote.set(safeNote);
        if (activeJobId.get() != null) {
            status.set("RUNNING");
            lastLog.set("Đã tiếp tục chạy dự án #" + activeJobId.get()
                    + (safeNote != null ? " (ghi chú: " + safeNote + ")" : ""));
        } else {
            status.set("IDLE");
            lastLog.set("Đã bỏ tạm dừng");
        }
        updatedBy.set(actor);
        updatedAt.set(Instant.now());
        auditLogService.record(actor, "DELIVERY_WORKER_RESUME", "WORKSPACE",
                String.valueOf(activeJobId.get()), safeNote == null ? "resumed" : "resumed: " + safeNote);
        return getState();
    }

    public Map<String, Object> requestApproval(Long jobId, Long milestoneId, String type, String target, String reason) {
        String safeType = (type == null || type.isBlank()) ? "APP_COMMAND" : type.trim().toUpperCase();
        String safeTarget = LogMasker.mask(target == null ? "" : target.trim());
        String safeReason = LogMasker.mask(reason == null || reason.isBlank() ? "Phục vụ thực thi mốc công việc" : reason.trim());
        if (jobId != null) {
            activeJobId.set(jobId);
        }
        pausedMilestoneId.set(milestoneId);
        approvalType.set(safeType);
        approvalTarget.set(safeTarget);
        approvalReason.set(safeReason);
        approvalDecision.set("PENDING");
        approvalNote.set(null);
        status.set("WAITING_APPROVAL");
        lastLog.set("Đang xin quyền (" + safeType + "): " + safeTarget);
        updatedAt.set(Instant.now());
        lastHeartbeatAt.set(Instant.now());
        auditLogService.record("local-worker", "DELIVERY_WORKER_APPROVAL_REQUEST", "WORKSPACE",
                String.valueOf(activeJobId.get()), safeType + " -> " + safeTarget);

        sendTelegramApprovalRequest(activeJobId.get(), milestoneId, safeType, safeTarget, safeReason);
        return getState();
    }

    public Map<String, Object> decideApproval(boolean approved, String note, String actor) {
        String decision = approved ? "APPROVED" : "DENIED";
        String safeNote = (note == null || note.isBlank()) ? null : LogMasker.mask(note.trim());
        approvalDecision.set(decision);
        approvalNote.set(safeNote);
        status.set(activeJobId.get() != null ? "RUNNING" : "IDLE");
        lastLog.set((approved ? "Đã ĐỒNG Ý quyền: " : "Đã TỪ CHỐI quyền (tự tìm cách khác): ")
                + (approvalTarget.get() == null ? "-" : approvalTarget.get()));
        updatedBy.set(actor);
        updatedAt.set(Instant.now());
        auditLogService.record(actor, "DELIVERY_WORKER_APPROVAL_DECISION", "WORKSPACE",
                String.valueOf(activeJobId.get()), decision + " -> " + approvalTarget.get()
                        + (safeNote != null ? " (" + safeNote + ")" : ""));
        return getState();
    }

    private void clearApprovalFields() {
        approvalType.set(null);
        approvalTarget.set(null);
        approvalReason.set(null);
        approvalDecision.set(null);
        approvalNote.set(null);
    }

    private void sendTelegramApprovalRequest(Long jobId, Long milestoneId, String type, String target, String reason) {
        String chatId = properties.getTelegram().getChatId();
        if (!telegramApiClient.isReady() || chatId == null || chatId.isBlank()) {
            return;
        }
        String label = "FOLDER_ACCESS".equals(type) ? "TRUY CẬP THƯ MỤC" : "CHẠY APP / LỆNH";
        String html = """
                <b>[ROXY XIN PHÉP SẾP] Cần Sếp duyệt trước khi thao tác</b>
                • Dự án: <code>#%s</code>%s
                • Loại: <b>%s</b>
                • Mục tiêu: <code>%s</code>
                • Lý do: %s

                Sếp duyệt giúp em trên Telegram:
                • <code>/approve_worker</code> — Đồng ý cho Roxy thực hiện
                • <code>/deny_worker [lý do]</code> — Từ chối (em sẽ KHÔNG truy cập và tự tìm hướng khác ạ)
                """.formatted(
                jobId == null ? "-" : jobId,
                milestoneId == null ? "" : " | Mốc <code>#" + milestoneId + "</code>",
                label,
                formatter.escape(target),
                formatter.escape(reason)
        );
        telegramApiClient.sendHtmlMessage(chatId, html, null);
    }

    public Map<String, Object> heartbeat(String newStatus, String logLine, boolean clearResumeNote) {
        if (newStatus != null && !newStatus.isBlank()) {
            status.set(newStatus.trim().toUpperCase());
        }
        if (logLine != null && !logLine.isBlank()) {
            lastLog.set(LogMasker.mask(logLine.trim()));
        }
        if (clearResumeNote) {
            resumeNote.set(null);
        }
        if ("COMPLETED".equalsIgnoreCase(status.get()) || "IDLE".equalsIgnoreCase(status.get())) {
            pausedReason.set(null);
            pausedMilestoneId.set(null);
        }
        lastHeartbeatAt.set(Instant.now());
        updatedAt.set(Instant.now());
        return getState();
    }

    private void sendTelegramAlert(String kind, Long jobId, Long milestoneId, String reason) {
        String chatId = properties.getTelegram().getChatId();
        if (!telegramApiClient.isReady() || chatId == null || chatId.isBlank()) {
            return;
        }
        String header = "WAITING_QA".equals(kind)
                ? "<b>[ROXY TRÌNH SẾP NGHIỆM THU] Đã hoàn tất mốc công việc</b>"
                : "<b>[ROXY BÁO SẾP] Em tạm dừng chờ Sếp xác thực</b>";
        String html = """
                %s
                • Dự án: <code>#%s</code>%s
                • Nội dung: %s

                Sau khi Sếp xử lý/kiểm tra xong, Sếp nhắn giúp em:
                • <code>/resume_worker</code> để Roxy chạy tiếp
                • <code>/resume_worker &lt;yêu cầu sửa&gt;</code> nếu Sếp cần em sửa lại ạ
                """.formatted(
                header,
                jobId == null ? "-" : jobId,
                milestoneId == null ? "" : " | Mốc <code>#" + milestoneId + "</code>",
                formatter.escape(reason)
        );
        telegramApiClient.sendHtmlMessage(chatId, html, null);
    }
}
