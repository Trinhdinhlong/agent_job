package com.copilot.vlance.scheduler;

import com.copilot.vlance.collector.FreelancerCollector;
import com.copilot.vlance.collector.ScrapedJob;
import com.copilot.vlance.collector.VlanceCollector;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.service.JobPipelineService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "copilot.scheduler-enabled=false",
        "copilot.telegram.enabled=false",
        "copilot.llm.provider=mock",
        "copilot.admin.auth-enabled=false"
})
class JobScanSchedulerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JobScanScheduler jobScanScheduler;

    @MockitoBean
    private VlanceCollector vlanceCollector;

    @MockitoBean
    private FreelancerCollector freelancerCollector;

    @Test
    void scanNow_isolatesPlatformFailuresAndTracksExactCounts() throws Exception {
        // VLANCE fails with network/HTML error -> must NOT crash FREELANCER!
        when(vlanceCollector.source()).thenReturn(JobSource.VLANCE);
        when(vlanceCollector.isEnabled()).thenReturn(true);
        when(vlanceCollector.fetchNewJobs()).thenThrow(new RuntimeException("Simulated vLance HTML change"));

        // FREELANCER returns 1 valid job + 1 blacklisted job
        when(freelancerCollector.source()).thenReturn(JobSource.FREELANCER);
        when(freelancerCollector.isEnabled()).thenReturn(true);
        when(freelancerCollector.fetchNewJobs()).thenReturn(List.of(
                new ScrapedJob(
                        JobSource.FREELANCER,
                        "scan-fl-1",
                        "https://www.vn.freelancer.com/projects/java/scan-fl-1",
                        "Java Spring Boot REST API + Docker",
                        "Need backend Java 21 Spring Boot JPA MySQL Docker engineer.",
                        "USD",
                        "$200 USD",
                        200L,
                        "en",
                        List.of("Java", "Spring Boot", "Docker")
                ),
                new ScrapedJob(
                        JobSource.FREELANCER,
                        "scan-fl-2",
                        "https://www.vn.freelancer.com/projects/design/scan-fl-2",
                        "Design company logo in Figma",
                        "Need logo and UI/UX.",
                        "USD",
                        "$100 USD",
                        100L,
                        "en",
                        List.of("Logo", "Figma")
                )
        ));

        // 1st manual trigger via POST /api/admin/scan-now
        mockMvc.perform(post("/api/admin/scan-now"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalFetched").value(2))
                .andExpect(jsonPath("$.totalSkippedDuplicate").value(0))
                .andExpect(jsonPath("$.totalFilteredOut").value(1))
                .andExpect(jsonPath("$.platforms.length()").value(2))
                .andExpect(jsonPath("$.platforms[?(@.source=='VLANCE')].error").value(org.hamcrest.Matchers.contains("Simulated vLance HTML change")))
                .andExpect(jsonPath("$.platforms[?(@.source=='FREELANCER')].fetched").value(org.hamcrest.Matchers.contains(2)))
                .andExpect(jsonPath("$.platforms[?(@.source=='FREELANCER')].filteredOut").value(org.hamcrest.Matchers.contains(1)));

        // 2nd run with same jobs -> both skipped as duplicates
        JobPipelineService.ScanReport secondRun = jobScanScheduler.scanNow(JobSource.FREELANCER);
        assertThat(secondRun.totalFetched()).isEqualTo(2);
        assertThat(secondRun.totalSkippedDuplicate()).isEqualTo(2);
        assertThat(secondRun.totalFilteredOut()).isEqualTo(0);
    }
}
