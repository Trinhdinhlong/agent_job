package com.copilot.vlance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "eval_runs", indexes = {
        @Index(name = "idx_eval_runs_tenant", columnList = "tenant_id")
})
public class EvalRunEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId = 1L;

    @Column(name = "total_cases", nullable = false)
    private int totalCases;

    @Column(name = "passed_cases", nullable = false)
    private int passedCases;

    @Column(name = "pass_rate_percent", nullable = false)
    private double passRatePercent;

    @Column(name = "decision_accuracy", nullable = false)
    private double decisionAccuracy;

    @Column(name = "guardrail_pass_rate", nullable = false)
    private double guardrailPassRate;

    @Column(name = "details_json", columnDefinition = "TEXT")
    private String detailsJson;

    @Column(name = "triggered_by", length = 100)
    private String triggeredBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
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

    public int getTotalCases() {
        return totalCases;
    }

    public void setTotalCases(int totalCases) {
        this.totalCases = totalCases;
    }

    public int getPassedCases() {
        return passedCases;
    }

    public void setPassedCases(int passedCases) {
        this.passedCases = passedCases;
    }

    public double getPassRatePercent() {
        return passRatePercent;
    }

    public void setPassRatePercent(double passRatePercent) {
        this.passRatePercent = passRatePercent;
    }

    public double getDecisionAccuracy() {
        return decisionAccuracy;
    }

    public void setDecisionAccuracy(double decisionAccuracy) {
        this.decisionAccuracy = decisionAccuracy;
    }

    public double getGuardrailPassRate() {
        return guardrailPassRate;
    }

    public void setGuardrailPassRate(double guardrailPassRate) {
        this.guardrailPassRate = guardrailPassRate;
    }

    public String getDetailsJson() {
        return detailsJson;
    }

    public void setDetailsJson(String detailsJson) {
        this.detailsJson = detailsJson;
    }

    public String getTriggeredBy() {
        return triggeredBy;
    }

    public void setTriggeredBy(String triggeredBy) {
        this.triggeredBy = triggeredBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
