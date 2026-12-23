package com.copilot.vlance.service;

import com.copilot.vlance.collector.ScrapedJob;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.repository.ProposalDraftRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@TestPropertySource(properties = {
        "copilot.scheduler-enabled=false",
        "copilot.telegram.enabled=false",
        "copilot.llm.provider=mock"
})
class JobPipelineServiceTest {

    @Autowired
    private JobPipelineService pipelineService;

    @Autowired
    private ReplyAssistService replyAssistService;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private ProposalDraftRepository draftRepository;

    @Autowired
    private SkillProfileProperties skillProfile;

    @Test
    void skillProfileYamlIsLoadedCorrectly() {
        assertThat(skillProfile.getCoreSkills()).contains("Java", "Spring Boot", "MySQL", "Docker");
        assertThat(skillProfile.getBlacklistedKeywords()).contains("logo", "figma", "ui/ux", "seo");
        assertThat(skillProfile.getMinBudgetVnd()).isEqualTo(1_000_000L);
        assertThat(skillProfile.getUsdToVndRate()).isEqualTo(25_500L);
        assertThat(skillProfile.getScoreThresholdNotify()).isEqualTo(55);
        assertThat(skillProfile.getScoreThresholdDraft()).isEqualTo(75);
    }

    @Test
    void multiPlatformPipeline_scoresAndDraftsWithGuardrailForBothVlanceAndFreelancer() {
        // Same externalId "77701" on two different platforms MUST both be allowed by (source, external_id) unique constraint
        ScrapedJob vlanceJob = new ScrapedJob(
                JobSource.VLANCE,
                "77701",
                "https://www.vlance.vn/viec-lam-java-spring-boot-77701",
                "Xây dựng hệ thống Backend Java Spring Boot REST API + JWT + MySQL + Docker",
                "Cần kỹ sư Java Spring Boot phát triển REST API, Spring Data JPA, JWT auth, MySQL và đóng gói Docker triển khai production.",
                "VND",
                "8.000.000 VNĐ",
                8_000_000L,
                "vi",
                List.of("Java", "Spring Boot", "MySQL", "Docker")
        );

        ScrapedJob freelancerJob = new ScrapedJob(
                JobSource.FREELANCER,
                "77701",
                "https://www.vn.freelancer.com/projects/java/backend-api-77701",
                "Java Spring Boot REST API + JWT + MySQL + Docker microservice",
                "Looking for an experienced Java Spring Boot developer to build a REST API with Spring Data JPA, JWT, MySQL, and Docker.",
                "USD",
                "$300 USD",
                300L,
                "en",
                List.of("Java", "Spring Boot", "REST API", "Docker")
        );

        JobEntity savedVlance = pipelineService.processScrapedJob(vlanceJob);
        JobEntity savedFreelancer = pipelineService.processScrapedJob(freelancerJob);

        assertThat(savedVlance.getTotalScore()).isGreaterThanOrEqualTo(75);
        assertThat(savedVlance.getProposalDraft()).contains("Chào anh/chị");
        assertThat(savedVlance.isGuardrailPassed()).isTrue();
        assertThat(draftRepository.countByJobId(savedVlance.getId())).isEqualTo(1);

        assertThat(savedFreelancer.getBudgetNormalizedVnd()).isEqualTo(300L * 25_500L);
        assertThat(savedFreelancer.getTotalScore()).isGreaterThanOrEqualTo(75);
        assertThat(savedFreelancer.getProposalDraft()).contains("Hello,");
        assertThat(savedFreelancer.isGuardrailPassed()).isTrue();

        assertThat(jobRepository.existsBySourceAndExternalId(JobSource.VLANCE, "77701")).isTrue();
        assertThat(jobRepository.existsBySourceAndExternalId(JobSource.FREELANCER, "77701")).isTrue();
    }

    @Test
    void processScrapedJob_filtersOutBlacklistedOrLowUsdJobBeforeAi() {
        ScrapedJob lowUsdJob = new ScrapedJob(
                JobSource.FREELANCER,
                "low-usd-1",
                "https://www.vn.freelancer.com/projects/design/logo-low-1",
                "Design Logo in Figma",
                "Need UI/UX logo design",
                "USD",
                "$20 USD",
                20L,
                "en",
                List.of("Figma", "Logo")
        );

        JobEntity filtered = pipelineService.processScrapedJob(lowUsdJob);
        assertThat(filtered.getStatus()).isEqualTo(JobStatus.FILTERED_OUT);
        assertThat(filtered.getTotalScore()).isNull();
        assertThat(filtered.getBudgetNormalizedVnd()).isEqualTo(20L * 25_500L);
    }

    @Test
    void replyAssistService_detectsScopeCreepAndPassesContactGuard() {
        ReplyAssistService.GuardedReplyResult result = replyAssistService.assistReply(
                "Em làm thêm module báo cáo miễn phí và giao gấp trong hôm nay giúp anh nhé, giảm giá thêm chút được không?"
        );

        assertThat(result.analysis().isScopeCreep()).isTrue();
        assertThat(result.analysis().intent()).isEqualTo("SCOPE_CREEP");
        assertThat(result.analysis().riskReason()).isNotBlank();
        assertThat(result.guardrailPassed()).isTrue();
    }
}
