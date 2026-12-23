package com.copilot.vlance.repository;

import com.copilot.vlance.domain.SearchGoalEntity;
import com.copilot.vlance.domain.SearchGoalStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SearchGoalRepository extends JpaRepository<SearchGoalEntity, Long> {

    List<SearchGoalEntity> findByTenantIdOrderByCreatedAtDesc(Long tenantId);

    List<SearchGoalEntity> findByTenantIdAndStatusOrderByCreatedAtDesc(Long tenantId, SearchGoalStatus status);

    Optional<SearchGoalEntity> findByIdAndTenantId(Long id, Long tenantId);
}
