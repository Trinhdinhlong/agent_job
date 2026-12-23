package com.copilot.vlance.repository;

import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface JobRepository extends JpaRepository<JobEntity, Long>, JpaSpecificationExecutor<JobEntity> {

    Optional<JobEntity> findBySourceAndExternalId(JobSource source, String externalId);

    Optional<JobEntity> findByTenantIdAndSourceAndExternalId(Long tenantId, JobSource source, String externalId);

    Optional<JobEntity> findByIdAndTenantId(Long id, Long tenantId);

    boolean existsBySourceAndExternalId(JobSource source, String externalId);

    boolean existsByTenantIdAndSourceAndExternalId(Long tenantId, JobSource source, String externalId);

    List<JobEntity> findTop20ByOrderByCreatedAtDesc();

    List<JobEntity> findByStatusOrderByCreatedAtDesc(JobStatus status);

    List<JobEntity> findTop10ByTotalScoreGreaterThanEqualOrderByTotalScoreDescCreatedAtDesc(int minScore);

    long countByStatus(JobStatus status);

    long countBySource(JobSource source);

    long countByGuardrailPassedFalse();

    long countByCreatedAtAfter(Instant since);

    long countByTotalScoreGreaterThanEqualAndCreatedAtAfter(int minScore, Instant since);

    List<JobEntity> findByCreatedAtAfter(Instant since);
}
