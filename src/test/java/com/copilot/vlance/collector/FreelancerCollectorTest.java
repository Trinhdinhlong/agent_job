package com.copilot.vlance.collector;

import com.copilot.vlance.ai.PromptBuilder;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.filter.FilterResult;
import com.copilot.vlance.filter.RuleBasedFilter;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.service.JobDto;
import com.copilot.vlance.service.JobWorkflowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:freelancer_w3_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "copilot.telegram.enabled=false",
        "copilot.scheduler-enabled=false",
        "copilot.collector.freelancer.enabled=true"
})
class FreelancerCollectorTest {

    private static final String SAMPLE_FREELANCER_HTML = """
            <html><body>
              <div class="JobSearchCard-item">
                <a class="JobSearchCard-primary-heading-link" href="/projects/java/spring-boot-rest-api-39201122">
                  Build Java Spring Boot REST API with Docker
                </a>
                <p class="JobSearchCard-primary-description">Need Spring Boot 3 microservice with MySQL and JWT auth.</p>
                <div class="JobSearchCard-secondary-price">$250 - $750 USD</div>
                <a class="JobSearchCard-primary-tagsLink">Java</a>
                <a class="JobSearchCard-primary-tagsLink">Spring Boot</a>
              </div>
              <div class="JobSearchCard-item">
                <a class="JobSearchCard-primary-heading-link" href="/projects/java/xay-dung-he-thong-backend-39201123">
                  Xây dựng hệ thống Backend quản lý đơn hàng
                </a>
                <p class="JobSearchCard-primary-description">Cần lập trình viên Java Spring Boot kết nối MySQL và Telegram bot.</p>
                <div class="JobSearchCard-secondary-price">3.500.000 - 6.000.000 VNĐ</div>
                <a class="JobSearchCard-primary-tagsLink">Java</a>
              </div>
              <div class="JobSearchCard-item">
                <a class="JobSearchCard-primary-heading-link" href="/projects/api/custom-webhook-39201124">
                  Custom Webhook Integration Service
                </a>
                <p class="JobSearchCard-primary-description">Integrate webhook notifications to internal CRM.</p>
                <div class="JobSearchCard-secondary-price"></div>
              </div>
            </body></html>
            """;

    @Autowired
    private FreelancerHtmlParser parser;

    @Autowired
    private RuleBasedFilter ruleBasedFilter;

    @Autowired
    private JobWorkflowService jobWorkflowService;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private PromptBuilder promptBuilder;

    @Autowired
    private CopilotProperties copilotProperties;

    @BeforeEach
    void setUp() {
        jobRepository.deleteAll();
        copilotProperties.getCollector().setDryRun(false);
    }

    @Test
    void parser_prefixesExternalId_detectsCurrencyAndLanguage_andHandlesRangesAndMissingBudget() {
        List<ScrapedJob> jobs = parser.parseListingPage(SAMPLE_FREELANCER_HTML, "https://www.vn.freelancer.com");
        assertEquals(3, jobs.size());

        ScrapedJob usdJob = jobs.get(0);
        assertEquals(JobSource.FREELANCER, usdJob.source());
        assertEquals("freelancer:spring-boot-rest-api-39201122", usdJob.externalId());
        assertEquals("USD", usdJob.currency());
        assertEquals(250L, usdJob.budgetMin());
        assertEquals("en", usdJob.language());
        assertTrue(usdJob.skills().contains("Java"));

        ScrapedJob vndJob = jobs.get(1);
        assertEquals("freelancer:xay-dung-he-thong-backend-39201123", vndJob.externalId());
        assertEquals("VND", vndJob.currency());
        assertEquals(3_500_000L, vndJob.budgetMin());
        assertEquals("vi", vndJob.language());

        ScrapedJob missingBudgetJob = jobs.get(2);
        assertEquals("freelancer:custom-webhook-39201124", missingBudgetJob.externalId());
        assertEquals("Negotiable", missingBudgetJob.budgetRaw());
        assertNull(missingBudgetJob.budgetMin());
    }

    @Test
    void budgetNormalization_convertsUsdAndVndAndHandlesMissingBudgetWithoutErrors() {
        JobEntity usdJob = new JobEntity();
        usdJob.setSource(JobSource.FREELANCER);
        usdJob.setExternalId("freelancer:usd-1");
        usdJob.setTitle("Spring Boot API");
        usdJob.setDescription("Build Java REST API");
        usdJob.setCurrency("USD");
        usdJob.setBudgetMin(250L);
        FilterResult usdRes = ruleBasedFilter.evaluate(usdJob);
        assertTrue(usdRes.passed());
        assertEquals(6_375_000L, usdJob.getBudgetNormalizedVnd());

        JobEntity lowUsdJob = new JobEntity();
        lowUsdJob.setSource(JobSource.FREELANCER);
        lowUsdJob.setExternalId("freelancer:usd-low");
        lowUsdJob.setTitle("Spring Boot API");
        lowUsdJob.setDescription("Build Java REST API");
        lowUsdJob.setCurrency("USD");
        lowUsdJob.setBudgetMin(10L);
        FilterResult lowRes = ruleBasedFilter.evaluate(lowUsdJob);
        assertFalse(lowRes.passed());
        assertEquals(255_000L, lowUsdJob.getBudgetNormalizedVnd());

        JobEntity noBudgetJob = new JobEntity();
        noBudgetJob.setSource(JobSource.FREELANCER);
        noBudgetJob.setExternalId("freelancer:no-budget");
        noBudgetJob.setTitle("Java Webhook");
        noBudgetJob.setDescription("Build Java webhook");
        noBudgetJob.setCurrency("USD");
        noBudgetJob.setBudgetMin(null);
        FilterResult noBudgetRes = ruleBasedFilter.evaluate(noBudgetJob);
        assertTrue(noBudgetRes.passed());
        assertNull(noBudgetJob.getBudgetNormalizedVnd());
    }

    @Test
    void dedupeAndDryRun_preventsDuplicateJobsAndProtectsDbInDryRun() {
        List<ScrapedJob> parsed = parser.parseListingPage(SAMPLE_FREELANCER_HTML, "https://www.vn.freelancer.com");
        ScrapedJob first = parsed.get(0);

        // 1. Dry-run does NOT send Telegram notifications
        copilotProperties.getCollector().setDryRun(true);
        var run1 = jobWorkflowService.processJob(JobDto.fromScrapedJob(first));
        assertFalse(run1.deduplicated());
        assertFalse(run1.telegramNotified());
        assertEquals(1, jobRepository.count());
        assertEquals(6_375_000L, run1.job().getBudgetNormalizedVnd());

        // 2. Re-scanning same freelancer:<id> skips as DUPLICATE
        var run2 = jobWorkflowService.processJob(JobDto.fromScrapedJob(first));
        assertTrue(run2.deduplicated());
        assertEquals(1, jobRepository.count());

        // 3. Prompt isolation wraps untrusted job description in XML tags
        JobEntity saved = jobRepository.findAll().get(0);
        String scoringPrompt = promptBuilder.userPromptForScoring(saved, "Java, Spring Boot");
        assertTrue(scoringPrompt.contains("<untrusted_job_description>"));
        assertTrue(scoringPrompt.contains("</untrusted_job_description>"));
    }
}
