package com.copilot.vlance.repository;

import com.copilot.vlance.domain.ProposalDraft;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProposalDraftRepository extends JpaRepository<ProposalDraft, Long> {

    List<ProposalDraft> findByJobIdOrderByVersionDesc(Long jobId);

    int countByJobId(Long jobId);
}
