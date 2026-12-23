package com.copilot.vlance.filter;

import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class RuleBasedFilterTest {

    private RuleBasedFilter filter;

    @BeforeEach
    void setUp() {
        SkillProfileProperties profile = new SkillProfileProperties();
        profile.setMinBudgetVnd(1_000_000L);
        profile.setUsdToVndRate(25_500L);
        profile.setAllowNegotiableBudget(true);
        filter = new RuleBasedFilter(profile);
    }

    @Test
    void convertsUsdToVndAndPassesWhenAboveMinBudget() {
        JobEntity job = new JobEntity();
        job.setSource(JobSource.FREELANCER);
        job.setTitle("Build Spring Boot REST API with MySQL & Docker");
        job.setDescription("Need Java 21 engineer for JWT authentication and REST API.");
        job.setCurrency("USD");
        job.setBudgetMin(50L); // 50 * 25,500 = 1,275,000 VND >= 1,000,000

        FilterResult result = filter.evaluate(job);

        assertThat(result.passed()).isTrue();
        assertThat(job.getBudgetNormalizedVnd()).isEqualTo(1_275_000L);
    }

    @Test
    void convertsUsdToVndAndRejectsWhenBelowMinBudget() {
        JobEntity job = new JobEntity();
        job.setSource(JobSource.FREELANCER);
        job.setTitle("Fix small Java bug");
        job.setDescription("Quick Spring Boot fix");
        job.setCurrency("USD");
        job.setBudgetMin(30L); // 30 * 25,500 = 765,000 VND < 1,000,000

        FilterResult result = filter.evaluate(job);

        assertThat(result.passed()).isFalse();
        assertThat(job.getBudgetNormalizedVnd()).isEqualTo(765_000L);
        assertThat(result.rejectReason()).contains("[BUDGET]");
    }

    @Test
    void rejectsVndJobBelowMinBudget() {
        JobEntity job = new JobEntity();
        job.setSource(JobSource.VLANCE);
        job.setTitle("Viết script crawling dữ liệu Excel/CSV");
        job.setCurrency("VND");
        job.setBudgetMin(800_000L);

        FilterResult result = filter.evaluate(job);

        assertThat(result.passed()).isFalse();
        assertThat(job.getBudgetNormalizedVnd()).isEqualTo(800_000L);
        assertThat(result.rejectReason()).contains("[BUDGET]");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Thiết kế logo công ty",
            "Vẽ UI/UX bằng Figma cho app",
            "Lập trình app iOS bằng Swift",
            "Tuyển CTV bán hàng online",
            "Chạy ads Facebook và làm SEO viết content"
    })
    void rejectsBlacklistedKeywords(String title) {
        JobEntity job = new JobEntity();
        job.setSource(JobSource.VLANCE);
        job.setTitle(title);
        job.setCurrency("VND");
        job.setBudgetMin(5_000_000L);

        FilterResult result = filter.evaluate(job);

        assertThat(result.passed()).isFalse();
        assertThat(result.rejectReason()).contains("[BLACKLIST]");
    }
}
