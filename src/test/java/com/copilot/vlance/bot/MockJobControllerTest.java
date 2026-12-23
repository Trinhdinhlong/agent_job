package com.copilot.vlance.bot;

import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.repository.JobRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "copilot.scheduler-enabled=false",
        "copilot.telegram.enabled=false",
        "copilot.llm.provider=mock"
})
class MockJobControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TelegramUpdateHandler telegramUpdateHandler;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void mockJobEndpoint_runsFullWorkflowAndDeduplicatesSecondCall() throws Exception {
        String payload = """
                {
                  "source": "FREELANCER",
                  "externalId": "mock-fl-1001",
                  "title": "Build Java Spring Boot REST API with JWT, MySQL and Docker",
                  "url": "https://www.vn.freelancer.com/projects/java/mock-fl-1001",
                  "description": "Need an experienced Java 21 Spring Boot developer to build REST APIs with Spring Data JPA, JWT auth, MySQL and Docker.",
                  "currency": "USD",
                  "budgetRaw": "$250 USD",
                  "budgetMin": 250,
                  "language": "en",
                  "skills": ["Java", "Spring Boot", "MySQL", "Docker"]
                }
                """;

        // 1st call: full workflow -> RuleBasedFilter -> JobScoringService -> ProposalDraftService (>=75) -> ContactGuardRegex -> DB
        mockMvc.perform(post("/api/test/mock-job")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deduplicated").value(false))
                .andExpect(jsonPath("$.filteredOut").value(false))
                .andExpect(jsonPath("$.scored").value(true))
                .andExpect(jsonPath("$.drafted").value(true))
                .andExpect(jsonPath("$.guardrailPassed").value(true))
                .andExpect(jsonPath("$.job.budgetNormalizedVnd").value(6375000))
                .andExpect(jsonPath("$.job.totalScore").isNumber())
                .andExpect(jsonPath("$.job.proposalDraft").isNotEmpty());

        // 2nd call with same (source, externalId): deduplicated
        mockMvc.perform(post("/api/test/mock-job")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deduplicated").value(true));

        // Verify Telegram inline callback updates status & user_feedback = "PRICE_LOW"
        JobEntity saved = jobRepository.findBySourceAndExternalId(
                com.copilot.vlance.domain.JobSource.FREELANCER, "mock-fl-1001").orElseThrow();
        String callbackUpdate = """
                {
                  "callback_query": {
                    "id": "cb-1",
                    "data": "REJECT_PRICE_LOW:%d",
                    "message": { "chat": { "id": "123456" } }
                  }
                }
                """.formatted(saved.getId());

        telegramUpdateHandler.handleUpdate(objectMapper.readTree(callbackUpdate));

        JobEntity updated = jobRepository.findById(saved.getId()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(JobStatus.REJECTED);
        assertThat(updated.getUserFeedback()).isEqualTo("PRICE_LOW");
    }
}
