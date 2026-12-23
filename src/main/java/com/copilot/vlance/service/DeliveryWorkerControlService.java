package com.copilot.vlance.service;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.bot.TelegramMessageFormatter;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.LogMasker;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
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
    private final AtomicReference<Long> activeJobId = new AtomicReference<>(null);
    private final AtomicReference<String> status = new AtomicReference<>("IDLE");
    private final AtomicReference<String> pausedReason = new AtomicReference<>(null);
    private final AtomicReference<Long> pausedMilestoneId = new AtomicReference<>(null);
    private final AtomicReference<String> resumeNote = new AtomicReference<>(null);
    private final AtomicReference<String> lastLog = new AtomicReference<>("Sẵn sàng (đang tắt quyền tự làm việc)");
    private final AtomicReference<String> updatedBy = new AtomicReference<>("system");
    private final AtomicReference<Instant> updatedAt = new AtomicReference<>(Instant.now());
    private final AtomicReference<Instant> lastHeartbeatAt = new AtomicReference<>(null);

    private final AuditLogService auditLogService;
    private final TelegramApiClient telegramApiClient;
    private final TelegramMessageFormatter formatter;
    private final CopilotProperties properties;

    public DeliveryWorkerControlService(AuditLogService auditLogService,
                                        TelegramApiClient telegramApiClient,
                                        TelegramMessageFormatter formatter,
                                        CopilotProperties properties) {
        this.auditLogService = auditLogService;
        this.telegramApiClient = telegramApiClient;
        this.formatter = formatter;
        this.properties = properties;
    }

    public Map<String, Object> getState() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowed", allowed.get());
        m.put("activeJobId", activeJobId.get());
        m.put("status", status.get());
        m.put("pausedReason", pausedReason.get());
        m.put("pausedMilestoneId", pausedMilestoneId.get());
        m.put("resumeNote", resumeNote.get());
        m.put("lastLog", lastLog.get());
        m.put("updatedBy", updatedBy.get());
        m.put("updatedAt", updatedAt.get());
        m.put("lastHeartbeatAt", lastHeartbeatAt.get());
        return m;
    }

    public Map<String, Object> setPermission(boolean enable, String actor) {
        allowed.set(enable);
        if (!enable) {
            status.set("IDLE");
            activeJobId.set(null);
            pausedReason.set(null);
            pausedMilestoneId.set(null);
            resumeNote.set(null);
            lastLog.set("Đã tắt quyền Agent tự làm việc trên máy");
        } else {
            lastLog.set("Đã cấp quyền Sandbox (workspaces/) — chờ bạn chọn dự án để Agent chạy");
        }
        updatedBy.set(actor);
        updatedAt.set(Instant.now());
        auditLogService.record(actor, "DELIVERY_WORKER_PERMISSION", "WORKSPACE", "LOCAL_WORKER", "allowed=" + enable);
        return getState();
    }

    public boolean queueJob(Long jobId, String actor) {
        if (!allowed.get() || jobId == null) {
            return false;
        }
        activeJobId.set(jobId);
        status.set("QUEUED");
        pausedReason.set(null);
        pausedMilestoneId.set(null);
        resumeNote.set(null);
        lastLog.set("Đã giao dự án #" + jobId + " cho Local Delivery Worker");
        updatedBy.set(actor);
        updatedAt.set(Instant.now());
        auditLogService.record(actor, "DELIVERY_WORKER_QUEUE", "WORKSPACE", String.valueOf(jobId), "status=QUEUED");
        return true;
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
                ? "<b>[NGHIỆM THU MỐC] Agent đã hoàn tất mốc công việc</b>"
                : "<b>[CẦN CON NGƯỜI] Agent tạm dừng chờ bạn xác thực</b>";
        String html = """
                %s
                • Dự án: <code>#%s</code>%s
                • Nội dung: %s

                Sau khi xử lý/kiểm tra xong, hãy nhắn:
                • <code>/resume_worker</code> để Agent chạy tiếp
                • <code>/resume_worker &lt;yêu cầu sửa&gt;</code> nếu cần Agent sửa lại
                """.formatted(
                header,
                jobId == null ? "-" : jobId,
                milestoneId == null ? "" : " | Mốc <code>#" + milestoneId + "</code>",
                formatter.escape(reason)
        );
        telegramApiClient.sendHtmlMessage(chatId, html, null);
    }
}
