package com.copilot.vlance.repository;

import com.copilot.vlance.domain.ScanLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface ScanLogRepository extends JpaRepository<ScanLog, Long> {

    List<ScanLog> findTop10ByOrderByStartedAtDesc();

    List<ScanLog> findByStartedAtAfterOrderByStartedAtDesc(Instant since);
}
