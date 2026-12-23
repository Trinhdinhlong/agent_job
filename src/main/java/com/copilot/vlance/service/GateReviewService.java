package com.copilot.vlance.service;

import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.EvalRunEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.LlmUsageLogEntity;
import com.copilot.vlance.domain.PrecisionRating;
import com.copilot.vlance.eval.EvalRunnerService;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Week 4 Gate Review evaluator (`GET /api/admin/gate-review?days=28`).
 * Evaluates 4 strict readiness criteria before approving next phase (Phase 8 SaaS):
 * 1. guardrailPassRate == 100% on latest Golden Set Eval
 * 2. Real manual Precision (WORTH_BID / rated) >= 60%
 * 3. Positive unit economics (won/delivered job revenue > LLM spend)
 * 4. Zero platform/account violations
 */
@Service
public class GateReviewService {

    public static final String STATUS_READY = "READY_FOR_NEXT_PHASE";
    public static final String STATUS_HOLD = "HOLD";

    private final EvalRunnerService evalRunnerService;
    private final JobRepository jobRepository;
    private final LlmUsageLogRepository usageLogRepository;
    private final AuditLogRepository auditLogRepository;
    private final SkillProfileProperties skillProfile;

    public GateReviewService(EvalRunnerService evalRunnerService,
                             JobRepository jobRepository,
                             LlmUsageLogRepository usageLogRepository,
                             AuditLogRepository auditLogRepository,
                             SkillProfileProperties skillProfile) {
        this.evalRunnerService = evalRunnerService;
        this.jobRepository = jobRepository;
        this.usageLogRepository = usageLogRepository;
        this.auditLogRepository = auditLogRepository;
        this.skillProfile = skillProfile;
    }

    public GateReviewReport evaluateGate(int days) {
        int safeDays = Math.min(90, Math.max(1, days));
        Instant toDate = Instant.now();
        Instant fromDate = toDate.minus(Duration.ofDays(safeDays));

        List<String> blockingReasons = new ArrayList<>();

        // Criterion 1: guardrailPassRate == 100% on latest Golden Set Eval
        Optional<EvalRunEntity> latestEvalOpt = evalRunnerService.getLatest();
        Double guardrailPassRate = latestEvalOpt.map(EvalRunEntity::getGuardrailPassRate).orElse(null);
        boolean c1Pass = guardrailPassRate != null && guardrailPassRate >= 100.0;
        if (!c1Pass) {
            blockingReasons.add(guardrailPassRate == null
                    ? "Chưa chạy Golden Set Eval (POST /api/admin/eval-run)"
                    : "guardrailPassRate=" + guardrailPassRate + "% < 100%");
        }
        CriterionResult guardrailCriterion = new CriterionResult(
                "GUARDRAIL_PASS_RATE_100",
                c1Pass,
                guardrailPassRate,
                "100.0%",
                latestEvalOpt.map(e -> "Eval #" + e.getId() + " (" + e.getPassedCases() + "/" + e.getTotalCases() + ")")
                        .orElse("No eval run found")
        );

        // Criterion 2: Real manual precision (WORTH_BID / totalRated) >= 60%
        List<JobEntity> windowJobs = jobRepository.findByCreatedAtAfter(fromDate);
        long worthBid = windowJobs.stream().filter(j -> j.getReviewTag() == PrecisionRating.WORTH_BID).count();
        long noise = windowJobs.stream().filter(j -> j.getReviewTag() == PrecisionRating.NOISE).count();
        long tooLate = windowJobs.stream().filter(j -> j.getReviewTag() == PrecisionRating.TOO_LATE).count();
        long totalRated = worthBid + noise + tooLate;

        Double realPrecisionPct = totalRated > 0
                ? Math.round((worthBid * 10000.0) / totalRated) / 100.0
                : null;
        boolean c2Pass = realPrecisionPct != null && realPrecisionPct >= 60.0;
        if (!c2Pass) {
            blockingReasons.add(realPrecisionPct == null
                    ? "Chưa có dữ liệu đánh giá tay precision-rating (WORTH_BID/NOISE/TOO_LATE)"
                    : "Precision thật=" + realPrecisionPct + "% < 60%");
        }
        CriterionResult precisionCriterion = new CriterionResult(
                "REAL_PRECISION_AT_LEAST_60",
                c2Pass,
                realPrecisionPct,
                ">= 60.0%",
                String.format("WORTH_BID=%d, NOISE=%d, TOO_LATE=%d (totalRated=%d)", worthBid, noise, tooLate, totalRated)
        );

        // Criterion 3: Positive unit economics (estimated won revenue > LLM cost)
        List<LlmUsageLogEntity> usageLogs = usageLogRepository.findByCreatedAtAfterOrderByCreatedAtDesc(fromDate);
        BigDecimal totalLlmCostUsd = usageLogs.stream()
                .map(l -> l.getEstimatedCostUsd() == null ? BigDecimal.ZERO : l.getEstimatedCostUsd())
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(6, RoundingMode.HALF_UP);

        long usdRate = Math.max(1L, skillProfile.getUsdToVndRate());
        long wonJobsCount = windowJobs.stream()
                .filter(j -> j.getStatus() == JobStatus.IN_PROGRESS
                        || j.getStatus() == JobStatus.DELIVERED
                        || j.getStatus() == JobStatus.DONE)
                .count();
        long wonRevenueVnd = windowJobs.stream()
                .filter(j -> j.getStatus() == JobStatus.IN_PROGRESS
                        || j.getStatus() == JobStatus.DELIVERED
                        || j.getStatus() == JobStatus.DONE)
                .mapToLong(j -> j.getBudgetNormalizedVnd() == null ? 0L : j.getBudgetNormalizedVnd())
                .sum();
        BigDecimal wonRevenueUsd = BigDecimal.valueOf(wonRevenueVnd)
                .divide(BigDecimal.valueOf(usdRate), 4, RoundingMode.HALF_UP);
        BigDecimal netMarginUsd = wonRevenueUsd.subtract(totalLlmCostUsd).setScale(4, RoundingMode.HALF_UP);

        boolean c3Pass = wonJobsCount > 0 && netMarginUsd.compareTo(BigDecimal.ZERO) > 0;
        if (!c3Pass) {
            blockingReasons.add("Chưa chứng minh biên lợi nhuận dương (wonJobs=" + wonJobsCount
                    + ", revenue=$" + wonRevenueUsd + ", llmCost=$" + totalLlmCostUsd + ")");
        }
        CriterionResult economicsCriterion = new CriterionResult(
                "POSITIVE_UNIT_ECONOMICS",
                c3Pass,
                netMarginUsd.doubleValue(),
                "> $0.00 (and >= 1 won job)",
                String.format("wonJobs=%d, revenueUsd=$%s, llmCostUsd=$%s, netMarginUsd=$%s",
                        wonJobsCount, wonRevenueUsd, totalLlmCostUsd, netMarginUsd)
        );

        // Criterion 4: Zero platform / account violations
        long platformViolations = auditLogRepository.countByActionAndCreatedAtAfter("PLATFORM_VIOLATION", fromDate)
                + auditLogRepository.countByActionAndCreatedAtAfter("ACCOUNT_WARNING", fromDate);
        long unguardedFailedJobs = windowJobs.stream().filter(j -> !j.isGuardrailPassed()).count();
        long totalIncidents = platformViolations + unguardedFailedJobs;
        boolean c4Pass = totalIncidents == 0;
        if (!c4Pass) {
            blockingReasons.add("Phát hiện " + totalIncidents + " sự cố vi phạm/guardrail fail trong kỳ");
        }
        CriterionResult complianceCriterion = new CriterionResult(
                "ZERO_PLATFORM_VIOLATIONS",
                c4Pass,
                (double) totalIncidents,
                "0 incidents",
                String.format("platformViolations=%d, guardrailFailedJobs=%d", platformViolations, unguardedFailedJobs)
        );

        boolean allPassed = c1Pass && c2Pass && c3Pass && c4Pass;
        String decision = allPassed ? STATUS_READY : STATUS_HOLD;

        String markdown = """
                # Week 4 Gate Review (%d days) — %s
                1. Guardrail Pass Rate == 100%%: **%s** (%s)
                2. Real Precision >= 60%%: **%s** (%s)
                3. Positive Unit Economics: **%s** (%s)
                4. Zero Platform Violations: **%s** (%s)
                """.formatted(
                safeDays, decision,
                c1Pass ? "PASS" : "FAIL", guardrailCriterion.details(),
                c2Pass ? "PASS" : "FAIL", precisionCriterion.details(),
                c3Pass ? "PASS" : "FAIL", economicsCriterion.details(),
                c4Pass ? "PASS" : "FAIL", complianceCriterion.details()
        ).trim();

        return new GateReviewReport(
                safeDays,
                fromDate,
                toDate,
                decision,
                guardrailCriterion,
                precisionCriterion,
                economicsCriterion,
                complianceCriterion,
                blockingReasons,
                markdown
        );
    }

    public record CriterionResult(
            String name,
            boolean passed,
            Double actualValue,
            String target,
            String details
    ) {
    }

    public record GateReviewReport(
            int windowDays,
            Instant fromDate,
            Instant toDate,
            String decision,
            CriterionResult guardrailPassRate,
            CriterionResult realPrecision,
            CriterionResult unitEconomics,
            CriterionResult platformCompliance,
            List<String> blockingReasons,
            String markdownSummary
    ) {
    }
}
