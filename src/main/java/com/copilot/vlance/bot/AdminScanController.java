package com.copilot.vlance.bot;

import com.copilot.vlance.config.AdminAuthFilter;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.scheduler.JobScanScheduler;
import com.copilot.vlance.scheduler.PolicyDigestScheduler;
import com.copilot.vlance.service.AgentChatService;
import com.copilot.vlance.service.AuditLogService;
import com.copilot.vlance.service.JobDto;
import com.copilot.vlance.service.JobPipelineService;
import com.copilot.vlance.service.JobWorkflowService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Admin endpoints to trigger scans, import jobs from the Scoped Local Browser Agent,
 * notify the human operator via Telegram when manual verification is required,
 * and run the weekly policy digest on demand.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminScanController {

    private static final int MAX_IMPORT_BATCH = 50;

    private final AtomicBoolean browserAgentAllowed = new AtomicBoolean(false);
    private final AtomicBoolean browserScanRequested = new AtomicBoolean(false);
    private final AtomicReference<String> browserLastStatus = new AtomicReference<>("Sẵn sàng");
    private final AtomicReference<String> browserPermUpdatedBy = new AtomicReference<>("system");
    private final AtomicReference<Instant> browserPermUpdatedAt = new AtomicReference<>(Instant.now());

    private final JobScanScheduler jobScanScheduler;
    private final PolicyDigestScheduler policyDigestScheduler;
    private final JobWorkflowService jobWorkflowService;
    private final AuditLogService auditLogService;
    private final TelegramApiClient telegramApiClient;
    private final AgentChatService agentChatService;
    private final CopilotProperties properties;

    public AdminScanController(JobScanScheduler jobScanScheduler,
                               PolicyDigestScheduler policyDigestScheduler,
                               JobWorkflowService jobWorkflowService,
                               AuditLogService auditLogService,
                               TelegramApiClient telegramApiClient,
                               AgentChatService agentChatService,
                               CopilotProperties properties) {
        this.jobScanScheduler = jobScanScheduler;
        this.policyDigestScheduler = policyDigestScheduler;
        this.jobWorkflowService = jobWorkflowService;
        this.auditLogService = auditLogService;
        this.telegramApiClient = telegramApiClient;
        this.agentChatService = agentChatService;
        this.properties = properties;
    }

    @PostMapping("/scan-now")
    public ResponseEntity<?> scanNow(@RequestParam(value = "source", required = false) JobSource source,
                                     HttpServletRequest request) {
        String actor = resolveActor(request);
        try {
            JobPipelineService.ScanReport report = jobScanScheduler.scanNow(source);
            auditLogService.record(actor, "MANUAL_SCAN", "COLLECTOR", source == null ? "ALL" : source.name(),
                    "fetched=" + report.totalFetched() + ", deduped=" + report.totalSkippedDuplicate()
                            + ", filtered=" + report.totalFilteredOut() + ", notified=" + report.totalNotified());
            return ResponseEntity.ok(report);
        } catch (IllegalStateException busy) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", busy.getMessage()));
        }
    }

    @PostMapping("/jobs/import")
    public ResponseEntity<?> importJobsFromBrowserAgent(@RequestBody List<@Valid JobDto> jobs,
                                                        HttpServletRequest request) {
        if (jobs == null || jobs.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Danh sách job không được rỗng"));
        }
        if (jobs.size() > MAX_IMPORT_BATCH) {
            return ResponseEntity.badRequest().body(Map.of("error", "Tối đa " + MAX_IMPORT_BATCH + " job mỗi lần import"));
        }

        int received = jobs.size();
        int duplicate = 0;
        int filteredOut = 0;
        int scored = 0;
        int drafted = 0;
        int notified = 0;

        for (JobDto dto : jobs) {
            if (dto == null || dto.source() == null || dto.externalId() == null || dto.externalId().isBlank()
                    || dto.title() == null || dto.title().isBlank() || dto.url() == null || dto.url().isBlank()) {
                continue;
            }
            // Strict allowlist for vLance: real job detail URLs always use /du-an/ or /viec-lam/
            if (dto.source() == JobSource.VLANCE
                    && (!(dto.url().contains("/du-an/") || dto.url().contains("/viec-lam/"))
                    || dto.url().contains("/viec-lam-freelance")
                    || dto.title().matches(".*\\(\\d+\\)\\s*$"))) {
                filteredOut++;
                continue;
            }
            var res = jobWorkflowService.processJob(dto);
            if (res.deduplicated()) {
                duplicate++;
            } else {
                if (res.filteredOut()) filteredOut++;
                if (res.scored()) scored++;
                if (res.drafted()) drafted++;
                if (res.telegramNotified()) notified++;
            }
        }

        String actor = resolveActor(request);
        auditLogService.record(actor, "LOCAL_BROWSER_IMPORT", "COLLECTOR", "LOCAL_BROWSER",
                String.format("received=%d, duplicate=%d, filteredOut=%d, scored=%d, drafted=%d, notified=%d",
                        received, duplicate, filteredOut, scored, drafted, notified));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("received", received);
        summary.put("skippedDuplicate", duplicate);
        summary.put("filteredOut", filteredOut);
        summary.put("scored", scored);
        summary.put("drafted", drafted);
        summary.put("notified", notified);
        return ResponseEntity.ok(summary);
    }

    @PostMapping("/ops/notify-human")
    public ResponseEntity<Map<String, Object>> notifyHuman(@RequestBody Map<String, String> body,
                                                           HttpServletRequest request) {
        String message = body == null ? "" : body.getOrDefault("message", "").trim();
        if (message.isBlank()) {
            message = "Trình duyệt cần bạn xác minh thủ công trên màn hình máy tính trước khi tiếp tục.";
        }
        String chatId = properties.getTelegram().getChatId();
        boolean telegramSent = false;
        if (telegramApiClient.isReady() && chatId != null && !chatId.isBlank() && !"0".equals(chatId.trim())) {
            String safeHtml = message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            Optional<Long> msgId = telegramApiClient.sendHtmlMessage(chatId, safeHtml, null);
            telegramSent = msgId.isPresent();
        }
        agentChatService.recordMessage("TELEGRAM", "AGENT", message, null);
        auditLogService.record(resolveActor(request), "HUMAN_VERIFICATION_REQUIRED", "COLLECTOR", "LOCAL_BROWSER",
                "telegramSent=" + telegramSent);

        return ResponseEntity.ok(Map.of("telegramSent", telegramSent, "loggedToWebChat", true));
    }

    @org.springframework.web.bind.annotation.GetMapping("/browser-agent/permission")
    public Map<String, Object> getBrowserAgentPermission() {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("allowed", browserAgentAllowed.get());
        res.put("scanRequested", browserScanRequested.get());
        res.put("lastStatus", browserLastStatus.get());
        res.put("updatedBy", browserPermUpdatedBy.get());
        res.put("updatedAt", browserPermUpdatedAt.get());
        return res;
    }

    @PostMapping("/browser-agent/permission")
    public Map<String, Object> setBrowserAgentPermission(@RequestBody Map<String, Object> body,
                                                         HttpServletRequest request) {
        boolean allowed = body != null && Boolean.TRUE.equals(body.get("allowed"));
        String actor = resolveActor(request);
        browserAgentAllowed.set(allowed);
        if (!allowed) {
            browserScanRequested.set(false);
            browserLastStatus.set("Đã tắt quyền tự thao tác");
        } else {
            browserLastStatus.set("Đã cấp quyền — chờ bấm Quét vLance");
        }
        browserPermUpdatedBy.set(actor);
        browserPermUpdatedAt.set(Instant.now());
        auditLogService.record(actor, "BROWSER_AGENT_PERMISSION", "COLLECTOR", "LOCAL_BROWSER",
                "allowed=" + allowed);
        return getBrowserAgentPermission();
    }

    @PostMapping("/browser-agent/trigger")
    public ResponseEntity<Map<String, Object>> triggerBrowserScan(HttpServletRequest request) {
        if (!browserAgentAllowed.get()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Hãy bật nút 'Tự thao tác trình duyệt' trước khi bấm Quét vLance."));
        }
        String actor = resolveActor(request);
        browserScanRequested.set(true);
        browserLastStatus.set("Đã gửi lệnh quét vLance — đang chờ Local Browser Agent chạy...");
        browserPermUpdatedBy.set(actor);
        browserPermUpdatedAt.set(Instant.now());
        auditLogService.record(actor, "BROWSER_AGENT_TRIGGER", "COLLECTOR", "LOCAL_BROWSER", "scanRequested=true");
        return ResponseEntity.ok(getBrowserAgentPermission());
    }

    @PostMapping("/browser-agent/ack")
    public Map<String, Object> ackBrowserScan(@RequestBody(required = false) Map<String, String> body) {
        browserScanRequested.set(false);
        String status = body == null ? "Hoàn tất lượt quét vLance" : body.getOrDefault("status", "Hoàn tất lượt quét vLance");
        browserLastStatus.set(status);
        browserPermUpdatedAt.set(Instant.now());
        return getBrowserAgentPermission();
    }

    @PostMapping("/digest-now")
    public PolicyDigestScheduler.WeeklyDigestReport digestNow(HttpServletRequest request) {
        String actor = resolveActor(request);
        PolicyDigestScheduler.WeeklyDigestReport report = policyDigestScheduler.generateAndSendDigest();
        auditLogService.record(actor, "MANUAL_DIGEST", "POLICY", "weekly-digest",
                "suggestions=" + report.suggestedBlacklistKeywords().size());
        return report;
    }

    private String resolveActor(HttpServletRequest request) {
        Object attr = request.getAttribute(AdminAuthFilter.ATTR_ADMIN_ACTOR);
        return attr == null ? "admin" : attr.toString();
    }
}
