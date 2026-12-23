package com.copilot.vlance.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class AgentChatServiceTest {

    @Autowired
    private AgentChatService chatService;

    @Test
    void helpKpiAndNaturalConversation_workProperly() {
        var help = chatService.handleWebMessage("/help", "admin");
        assertEquals("WEB", help.userMessage().getChannel());
        assertEquals("USER", help.userMessage().getSender());
        assertEquals("AGENT", help.agentMessage().getSender());
        assertTrue(help.agentMessage().getContent().contains("/kpi"));

        var kpi = chatService.handleWebMessage("/kpi", "admin");
        assertTrue(kpi.agentMessage().getContent().contains("Chỉ số 7 ngày"));

        var greeting = chatService.handleWebMessage("Bạn có thể làm gì", "admin");
        assertTrue(greeting.agentMessage().getContent().contains("Trợ lý Freelance"));
        assertFalse(greeting.agentMessage().getContent().contains("CLARIFICATION"));

        var history = chatService.listRecentMessages(20);
        assertTrue(history.size() >= 6);
    }

    @Test
    void telegramStatus_neverExposesRawToken() {
        var status = chatService.getTelegramStatus();
        assertTrue(status.containsKey("connected"));
        assertTrue(status.containsKey("botConfigured"));
        assertFalse(status.containsKey("botToken"));
    }
}
