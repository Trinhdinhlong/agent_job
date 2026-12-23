package com.copilot.vlance.bot;

import com.copilot.vlance.config.AdminAuthFilter;
import com.copilot.vlance.domain.AgentMessageEntity;
import com.copilot.vlance.domain.TelegramLinkEntity;
import com.copilot.vlance.service.AgentChatService;
import com.copilot.vlance.service.MultiAgentOrchestratorService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/chat")
public class AgentChatController {

    private final AgentChatService chatService;
    private final MultiAgentOrchestratorService orchestratorService;

    public AgentChatController(AgentChatService chatService,
                               MultiAgentOrchestratorService orchestratorService) {
        this.chatService = chatService;
        this.orchestratorService = orchestratorService;
    }

    @GetMapping("/org")
    public Map<String, Object> organization() {
        return orchestratorService.getOrganizationStructure();
    }

    @GetMapping("/room-messages")
    public List<Map<String, Object>> listRoomMessages(
            @RequestParam(defaultValue = "FREELANCE") String department,
            @RequestParam(defaultValue = "ROOM") String agentCode) {
        return orchestratorService.listRoomMessages(department, agentCode);
    }

    @PostMapping("/room-send")
    public ResponseEntity<List<Map<String, Object>>> sendRoomMessage(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        String department = body == null || body.get("department") == null ? "FREELANCE" : String.valueOf(body.get("department"));
        String agentCode = body == null || body.get("agentCode") == null ? "ROOM" : String.valueOf(body.get("agentCode"));
        String message = body == null || body.get("message") == null ? "" : String.valueOf(body.get("message"));
        boolean mirror = body != null && Boolean.TRUE.equals(body.get("mirrorToGroup"));
        String actor = (String) request.getAttribute(AdminAuthFilter.ATTR_ADMIN_ACTOR);
        String topJobs = "FREELANCE".equalsIgnoreCase(department) ? chatService.getTopJobsSummaryText() : null;
        return ResponseEntity.ok(orchestratorService.sendToRoomOrAgent(
                department, agentCode, message, actor == null ? "admin" : actor, topJobs, mirror));
    }

    @GetMapping("/messages")
    public List<AgentMessageEntity> listMessages(@RequestParam(defaultValue = "80") int limit) {
        return chatService.listRecentMessages(limit);
    }

    @PostMapping("/send")
    public ResponseEntity<AgentChatService.ChatExchange> sendMessage(
            @RequestBody Map<String, String> body,
            HttpServletRequest request) {
        String message = body == null ? "" : body.getOrDefault("message", "");
        String actor = (String) request.getAttribute(AdminAuthFilter.ATTR_ADMIN_ACTOR);
        return ResponseEntity.ok(chatService.handleWebMessage(message, actor == null ? "admin" : actor));
    }

    @GetMapping("/telegram-status")
    public Map<String, Object> telegramStatus() {
        return chatService.getTelegramStatus();
    }

    @PostMapping("/telegram-otp")
    public Map<String, Object> generateTelegramOtp(HttpServletRequest request) {
        String actor = (String) request.getAttribute(AdminAuthFilter.ATTR_ADMIN_ACTOR);
        TelegramLinkEntity link = chatService.generateTelegramOtp(actor == null ? "admin" : actor);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("otp", link.getOtpToken());
        resp.put("command", "/link " + link.getOtpToken());
        resp.put("expiresAt", link.getExpiresAt());
        return resp;
    }
}
