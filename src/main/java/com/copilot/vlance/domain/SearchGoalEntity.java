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

import java.time.Instant;

@Entity
@Table(name = "search_goals", indexes = {
        @Index(name = "idx_search_goals_tenant_status", columnList = "tenant_id, status"),
        @Index(name = "idx_search_goals_expires", columnList = "expires_at")
})
public class SearchGoalEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId = 1L;

    @Column(name = "goal_text", columnDefinition = "TEXT", nullable = false)
    private String goalText;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private SearchGoalStatus status = SearchGoalStatus.ACTIVE;

    @Column(name = "ttl_days", nullable = false)
    private int ttlDays = 7;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "generated_queries_json", columnDefinition = "TEXT")
    private String generatedQueriesJson;

    @Column(name = "target_platforms", length = 100)
    private String targetPlatforms;

    @Column(name = "planned_max_pages", nullable = false)
    private int plannedMaxPages = 2;

    @Column(name = "adaptations_today", nullable = false)
    private int adaptationsToday = 0;

    @Column(name = "max_adaptations_per_day", nullable = false)
    private int maxAdaptationsPerDay = 3;

    @Column(name = "last_adaptation_date", length = 16)
    private String lastAdaptationDate;

    @Column(name = "last_adaptation_reason", length = 500)
    private String lastAdaptationReason;

    @Column(name = "last_found_jobs_count", nullable = false)
    private int lastFoundJobsCount = 0;

    @Column(name = "created_by", nullable = false, length = 120)
    private String createdBy = "system";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) this.createdAt = now;
        if (this.updatedAt == null) this.updatedAt = now;
        if (this.tenantId == null) this.tenantId = 1L;
        if (this.status == null) this.status = SearchGoalStatus.ACTIVE;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId == null ? 1L : tenantId; }
    public String getGoalText() { return goalText; }
    public void setGoalText(String goalText) { this.goalText = goalText; }
    public SearchGoalStatus getStatus() { return status; }
    public void setStatus(SearchGoalStatus status) { this.status = status; }
    public int getTtlDays() { return ttlDays; }
    public void setTtlDays(int ttlDays) { this.ttlDays = ttlDays; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public String getGeneratedQueriesJson() { return generatedQueriesJson; }
    public void setGeneratedQueriesJson(String generatedQueriesJson) { this.generatedQueriesJson = generatedQueriesJson; }
    public String getTargetPlatforms() { return targetPlatforms; }
    public void setTargetPlatforms(String targetPlatforms) { this.targetPlatforms = targetPlatforms; }
    public int getPlannedMaxPages() { return plannedMaxPages; }
    public void setPlannedMaxPages(int plannedMaxPages) { this.plannedMaxPages = plannedMaxPages; }
    public int getAdaptationsToday() { return adaptationsToday; }
    public void setAdaptationsToday(int adaptationsToday) { this.adaptationsToday = adaptationsToday; }
    public int getMaxAdaptationsPerDay() { return maxAdaptationsPerDay; }
    public void setMaxAdaptationsPerDay(int maxAdaptationsPerDay) { this.maxAdaptationsPerDay = maxAdaptationsPerDay; }
    public String getLastAdaptationDate() { return lastAdaptationDate; }
    public void setLastAdaptationDate(String lastAdaptationDate) { this.lastAdaptationDate = lastAdaptationDate; }
    public String getLastAdaptationReason() { return lastAdaptationReason; }
    public void setLastAdaptationReason(String lastAdaptationReason) { this.lastAdaptationReason = lastAdaptationReason; }
    public int getLastFoundJobsCount() { return lastFoundJobsCount; }
    public void setLastFoundJobsCount(int lastFoundJobsCount) { this.lastFoundJobsCount = lastFoundJobsCount; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
