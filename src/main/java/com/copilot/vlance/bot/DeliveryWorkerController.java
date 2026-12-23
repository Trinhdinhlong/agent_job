package com.copilot.vlance.bot;

import com.copilot.vlance.config.AdminAuthFilter;
import com.copilot.vlance.service.DeliveryWorkerControlService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * REST endpoints coordinating the sandboxed Local Delivery Worker (`local-delivery-worker/`).
 */
@RestController
@RequestMapping("/api/admin/delivery-worker")
public class DeliveryWorkerController {

    private final DeliveryWorkerControlService controlService;

    public DeliveryWorkerController(DeliveryWorkerControlService controlService) {
        this.controlService = controlService;
    }

    @GetMapping("/state")
    public ResponseEntity<Map<String, Object>> getState() {
        return ResponseEntity.ok(controlService.getState());
    }

    @PostMapping("/permission")
    public ResponseEntity<Map<String, Object>> setPermission(@RequestBody Map<String, Object> body,
                                                             HttpServletRequest request) {
        boolean allowed = Boolean.TRUE.equals(body.get("allowed"));
        String actor = resolveActor(request);
        return ResponseEntity.ok(controlService.setPermission(allowed, actor));
    }

    @PostMapping("/delegate")
    public ResponseEntity<Map<String, Object>> delegateComputer(@RequestBody(required = false) Map<String, Object> body,
                                                                HttpServletRequest request) {
        boolean autoSequential = body == null || !Boolean.FALSE.equals(body.get("autoSequential"));
        Long preferredJobId = (body == null || body.get("preferredJobId") == null)
                ? null
                : Long.valueOf(String.valueOf(body.get("preferredJobId")));
        return ResponseEntity.ok(controlService.delegateComputer(autoSequential, preferredJobId, resolveActor(request)));
    }

    @PostMapping("/next")
    public ResponseEntity<Map<String, Object>> advanceNext() {
        return ResponseEntity.ok(controlService.advanceNext());
    }

    @PostMapping("/run/{jobId}")
    public ResponseEntity<Map<String, Object>> queueJob(@PathVariable Long jobId,
                                                        HttpServletRequest request) {
        String actor = resolveActor(request);
        boolean ok = controlService.queueJob(jobId, actor);
        if (!ok) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Hãy bật công tắc 'Cho phép Agent tự làm việc trong thư mục dự án' trước khi chạy."
            ));
        }
        return ResponseEntity.ok(controlService.getState());
    }

    @PostMapping("/pause")
    public ResponseEntity<Map<String, Object>> pauseForHuman(@RequestBody Map<String, Object> body) {
        Long jobId = body.get("jobId") == null ? null : Long.valueOf(String.valueOf(body.get("jobId")));
        Long milestoneId = body.get("milestoneId") == null ? null : Long.valueOf(String.valueOf(body.get("milestoneId")));
        String reason = body.get("reason") == null ? null : String.valueOf(body.get("reason"));
        String kind = body.get("kind") == null ? "HUMAN" : String.valueOf(body.get("kind"));
        return ResponseEntity.ok(controlService.pauseForHuman(jobId, milestoneId, reason, kind));
    }

    @PostMapping("/resume")
    public ResponseEntity<Map<String, Object>> resume(@RequestBody(required = false) Map<String, Object> body,
                                                      HttpServletRequest request) {
        String note = body == null || body.get("note") == null ? null : String.valueOf(body.get("note"));
        return ResponseEntity.ok(controlService.resume(note, resolveActor(request)));
    }

    @PostMapping("/request-approval")
    public ResponseEntity<Map<String, Object>> requestApproval(@RequestBody Map<String, Object> body) {
        Long jobId = body.get("jobId") == null ? null : Long.valueOf(String.valueOf(body.get("jobId")));
        Long milestoneId = body.get("milestoneId") == null ? null : Long.valueOf(String.valueOf(body.get("milestoneId")));
        String type = body.get("type") == null ? "APP_COMMAND" : String.valueOf(body.get("type"));
        String target = body.get("target") == null ? "" : String.valueOf(body.get("target"));
        String reason = body.get("reason") == null ? "" : String.valueOf(body.get("reason"));
        return ResponseEntity.ok(controlService.requestApproval(jobId, milestoneId, type, target, reason));
    }

    @PostMapping("/approval-decision")
    public ResponseEntity<Map<String, Object>> decideApproval(@RequestBody Map<String, Object> body,
                                                              HttpServletRequest request) {
        boolean approved = "APPROVED".equalsIgnoreCase(String.valueOf(body.get("decision")))
                || Boolean.TRUE.equals(body.get("approved"));
        String note = body.get("note") == null ? null : String.valueOf(body.get("note"));
        return ResponseEntity.ok(controlService.decideApproval(approved, note, resolveActor(request)));
    }

    @PostMapping("/heartbeat")
    public ResponseEntity<Map<String, Object>> heartbeat(@RequestBody Map<String, Object> body) {
        String status = body.get("status") == null ? null : String.valueOf(body.get("status"));
        String logLine = body.get("log") == null ? null : String.valueOf(body.get("log"));
        boolean clearResume = Boolean.TRUE.equals(body.get("clearResumeNote"));
        return ResponseEntity.ok(controlService.heartbeat(status, logLine, clearResume));
    }

    private String resolveActor(HttpServletRequest request) {
        Object attr = request.getAttribute(AdminAuthFilter.ATTR_ADMIN_ACTOR);
        return attr == null ? "admin" : String.valueOf(attr);
    }
}
