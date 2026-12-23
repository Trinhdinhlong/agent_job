package com.copilot.vlance.scheduler;

import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.repository.FeedbackEventRepository;
import com.copilot.vlance.repository.JobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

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
class PolicyDigestSchedulerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private FeedbackEventRepository feedbackRepository;

    @Test
    void digestNowEndpoint_summarizesFeedbackAndSuggestsRepeatedWrongTechKeywords() throws Exception {
        for (int i = 1; i <= 2; i++) {
            JobEntity job = new JobEntity();
            job.setSource(JobSource.VLANCE);
            job.setExternalId("digest-php-" + i);
            job.setTitle("Chỉnh sửa web WordPress PHP #" + i);
            job.setUrl("https://www.vlance.vn/viec-lam-wp-" + i);
            job.setSkills("WordPress, PHP");
            job.setStatus(JobStatus.REJECTED);
            job = jobRepository.save(job);

            FeedbackEventEntity ev = new FeedbackEventEntity();
            ev.setJob(job);
            ev.setAction(FeedbackAction.REJECTED_WRONG_TECH);
            feedbackRepository.save(ev);
        }

        mockMvc.perform(post("/api/admin/digest-now"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rejectedWrongTechCount").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)))
                .andExpect(jsonPath("$.suggestedBlacklistKeywords[?(@.keyword=='wordpress')].count").value(org.hamcrest.Matchers.contains(2)))
                .andExpect(jsonPath("$.suggestedBlacklistKeywords[?(@.keyword=='php')].count").value(org.hamcrest.Matchers.contains(2)));
    }
}
