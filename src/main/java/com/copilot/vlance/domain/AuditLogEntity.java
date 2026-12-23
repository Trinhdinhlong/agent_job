package com.copilot.vlance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Append-only audit log table (never updated or deleted at application layer).
 * Annotated with Hibernate @Immutable and updatable = false on all columns.
 * All JSON payloads are scrubbed via LogMasker before insert.
 */
@Entity
@Immutable
@Table(name = "audit_logs", indexes = {
        @Index(name = "idx_audit_tenant_time", columnList = "tenant_id, created_at"),
        @Index(name = "idx_audit_target", columnList = "target_type, target_id, created_at"),
        @Index(name = "idx_audit_actor_time", columnList = "actor, created_at"),
        @Index(name = "idx_audit_action_time", columnList = "action, created_at")
})
public class AuditLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private Long tenantId = 1L;

    @Column(name = "actor", nullable = false, updatable = false, length = 120)
    private String actor = "system";

    @Column(name = "actor_type", nullable = false, updatable = false, length = 32)
    private String actorType = "SYSTEM"; // ADMIN_UI | TELEGRAM | SYSTEM

    @Column(name = "action", nullable = false, updatable = false, length = 64)
    private String action;

    @Column(name = "target_type", nullable = false, updatable = false, length = 64)
    private String targetType = "SYSTEM";

    @Column(name = "target_id", nullable = false, updatable = false, length = 128)
    private String targetId = "0";

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "before_hash", updatable = false, length = 64, columnDefinition = "CHAR(64)")
    private String beforeHash;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "after_hash", updatable = false, length = 64, columnDefinition = "CHAR(64)")
    private String afterHash;

    @Column(name = "before_json", updatable = false, columnDefinition = "TEXT")
    private String beforeJson;

    @Column(name = "after_json", updatable = false, columnDefinition = "TEXT")
    private String afterJson;

    @Column(name = "details", updatable = false, columnDefinition = "TEXT")
    private String details;

    @Column(name = "request_ip", updatable = false, length = 64)
    private String requestIp;

    @Column(name = "user_agent", updatable = false, length = 255)
    private String userAgent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) this.createdAt = Instant.now();
        if (this.tenantId == null) this.tenantId = 1L;
        if (this.actorType == null || this.actorType.isBlank()) this.actorType = "SYSTEM";
        if (this.targetType == null || this.targetType.isBlank()) this.targetType = "SYSTEM";
        if (this.targetId == null || this.targetId.isBlank()) this.targetId = "0";
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId == null ? 1L : tenantId; }
    public String getActor() { return actor; }
    public void setActor(String actor) { this.actor = actor; }
    public String getActorType() { return actorType; }
    public void setActorType(String actorType) { this.actorType = actorType; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getTargetType() { return targetType; }
    public void setTargetType(String targetType) { this.targetType = targetType; }
    public String getTargetId() { return targetId; }
    public void setTargetId(String targetId) { this.targetId = targetId; }
    public String getBeforeHash() { return beforeHash; }
    public void setBeforeHash(String beforeHash) { this.beforeHash = beforeHash; }
    public String getAfterHash() { return afterHash; }
    public void setAfterHash(String afterHash) { this.afterHash = afterHash; }
    public String getBeforeJson() { return beforeJson; }
    public void setBeforeJson(String beforeJson) { this.beforeJson = beforeJson; }
    public String getAfterJson() { return afterJson; }
    public void setAfterJson(String afterJson) { this.afterJson = afterJson; }
    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }
    public String getRequestIp() { return requestIp; }
    public void setRequestIp(String requestIp) { this.requestIp = requestIp; }
    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
