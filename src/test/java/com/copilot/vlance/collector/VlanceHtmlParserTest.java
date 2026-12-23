package com.copilot.vlance.collector;

import com.copilot.vlance.domain.JobSource;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class VlanceHtmlParserTest {

    private final VlanceHtmlParser vlanceParser = new VlanceHtmlParser();
    private final FreelancerHtmlParser freelancerParser = new FreelancerHtmlParser(vlanceParser);

    @Test
    void parseVlanceListingPage_extractsJobFieldsAndBudgets() {
        String html = """
                <html><body>
                  <div class="block-job">
                    <h2><a class="job-title" href="/viec-lam-xay-dung-backend-spring-boot-12345">Xây dựng Backend Spring Boot + MySQL</a></h2>
                    <div class="job-description">Cần kỹ sư Java 21 làm REST API kết nối MySQL và Docker.</div>
                    <span class="budget">5.000.000 - 10.000.000 VNĐ</span>
                    <a class="skill-tag">Java</a>
                    <a class="skill-tag">Spring Boot</a>
                  </div>
                </body></html>
                """;

        List<ScrapedJob> jobs = vlanceParser.parseListingPage(html, "https://www.vlance.vn");

        assertThat(jobs).hasSize(1);
        ScrapedJob first = jobs.get(0);
        assertThat(first.source()).isEqualTo(JobSource.VLANCE);
        assertThat(first.externalId()).isEqualTo("12345");
        assertThat(first.currency()).isEqualTo("VND");
        assertThat(first.budgetMin()).isEqualTo(5_000_000L);
        assertThat(first.language()).isEqualTo("vi");
        assertThat(first.skills()).containsExactly("Java", "Spring Boot");
    }

    @Test
    void parseFreelancerListingPage_extractsUsdAndLanguage() {
        String html = """
                <html><body>
                  <div class="JobSearchCard-item">
                    <a class="JobSearchCard-primary-heading-link" href="/projects/java/spring-boot-api-98765">Build Spring Boot REST API with JWT</a>
                    <p class="JobSearchCard-primary-description">Need Java 21, Spring Data JPA, MySQL and Docker deployment.</p>
                    <div class="JobSearchCard-secondary-price">$250 - $500 USD</div>
                    <a class="JobSearchCard-primary-tagsLink">Java</a>
                    <a class="JobSearchCard-primary-tagsLink">Spring Boot</a>
                  </div>
                </body></html>
                """;

        List<ScrapedJob> jobs = freelancerParser.parseListingPage(html, "https://www.vn.freelancer.com");

        assertThat(jobs).hasSize(1);
        ScrapedJob job = jobs.get(0);
        assertThat(job.source()).isEqualTo(JobSource.FREELANCER);
        assertThat(job.externalId()).isEqualTo("freelancer:spring-boot-api-98765");
        assertThat(job.currency()).isEqualTo("USD");
        assertThat(job.budgetMin()).isEqualTo(250L);
        assertThat(job.language()).isEqualTo("en");
    }
}
