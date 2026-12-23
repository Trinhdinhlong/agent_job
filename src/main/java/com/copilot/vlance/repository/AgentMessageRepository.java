package com.copilot.vlance.repository;

import com.copilot.vlance.domain.AgentMessageEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AgentMessageRepository extends JpaRepository<AgentMessageEntity, Long> {
    List<AgentMessageEntity> findByTenantIdOrderByCreatedAtDesc(Long tenantId, Pageable pageable);
}
