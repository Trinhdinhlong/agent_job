package com.copilot.vlance.repository;

import com.copilot.vlance.domain.TenantSubscriptionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TenantSubscriptionRepository extends JpaRepository<TenantSubscriptionEntity, Long> {
    Optional<TenantSubscriptionEntity> findByTenantId(Long tenantId);
}
