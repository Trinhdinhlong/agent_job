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

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "tenant_subscriptions", indexes = {
        @Index(name = "idx_tenant_sub_tenant", columnList = "tenant_id", unique = true)
})
public class TenantSubscriptionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, unique = true)
    private Long tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "plan", nullable = false, length = 32)
    private SubscriptionPlan plan = SubscriptionPlan.FREE;

    @Column(name = "daily_llm_budget_usd", nullable = false, precision = 10, scale = 4)
    private BigDecimal dailyLlmBudgetUsd = SubscriptionPlan.FREE.getDefaultDailyBudgetUsd();

    @Column(name = "max_active_sources", nullable = false)
    private int maxActiveSources = SubscriptionPlan.FREE.getDefaultMaxActiveSources();

    @Column(name = "max_jobs_per_day", nullable = false)
    private int maxJobsPerDay = SubscriptionPlan.FREE.getDefaultMaxJobsPerDay();

    @Column(name = "max_scans_per_day", nullable = false)
    private int maxScansPerDay = 48;

    @Column(name = "status", nullable = false, length = 32)
    private String status = "ACTIVE"; // ACTIVE, EXPIRED, SUSPENDED

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    protected void onTouch() {
        this.updatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public SubscriptionPlan getPlan() { return plan; }
    public void setPlan(SubscriptionPlan plan) { this.plan = plan; }
    public BigDecimal getDailyLlmBudgetUsd() { return dailyLlmBudgetUsd; }
    public void setDailyLlmBudgetUsd(BigDecimal dailyLlmBudgetUsd) { this.dailyLlmBudgetUsd = dailyLlmBudgetUsd; }
    public int getMaxActiveSources() { return maxActiveSources; }
    public void setMaxActiveSources(int maxActiveSources) { this.maxActiveSources = maxActiveSources; }
    public int getMaxJobsPerDay() { return maxJobsPerDay; }
    public void setMaxJobsPerDay(int maxJobsPerDay) { this.maxJobsPerDay = maxJobsPerDay; }
    public int getMaxScansPerDay() { return maxScansPerDay; }
    public void setMaxScansPerDay(int maxScansPerDay) { this.maxScansPerDay = maxScansPerDay; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
