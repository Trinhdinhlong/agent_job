package com.copilot.vlance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(
        name = "jobs",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_jobs_tenant_source_external_id", columnNames = {"tenant_id", "source", "external_id"})
        },
        indexes = {
                @Index(name = "idx_jobs_tenant", columnList = "tenant_id"),
                @Index(name = "idx_jobs_status", columnList = "status"),
                @Index(name = "idx_jobs_total_score", columnList = "total_score"),
                @Index(name = "idx_jobs_source", columnList = "source")
        }
)
public class JobEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId = 1L;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 32)
    private JobSource source;

    @Column(name = "external_id", nullable = false, length = 128)
    private String externalId;

    @Column(name = "title", nullable = false, length = 500)
    private String title;

    @Column(name = "url", nullable = false, length = 512)
    private String url;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "currency", nullable = false, length = 16)
    private String currency = "VND";

    @Column(name = "budget_raw", length = 200)
    private String budgetRaw;

    @Column(name = "budget_min")
    private Long budgetMin;

    @Column(name = "budget_normalized_vnd")
    private Long budgetNormalizedVnd;

    @Column(name = "language", nullable = false, length = 8)
    private String language = "vi";

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private JobStatus status = JobStatus.NEW;

    @Column(name = "skill_match_score")
    private Integer skillMatchScore;

    @Column(name = "scope_clarity_score")
    private Integer scopeClarityScore;

    @Column(name = "effort_budget_score")
    private Integer effortBudgetScore;

    @Column(name = "risk_score")
    private Integer riskScore;

    @Column(name = "total_score")
    private Integer totalScore;

    @Column(name = "ai_reasoning", columnDefinition = "TEXT")
    private String aiReasoning;

    @Column(name = "proposal_draft", columnDefinition = "TEXT")
    private String proposalDraft;

    @Column(name = "guardrail_passed", nullable = false)
    private boolean guardrailPassed = true;

    @Column(name = "user_feedback", columnDefinition = "TEXT")
    private String userFeedback;

    @Enumerated(EnumType.STRING)
    @Column(name = "review_tag", length = 32)
    private PrecisionRating reviewTag;

    @Column(name = "skills", length = 1000)
    private String skills;

    @Column(name = "telegram_message_id")
    private Long telegramMessageId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId == null ? 1L : tenantId;
    }

    public JobSource getSource() {
        return source;
    }

    public void setSource(JobSource source) {
        this.source = source;
    }

    public String getExternalId() {
        return externalId;
    }

    public void setExternalId(String externalId) {
        this.externalId = externalId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getBudgetRaw() {
        return budgetRaw;
    }

    public void setBudgetRaw(String budgetRaw) {
        this.budgetRaw = budgetRaw;
    }

    public Long getBudgetMin() {
        return budgetMin;
    }

    public void setBudgetMin(Long budgetMin) {
        this.budgetMin = budgetMin;
    }

    public Long getBudgetNormalizedVnd() {
        return budgetNormalizedVnd;
    }

    public void setBudgetNormalizedVnd(Long budgetNormalizedVnd) {
        this.budgetNormalizedVnd = budgetNormalizedVnd;
    }

    public String getLanguage() {
        return language;
    }

    public void setLanguage(String language) {
        this.language = language;
    }

    public JobStatus getStatus() {
        return status;
    }

    public void setStatus(JobStatus status) {
        this.status = status;
    }

    public Integer getSkillMatchScore() {
        return skillMatchScore;
    }

    public void setSkillMatchScore(Integer skillMatchScore) {
        this.skillMatchScore = skillMatchScore;
    }

    public Integer getScopeClarityScore() {
        return scopeClarityScore;
    }

    public void setScopeClarityScore(Integer scopeClarityScore) {
        this.scopeClarityScore = scopeClarityScore;
    }

    public Integer getEffortBudgetScore() {
        return effortBudgetScore;
    }

    public void setEffortBudgetScore(Integer effortBudgetScore) {
        this.effortBudgetScore = effortBudgetScore;
    }

    public Integer getRiskScore() {
        return riskScore;
    }

    public void setRiskScore(Integer riskScore) {
        this.riskScore = riskScore;
    }

    public Integer getTotalScore() {
        return totalScore;
    }

    public void setTotalScore(Integer totalScore) {
        this.totalScore = totalScore;
    }

    public String getAiReasoning() {
        return aiReasoning;
    }

    public void setAiReasoning(String aiReasoning) {
        this.aiReasoning = aiReasoning;
    }

    public String getProposalDraft() {
        return proposalDraft;
    }

    public void setProposalDraft(String proposalDraft) {
        this.proposalDraft = proposalDraft;
    }

    public boolean isGuardrailPassed() {
        return guardrailPassed;
    }

    public void setGuardrailPassed(boolean guardrailPassed) {
        this.guardrailPassed = guardrailPassed;
    }

    public String getUserFeedback() {
        return userFeedback;
    }

    public void setUserFeedback(String userFeedback) {
        this.userFeedback = userFeedback;
    }

    public PrecisionRating getReviewTag() {
        return reviewTag;
    }

    public void setReviewTag(PrecisionRating reviewTag) {
        this.reviewTag = reviewTag;
    }

    public String getSkills() {
        return skills;
    }

    public void setSkills(String skills) {
        this.skills = skills;
    }

    public Long getTelegramMessageId() {
        return telegramMessageId;
    }

    public void setTelegramMessageId(Long telegramMessageId) {
        this.telegramMessageId = telegramMessageId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
