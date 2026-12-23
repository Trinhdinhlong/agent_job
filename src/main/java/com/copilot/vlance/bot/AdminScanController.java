package com.copilot.vlance.bot;

import com.copilot.vlance.config.AdminAuthFilter;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.scheduler.JobScanScheduler;
import com.copilot.vlance.scheduler.PolicyDigestScheduler;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin endpoints to trigger scans, import jobs from the Scoped Local Browser Agent,
 * and run the weekly policy digest on demand.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminScanController {

    private static final int MAX_IMPORT_BATCH = 50;

    private final JobScanScheduler jobScanScheduler;
    private final PolicyDigestScheduler policyDigestScheduler;
    private final JobWorkflowService jobWorkflowService;
    private final AuditLogService auditLogService;

    public AdminScanController(JobScanScheduler jobScanScheduler,
                               PolicyDigestScheduler policyDigestScheduler,
                               JobWorkflowService jobWorkflowService,
                               AuditLogService auditLogService) {
        this.jobScanScheduler = jobScanScheduler;
        this.policyDigestScheduler = policyDigestScheduler;
        this.jobWorkflowService = jobWorkflowService;
        this.auditLogService = auditLogService;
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
