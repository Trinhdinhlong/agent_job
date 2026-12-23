package com.copilot.vlance.service;

import com.copilot.vlance.collector.ScrapedJob;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Platform-agnostic DTO representing an incoming job from any collector
 * or from the test endpoint `POST /api/test/mock-job`.
 */
public record JobDto(
        @NotNull JobSource source,
        @NotBlank String externalId,
        @NotBlank String title,
        @NotBlank String url,
        String description,
        String currency,
        String budgetRaw,
        Long budgetMin,
        String language,
        List<String> skills
) {
    public static JobDto fromScrapedJob(ScrapedJob scraped) {
        return new JobDto(
                scraped.source(),
                scraped.externalId(),
                scraped.title(),
                scraped.url(),
                scraped.description(),
                scraped.currency(),
                scraped.budgetRaw(),
                scraped.budgetMin(),
                scraped.language(),
                scraped.skills()
        );
    }

    public JobEntity toEntity() {
        JobEntity job = new JobEntity();
        job.setSource(source);
        job.setExternalId(externalId);
        job.setTitle(title);
        job.setUrl(url);
        job.setDescription(description == null ? "" : description);
        job.setCurrency((currency == null || currency.isBlank()) ? "VND" : currency.toUpperCase());
        job.setBudgetRaw((budgetRaw == null || budgetRaw.isBlank()) ? "Thỏa thuận" : budgetRaw);
        job.setBudgetMin(budgetMin);
        job.setLanguage((language == null || language.isBlank())
                ? (source == JobSource.FREELANCER ? "en" : "vi")
                : language.toLowerCase());
        job.setSkills(skills == null ? "" : String.join(", ", skills));
        job.setStatus(JobStatus.NEW);
        return job;
    }
}
