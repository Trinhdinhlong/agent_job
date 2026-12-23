package com.copilot.vlance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "feedback_events", indexes = {
        @Index(name = "idx_feedback_tenant", columnList = "tenant_id"),
        @Index(name = "idx_feedback_action_created", columnList = "action, created_at"),
        @Index(name = "idx_feedback_created", columnList = "created_at")
})
public class FeedbackEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId = 1L;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "job_id")
    private JobEntity job;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, length = 32)
    private FeedbackAction action;

    @Column(name = "note", columnDefinition = "TEXT")
    private String note;

    @Column(name = "original_draft", columnDefinition = "TEXT")
    private String originalDraft;

    @Column(name = "edited_draft", columnDefinition = "TEXT")
    private String editedDraft;

    @Column(name = "excluded_from_few_shot", nullable = false)
    private boolean excludedFromFewShot = false;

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

    public JobEntity getJob() {
        return job;
    }

    public void setJob(JobEntity job) {
        this.job = job;
    }

    public FeedbackAction getAction() {
        return action;
    }

    public void setAction(FeedbackAction action) {
        this.action = action;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public String getOriginalDraft() {
        return originalDraft;
    }

    public void setOriginalDraft(String originalDraft) {
        this.originalDraft = originalDraft;
    }

    public String getEditedDraft() {
        return editedDraft;
    }

    public void setEditedDraft(String editedDraft) {
        this.editedDraft = editedDraft;
    }

    public boolean isExcludedFromFewShot() {
        return excludedFromFewShot;
    }

    public void setExcludedFromFewShot(boolean excludedFromFewShot) {
        this.excludedFromFewShot = excludedFromFewShot;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
