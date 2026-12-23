package com.copilot.vlance.repository;

import com.copilot.vlance.domain.BillingOrderEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BillingOrderRepository extends JpaRepository<BillingOrderEntity, Long> {
    Optional<BillingOrderEntity> findByIdempotencyKey(String idempotencyKey);
    boolean existsByIdempotencyKey(String idempotencyKey);
    List<BillingOrderEntity> findByTenantIdOrderByCreatedAtDesc(Long tenantId);
}
