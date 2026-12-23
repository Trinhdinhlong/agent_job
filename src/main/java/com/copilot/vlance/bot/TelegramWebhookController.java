package com.copilot.vlance.bot;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.ProposalDraft;
import com.copilot.vlance.domain.ScanLog;
import com.copilot.vlance.service.JobManagementService;
import com.copilot.vlance.service.JobPipelineService;
import com.copilot.vlance.service.ReplyAssistService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class TelegramWebhookController {

    private final TelegramUpdateHandler updateHandler;
    private final JobPipelineService pipelineService;
    private final JobManagementService managementService;
    private final ReplyAssistService replyAssistService;
    private final CopilotProperties properties;

    public TelegramWebhookController(TelegramUpdateHandler updateHandler,
                                     JobPipelineService pipelineService,
                                     JobManagementService managementService,
                                     ReplyAssistService replyAssistService,
                                     CopilotProperties properties) {
        this.updateHandler = updateHandler;
        this.pipelineService = pipelineService;
        this.managementService = managementService;
        this.replyAssistService = replyAssistService;
        this.properties = properties;
    }

    @PostMapping("/telegram/webhook")
    public ResponseEntity<Map<String, String>> onTelegramWebhook(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secretHeader,
            @RequestBody JsonNode update) {

        String expectedSecret = properties.getTelegram().getWebhookSecret();
        if (expectedSecret != null && !expectedSecret.isBlank() && !expectedSecret.equals(secretHeader)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Invalid webhook secret"));
        }

        updateHandler.handleUpdate(update);
        return ResponseEntity.ok(Map.of("status", "ok"));
    }

    @GetMapping("/jobs")
    public List<JobEntity> listRecentJobs() {
        return managementService.getRecentJobs();
    }

    @GetMapping("/jobs/recommended")
    public List<JobEntity> listRecommendedJobs() {
        return managementService.getTopRecommendedJobs();
    }

    @GetMapping("/jobs/{id}")
    public ResponseEntity<JobEntity> getJob(@PathVariable Long id) {
        return managementService.getJobById(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/jobs/scan")
    public ScanLog triggerManualScan() {
        return pipelineService.runScanPipeline();
    }

    @PostMapping("/jobs/{id}/status")
    public ResponseEntity<JobEntity> updateJobStatus(@PathVariable Long id,
                                                     @RequestBody StatusUpdateRequest request) {
        try {
            return ResponseEntity.ok(managementService.updateStatus(id, request.status(), request.feedback()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/jobs/{id}/redraft")
    public ResponseEntity<ProposalDraft> redraftProposal(@PathVariable Long id,
                                                         @RequestBody(required = false) RedraftRequest request) {
        try {
            String instruction = request == null ? null : request.instruction();
            return ResponseEntity.ok(managementService.redraftProposal(id, instruction));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/reply/analyze")
    public ReplyAssistService.GuardedReplyResult analyzeReply(@RequestBody ReplyRequest request) {
        return replyAssistService.assistReply(request.clientMessage());
    }

    @GetMapping("/jobs/{id}/drafts")
    public List<ProposalDraft> listDrafts(@PathVariable Long id) {
        return managementService.getDraftHistory(id);
    }

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return managementService.getDashboardStats();
    }

    @GetMapping("/scans")
    public List<ScanLog> recentScans() {
        return managementService.getRecentScans();
    }

    public record StatusUpdateRequest(JobStatus status, String feedback) {
    }

    public record RedraftRequest(String instruction) {
    }

    public record ReplyRequest(String clientMessage) {
    }
}
