package com.copilot.vlance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "skill_profiles", indexes = {
        @Index(name = "idx_skill_profiles_tenant", columnList = "tenant_id", unique = true)
})
public class SkillProfileEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, unique = true)
    private Long tenantId = 1L;

    @Column(name = "core_skills", columnDefinition = "TEXT")
    private String coreSkills;

    @Column(name = "adjacent_skills", columnDefinition = "TEXT")
    private String adjacentSkills;

    @Column(name = "blacklisted_keywords", columnDefinition = "TEXT")
    private String blacklistedKeywords;

    @Column(name = "min_budget_vnd", nullable = false)
    private long minBudgetVnd = 1_000_000L;

    @Column(name = "usd_to_vnd_rate", nullable = false)
    private long usdToVndRate = 25_500L;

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

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getCoreSkills() { return coreSkills; }
    public void setCoreSkills(String coreSkills) { this.coreSkills = coreSkills; }
    public String getAdjacentSkills() { return adjacentSkills; }
    public void setAdjacentSkills(String adjacentSkills) { this.adjacentSkills = adjacentSkills; }
    public String getBlacklistedKeywords() { return blacklistedKeywords; }
    public void setBlacklistedKeywords(String blacklistedKeywords) { this.blacklistedKeywords = blacklistedKeywords; }
    public long getMinBudgetVnd() { return minBudgetVnd; }
    public void setMinBudgetVnd(long minBudgetVnd) { this.minBudgetVnd = minBudgetVnd; }
    public long getUsdToVndRate() { return usdToVndRate; }
    public void setUsdToVndRate(long usdToVndRate) { this.usdToVndRate = usdToVndRate; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
