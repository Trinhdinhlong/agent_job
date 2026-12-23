package com.copilot.vlance.scheduler;

import com.copilot.vlance.collector.AntiBanUtil;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.service.JobPipelineService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Periodic multi-platform job scanner (default every 20 minutes, configurable in application.yml)
 * with randomized 1-5s jitter and non-overlapping execution lock.
 * Also supports manual trigger via `scanNow(...)` (`POST /api/admin/scan-now`).
 */
@Component
public class JobScanScheduler {

    private static final Logger log = LoggerFactory.getLogger(JobScanScheduler.class);

    private final JobPipelineService pipelineService;
    private final CopilotProperties properties;
    private final AntiBanUtil antiBan;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public JobScanScheduler(JobPipelineService pipelineService,
                            CopilotProperties properties,
                            AntiBanUtil antiBan) {
        this.pipelineService = pipelineService;
        this.properties = properties;
        this.antiBan = antiBan;
    }

    @Scheduled(
            initialDelayString = "${copilot.scan-initial-delay-ms:15000}",
            fixedDelayString = "${copilot.scan-interval-ms:1200000}"
    )
    public void scheduledScan() {
        if (!properties.isSchedulerEnabled()) {
            return;
        }
        if (!running.compareAndSet(false, true)) {
            log.warn("[JobScanScheduler] Previous scan is still running; skipping this cycle.");
            return;
        }
        try {
            antiBan.randomDelay(properties.getScanJitterMinMs(), properties.getScanJitterMaxMs());
            pipelineService.runDetailedScan(null);
        } finally {
            running.set(false);
        }
    }

    public JobPipelineService.ScanReport scanNow(JobSource sourceFilter) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("A scan is already in progress. Please try again shortly.");
        }
        try {
            log.info("[JobScanScheduler] Manual scan triggered (sourceFilter={})", sourceFilter == null ? "ALL" : sourceFilter);
            return pipelineService.runDetailedScan(sourceFilter);
        } finally {
            running.set(false);
        }
    }
}
