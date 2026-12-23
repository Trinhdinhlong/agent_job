package com.copilot.vlance.bot;

import com.copilot.vlance.repository.AuditLogRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class JobImportEndpointTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private String basicAuth() {
        return "Basic " + Base64.getEncoder().encodeToString("admin:changeme".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void importJobsFromLocalBrowserAgent_scoresAndDeduplicatesAndAudits() throws Exception {
        String payload = """
                [
                  {
                    "source": "VLANCE",
                    "externalId": "vlance:browser-test-99001",
                    "title": "Xây dựng API Java Spring Boot & MySQL quản lý đơn hàng",
                    "url": "https://www.vlance.vn/du-an/api-java-spring-boot-99001",
                    "description": "Cần lập trình viên Java Spring Boot, Spring Data JPA, JWT, MySQL và Docker để xây REST API quản lý đơn hàng và tích hợp webhook.",
                    "currency": "VND",
                    "budgetRaw": "5.000.000 - 8.000.000 VNĐ",
                    "budgetMin": 5000000,
                    "language": "vi",
                    "skills": ["Java", "Spring Boot", "MySQL", "Docker"]
                  }
                ]
                """;

        // 1st import: scored & drafted
        mockMvc.perform(post("/api/admin/jobs/import")
                        .header("Authorization", basicAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(1))
                .andExpect(jsonPath("$.skippedDuplicate").value(0))
                .andExpect(jsonPath("$.scored").value(1));

        // 2nd import: deduped immediately
        mockMvc.perform(post("/api/admin/jobs/import")
                        .header("Authorization", basicAuth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skippedDuplicate").value(1));

        assertTrue(auditLogRepository.findAll().stream()
                .anyMatch(a -> "LOCAL_BROWSER_IMPORT".equals(a.getAction())));
    }
}
