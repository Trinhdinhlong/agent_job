package com.copilot.vlance.repository;

import com.copilot.vlance.domain.JobMilestoneEntity;
import com.copilot.vlance.domain.MilestoneStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface JobMilestoneRepository extends JpaRepository<JobMilestoneEntity, Long> {

    List<JobMilestoneEntity> findByJobIdOrderByIdAsc(Long jobId);

    List<JobMilestoneEntity> findByStatusNot(MilestoneStatus status);
}
