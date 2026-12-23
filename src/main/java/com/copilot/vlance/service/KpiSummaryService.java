package com.copilot.vlance.service;

import com.copilot.vlance.ai.LlmBudgetGuard;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.LlmUsageLogEntity;
import com.copilot.vlance.domain.PrecisionRating;
import com.copilot.vlance.domain.ScanLog;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import com.copilot.vlance.repository.ScanLogRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Computes full KPI Telemetry over a rolling N-day window for
 * `GET /api/admin/kpi-summary?days=7` and Telegram `/kpi` / `/status`.
 */
@Service
public class KpiSummaryService {

    private final JobRepository jobRepository;
    private final ScanLogRepository scanLogRepository;
    private final AuditLogRepository auditLogRepository;
    private final LlmUsageLogRepository usageLogRepository;
    private final LlmBudgetGuard llmBudgetGuard;
    private final JobPipelineService jobPipelineService;
    private final CopilotProperties properties;

    public KpiSummaryService(JobRepository jobRepository,
                             ScanLogRepository scanLogRepository,
                             AuditLogRepository auditLogRepository,
                             LlmUsageLogRepository usageLogRepository,
                             LlmBudgetGuard llmBudgetGuard,
                             JobPipelineService jobPipelineService,
                             CopilotProperties properties) {
        this.jobRepository = jobRepository;
        this.scanLogRepository = scanLogRepository;
        this.auditLogRepository = auditLogRepository;
        this.usageLogRepository = usageLogRepository;
        this.llmBudgetGuard = llmBudgetGuard;
        this.jobPipelineService = jobPipelineService;
        this.properties = properties;
    }

    public KpiSummary getSummary(int days) {
        int safeDays = Math.min(90, Math.max(1, days));
        Instant toDate = Instant.now();
        Instant fromDate = toDate.minus(Duration.ofDays(safeDays));

        List<JobEntity> windowJobs = jobRepository.findByCreatedAtAfter(fromDate);
        List<ScanLog> windowScans = scanLogRepository.findByStartedAtAfterOrderByStartedAtDesc(fromDate);

        long totalDedupedFromScans = windowScans.stream().mapToLong(ScanLog::getSkippedDuplicateCount).sum();

        Map<String, SourceJobMetrics> jobsBySource = new LinkedHashMap<>();
        for (JobSource src : JobSource.values()) {
            List<JobEntity> srcJobs = windowJobs.stream().filter(j -> j.getSource() == src).toList();
            long srcDeduped = windowScans.stream()
                    .filter(s -> s.getCollectorUsed() != null && s.getCollectorUsed().contains(src.name()))
                    .mapToLong(ScanLog::getSkippedDuplicateCount).sum();
            jobsBySource.put(src.name(), computeMetrics(srcJobs, srcDeduped));
        }
        SourceJobMetrics allMetrics = computeMetrics(windowJobs, totalDedupedFromScans);
        jobsBySource.put("ALL", allMetrics);

        // Reject breakdown
        long priceLow = 0;
        long wrongTech = 0;
        long otherReject = 0;
        for (JobEntity j : windowJobs) {
            if (j.getStatus() == JobStatus.REJECTED) {
                String fb = j.getUserFeedback() == null ? "" : j.getUserFeedback().toUpperCase(Locale.ROOT);
                if (fb.contains("PRICE_LOW")) {
                    priceLow++;
                } else if (fb.contains("WRONG_TECH")) {
                    wrongTech++;
                } else {
                    otherReject++;
                }
            }
        }
        RejectBreakdown rejectBreakdown = new RejectBreakdown(priceLow, wrongTech, otherReject);

        // Guardrail stats
        long contactBlocks = auditLogRepository.countByActionAndCreatedAtAfter("GUARDRAIL_BLOCK", fromDate);
        long scopeCreepCount = auditLogRepository.countByActionAndCreatedAtAfter("SCOPE_CREEP_ALERT", fromDate);
        long guardrailFailedJobs = windowJobs.stream().filter(j -> !j.isGuardrailPassed()).count();
        GuardrailStats guardrailStats = new GuardrailStats(contactBlocks, guardrailFailedJobs, scopeCreepCount);

        // LLM cost & budget circuit breaker
        List<LlmUsageLogEntity> usageLogs = usageLogRepository.findByCreatedAtAfterOrderByCreatedAtDesc(fromDate);
        long totalCalls = usageLogs.stream().filter(l -> !"BUDGET_BLOCKED".equalsIgnoreCase(l.getStatus())).count();
        BigDecimal totalCostUsd = usageLogs.stream()
                .map(l -> l.getEstimatedCostUsd() == null ? BigDecimal.ZERO : l.getEstimatedCostUsd())
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(6, RoundingMode.HALF_UP);

        BigDecimal avgCostPerNotified = allMetrics.notified() > 0
                ? totalCostUsd.divide(BigDecimal.valueOf(allMetrics.notified()), 6, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        LlmBudgetGuard.BudgetCheckResult budgetToday = llmBudgetGuard.checkBudget();
        double budgetUsedPctToday = (budgetToday.dailyBudgetUsd() != null && budgetToday.dailyBudgetUsd().doubleValue() > 0)
                ? Math.round((budgetToday.spentUsdToday().doubleValue() * 10000.0) / budgetToday.dailyBudgetUsd().doubleValue()) / 100.0
                : 0.0;

        LlmCostMetrics llmCost = new LlmCostMetrics(
                totalCostUsd,
                totalCalls,
                avgCostPerNotified,
                budgetUsedPctToday,
                !budgetToday.allowed(),
                budgetToday.spentUsdToday(),
                budgetToday.dailyBudgetUsd()
        );

        // Precision Proxy: (applied + chatting + inProgress + delivered) / nullIfZero(notified)
        long positiveOutcomes = allMetrics.applied() + allMetrics.chatting() + allMetrics.inProgress() + allMetrics.delivered();
        Double proxyValue = allMetrics.notified() > 0
                ? Math.round((positiveOutcomes * 10000.0) / allMetrics.notified()) / 100.0
                : null;
        PrecisionProxy precisionProxy = new PrecisionProxy(
                proxyValue,
                "(applied + chatting + inProgress + delivered) / nullIfZero(notified)",
                "Proxy metric — cross-check with manual precisionRating (WORTH_BID / NOISE / TOO_LATE) in Week 4"
        );

        // Real Manual Precision from reviewTag
        long worthBid = windowJobs.stream().filter(j -> j.getReviewTag() == PrecisionRating.WORTH_BID).count();
        long noise = windowJobs.stream().filter(j -> j.getReviewTag() == PrecisionRating.NOISE).count();
        long tooLate = windowJobs.stream().filter(j -> j.getReviewTag() == PrecisionRating.TOO_LATE).count();
        long totalRated = worthBid + noise + tooLate;
        Double realPrecisionPct = totalRated > 0 ? Math.round((worthBid * 10000.0) / totalRated) / 100.0 : null;
        ManualPrecision manualPrecision = new ManualPrecision(worthBid, noise, tooLate, realPrecisionPct);

        // Collector status (last run & 0-job streak)
        Map<String, CollectorPlatformStatus> collectorStatus = new LinkedHashMap<>();
        ScanLog latestScan = windowScans.isEmpty() ? null : windowScans.get(0);
        for (JobSource src : JobSource.values()) {
            boolean enabled = (src == JobSource.VLANCE)
                    ? properties.getCollector().getVlance().isEnabled()
                    : properties.getCollector().getFreelancer().isEnabled();
            Instant lastRun = windowScans.stream()
                    .filter(s -> s.getCollectorUsed() != null && s.getCollectorUsed().contains(src.name()))
                    .map(ScanLog::getStartedAt)
                    .findFirst()
                    .orElse(latestScan == null ? null : latestScan.getStartedAt());
            collectorStatus.put(src.name(), new CollectorPlatformStatus(
                    enabled, lastRun, jobPipelineService.getZeroScanStreak(src)));
        }

        return new KpiSummary(
                safeDays,
                fromDate,
                toDate,
                properties.getCollector().isDryRun(),
                jobsBySource,
                rejectBreakdown,
                guardrailStats,
                llmCost,
                precisionProxy,
                manualPrecision,
                collectorStatus
        );
    }

    private SourceJobMetrics computeMetrics(List<JobEntity> jobs, long deduped) {
        long fetched = jobs.size() + deduped;
        long filteredOut = jobs.stream().filter(j -> j.getStatus() == JobStatus.FILTERED_OUT).count();
        long scored = jobs.stream().filter(j -> j.getTotalScore() != null).count();
        long notified = jobs.stream().filter(j -> j.getStatus() == JobStatus.NOTIFIED
                || j.getStatus() == JobStatus.APPROVED
                || j.getStatus() == JobStatus.APPLIED
                || j.getStatus() == JobStatus.CHATTING
                || j.getStatus() == JobStatus.IN_PROGRESS
                || j.getStatus() == JobStatus.DELIVERED
                || j.getStatus() == JobStatus.DONE
                || j.getStatus() == JobStatus.REJECTED).count();
        long applied = jobs.stream().filter(j -> j.getStatus() == JobStatus.APPLIED).count();
        long chatting = jobs.stream().filter(j -> j.getStatus() == JobStatus.CHATTING).count();
        long inProgress = jobs.stream().filter(j -> j.getStatus() == JobStatus.IN_PROGRESS).count();
        long delivered = jobs.stream().filter(j -> j.getStatus() == JobStatus.DELIVERED || j.getStatus() == JobStatus.DONE).count();
        long rejected = jobs.stream().filter(j -> j.getStatus() == JobStatus.REJECTED).count();
        return new SourceJobMetrics(fetched, deduped, filteredOut, scored, notified, applied, chatting, inProgress, delivered, rejected);
    }

    public record SourceJobMetrics(
            long fetched,
            long deduped,
            long filteredOut,
            long scored,
            long notified,
            long applied,
            long chatting,
            long inProgress,
            long delivered,
            long rejected
    ) {
    }

    public record RejectBreakdown(long PRICE_LOW, long WRONG_TECH, long OTHER) {
    }

    public record GuardrailStats(long contactGuardBlocks, long guardrailFailedJobs, long scopeCreepCount) {
    }

    public record LlmCostMetrics(
            BigDecimal totalCostUsd,
            long totalCalls,
            BigDecimal avgCostPerNotifiedJobUsd,
            double budgetUsedPctToday,
            boolean circuitBreakerTripped,
            BigDecimal spentUsdToday,
            BigDecimal dailyBudgetUsd
    ) {
    }

    public record PrecisionProxy(Double value, String formula, String note) {
    }

    public record ManualPrecision(long worthBid, long noise, long tooLate, Double realPrecisionPct) {
    }

    public record CollectorPlatformStatus(boolean enabled, Instant lastRunAt, int zeroJobStreak) {
    }

    public record KpiSummary(
            int windowDays,
            Instant fromDate,
            Instant toDate,
            boolean dryRun,
            Map<String, SourceJobMetrics> jobsBySource,
            RejectBreakdown rejectBreakdown,
            GuardrailStats guardrailStats,
            LlmCostMetrics llmCost,
            PrecisionProxy precisionProxy,
            ManualPrecision manualPrecision,
            Map<String, CollectorPlatformStatus> collectorStatus
    ) {
    }
}
