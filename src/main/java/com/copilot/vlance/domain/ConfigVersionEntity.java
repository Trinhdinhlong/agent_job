package com.copilot.vlance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Immutable version history for `skill-profile.yaml` with SHA-256 integrity hash
 * and non-destructive rollback lineage (`rollback_from_id`).
 */
@Entity
@Table(
        name = "config_versions",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_config_version", columnNames = {"tenant_id", "config_key", "version_number"})
        },
        indexes = {
                @Index(name = "idx_config_tenant_status", columnList = "tenant_id, config_key, status")
        }
)
public class ConfigVersionEntity {

    public static final String DEFAULT_CONFIG_KEY = "skill-profile.yaml";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId = 1L;

    @Column(name = "config_key", nullable = false, length = 64)
    private String configKey = DEFAULT_CONFIG_KEY;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(name = "content_yaml", columnDefinition = "MEDIUMTEXT", nullable = false)
    private String contentYaml;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "content_sha256", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String contentSha256;

    @Column(name = "blacklisted_keywords_csv", columnDefinition = "TEXT")
    private String blacklistedKeywordsCsv;

    @Column(name = "change_summary", nullable = false, length = 500)
    private String changeSummary;

    @Column(name = "source_proposal_id")
    private Long sourceProposalId;

    @Column(name = "status", nullable = false, length = 24)
    private String status = "DRAFT"; // DRAFT | ACTIVE | SUPERSEDED | ROLLED_BACK

    @Column(name = "rollback_from_id")
    private Long rollbackFromId;

    @Column(name = "active_key", length = 64, insertable = false, updatable = false)
    private String activeKey;

    @Column(name = "created_by", nullable = false, length = 120)
    private String createdBy = "system";

    @Column(name = "approved_by", length = 120)
    private String approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) this.createdAt = Instant.now();
        if (this.tenantId == null) this.tenantId = 1L;
        if (this.configKey == null || this.configKey.isBlank()) this.configKey = DEFAULT_CONFIG_KEY;
        if (this.createdBy == null || this.createdBy.isBlank()) this.createdBy = "system";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId == null ? 1L : tenantId; }
    public String getConfigKey() { return configKey; }
    public void setConfigKey(String configKey) { this.configKey = configKey; }
    public int getVersionNumber() { return versionNumber; }
    public void setVersionNumber(int versionNumber) { this.versionNumber = versionNumber; }
    public String getContentYaml() { return contentYaml; }
    public void setContentYaml(String contentYaml) { this.contentYaml = contentYaml; }
    public String getContentSha256() { return contentSha256; }
    public void setContentSha256(String contentSha256) { this.contentSha256 = contentSha256; }
    public String getBlacklistedKeywordsCsv() { return blacklistedKeywordsCsv; }
    public void setBlacklistedKeywordsCsv(String blacklistedKeywordsCsv) { this.blacklistedKeywordsCsv = blacklistedKeywordsCsv; }
    public String getChangeSummary() { return changeSummary; }
    public void setChangeSummary(String changeSummary) { this.changeSummary = changeSummary; }
    public Long getSourceProposalId() { return sourceProposalId; }
    public void setSourceProposalId(Long sourceProposalId) { this.sourceProposalId = sourceProposalId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getRollbackFromId() { return rollbackFromId; }
    public void setRollbackFromId(Long rollbackFromId) { this.rollbackFromId = rollbackFromId; }
    public String getActiveKey() { return activeKey; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public String getApprovedBy() { return approvedBy; }
    public void setApprovedBy(String approvedBy) { this.approvedBy = approvedBy; }
    public Instant getApprovedAt() { return approvedAt; }
    public void setApprovedAt(Instant approvedAt) { this.approvedAt = approvedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
