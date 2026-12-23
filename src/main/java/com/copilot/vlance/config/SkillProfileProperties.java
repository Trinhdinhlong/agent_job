package com.copilot.vlance.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "skill-profile")
public class SkillProfileProperties {

    private List<String> coreSkills = new ArrayList<>(List.of(
            "Java", "Spring Boot", "Spring Data JPA", "JWT", "MySQL", "Docker", "REST API", "Railway/Vercel"
    ));
    private List<String> adjacentSkills = new ArrayList<>(List.of(
            "Python/Node scripting", "crawling", "Telegram bot", "webhook", "Excel/CSV"
    ));
    private List<String> blacklistedKeywords = new ArrayList<>(List.of(
            "logo", "figma", "ui/ux", "ios", "swift", "seo", "chạy ads", "viết content", "ctv bán hàng"
    ));
    private long minBudgetVnd = 1_000_000L;
    private long usdToVndRate = 25_500L;
    private int scoreThresholdNotify = 55;
    private int scoreThresholdDraft = 75;
    private boolean allowNegotiableBudget = true;

    public List<String> getCoreSkills() {
        return coreSkills;
    }

    public void setCoreSkills(List<String> coreSkills) {
        this.coreSkills = coreSkills;
    }

    public List<String> getAdjacentSkills() {
        return adjacentSkills;
    }

    public void setAdjacentSkills(List<String> adjacentSkills) {
        this.adjacentSkills = adjacentSkills;
    }

    public List<String> getBlacklistedKeywords() {
        return blacklistedKeywords;
    }

    public void setBlacklistedKeywords(List<String> blacklistedKeywords) {
        this.blacklistedKeywords = blacklistedKeywords;
    }

    public long getMinBudgetVnd() {
        return minBudgetVnd;
    }

    public void setMinBudgetVnd(long minBudgetVnd) {
        this.minBudgetVnd = minBudgetVnd;
    }

    public long getUsdToVndRate() {
        return usdToVndRate;
    }

    public void setUsdToVndRate(long usdToVndRate) {
        this.usdToVndRate = usdToVndRate;
    }

    public int getScoreThresholdNotify() {
        return scoreThresholdNotify;
    }

    public void setScoreThresholdNotify(int scoreThresholdNotify) {
        this.scoreThresholdNotify = scoreThresholdNotify;
    }

    public int getScoreThresholdDraft() {
        return scoreThresholdDraft;
    }

    public void setScoreThresholdDraft(int scoreThresholdDraft) {
        this.scoreThresholdDraft = scoreThresholdDraft;
    }

    public boolean isAllowNegotiableBudget() {
        return allowNegotiableBudget;
    }

    public void setAllowNegotiableBudget(boolean allowNegotiableBudget) {
        this.allowNegotiableBudget = allowNegotiableBudget;
    }

    public String toPromptSummary() {
        return "Core Skills: " + String.join(", ", coreSkills)
                + "\nAdjacent Skills: " + String.join(", ", adjacentSkills)
                + "\nMinimum Budget: " + String.format("%,d VND", minBudgetVnd);
    }
}
