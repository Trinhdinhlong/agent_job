package com.copilot.vlance.service;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.collector.PlatformJobCollector;
import com.copilot.vlance.collector.ScrapedJob;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.ScanLog;
import com.copilot.vlance.repository.ScanLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Multi-platform scan orchestrator with per-platform and per-job exception isolation.
 * Logs exact metrics: fetched / skipped (duplicate) / filtered_out / notified.
 * Fires an HTML-change alert to Telegram when a platform returns 0 jobs 2 consecutive times.
 */
@Service
public class JobPipelineService {

    private static final Logger log = LoggerFactory.getLogger(JobPipelineService.class);

    private final List<PlatformJobCollector> collectors;
    private final JobWorkflowService workflowService;
    private final ScanLogRepository scanLogRepository;
    private final CopilotProperties properties;
    private final TelegramApiClient telegramApiClient;
    private final AuditLogService auditLogService;
    private final Map<JobSource, AtomicInteger> consecutiveZeroScans = new ConcurrentHashMap<>();

    public JobPipelineService(List<PlatformJobCollector> collectors,
                              JobWorkflowService workflowService,
                              ScanLogRepository scanLogRepository,
                              CopilotProperties properties,
                              TelegramApiClient telegramApiClient,
                              AuditLogService auditLogService) {
        this.collectors = collectors;
        this.workflowService = workflowService;
        this.scanLogRepository = scanLogRepository;
        this.properties = properties;
        this.telegramApiClient = telegramApiClient;
        this.auditLogService = auditLogService;
    }

    public ScanLog runScanPipeline() {
        return runDetailedScan(null).scanLog();
    }

    public ScanReport runDetailedScan(JobSource sourceFilter) {
        Instant startedAt = Instant.now();
        List<PlatformScanStats> platformStats = new ArrayList<>();
        List<String> usedCollectors = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        int totalFetched = 0;
        int totalSkippedDuplicate = 0;
        int totalFilteredOut = 0;
        int totalNotified = 0;
        int totalNew = 0;
        int totalPassedRule = 0;

        for (PlatformJobCollector collector : collectors) {
            if (sourceFilter != null && collector.source() != sourceFilter) {
                continue;
            }
            if (!collector.isEnabled()) {
                log.info("[Scanner] Platform {} is disabled — skipping.", collector.source());
                continue;
            }

            usedCollectors.add(collector.source().name());
            int fetched = 0;
            int skippedDuplicate = 0;
            int filteredOut = 0;
            int notified = 0;
            int passedRule = 0;
            String platformError = null;

            try {
                List<ScrapedJob> scrapedJobs = collector.fetchNewJobs();
                fetched = scrapedJobs.size();
                trackConsecutiveZeroScans(collector.source(), fetched);

                for (ScrapedJob scraped : scrapedJobs) {
                    try {
                        JobWorkflowService.JobWorkflowResult res = workflowService.processJob(JobDto.fromScrapedJob(scraped));
                        if (res.deduplicated()) {
                            skippedDuplicate++;
                        } else if (res.filteredOut()) {
                            filteredOut++;
                        } else {
                            passedRule++;
                            if (res.telegramNotified()) {
                                notified++;
                            }
                        }
                    } catch (Exception jobEx) {
                        log.warn("[Scanner][{}] Error processing job '{}': {}",
                                collector.source(), scraped.externalId(), jobEx.getMessage());
                    }
                }
            } catch (Exception platformEx) {
                platformError = platformEx.getMessage();
                errors.add(collector.source() + ": " + platformError);
                log.error("[Scanner][{}] Platform scan failed (isolated — other platforms continue): {}",
                        collector.source(), platformError, platformEx);
            }

            log.info("[Scanner][{}] fetched={} / skipped(duplicate)={} / filtered_out={} / notified={}{}",
                    collector.source(), fetched, skippedDuplicate, filteredOut, notified,
                    platformError == null ? "" : " / error=" + platformError);

            platformStats.add(new PlatformScanStats(
                    collector.source(), fetched, skippedDuplicate, filteredOut, notified, platformError
            ));

            totalFetched += fetched;
            totalSkippedDuplicate += skippedDuplicate;
            totalFilteredOut += filteredOut;
            totalNotified += notified;
            totalNew += (fetched - skippedDuplicate);
            totalPassedRule += passedRule;
        }

        ScanLog scanLog = new ScanLog();
        scanLog.setStartedAt(startedAt);
        scanLog.setFinishedAt(Instant.now());
        scanLog.setCollectorUsed(String.join(",", usedCollectors));
        scanLog.setFetchedCount(totalFetched);
        scanLog.setSkippedDuplicateCount(totalSkippedDuplicate);
        scanLog.setFilteredOutCount(totalFilteredOut);
        scanLog.setNewCount(totalNew);
        scanLog.setPassedRuleCount(totalPassedRule);
        scanLog.setNotifiedCount(totalNotified);
        scanLog.setDryRun(properties.getCollector().isDryRun());
        if (!errors.isEmpty()) {
            scanLog.setErrorMessage(String.join(" | ", errors));
        }
        scanLog = scanLogRepository.save(scanLog);

        log.info("[Scanner][TOTAL] fetched={} / skipped(duplicate)={} / filtered_out={} / notified={}",
                totalFetched, totalSkippedDuplicate, totalFilteredOut, totalNotified);

        return new ScanReport(
                scanLog,
                totalFetched,
                totalSkippedDuplicate,
                totalFilteredOut,
                totalNotified,
                platformStats
        );
    }

    public JobEntity processScrapedJob(ScrapedJob scraped) {
        return workflowService.processJob(JobDto.fromScrapedJob(scraped)).job();
    }

    public void resetZeroScanCounters() {
        consecutiveZeroScans.clear();
    }

    public int getZeroScanStreak(JobSource source) {
        AtomicInteger counter = consecutiveZeroScans.get(source);
        return counter == null ? 0 : counter.get();
    }

    private void trackConsecutiveZeroScans(JobSource source, int fetched) {
        AtomicInteger counter = consecutiveZeroScans.computeIfAbsent(source, k -> new AtomicInteger(0));
        if (fetched > 0) {
            counter.set(0);
            return;
        }
        int streak = counter.incrementAndGet();
        if (streak >= 2) {
            String msg = "Nền tảng " + source + " trả về 0 job " + streak
                    + " lần quét liên tiếp — có thể sàn đã đổi cấu trúc HTML hoặc bị chặn!";
            log.warn("[Scanner][HTML_ALERT] {}", msg);
            if (auditLogService != null) {
                auditLogService.record("system", "ZERO_JOB_HTML_ALERT", "COLLECTOR", source.name(), msg);
            }
            String chatId = properties.getTelegram().getChatId();
            if (telegramApiClient != null && telegramApiClient.isReady() && chatId != null && !chatId.isBlank()) {
                telegramApiClient.sendHtmlMessage(chatId,
                        "⚠️ <b>CẢNH BÁO ĐỔI HTML / 0 JOB</b>\n" + msg, null);
            }
        }
    }

    public record PlatformScanStats(
            JobSource source,
            int fetched,
            int skippedDuplicate,
            int filteredOut,
            int notified,
            String error
    ) {
    }

    public record ScanReport(
            ScanLog scanLog,
            int totalFetched,
            int totalSkippedDuplicate,
            int totalFilteredOut,
            int totalNotified,
            List<PlatformScanStats> platforms
    ) {
    }
}
