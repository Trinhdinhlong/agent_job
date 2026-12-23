package com.copilot.vlance;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.bot.TelegramUpdateHandler;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.PrecisionRating;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:p2_ops_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "copilot.scheduler-enabled=false",
        "copilot.llm.provider=mock",
        "copilot.telegram.enabled=true",
        "copilot.telegram.chat-id=555000111",
        "copilot.admin.auth-enabled=true",
        "copilot.admin.api-key=p2-test-key"
})
class Priority2OpsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TelegramUpdateHandler telegramUpdateHandler;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private LlmUsageLogRepository usageLogRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private TelegramApiClient telegramApiClient;

    @BeforeEach
    void setUp() {
        jobRepository.deleteAll();
        usageLogRepository.deleteAll();
        when(telegramApiClient.isReady()).thenReturn(true);
        when(telegramApiClient.sendHtmlMessage(anyString(), anyString(), any())).thenReturn(Optional.of(1L));
    }

    @Test
    void kpiSummary_handlesDivideByZeroGracefullyWhenNoNotifiedJobsExist() throws Exception {
        mockMvc.perform(get("/api/admin/kpi-summary")
                        .header("X-Admin-Key", "p2-test-key")
                        .param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.windowDays").value(7))
                .andExpect(jsonPath("$.jobsBySource.ALL.notified").value(0))
                .andExpect(jsonPath("$.llmCost.avgCostPerNotifiedJobUsd").value(0))
                .andExpect(jsonPath("$.precisionProxy.value").doesNotExist())
                .andExpect(jsonPath("$.precisionProxy.note").isNotEmpty());
    }

    @Test
    void kpiSummary_andPrecisionRatingComputeAccurateMetrics() throws Exception {
        JobEntity appliedJob = new JobEntity();
        appliedJob.setSource(JobSource.VLANCE);
        appliedJob.setExternalId("p2-job-1");
        appliedJob.setTitle("Java Spring Boot API");
        appliedJob.setUrl("https://www.vlance.vn/p2-1");
        appliedJob.setStatus(JobStatus.APPLIED);
        appliedJob.setTotalScore(88);
        appliedJob = jobRepository.save(appliedJob);

        JobEntity rejectedJob = new JobEntity();
        rejectedJob.setSource(JobSource.VLANCE);
        rejectedJob.setExternalId("p2-job-2");
        rejectedJob.setTitle("Low budget task");
        rejectedJob.setUrl("https://www.vlance.vn/p2-2");
        rejectedJob.setStatus(JobStatus.REJECTED);
        rejectedJob.setUserFeedback("PRICE_LOW");
        rejectedJob.setTotalScore(60);
        rejectedJob = jobRepository.save(rejectedJob);

        // Rate precision manually via POST /api/admin/jobs/{id}/precision-rating
        mockMvc.perform(post("/api/admin/jobs/" + appliedJob.getId() + "/precision-rating")
                        .header("X-Admin-Key", "p2-test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"WORTH_BID\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewTag").value(PrecisionRating.WORTH_BID.name()));

        mockMvc.perform(post("/api/admin/jobs/" + rejectedJob.getId() + "/precision-rating")
                        .header("X-Admin-Key", "p2-test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":\"NOISE\"}"))
                .andExpect(status().isOk());

        // Verify KPI summary reflects exact counts, rejectBreakdown, precisionProxy & manualPrecision (50%)
        mockMvc.perform(get("/api/admin/kpi-summary")
                        .header("X-Admin-Key", "p2-test-key")
                        .param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobsBySource.VLANCE.notified").value(2))
                .andExpect(jsonPath("$.jobsBySource.VLANCE.applied").value(1))
                .andExpect(jsonPath("$.jobsBySource.VLANCE.rejected").value(1))
                .andExpect(jsonPath("$.rejectBreakdown.PRICE_LOW").value(1))
                .andExpect(jsonPath("$.precisionProxy.value").value(50.0))
                .andExpect(jsonPath("$.manualPrecision.worthBid").value(1))
                .andExpect(jsonPath("$.manualPrecision.noise").value(1))
                .andExpect(jsonPath("$.manualPrecision.realPrecisionPct").value(50.0));
    }

    @Test
    void telegramBotHandler_blocksUnauthorizedChatIdOnKpiAndAllowsWhitelistedChat() throws Exception {
        clearInvocations(telegramApiClient);

        // 1. Unauthorized stranger tries `/kpi` -> MUST be dropped silently (no reply)
        String strangerUpdate = """
                { "message": { "chat": { "id": "999999999" }, "text": "/kpi" } }
                """;
        telegramUpdateHandler.handleUpdate(objectMapper.readTree(strangerUpdate));
        verify(telegramApiClient, never()).sendHtmlMessage(eq("999999999"), anyString(), any());

        // 2. Whitelisted owner calls `/kpi` -> receives KPI summary
        String ownerUpdate = """
                { "message": { "chat": { "id": "555000111" }, "text": "/kpi" } }
                """;
        telegramUpdateHandler.handleUpdate(objectMapper.readTree(ownerUpdate));
        verify(telegramApiClient, times(1))
                .sendHtmlMessage(eq("555000111"), contains("KPI SUMMARY (7 ngày qua)"), any());
    }

    @Test
    void applicationProdYamlContainsAllRequiredProductionKeys() throws Exception {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load("prod", new ClassPathResource("application-prod.yml"));
        assertThat(sources).isNotEmpty();

        PropertySource<?> prod = sources.get(0);
        assertThat(prod.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(prod.getProperty("copilot.collector.dry-run")).isNotNull();
        assertThat(prod.getProperty("copilot.collector.vlance.enabled")).isNotNull();
        assertThat(prod.getProperty("copilot.collector.vlance.max-pages")).isNotNull();
        assertThat(prod.getProperty("copilot.collector.freelancer.enabled")).isNotNull();
        assertThat(prod.getProperty("copilot.llm.daily-budget-usd")).isNotNull();
        assertThat(prod.getProperty("copilot.llm.max-calls-per-day")).isNotNull();
        assertThat(prod.getProperty("copilot.llm.fast-model")).isNotNull();
        assertThat(prod.getProperty("copilot.llm.smart-model")).isNotNull();
        assertThat(prod.getProperty("copilot.telegram.chat-id")).isNotNull();
        assertThat(prod.getProperty("copilot.admin.auth-enabled")).isEqualTo(true);
    }
}
