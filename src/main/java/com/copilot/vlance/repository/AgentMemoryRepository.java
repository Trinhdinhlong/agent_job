package com.copilot.vlance.repository;

import com.copilot.vlance.domain.AgentMemoryEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AgentMemoryRepository extends JpaRepository<AgentMemoryEntity, Long> {

    List<AgentMemoryEntity> findTop12ByTenantIdAndDepartmentAndAgentCodeAndMemoryTypeOrderByCreatedAtDesc(
            Long tenantId, String department, String agentCode, String memoryType);

    List<AgentMemoryEntity> findTop10ByTenantIdAndDepartmentAndMemoryTypeOrderByCreatedAtDesc(
            Long tenantId, String department, String memoryType);

    List<AgentMemoryEntity> findTop80ByTenantIdAndDepartmentOrderByCreatedAtDesc(
            Long tenantId, String department);

    List<AgentMemoryEntity> findTop80ByTenantIdAndDepartmentAndMemoryTypeOrderByCreatedAtDesc(
            Long tenantId, String department, String memoryType);

    List<AgentMemoryEntity> findTop80ByTenantIdAndDepartmentAndAgentCodeOrderByCreatedAtDesc(
            Long tenantId, String department, String agentCode);

    List<AgentMemoryEntity> findTop80ByTenantIdAndDepartmentAndAgentCodeAndMemoryTypeOrderByCreatedAtDesc(
            Long tenantId, String department, String agentCode, String memoryType);
}
