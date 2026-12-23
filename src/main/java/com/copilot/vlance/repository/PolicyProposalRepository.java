package com.copilot.vlance.repository;

import com.copilot.vlance.domain.PolicyProposalEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PolicyProposalRepository extends JpaRepository<PolicyProposalEntity, Long> {

    List<PolicyProposalEntity> findAllByOrderByCreatedAtDesc();

    Optional<PolicyProposalEntity> findFirstByProposedKeywordIgnoreCaseAndStatus(String proposedKeyword, String status);

    long countByStatus(String status);
}
