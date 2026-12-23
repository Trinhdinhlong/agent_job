package com.copilot.vlance.repository;

import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface FeedbackEventRepository extends JpaRepository<FeedbackEventEntity, Long> {

    List<FeedbackEventEntity> findTop3ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction action);

    List<FeedbackEventEntity> findTop2ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction action);

    Page<FeedbackEventEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<FeedbackEventEntity> findByTenantIdOrderByCreatedAtDesc(Long tenantId, Pageable pageable);

    java.util.Optional<FeedbackEventEntity> findByIdAndTenantId(Long id, Long tenantId);

    List<FeedbackEventEntity> findByCreatedAtAfterOrderByCreatedAtDesc(Instant since);

    List<FeedbackEventEntity> findByActionAndCreatedAtAfterOrderByCreatedAtDesc(FeedbackAction action, Instant since);

    long countByActionAndCreatedAtAfter(FeedbackAction action, Instant since);
}
