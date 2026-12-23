package com.copilot.vlance.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Isolated memory entry scoped strictly by (tenantId, department, agentCode[, jobId])
 * so specialist agents never pollute each other's domain context.
 */
@Entity
@Table(name = "agent_memories")
public class AgentMemoryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId = 1L;

    @Column(name = "department", nullable = false, length = 32)
    private String department;

    @Column(name = "agent_code", nullable = false, length = 48)
    private String agentCode;

    @Column(name = "job_id")
    private Long jobId;

    @Column(name = "memory_type", nullable = false, length = 24)
    private String memoryType = "CONVERSATION";

    @Column(name = "sender", nullable = false, length = 16)
    private String sender = "AGENT";

    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public Long getId() { return id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }
    public String getAgentCode() { return agentCode; }
    public void setAgentCode(String agentCode) { this.agentCode = agentCode; }
    public Long getJobId() { return jobId; }
    public void setJobId(Long jobId) { this.jobId = jobId; }
    public String getMemoryType() { return memoryType; }
    public void setMemoryType(String memoryType) { this.memoryType = memoryType; }
    public String getSender() { return sender; }
    public void setSender(String sender) { this.sender = sender; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public Instant getCreatedAt() { return createdAt; }
}
