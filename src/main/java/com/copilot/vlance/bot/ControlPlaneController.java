package com.copilot.vlance.bot;

import com.copilot.vlance.ai.LlmBudgetGuard;
import com.copilot.vlance.config.AdminAuthFilter;
import com.copilot.vlance.config.ConfigApplyException;
import com.copilot.vlance.config.ConfigDraftService;
import com.copilot.vlance.config.ConfigLockException;
import com.copilot.vlance.config.ConfigRollbackService;
import com.copilot.vlance.config.ConfigValidationException;
import com.copilot.vlance.config.ConfigVersionNotFoundException;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.SecretRotationService;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.ActorType;
import com.copilot.vlance.domain.AuditLogEntity;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.EvalRunEntity;
import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.LlmUsageLogEntity;
import com.copilot.vlance.domain.MilestoneStatus;
import com.copilot.vlance.domain.PolicyProposalEntity;
import com.copilot.vlance.domain.PrecisionRating;
import com.copilot.vlance.domain.ScanLog;
import com.copilot.vlance.domain.SearchGoalEntity;
import com.copilot.vlance.domain.SearchGoalStatus;
import com.copilot.vlance.domain.WorkspaceStatus;
import com.copilot.vlance.eval.EvalRunnerService;
import com.copilot.vlance.filter.ContactGuardRegex;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.FeedbackEventRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.repository.LlmUsageLogRepository;
import com.copilot.vlance.repository.ScanLogRepository;
import com.copilot.vlance.scheduler.MilestoneReminderScheduler;
import com.copilot.vlance.service.AuditLogService;
import com.copilot.vlance.service.DataRetentionService;
import com.copilot.vlance.service.DeliveryWorkspaceService;
import com.copilot.vlance.service.GateReviewService;
import com.copilot.vlance.service.GoalPlannerService;
import com.copilot.vlance.service.JobManagementService;
import com.copilot.vlance.service.KpiSummaryService;
import com.copilot.vlance.service.PolicyProposalService;
import com.copilot.vlance.service.TelegramLinkService;
import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Paginated, validated, audited REST API backing the Agent Control Plane Web UI.
 * Protected by AdminAuthFilter (`/api/admin/**`). Never returns secrets, tokens, or passwords.
 */
@RestController
@RequestMapping("/api/admin")
public class ControlPlaneController {

    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final JobRepository jobRepository;
    private final FeedbackEventRepository feedbackRepository;
    private final ScanLogRepository scanLogRepository;
    private final LlmUsageLogRepository usageLogRepository;
    private final AuditLogRepository auditLogRepository;
    private final JobManagementService managementService;
    private final AuditLogService auditLogService;
    private final PolicyProposalService policyProposalService;
    private final ConfigRollbackService configRollbackService;
    private final ConfigDraftService configDraftService;
    private final EvalRunnerService evalRunnerService;
    private final LlmBudgetGuard llmBudgetGuard;
    private final DeliveryWorkspaceService deliveryWorkspaceService;
    private final MilestoneReminderScheduler milestoneReminderScheduler;
    private final KpiSummaryService kpiSummaryService;
    private final GateReviewService gateReviewService;
    private final TelegramLinkService telegramLinkService;
    private final DataRetentionService dataRetentionService;
    private final SecretRotationService secretRotationService;
    private final GoalPlannerService goalPlannerService;
    private final ContactGuardRegex contactGuard;
    private final CopilotProperties properties;

    public ControlPlaneController(JobRepository jobRepository,
                                  FeedbackEventRepository feedbackRepository,
                                  ScanLogRepository scanLogRepository,
                                  LlmUsageLogRepository usageLogRepository,
                                  AuditLogRepository auditLogRepository,
                                  JobManagementService managementService,
                                  AuditLogService auditLogService,
                                  PolicyProposalService policyProposalService,
                                  ConfigRollbackService configRollbackService,
                                  ConfigDraftService configDraftService,
                                  EvalRunnerService evalRunnerService,
                                  LlmBudgetGuard llmBudgetGuard,
                                  DeliveryWorkspaceService deliveryWorkspaceService,
                                  MilestoneReminderScheduler milestoneReminderScheduler,
                                  KpiSummaryService kpiSummaryService,
                                  GateReviewService gateReviewService,
                                  TelegramLinkService telegramLinkService,
                                  DataRetentionService dataRetentionService,
                                  SecretRotationService secretRotationService,
                                  GoalPlannerService goalPlannerService,
                                  ContactGuardRegex contactGuard,
                                  CopilotProperties properties) {
        this.jobRepository = jobRepository;
        this.feedbackRepository = feedbackRepository;
        this.scanLogRepository = scanLogRepository;
        this.usageLogRepository = usageLogRepository;
        this.auditLogRepository = auditLogRepository;
        this.managementService = managementService;
        this.auditLogService = auditLogService;
        this.policyProposalService = policyProposalService;
        this.configRollbackService = configRollbackService;
        this.configDraftService = configDraftService;
        this.evalRunnerService = evalRunnerService;
        this.llmBudgetGuard = llmBudgetGuard;
        this.deliveryWorkspaceService = deliveryWorkspaceService;
        this.milestoneReminderScheduler = milestoneReminderScheduler;
        this.kpiSummaryService = kpiSummaryService;
        this.gateReviewService = gateReviewService;
        this.telegramLinkService = telegramLinkService;
        this.dataRetentionService = dataRetentionService;
        this.secretRotationService = secretRotationService;
        this.goalPlannerService = goalPlannerService;
        this.contactGuard = contactGuard;
        this.properties = properties;
    }

    // ==================== 1. JOBS TRIAGE ====================

    @GetMapping("/jobs")
    public Page<JobEntity> searchJobs(
            @RequestParam(required = false) JobSource source,
            @RequestParam(required = false) JobStatus status,
            @RequestParam(required = false) Integer minScore,
            @RequestParam(required = false) Boolean guardrailPassed,
            @RequestParam(required = false) PrecisionRating precisionRating,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));

        Long currentTenantId = TenantContext.currentTenantId();
        Specification<JobEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), currentTenantId));
            if (source != null) {
                predicates.add(cb.equal(root.get("source"), source));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (minScore != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("totalScore"), minScore));
            }
            if (guardrailPassed != null) {
                predicates.add(cb.equal(root.get("guardrailPassed"), guardrailPassed));
            }
            if (precisionRating != null) {
                predicates.add(cb.equal(root.get("reviewTag"), precisionRating));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        return jobRepository.findAll(spec, pageable);
    }

    @PatchMapping("/jobs/{id}/status")
    public ResponseEntity<JobEntity> updateJobStatus(@PathVariable Long id,
                                                     @Valid @RequestBody AdminStatusRequest req,
                                                     HttpServletRequest httpReq) {
        String actor = resolveActor(httpReq);
        Long tenantId = TenantContext.currentTenantId();
        if (jobRepository.findByIdAndTenantId(id, tenantId).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        try {
            JobEntity updated;
            FeedbackAction mappedAction = mapFeedbackAction(req.status(), req.feedback());
            if (mappedAction != null) {
                updated = managementService.updateStatusWithFeedbackEvent(
                        id, req.status(), req.feedback(), mappedAction, "Updated via Control Plane by " + actor);
            } else {
                updated = managementService.updateStatus(id, req.status(), req.feedback());
            }
            auditLogService.record(actor, "JOB_STATUS_UPDATE", "JOB", String.valueOf(id),
                    "Status -> " + req.status() + (req.feedback() == null ? "" : " (" + req.feedback() + ")"));
            return ResponseEntity.ok(updated);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping({"/jobs/{id}/edited-draft", "/jobs/{id}/draft-diff"})
    public ResponseEntity<?> saveEditedProposal(@PathVariable Long id,
                                                @Valid @RequestBody EditedDraftRequest req,
                                                HttpServletRequest httpReq) {
        String actor = resolveActor(httpReq);
        var jobOpt = jobRepository.findByIdAndTenantId(id, TenantContext.currentTenantId());
        if (jobOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        String originalDraft = jobOpt.get().getProposalDraft();
        try {
            ContactGuardRegex.GuardResult guard = contactGuard.check(req.editedDraft());
            FeedbackEventEntity saved = managementService.learnEditedProposal(id, req.editedDraft());

            auditLogService.recordWithDiff(actor, "PROPOSAL_EDIT", "JOB", String.valueOf(id),
                    "{\"originalDraftLen\":" + (originalDraft == null ? 0 : originalDraft.length()) + "}",
                    "{\"editedDraftLen\":" + req.editedDraft().length() + ",\"guardPassed\":" + guard.passed() + "}",
                    "Saved EDITED_PROPOSAL event #" + saved.getId() + " (guardPassed=" + guard.passed() + ")");
            if (!guard.passed()) {
                auditLogService.record(actor, "GUARDRAIL_BLOCK", "JOB", String.valueOf(id),
                        "Edited draft triggered ContactGuardRegex: " + String.join(", ", guard.violations()));
            }
            return ResponseEntity.ok(Map.of(
                    "feedbackEventId", saved.getId(),
                    "guardrailPassed", guard.passed(),
                    "guardrailViolations", guard.violations()
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    // ==================== 2. COLLECTOR HEALTH ====================

    @GetMapping({"/collector/health", "/collectors/status"})
    public Map<String, Object> collectorHealth() {
        List<ScanLog> recent = scanLogRepository.findTop10ByOrderByStartedAtDesc();
        ScanLog last = recent.isEmpty() ? null : recent.get(0);
        boolean zeroJobAlert = last != null && last.getFetchedCount() == 0;
        KpiSummaryService.KpiSummary kpi = kpiSummaryService.getSummary(7);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("dryRun", properties.getCollector().isDryRun());
        resp.put("schedulerEnabled", properties.isSchedulerEnabled());
        resp.put("scanIntervalMs", properties.getScanIntervalMs());
        resp.put("vlanceEnabled", properties.getCollector().getVlance().isEnabled());
        resp.put("freelancerEnabled", properties.getCollector().getFreelancer().isEnabled());
        resp.put("zeroJobAlert", zeroJobAlert);
        resp.put("budgetUsedPctToday", kpi.llmCost().budgetUsedPctToday());
        resp.put("circuitBreakerTripped", kpi.llmCost().circuitBreakerTripped());
        resp.put("collectors", kpi.collectorStatus());
        resp.put("lastScan", last);
        resp.put("recentScans", recent);
        return resp;
    }

    @PostMapping("/collector/dry-run")
    public Map<String, Object> toggleDryRun(@Valid @RequestBody DryRunRequest req, HttpServletRequest httpReq) {
        String actor = resolveActor(httpReq);
        properties.getCollector().setDryRun(req.dryRun());
        auditLogService.record(actor, "DRY_RUN_TOGGLE", "COLLECTOR", "dry-run",
                "Collector dryRun set to " + req.dryRun());
        return Map.of("dryRun", properties.getCollector().isDryRun());
    }

    // ==================== 3. GUARDRAILS & AUDIT ====================

    @GetMapping({"/audit", "/audit-logs"})
    public Page<AuditLogEntity> listAuditLogs(
            @RequestParam(required = false) String action,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        return auditLogService.list(action, pageable);
    }

    @GetMapping("/guardrails/events")
    public Page<AuditLogEntity> listGuardrailEvents(
            @RequestParam(required = false) String eventType,
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Instant since = Instant.now().minus(Duration.ofDays(Math.min(90, Math.max(1, days))));
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        List<String> types = (eventType != null && !eventType.isBlank())
                ? List.of(eventType.trim())
                : List.of("GUARDRAIL_BLOCK", "SCOPE_CREEP_ALERT");
        return auditLogRepository.findByActionInAndCreatedAtAfterOrderByCreatedAtDesc(types, since, pageable);
    }

    @GetMapping("/guardrails/summary")
    public Map<String, Object> guardrailsSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("contactBlocksCount", auditLogService.countByAction("GUARDRAIL_BLOCK"));
        summary.put("scopeCreepAlertsCount", auditLogService.countByAction("SCOPE_CREEP_ALERT"));
        summary.put("jobsWithGuardrailFailed", jobRepository.countByGuardrailPassedFalse());
        summary.put("policyApprovalsCount", auditLogService.countByAction("POLICY_PROPOSAL_APPROVE"));
        return summary;
    }

    // ==================== 4. MEMORY & POLICY STUDIO ====================

    @GetMapping({"/memory/few-shot", "/policy/few-shot"})
    public Page<FeedbackEventEntity> listFewShotMemory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        return feedbackRepository.findByTenantIdOrderByCreatedAtDesc(TenantContext.currentTenantId(), pageable);
    }

    @PatchMapping("/policy/few-shot/{id}")
    public ResponseEntity<FeedbackEventEntity> toggleIncludeInFewShot(@PathVariable Long id,
                                                                      @Valid @RequestBody IncludeFewShotRequest req,
                                                                      HttpServletRequest httpReq) {
        return toggleFewShotExclude(id, new ExcludeRequest(!req.includeInFewShot()), httpReq);
    }

    @GetMapping("/policy/versions")
    public List<ConfigVersionEntity> listPolicyVersions() {
        return policyProposalService.listConfigVersions();
    }

    @PostMapping("/policy/drafts/week2")
    public ResponseEntity<?> createWeek2Draft(@RequestBody ConfigDraftService.Week2DraftRequest req,
                                              HttpServletRequest httpReq) {
        String actor = resolveActor(httpReq);
        String requestIp = resolveClientIp(httpReq);
        String userAgent = httpReq.getHeader("User-Agent");
        try {
            ConfigVersionEntity draft = configDraftService.createWeek2Draft(
                    req, actor, ActorType.ADMIN_UI, requestIp, userAgent);
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("id", draft.getId());
            resp.put("config_key", draft.getConfigKey());
            resp.put("version_number", draft.getVersionNumber());
            resp.put("status", draft.getStatus());
            resp.put("content_sha256", draft.getContentSha256());
            resp.put("change_summary", draft.getChangeSummary());
            resp.put("approved_by", draft.getApprovedBy());
            resp.put("approved_at", draft.getApprovedAt());
            return ResponseEntity.status(201).body(resp);
        } catch (ConfigLockException ex) {
            return ResponseEntity.status(409).body(Map.of("error", ex.getMessage()));
        } catch (ConfigValidationException ex) {
            return ResponseEntity.status(422).body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/policy/versions/{versionId}/approve-activate")
    public ResponseEntity<?> approveAndActivateDraft(@PathVariable Long versionId,
                                                     @RequestParam(required = false) String configKey,
                                                     HttpServletRequest httpReq) {
        String effectiveKey = (configKey != null && !configKey.isBlank())
                ? configKey
                : ConfigVersionEntity.DEFAULT_CONFIG_KEY;
        String actor = resolveActor(httpReq);
        String requestIp = resolveClientIp(httpReq);
        String userAgent = httpReq.getHeader("User-Agent");
        try {
            ConfigDraftService.ActivationResult res = configDraftService.approveAndActivateDraft(
                    effectiveKey, versionId, actor, ActorType.ADMIN_UI, requestIp, userAgent);
            ConfigVersionEntity active = res.activeVersion();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("id", active.getId());
            body.put("config_key", active.getConfigKey());
            body.put("version_number", active.getVersionNumber());
            body.put("status", active.getStatus());
            body.put("content_sha256", active.getContentSha256());
            body.put("approved_by", active.getApprovedBy());
            body.put("approved_at", active.getApprovedAt());
            body.put("previousActiveVersionId", res.previousActiveVersionId());
            body.put("evalGuardrailPassRate", res.evalGuardrailPassRate());
            body.put("evalDecisionAccuracy", res.evalDecisionAccuracy());
            body.put("activeVersion", active);
            return ResponseEntity.ok(body);
        } catch (ConfigVersionNotFoundException ex) {
            return ResponseEntity.status(404).body(Map.of("error", ex.getMessage()));
        } catch (ConfigLockException ex) {
            return ResponseEntity.status(409).body(Map.of("error", ex.getMessage()));
        } catch (ConfigValidationException ex) {
            return ResponseEntity.status(422).body(Map.of("error", ex.getMessage()));
        } catch (ConfigApplyException ex) {
            return ResponseEntity.status(500).body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/policy/rollback/{versionId}")
    public ResponseEntity<?> rollbackPolicy(@PathVariable Long versionId,
                                            @RequestParam(required = false) String configKey,
                                            @RequestParam(required = false) String reason,
                                            @RequestBody(required = false) RollbackRequest body,
                                            HttpServletRequest httpReq) {
        String effectiveKey = (body != null && body.configKey() != null && !body.configKey().isBlank())
                ? body.configKey()
                : (configKey != null && !configKey.isBlank() ? configKey : ConfigVersionEntity.DEFAULT_CONFIG_KEY);
        String effectiveReason = (body != null && body.reason() != null && !body.reason().isBlank())
                ? body.reason()
                : reason;
        String actor = resolveActor(httpReq);
        String requestIp = resolveClientIp(httpReq);
        String userAgent = httpReq.getHeader("User-Agent");

        try {
            ConfigVersionEntity rolledBack = configRollbackService.rollbackToVersion(
                    effectiveKey, versionId, actor, ActorType.ADMIN_UI, requestIp, userAgent, effectiveReason);
            return ResponseEntity.ok(rolledBack);
        } catch (ConfigVersionNotFoundException ex) {
            return ResponseEntity.status(404).body(Map.of("error", ex.getMessage()));
        } catch (ConfigLockException ex) {
            return ResponseEntity.status(409).body(Map.of("error", ex.getMessage()));
        } catch (ConfigValidationException ex) {
            return ResponseEntity.status(422).body(Map.of("error", ex.getMessage()));
        } catch (ConfigApplyException ex) {
            return ResponseEntity.status(500).body(Map.of("error", ex.getMessage()));
        }
    }

    @PatchMapping("/memory/few-shot/{id}/exclude")
    public ResponseEntity<FeedbackEventEntity> toggleFewShotExclude(@PathVariable Long id,
                                                                    @Valid @RequestBody ExcludeRequest req,
                                                                    HttpServletRequest httpReq) {
        String actor = resolveActor(httpReq);
        return feedbackRepository.findByIdAndTenantId(id, TenantContext.currentTenantId())
                .map(ev -> {
                    ev.setExcludedFromFewShot(req.excluded());
                    FeedbackEventEntity saved = feedbackRepository.save(ev);
                    auditLogService.record(actor, "FEWSHOT_EXCLUDE", "FEEDBACK_EVENT", String.valueOf(id),
                            "excludedFromFewShot=" + req.excluded());
                    return ResponseEntity.ok(saved);
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/policy/current")
    public Map<String, Object> currentPolicy() {
        return policyProposalService.getCurrentPolicyView();
    }

    @GetMapping("/policy/proposals")
    public List<PolicyProposalEntity> listPolicyProposals() {
        return policyProposalService.listAll();
    }

    @PostMapping("/policy/proposals/{id}/approve")
    public ResponseEntity<?> approvePolicyProposal(@PathVariable Long id, HttpServletRequest httpReq) {
        try {
            return ResponseEntity.ok(policyProposalService.approveProposal(id, resolveActor(httpReq)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/policy/proposals/{id}/reject")
    public ResponseEntity<?> rejectPolicyProposal(@PathVariable Long id, HttpServletRequest httpReq) {
        try {
            return ResponseEntity.ok(policyProposalService.rejectProposal(id, resolveActor(httpReq)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    // ==================== 5. USAGE & EVAL ====================

    @GetMapping("/usage/daily")
    public Map<String, Object> dailyLlmUsage(@RequestParam(defaultValue = "7") int days) {
        int safeDays = Math.min(30, Math.max(1, days));
        Instant since = Instant.now().minus(Duration.ofDays(safeDays));
        List<LlmUsageLogEntity> logs = usageLogRepository.findByCreatedAtAfterOrderByCreatedAtDesc(since);

        long totalCalls = logs.size();
        long errorCalls = logs.stream().filter(l -> !l.isSuccess()).count();
        double errorRate = totalCalls == 0 ? 0.0 : Math.round((errorCalls * 10000.0) / totalCalls) / 100.0;
        long avgLatency = totalCalls == 0 ? 0L : Math.round(logs.stream().mapToLong(LlmUsageLogEntity::getLatencyMs).average().orElse(0));

        Map<String, DailyBucket> byDay = new TreeMap<>();
        for (LlmUsageLogEntity l : logs) {
            String day = DAY_FMT.format(l.getCreatedAt());
            DailyBucket bucket = byDay.computeIfAbsent(day, k -> new DailyBucket(day));
            bucket.total++;
            if (!l.isSuccess()) bucket.errors++;
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("provider", properties.getLlm().getProvider());
        resp.put("model", properties.getLlm().getFastModel() + " / " + properties.getLlm().getSmartModel());
        resp.put("fastModel", properties.getLlm().getFastModel());
        resp.put("smartModel", properties.getLlm().getSmartModel());
        resp.put("budgetStatus", llmBudgetGuard.checkBudget());
        resp.put("totalCalls", totalCalls);
        resp.put("errorCalls", errorCalls);
        resp.put("errorRatePercent", errorRate);
        resp.put("avgLatencyMs", avgLatency);
        resp.put("daily", new ArrayList<>(byDay.values()));
        return resp;
    }

    @GetMapping("/eval/latest")
    public Map<String, Object> latestEval() {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("latest", evalRunnerService.getLatest().orElse(null));
        resp.put("history", evalRunnerService.getRecentRuns());
        return resp;
    }

    @PostMapping({"/eval-run", "/eval/run"})
    public EvalRunEntity runEval(HttpServletRequest httpReq) {
        return evalRunnerService.runGoldenEvaluation(resolveActor(httpReq));
    }

    // ==================== 6. DELIVERY & MILESTONES ====================

    @PostMapping("/jobs/{id}/start-delivery")
    public ResponseEntity<?> startJobDelivery(@PathVariable Long id, HttpServletRequest httpReq) {
        try {
            return ResponseEntity.ok(deliveryWorkspaceService.startJobDelivery(id, resolveActor(httpReq)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        } catch (SecurityException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @GetMapping("/delivery/workspaces")
    public List<DeliveryWorkspaceService.WorkspaceWithMilestones> listDeliveryWorkspaces() {
        return deliveryWorkspaceService.listAllWorkspaces();
    }

    @GetMapping("/delivery/workspaces/{jobId}/files")
    public ResponseEntity<?> getWorkspaceDocs(@PathVariable Long jobId) {
        return deliveryWorkspaceService.findWorkspaceByJobId(jobId)
                .map(ws -> ResponseEntity.ok(Map.of(
                        "jobId", jobId,
                        "localPath", ws.getLocalPath(),
                        "techStack", ws.getTechStack() == null ? "" : ws.getTechStack(),
                        "specMd", ws.getSpecMd() == null ? "" : ws.getSpecMd(),
                        "checklistMd", ws.getChecklistMd() == null ? "" : ws.getChecklistMd()
                )))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PatchMapping("/delivery/workspaces/{jobId}")
    public ResponseEntity<?> updateDeliveryWorkspace(@PathVariable Long jobId,
                                                     @Valid @RequestBody WorkspaceUpdateRequest req,
                                                     HttpServletRequest httpReq) {
        try {
            return ResponseEntity.ok(deliveryWorkspaceService.updateWorkspace(
                    jobId, req.workspaceStatus(), req.deliveryNotes(), resolveActor(httpReq)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(422).body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/delivery/workspaces/{jobId}/milestones")
    public ResponseEntity<?> createMilestone(@PathVariable Long jobId,
                                             @Valid @RequestBody MilestoneCreateRequest req,
                                             HttpServletRequest httpReq) {
        try {
            return ResponseEntity.status(201).body(deliveryWorkspaceService.addMilestone(
                    jobId, req.title(), req.acceptanceCriteria(), req.dueDate(), resolveActor(httpReq)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(422).body(Map.of("error", ex.getMessage()));
        }
    }

    @GetMapping("/delivery/workspaces/{jobId}/handoff-summary")
    public ResponseEntity<?> getHandoffSummary(@PathVariable Long jobId) {
        try {
            return ResponseEntity.ok(deliveryWorkspaceService.buildClientHandoffSummary(jobId));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    @PatchMapping("/delivery/milestones/{id}")
    public ResponseEntity<?> updateMilestone(@PathVariable Long id,
                                             @Valid @RequestBody MilestoneUpdateRequest req,
                                             HttpServletRequest httpReq) {
        try {
            return ResponseEntity.ok(deliveryWorkspaceService.updateMilestone(
                    id, req.status(), req.evidenceUrl(), resolveActor(httpReq)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/delivery/remind-now")
    public MilestoneReminderScheduler.ReminderReport runMilestoneReminders() {
        return milestoneReminderScheduler.checkAndSendReminders();
    }

    // ==================== 7. OPS KPI SUMMARY ====================

    @GetMapping("/kpi-summary")
    public KpiSummaryService.KpiSummary kpiSummary(@RequestParam(defaultValue = "7") int days) {
        return kpiSummaryService.getSummary(days);
    }

    @GetMapping("/gate-review")
    public GateReviewService.GateReviewReport gateReview(@RequestParam(defaultValue = "28") int days) {
        return gateReviewService.evaluateGate(days);
    }

    @PostMapping("/ops/retention-run")
    public DataRetentionService.RetentionReport runDataRetention(
            @RequestParam(defaultValue = "true") boolean dryRun,
            HttpServletRequest httpReq) {
        return dataRetentionService.runRetention(dryRun, resolveActor(httpReq));
    }

    // ==================== 8. AUTONOMOUS /goal PLANNER ====================

    @GetMapping("/goals")
    public List<SearchGoalEntity> listSearchGoals() {
        return goalPlannerService.listGoals();
    }

    @PostMapping("/goals")
    public ResponseEntity<?> createSearchGoal(@Valid @RequestBody CreateGoalRequest req, HttpServletRequest httpReq) {
        SearchGoalEntity goal = goalPlannerService.createGoal(
                req.goalText(), req.ttlDays(), req.maxAdaptationsPerDay(),
                resolveActor(httpReq), resolveClientIp(httpReq), httpReq.getHeader("User-Agent"));
        return ResponseEntity.status(201).body(goal);
    }

    @PostMapping("/goals/{id}/adapt")
    public ResponseEntity<?> adaptSearchGoal(@PathVariable Long id,
                                             @RequestBody(required = false) AdaptGoalRequest req,
                                             HttpServletRequest httpReq) {
        int zeroStreak = req == null || req.zeroJobStreak() == null ? 0 : req.zeroJobStreak();
        double noisePct = req == null || req.noiseRatePct() == null ? 0.0 : req.noiseRatePct();
        int lastFound = req == null || req.lastFoundJobs() == null ? 0 : req.lastFoundJobs();
        boolean proposeDraft = req != null && Boolean.TRUE.equals(req.proposeConfigDraft());
        try {
            return ResponseEntity.ok(goalPlannerService.adaptStrategy(
                    id, zeroStreak, noisePct, lastFound, proposeDraft,
                    resolveActor(httpReq), resolveClientIp(httpReq), httpReq.getHeader("User-Agent")));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        } catch (GoalPlannerService.DailyAdaptationLimitException ex) {
            return ResponseEntity.status(429).body(Map.of("error", ex.getMessage()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(422).body(Map.of("error", ex.getMessage()));
        }
    }

    @PatchMapping("/goals/{id}/status")
    public ResponseEntity<?> updateGoalStatus(@PathVariable Long id,
                                              @Valid @RequestBody UpdateGoalStatusRequest req,
                                              HttpServletRequest httpReq) {
        try {
            return ResponseEntity.ok(goalPlannerService.updateGoalStatus(id, req.status(), resolveActor(httpReq)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/ops/rotate-secret")
    public ResponseEntity<?> rotateSecret(@Valid @RequestBody SecretRotateRequest req,
                                          HttpServletRequest httpReq) {
        try {
            return ResponseEntity.ok(secretRotationService.rotateSecret(
                    req.secretName(), req.newValue(), resolveActor(httpReq),
                    resolveClientIp(httpReq), httpReq.getHeader("User-Agent")));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/jobs/{id}/precision-rating")
    public ResponseEntity<JobEntity> rateJobPrecision(@PathVariable Long id,
                                                      @Valid @RequestBody PrecisionRatingRequest req,
                                                      HttpServletRequest httpReq) {
        String actor = resolveActor(httpReq);
        return jobRepository.findByIdAndTenantId(id, TenantContext.currentTenantId())
                .map(job -> {
                    job.setReviewTag(req.rating());
                    JobEntity saved = jobRepository.save(job);
                    auditLogService.record(actor, "PRECISION_RATING", "JOB", String.valueOf(id),
                            "reviewTag=" + req.rating());
                    return ResponseEntity.ok(saved);
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/telegram/link-otp")
    public Map<String, Object> generateTelegramLinkOtp(HttpServletRequest httpReq) {
        Long tenantId = TenantContext.currentTenantId();
        var link = telegramLinkService.generateOneTimeOtp(tenantId, resolveActor(httpReq));
        return Map.of(
                "tenantId", tenantId,
                "otpToken", link.getOtpToken(),
                "expiresAt", link.getExpiresAt(),
                "instruction", "Gửi lệnh `/link " + link.getOtpToken() + "` cho Telegram Bot trong vòng 15 phút."
        );
    }

    private String resolveActor(HttpServletRequest req) {
        Object attr = req.getAttribute(AdminAuthFilter.ATTR_ADMIN_ACTOR);
        return attr == null ? "admin" : attr.toString();
    }

    private String resolveClientIp(HttpServletRequest req) {
        String xff = req.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }

    private FeedbackAction mapFeedbackAction(JobStatus status, String feedback) {
        if (status == JobStatus.APPLIED) {
            return FeedbackAction.APPLIED;
        }
        if (status == JobStatus.REJECTED && feedback != null) {
            if ("PRICE_LOW".equalsIgnoreCase(feedback.trim())) return FeedbackAction.REJECTED_PRICE_LOW;
            if ("WRONG_TECH".equalsIgnoreCase(feedback.trim())) return FeedbackAction.REJECTED_WRONG_TECH;
        }
        return null;
    }

    public record AdminStatusRequest(@NotNull JobStatus status, @Size(max = 500) String feedback) {
    }

    public record EditedDraftRequest(@NotBlank @Size(max = 5000) String editedDraft) {
    }

    public record DryRunRequest(@NotNull Boolean dryRun) {
    }

    public record ExcludeRequest(@NotNull Boolean excluded) {
    }

    public record IncludeFewShotRequest(@NotNull Boolean includeInFewShot) {
    }

    public record MilestoneUpdateRequest(MilestoneStatus status, @Size(max = 1000) String evidenceUrl) {
    }

    public record MilestoneCreateRequest(@NotBlank @Size(max = 300) String title,
                                         @Size(max = 2000) String acceptanceCriteria,
                                         Instant dueDate) {
    }

    public record WorkspaceUpdateRequest(WorkspaceStatus workspaceStatus, @Size(max = 4000) String deliveryNotes) {
    }

    public record SecretRotateRequest(@NotBlank String secretName, @NotBlank @Size(min = 8, max = 512) String newValue) {
    }

    public record CreateGoalRequest(@NotBlank @Size(max = 2000) String goalText,
                                    Integer ttlDays,
                                    Integer maxAdaptationsPerDay) {
    }

    public record AdaptGoalRequest(Integer zeroJobStreak,
                                   Double noiseRatePct,
                                   Integer lastFoundJobs,
                                   Boolean proposeConfigDraft) {
    }

    public record UpdateGoalStatusRequest(@NotNull SearchGoalStatus status) {
    }

    public record PrecisionRatingRequest(@NotNull PrecisionRating rating) {
    }

    public record RollbackRequest(@Size(max = 64) String configKey, @Size(max = 400) String reason) {
    }

    public static class DailyBucket {
        public String date;
        public long total;
        public long errors;

        public DailyBucket(String date) {
            this.date = date;
        }
    }
}
