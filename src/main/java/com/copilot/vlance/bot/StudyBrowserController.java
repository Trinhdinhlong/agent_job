package com.copilot.vlance.bot;

import com.copilot.vlance.config.AdminAuthFilter;
import com.copilot.vlance.service.WebLearningService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST endpoints coordinating the Scoped Study Browser (`local-browser-agent/study-browser.mjs`).
 */
@RestController
@RequestMapping("/api/admin/study-browser")
public class StudyBrowserController {

    private final WebLearningService webLearningService;

    public StudyBrowserController(WebLearningService webLearningService) {
        this.webLearningService = webLearningService;
    }

    @GetMapping("/state")
    public ResponseEntity<Map<String, Object>> state() {
        return ResponseEntity.ok(webLearningService.getStudyBrowserState());
    }

    @PostMapping("/permission")
    public ResponseEntity<Map<String, Object>> permission(@RequestBody Map<String, Object> body,
                                                          HttpServletRequest request) {
        boolean allowed = Boolean.TRUE.equals(body.get("allowed"));
        return ResponseEntity.ok(webLearningService.setStudyBrowserPermission(allowed, resolveActor(request)));
    }

    @PostMapping("/queue")
    public ResponseEntity<Map<String, Object>> queue(@RequestBody Map<String, Object> body,
                                                     HttpServletRequest request) {
        String department = body.get("department") == null ? "FREELANCE" : String.valueOf(body.get("department"));
        String agentCode = body.get("agentCode") == null ? null : String.valueOf(body.get("agentCode"));
        String topicOrUrl = body.get("topicOrUrl") == null ? "" : String.valueOf(body.get("topicOrUrl"));
        boolean ok = webLearningService.queueStudyBrowserTask(department, agentCode, topicOrUrl, resolveActor(request));
        if (!ok) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Hãy bật nhượng quyền Trình duyệt tự học (/study_on) trước khi giao chủ đề."
            ));
        }
        return ResponseEntity.ok(webLearningService.getStudyBrowserState());
    }

    @PostMapping("/ingest")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> ingest(@RequestBody Map<String, Object> body,
                                                      HttpServletRequest request) {
        String department = body.get("department") == null ? "FREELANCE" : String.valueOf(body.get("department"));
        String agentCode = body.get("agentCode") == null ? null : String.valueOf(body.get("agentCode"));
        String topic = body.get("topic") == null ? "" : String.valueOf(body.get("topic"));
        List<Map<String, String>> pages = (List<Map<String, String>>) body.get("pages");
        return ResponseEntity.ok(webLearningService.ingestBrowserStudyResult(
                department, agentCode, topic, pages, resolveActor(request)));
    }

    private String resolveActor(HttpServletRequest request) {
        Object attr = request.getAttribute(AdminAuthFilter.ATTR_ADMIN_ACTOR);
        return attr == null ? "admin" : String.valueOf(attr);
    }
}
