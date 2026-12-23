package com.copilot.vlance.collector;

import com.copilot.vlance.domain.JobSource;

import java.util.List;

public record ScrapedJob(
        JobSource source,
        String externalId,
        String url,
        String title,
        String description,
        String currency,
        String budgetRaw,
        Long budgetMin,
        String language,
        List<String> skills
) {
    public ScrapedJob withEnrichedDetail(String fullDescription,
                                         List<String> detailSkills,
                                         String detailBudgetRaw,
                                         Long detailBudgetMin,
                                         String detailCurrency) {
        String mergedDesc = (fullDescription != null && fullDescription.length() > (description == null ? 0 : description.length()))
                ? fullDescription : description;
        List<String> mergedSkills = (detailSkills != null && !detailSkills.isEmpty()) ? detailSkills : skills;
        String mergedBudgetRaw = (detailBudgetRaw != null && !detailBudgetRaw.isBlank()) ? detailBudgetRaw : budgetRaw;
        Long mergedMin = detailBudgetMin != null ? detailBudgetMin : budgetMin;
        String mergedCurrency = (detailCurrency != null && !detailCurrency.isBlank()) ? detailCurrency : currency;
        return new ScrapedJob(
                source, externalId, url, title, mergedDesc, mergedCurrency,
                mergedBudgetRaw, mergedMin, language, mergedSkills
        );
    }
}
