package com.copilot.vlance.repository;

import com.copilot.vlance.domain.JobWorkspaceEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface JobWorkspaceRepository extends JpaRepository<JobWorkspaceEntity, Long> {

    Optional<JobWorkspaceEntity> findByJobId(Long jobId);

    List<JobWorkspaceEntity> findAllByOrderByCreatedAtDesc();
}
