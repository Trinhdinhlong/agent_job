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
@Table(name = "policy_proposals", indexes = {
        @Index(name = "idx_policy_proposal_status", columnList = "status")
})
public class PolicyProposalEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "proposed_keyword", nullable = false, length = 128)
    private String proposedKeyword;

    @Column(name = "source_reason", length = 255)
    private String sourceReason;

    @Column(name = "occurrence_count", nullable = false)
    private int occurrenceCount;

    @Column(name = "status", nullable = false, length = 32)
    private String status = "PENDING"; // PENDING, APPROVED, REJECTED

    @Column(name = "policy_version")
    private Integer policyVersion;

    @Column(name = "backup_snapshot", columnDefinition = "TEXT")
    private String backupSnapshot;

    @Column(name = "reviewed_by", length = 100)
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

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

    public String getProposedKeyword() {
        return proposedKeyword;
    }

    public void setProposedKeyword(String proposedKeyword) {
        this.proposedKeyword = proposedKeyword;
    }

    public String getSourceReason() {
        return sourceReason;
    }

    public void setSourceReason(String sourceReason) {
        this.sourceReason = sourceReason;
    }

    public int getOccurrenceCount() {
        return occurrenceCount;
    }

    public void setOccurrenceCount(int occurrenceCount) {
        this.occurrenceCount = occurrenceCount;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getPolicyVersion() {
        return policyVersion;
    }

    public void setPolicyVersion(Integer policyVersion) {
        this.policyVersion = policyVersion;
    }

    public String getBackupSnapshot() {
        return backupSnapshot;
    }

    public void setBackupSnapshot(String backupSnapshot) {
        this.backupSnapshot = backupSnapshot;
    }

    public String getReviewedBy() {
        return reviewedBy;
    }

    public void setReviewedBy(String reviewedBy) {
        this.reviewedBy = reviewedBy;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public void setReviewedAt(Instant reviewedAt) {
        this.reviewedAt = reviewedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
