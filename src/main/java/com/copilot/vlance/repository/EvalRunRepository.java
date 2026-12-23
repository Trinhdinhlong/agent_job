package com.copilot.vlance.repository;

import com.copilot.vlance.domain.EvalRunEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EvalRunRepository extends JpaRepository<EvalRunEntity, Long> {

    Optional<EvalRunEntity> findTopByOrderByCreatedAtDesc();

    List<EvalRunEntity> findTop10ByOrderByCreatedAtDesc();
}
