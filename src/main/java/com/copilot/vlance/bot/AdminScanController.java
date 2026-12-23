package com.copilot.vlance.bot;

import com.copilot.vlance.config.AdminAuthFilter;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.scheduler.JobScanScheduler;
import com.copilot.vlance.scheduler.PolicyDigestScheduler;
import com.copilot.vlance.service.AuditLogService;
import com.copilot.vlance.service.JobPipelineService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Admin endpoints to trigger scans and weekly policy digest immediately on demand.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminScanController {

    private final JobScanScheduler jobScanScheduler;
    private final PolicyDigestScheduler policyDigestScheduler;
    private final AuditLogService auditLogService;

    public AdminScanController(JobScanScheduler jobScanScheduler,
                               PolicyDigestScheduler policyDigestScheduler,
                               AuditLogService auditLogService) {
        this.jobScanScheduler = jobScanScheduler;
        this.policyDigestScheduler = policyDigestScheduler;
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
