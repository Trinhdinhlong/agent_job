package com.copilot.vlance.repository;

import com.copilot.vlance.domain.LlmUsageLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface LlmUsageLogRepository extends JpaRepository<LlmUsageLogEntity, Long> {

    List<LlmUsageLogEntity> findByCreatedAtAfterOrderByCreatedAtDesc(Instant since);

    List<LlmUsageLogEntity> findByTenantIdAndCreatedAtAfterOrderByCreatedAtDesc(Long tenantId, Instant since);
}
