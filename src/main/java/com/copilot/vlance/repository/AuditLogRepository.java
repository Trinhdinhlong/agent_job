package com.copilot.vlance.repository;

import com.copilot.vlance.domain.AuditLogEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Append-only repository for {@link AuditLogEntity}:
 * intentionally extends Spring Data {@link Repository} (not JpaRepository/CrudRepository)
 * so delete/update operations are unavailable at compile time.
 */
public interface AuditLogRepository extends Repository<AuditLogEntity, Long> {

    AuditLogEntity save(AuditLogEntity entity);

    Optional<AuditLogEntity> findById(Long id);

    List<AuditLogEntity> findAll();

    Page<AuditLogEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<AuditLogEntity> findByActionOrderByCreatedAtDesc(String action, Pageable pageable);

    Page<AuditLogEntity> findByActionInAndCreatedAtAfterOrderByCreatedAtDesc(List<String> actions, Instant since, Pageable pageable);

    long countByAction(String action);

    long countByActionAndCreatedAtAfter(String action, Instant since);
}
