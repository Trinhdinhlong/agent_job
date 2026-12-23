package com.copilot.vlance.bot;

import com.copilot.vlance.config.AdminAuthFilter;
import com.copilot.vlance.config.ConfigChecksumUtil;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.AuditLogEntity;
import com.copilot.vlance.domain.ConfigVersionEntity;
import com.copilot.vlance.domain.EvalRunEntity;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.PolicyProposalEntity;
import com.copilot.vlance.domain.PrecisionRating;
import com.copilot.vlance.eval.EvalRunnerService;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.ConfigVersionRepository;
import com.copilot.vlance.repository.FeedbackEventRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.service.DeliveryWorkspaceService;
import com.copilot.vlance.service.KpiSummaryService;
import com.copilot.vlance.service.PolicyProposalService;
import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Server-rendered Control Plane Web UI (`/ui/jobs`, `/ui/collectors`, `/ui/audit` & `/ui/guardrails`, `/ui/policy`, `/ui/policy/diff`).
 * Protected by AdminAuthFilter (Auth + CSRF double-submit cookie/header).
 * Every untrusted field is strictly escaped with `HtmlUtils.htmlEscape` (XSS-safe).
 * Human-in-the-loop only: NO auto-bid, auto-apply, or auto-send buttons exist anywhere.
 */
@RestController
@RequestMapping("/ui")
public class ControlPlaneUiController {

    private final JobRepository jobRepository;
    private final AuditLogRepository auditLogRepository;
    private final ConfigVersionRepository configVersionRepository;
    private final FeedbackEventRepository feedbackRepository;
    private final PolicyProposalService policyProposalService;
    private final EvalRunnerService evalRunnerService;
    private final KpiSummaryService kpiSummaryService;
    private final DeliveryWorkspaceService deliveryWorkspaceService;

    public ControlPlaneUiController(JobRepository jobRepository,
                                    AuditLogRepository auditLogRepository,
                                    ConfigVersionRepository configVersionRepository,
                                    FeedbackEventRepository feedbackRepository,
                                    PolicyProposalService policyProposalService,
                                    EvalRunnerService evalRunnerService,
                                    KpiSummaryService kpiSummaryService,
                                    DeliveryWorkspaceService deliveryWorkspaceService) {
        this.jobRepository = jobRepository;
        this.auditLogRepository = auditLogRepository;
        this.configVersionRepository = configVersionRepository;
        this.feedbackRepository = feedbackRepository;
        this.policyProposalService = policyProposalService;
        this.evalRunnerService = evalRunnerService;
        this.kpiSummaryService = kpiSummaryService;
        this.deliveryWorkspaceService = deliveryWorkspaceService;
    }

    @GetMapping
    public ResponseEntity<Void> rootRedirect() {
        return ResponseEntity.status(302).location(URI.create("/ui/jobs")).build();
    }

    // ==================== 1. JOBS TRIAGE (HUMAN-IN-THE-LOOP) ====================

    @GetMapping(value = "/jobs", produces = MediaType.TEXT_HTML_VALUE)
    public String jobsPage(
            @RequestParam(required = false) JobSource source,
            @RequestParam(required = false) JobStatus status,
            @RequestParam(required = false) Integer minScore,
            @RequestParam(required = false) Boolean guardrailPassed,
            @RequestParam(required = false) PrecisionRating precisionRating,
            @RequestParam(required = false) String rejectReason,
            @RequestParam(defaultValue = "0") int page,
            HttpServletRequest req) {

        Long tenantId = TenantContext.currentTenantId();
        Specification<JobEntity> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            p.add(cb.equal(root.get("tenantId"), tenantId));
            if (source != null) p.add(cb.equal(root.get("source"), source));
            if (status != null) p.add(cb.equal(root.get("status"), status));
            if (minScore != null) p.add(cb.greaterThanOrEqualTo(root.get("totalScore"), minScore));
            if (guardrailPassed != null) p.add(cb.equal(root.get("guardrailPassed"), guardrailPassed));
            if (precisionRating != null) p.add(cb.equal(root.get("reviewTag"), precisionRating));
            if (rejectReason != null && !rejectReason.isBlank()) {
                p.add(cb.equal(cb.upper(root.get("userFeedback")), rejectReason.trim().toUpperCase(Locale.ROOT)));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        Page<JobEntity> jobs = jobRepository.findAll(spec,
                PageRequest.of(Math.max(0, page), 20, Sort.by(Sort.Direction.DESC, "createdAt")));

        StringBuilder rows = new StringBuilder();
        for (JobEntity j : jobs.getContent()) {
            String draftId = "draft-" + j.getId();
            rows.append("<tr>")
                    .append("<td>#").append(j.getId()).append("</td>")
                    .append("<td><span class='badge badge-info'>").append(esc(String.valueOf(j.getSource()))).append("</span></td>")
                    .append("<td><strong>").append(esc(j.getTitle())).append("</strong>")
                    .append("<div class='muted'>").append(esc(j.getDescription())).append("</div>")
                    .append("<a href='").append(esc(j.getUrl())).append("' target='_blank' rel='noopener'>Link gốc ↗</a></td>")
                    .append("<td>").append(j.getTotalScore() == null ? "-" : j.getTotalScore() + "/100").append("</td>")
                    .append("<td>").append(j.isGuardrailPassed()
                            ? "<span class='badge badge-success'>PASS</span>"
                            : "<span class='badge badge-danger'>BLOCK</span>").append("</td>")
                    .append("<td>").append(esc(String.valueOf(j.getStatus())))
                    .append(" / ").append(esc(j.getReviewTag() == null ? "-" : j.getReviewTag().name()))
                    .append(j.getUserFeedback() == null || j.getUserFeedback().isBlank()
                            ? "" : "<div class='muted'>Reason: " + esc(j.getUserFeedback()) + "</div>")
                    .append("</td>")
                    .append("<td><pre id='").append(draftId).append("' class='safe-pre'>").append(esc(j.getProposalDraft())).append("</pre>")
                    .append("<div class='btn-row'>")
                    .append("<button type='button' class='btn btn-sm' onclick=\"copyText('").append(draftId).append("')\">📋 Copy Draft</button> ")
                    .append("<button type='button' class='btn btn-sm btn-primary' onclick=\"markJob(").append(j.getId()).append(",'APPLIED',null)\">✓ Đã gửi tay</button> ")
                    .append("<button type='button' class='btn btn-sm' onclick=\"markJob(").append(j.getId()).append(",'REJECTED','PRICE_LOW')\">Giá thấp</button> ")
                    .append("<button type='button' class='btn btn-sm' onclick=\"markJob(").append(j.getId()).append(",'REJECTED','WRONG_TECH')\">Sai tech</button>")
                    .append("</div></td>")
                    .append("</tr>");
        }
        if (jobs.isEmpty()) {
            rows.append("<tr><td colspan='7' class='muted'>Không có job nào khớp bộ lọc.</td></tr>");
        }

        String body = """
                <h1>📋 Jobs Triage (Human-in-the-Loop, XSS-Safe)</h1>
                <form method="get" action="/ui/jobs" class="filter-bar">
                  <select name="source"><option value="">ALL Sources</option><option value="VLANCE">VLANCE</option><option value="FREELANCER">FREELANCER</option></select>
                  <select name="status"><option value="">ALL Status</option><option value="NOTIFIED">NOTIFIED</option><option value="SCORED">SCORED</option><option value="APPLIED">APPLIED</option><option value="CHATTING">CHATTING</option><option value="IN_PROGRESS">IN_PROGRESS</option><option value="DELIVERED">DELIVERED</option><option value="REJECTED">REJECTED</option><option value="FILTERED_OUT">FILTERED_OUT</option></select>
                  <input type="number" name="minScore" placeholder="minScore" />
                  <select name="guardrailPassed"><option value="">Guard: ALL</option><option value="true">PASS</option><option value="false">FAIL</option></select>
                  <select name="precisionRating"><option value="">Rating: ALL</option><option value="WORTH_BID">WORTH_BID</option><option value="NOISE">NOISE</option><option value="TOO_LATE">TOO_LATE</option></select>
                  <select name="rejectReason"><option value="">Reject Reason: ALL</option><option value="PRICE_LOW">PRICE_LOW</option><option value="WRONG_TECH">WRONG_TECH</option><option value="OTHER">OTHER</option></select>
                  <button type="submit" class="btn btn-primary">Lọc</button>
                </form>
                <div class="card">
                  <table class="table">
                    <thead><tr><th>ID</th><th>Source</th><th>Job &amp; Description (Escaped)</th><th>Score</th><th>Guard</th><th>Status / Rating</th><th>Proposal Draft (Copy &amp; Duyệt tay)</th></tr></thead>
                    <tbody>%s</tbody>
                  </table>
                </div>
                <script>
                  function copyText(id){const el=document.getElementById(id);if(el&&navigator.clipboard){navigator.clipboard.writeText(el.innerText);}}
                  function markJob(id,st,fb){apiCall('/api/admin/jobs/'+id+'/status','PATCH',{status:st,feedback:fb}).then(()=>location.reload());}
                </script>
                """.formatted(rows);

        return wrapLayout("Jobs Triage", "jobs", body, req);
    }

    // ==================== 2. COLLECTOR HEALTH ====================

    @GetMapping(value = "/collectors", produces = MediaType.TEXT_HTML_VALUE)
    public String collectorsPage(HttpServletRequest req) {
        KpiSummaryService.KpiSummary kpi = kpiSummaryService.getSummary(7);
        StringBuilder rows = new StringBuilder();
        kpi.collectorStatus().forEach((src, st) -> {
            var m = kpi.jobsBySource().get(src);
            rows.append("<tr>")
                    .append("<td><strong>").append(esc(src)).append("</strong></td>")
                    .append("<td>").append(st.enabled() ? "ENABLED" : "DISABLED").append("</td>")
                    .append("<td>").append(kpi.dryRun() ? "DRY-RUN" : "LIVE").append("</td>")
                    .append("<td>").append(esc(st.lastRunAt() == null ? "-" : st.lastRunAt().toString())).append("</td>")
                    .append("<td>").append(st.zeroJobStreak()).append("</td>")
                    .append("<td>").append(m == null ? "0/0/0/0" : m.fetched() + " / " + m.deduped() + " / " + m.filteredOut() + " / " + m.notified()).append("</td>")
                    .append("</tr>");
        });

        String body = """
                <h1>📡 Collector Health</h1>
                <div class="card">
                  <p>Budget Used Today: <b>%.1f%%</b> | Circuit Breaker: <b>%s</b> | <a href="/actuator/health" target="_blank">/actuator/health ↗</a></p>
                  <button id="scanNowUiBtn" class="btn btn-primary" onclick="if(confirm('Xác nhận quét ngay?')){this.disabled=true;apiCall('/api/admin/scan-now','POST',{}).then(()=>location.reload());}">⚡ Scan Now</button>
                </div>
                <div class="card">
                  <table class="table">
                    <thead><tr><th>Collector</th><th>Enabled</th><th>Mode</th><th>Last Run</th><th>0-Job Streak</th><th>Fetched / Deduped / Filtered / Notified</th></tr></thead>
                    <tbody>%s</tbody>
                  </table>
                </div>
                """.formatted(kpi.llmCost().budgetUsedPctToday(), kpi.llmCost().circuitBreakerTripped() ? "TRIPPED" : "OK", rows);

        return wrapLayout("Collector Health", "collectors", body, req);
    }

    // ==================== 3. READ-ONLY APPEND-ONLY AUDIT LOGS ====================

    @GetMapping(value = {"/guardrails", "/audit"}, produces = MediaType.TEXT_HTML_VALUE)
    public String guardrailsPage(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String actor,
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(defaultValue = "0") int page,
            HttpServletRequest req) {

        Instant since = Instant.now().minus(Duration.ofDays(Math.min(365, Math.max(1, days))));
        Page<AuditLogEntity> rawLogs = (action != null && !action.isBlank())
                ? auditLogRepository.findByActionOrderByCreatedAtDesc(action.trim(), PageRequest.of(Math.max(0, page), 50))
                : auditLogRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(Math.max(0, page), 50));

        List<AuditLogEntity> filtered = rawLogs.getContent().stream()
                .filter(a -> a.getCreatedAt() == null || !a.getCreatedAt().isBefore(since))
                .filter(a -> actor == null || actor.isBlank()
                        || (a.getActor() != null && a.getActor().toLowerCase(Locale.ROOT).contains(actor.trim().toLowerCase(Locale.ROOT))))
                .toList();

        StringBuilder rows = new StringBuilder();
        for (AuditLogEntity a : filtered) {
            rows.append("<tr>")
                    .append("<td>").append(esc(a.getCreatedAt() == null ? "" : a.getCreatedAt().toString())).append("</td>")
                    .append("<td><code>").append(esc(a.getActor())).append("</code><div class='muted'>").append(esc(a.getActorType())).append("</div></td>")
                    .append("<td><span class='badge badge-info'>").append(esc(a.getAction())).append("</span></td>")
                    .append("<td>").append(esc(a.getTargetType())).append(" #").append(esc(a.getTargetId())).append("</td>")
                    .append("<td><div><small>before:</small> <code>").append(esc(shortHash(a.getBeforeHash()))).append("</code></div>")
                    .append("<div><small>after:</small> <code>").append(esc(shortHash(a.getAfterHash()))).append("</code></div></td>")
                    .append("<td><pre class='safe-pre'>").append(esc(a.getDetails())).append("</pre>")
                    .append(a.getAfterJson() == null ? "" : "<details><summary>Masked JSON</summary><pre class='safe-pre'>before: "
                            + esc(a.getBeforeJson()) + "\nafter: " + esc(a.getAfterJson()) + "</pre></details>")
                    .append("</td>")
                    .append("</tr>");
        }
        if (filtered.isEmpty()) {
            rows.append("<tr><td colspan='6' class='muted'>Chưa có sự kiện nào khớp bộ lọc.</td></tr>");
        }

        String body = """
                <h1>🛡 Guardrails &amp; Audit Log (Read-Only Append-Only)</h1>
                <form method="get" action="/ui/audit" class="filter-bar">
                  <input type="text" name="action" value="%s" placeholder="Action (e.g. POLICY_ROLLBACK)" />
                  <input type="text" name="actor" value="%s" placeholder="Actor" />
                  <select name="days">
                    <option value="7">7 ngày</option>
                    <option value="30" selected>30 ngày</option>
                    <option value="90">90 ngày</option>
                  </select>
                  <button type="submit" class="btn btn-primary">Lọc Audit</button>
                </form>
                <div class="card">
                  <table class="table">
                    <thead><tr><th>Time</th><th>Actor</th><th>Action</th><th>Target</th><th>before_hash / after_hash</th><th>Masked Details &amp; JSON</th></tr></thead>
                    <tbody>%s</tbody>
                  </table>
                </div>
                """.formatted(esc(action == null ? "" : action), esc(actor == null ? "" : actor), rows);

        return wrapLayout("Guardrails & Audit", "guardrails", body, req);
    }

    // ==================== 4. POLICY STUDIO & CONFIG VERSIONS ====================

    @GetMapping(value = "/policy", produces = MediaType.TEXT_HTML_VALUE)
    public String policyPage(HttpServletRequest req) {
        List<PolicyProposalEntity> proposals = policyProposalService.listAll();
        List<ConfigVersionEntity> versions = policyProposalService.listConfigVersions();
        Page<FeedbackEventEntity> fewShot = feedbackRepository.findByTenantIdOrderByCreatedAtDesc(
                TenantContext.currentTenantId(), PageRequest.of(0, 20));
        EvalRunEntity latestEval = evalRunnerService.getLatest().orElse(null);

        StringBuilder propRows = new StringBuilder();
        for (PolicyProposalEntity p : proposals) {
            propRows.append("<tr><td><code>").append(esc(p.getProposedKeyword())).append("</code></td>")
                    .append("<td>").append(p.getOccurrenceCount()).append("</td>")
                    .append("<td>").append(esc(p.getStatus())).append("</td></tr>");
        }

        StringBuilder verRows = new StringBuilder();
        StringBuilder versionOptions = new StringBuilder();
        for (ConfigVersionEntity v : versions) {
            boolean shaOk = ConfigChecksumUtil.matches(v.getContentYaml(), v.getContentSha256());
            String shaBadge = shaOk
                    ? "<span class='badge badge-success'>SHA OK</span>"
                    : "<span class='badge badge-danger'>SHA MISMATCH</span>";

            String actionHtml;
            if ("DRAFT".equals(v.getStatus())) {
                actionHtml = "<button class='btn btn-sm btn-primary' onclick=\"if(confirm('Approve &amp; Activate DRAFT v" + v.getVersionNumber()
                        + "? (Se chay Golden Set Eval)'))apiCall('/api/admin/policy/versions/" + v.getId()
                        + "/approve-activate','POST',{}).then(()=>location.reload())\">Approve &amp; Activate</button>";
            } else if ("SUPERSEDED".equals(v.getStatus()) || "ROLLED_BACK".equals(v.getStatus())) {
                actionHtml = "<button class='btn btn-sm' onclick=\"if(confirm('Rollback ve v" + v.getVersionNumber()
                        + "?'))apiCall('/api/admin/policy/rollback/" + v.getId()
                        + "','POST',{reason:'Manual UI rollback'}).then(()=>location.reload())\">↩ Rollback</button>";
            } else {
                actionHtml = "<span class='muted'>Current ACTIVE</span>";
            }

            verRows.append("<tr><td>v").append(v.getVersionNumber()).append("</td>")
                    .append("<td><span class='badge badge-info'>").append(esc(v.getStatus())).append("</span></td>")
                    .append("<td>").append(shaBadge).append(" <code>").append(esc(shortHash(v.getContentSha256()))).append("</code></td>")
                    .append("<td>").append(esc(v.getChangeSummary())).append("</td>")
                    .append("<td><code>").append(esc(v.getCreatedBy())).append("</code></td>")
                    .append("<td>").append(actionHtml).append("</td></tr>");

            versionOptions.append("<option value='").append(v.getId()).append("'>v")
                    .append(v.getVersionNumber()).append(" (").append(esc(v.getStatus())).append(")</option>");
        }

        String evalText = latestEval == null
                ? "Chưa chạy Eval"
                : String.format("Eval #%d: decisionAccuracy=%.1f%%, guardrailPassRate=%.1f%% (%d/%d)",
                latestEval.getId(), latestEval.getDecisionAccuracy(), latestEval.getGuardrailPassRate(),
                latestEval.getPassedCases(), latestEval.getTotalCases());

        String body = """
                <h1>🧠 Policy Studio &amp; Config Versions</h1>
                <div class="card">
                  <h3>Eval Snapshot</h3>
                  <p>%s</p>
                  <button class="btn btn-primary" onclick="apiCall('/api/admin/eval-run','POST',{}).then(()=>location.reload())">🧪 Run Golden Eval</button>
                </div>
                <div class="card">
                  <h3>Tạo bản DRAFT mới (Chưa tự ACTIVE)</h3>
                  <form id="createDraftForm" class="filter-bar" onsubmit="event.preventDefault();submitDraft();">
                    <input type="text" id="kwAdd" placeholder="Blacklist thêm (vd: wordpress,shopify)" />
                    <input type="number" id="minBudget" placeholder="min_budget_vnd" />
                    <input type="number" id="notifyTh" placeholder="notify (0-100)" />
                    <input type="number" id="draftTh" placeholder="draft (0-100)" />
                    <input type="text" id="draftSummary" placeholder="Change summary" required />
                    <button type="submit" class="btn btn-primary">📝 Tạo DRAFT</button>
                  </form>
                </div>
                <div class="card">
                  <h3>So sánh Diff YAML giữa 2 phiên bản</h3>
                  <form method="get" action="/ui/policy/diff" class="filter-bar">
                    <select name="fromId">%s</select>
                    <span>→</span>
                    <select name="toId">%s</select>
                    <button type="submit" class="btn">🔍 Xem Diff YAML</button>
                  </form>
                </div>
                <div class="grid-2">
                  <div class="card">
                    <h3>Weekly Policy Digest Proposals</h3>
                    <table class="table"><thead><tr><th>Keyword</th><th>Count</th><th>Status</th></tr></thead><tbody>%s</tbody></table>
                  </div>
                  <div class="card">
                    <h3>Config Versions (SHA-256 Verified / Rollback Ready)</h3>
                    <table class="table"><thead><tr><th>Ver</th><th>Status</th><th>SHA-256</th><th>Summary</th><th>By</th><th>Action</th></tr></thead><tbody>%s</tbody></table>
                  </div>
                </div>
                <div class="card">
                  <h3>Few-Shot Memory (%d items)</h3>
                  <p class="muted">Quản lý bật/tắt include_in_few_shot qua API <code>PATCH /api/admin/policy/few-shot/{id}</code>.</p>
                </div>
                <script>
                  function submitDraft(){
                    const kws=document.getElementById('kwAdd').value.split(',').map(s=>s.trim()).filter(Boolean);
                    const mb=document.getElementById('minBudget').value;
                    const nt=document.getElementById('notifyTh').value;
                    const dt=document.getElementById('draftTh').value;
                    const body={blacklisted_keywords_add:kws,change_summary:document.getElementById('draftSummary').value};
                    if(mb) body.min_budget_vnd=parseInt(mb,10);
                    if(nt) body.score_threshold_notify=parseInt(nt,10);
                    if(dt) body.score_threshold_draft=parseInt(dt,10);
                    apiCall('/api/admin/policy/drafts/week2','POST',body).then(()=>location.reload());
                  }
                </script>
                """.formatted(esc(evalText), versionOptions, versionOptions, propRows, verRows, fewShot.getTotalElements());

        return wrapLayout("Policy Studio", "policy", body, req);
    }

    @GetMapping(value = "/delivery", produces = MediaType.TEXT_HTML_VALUE)
    public String deliveryPage(HttpServletRequest req) {
        List<DeliveryWorkspaceService.WorkspaceWithMilestones> list = deliveryWorkspaceService.listAllWorkspaces();
        StringBuilder cards = new StringBuilder();
        for (var item : list) {
            var ws = item.workspace();
            var ms = item.milestones();
            double pct = deliveryWorkspaceService.computeProgressPercent(ms);
            StringBuilder msRows = new StringBuilder();
            for (var m : ms) {
                msRows.append("<tr><td>").append(esc(m.getTitle())).append("</td>")
                        .append("<td><span class='badge badge-info'>").append(esc(String.valueOf(m.getStatus()))).append("</span></td>")
                        .append("<td><button class='btn btn-sm btn-primary' onclick=\"apiCall('/api/admin/delivery/milestones/")
                        .append(m.getId()).append("','PATCH',{status:'DONE'}).then(()=>location.reload())\">✓ Tick DONE</button></td></tr>");
            }
            cards.append("<div class='card'>")
                    .append("<h3>Job #").append(ws.getJob().getId()).append(": ").append(esc(ws.getJob().getTitle())).append("</h3>")
                    .append("<p>Status: <b>").append(esc(String.valueOf(ws.getWorkspaceStatus())))
                    .append("</b> | Progress: <b>").append(pct).append("%</b> | Path: <code>").append(esc(ws.getLocalPath())).append("</code></p>")
                    .append("<p>Delivery Notes: <span class='muted'>").append(esc(ws.getDeliveryNotes())).append("</span></p>")
                    .append("<button class='btn btn-sm' onclick=\"fetch('/api/admin/delivery/workspaces/").append(ws.getJob().getId())
                    .append("/handoff-summary').then(r=>r.json()).then(d=>{if(navigator.clipboard)navigator.clipboard.writeText(d.summaryText);alert('Đã copy tóm tắt bàn giao (Guard='+(d.guardrailPassed?'PASS':'BLOCK')+')');})\">📋 Copy Handoff Summary</button>")
                    .append("<table class='table'><thead><tr><th>Milestone</th><th>Status</th><th>Action</th></tr></thead><tbody>")
                    .append(msRows).append("</tbody></table></div>");
        }
        if (list.isEmpty()) {
            cards.append("<div class='card'><p class='muted'>Chưa có Delivery Workspace nào.</p></div>");
        }
        String body = "<h1>📦 Delivery Workspaces &amp; Milestones (Human-in-the-Loop)</h1>" + cards;
        return wrapLayout("Delivery Workspaces", "delivery", body, req);
    }

    @GetMapping(value = "/policy/diff", produces = MediaType.TEXT_HTML_VALUE)
    public String policyDiffPage(@RequestParam Long fromId,
                                 @RequestParam Long toId,
                                 HttpServletRequest req) {
        ConfigVersionEntity from = configVersionRepository.findById(fromId).orElse(null);
        ConfigVersionEntity to = configVersionRepository.findById(toId).orElse(null);
        if (from == null || to == null) {
            return wrapLayout("YAML Diff", "policy",
                    "<h1>YAML Diff</h1><p class='muted'>Không tìm thấy 1 trong 2 phiên bản cần so sánh.</p><a href='/ui/policy'>← Quay lại Policy Studio</a>", req);
        }

        boolean fromShaOk = ConfigChecksumUtil.matches(from.getContentYaml(), from.getContentSha256());
        boolean toShaOk = ConfigChecksumUtil.matches(to.getContentYaml(), to.getContentSha256());
        String diffText = buildLineDiff(from.getContentYaml(), to.getContentYaml());

        String body = """
                <h1>🔍 YAML Diff: v%d → v%d</h1>
                <p><a href="/ui/policy">← Quay lại Policy Studio</a></p>
                <div class="card">
                  <p><b>v%d (%s)</b> SHA-256: <code>%s</code> (%s)</p>
                  <p><b>v%d (%s)</b> SHA-256: <code>%s</code> (%s)</p>
                </div>
                <div class="card">
                  <h3>Line-by-Line Escaped YAML Diff</h3>
                  <pre class="safe-pre">%s</pre>
                </div>
                """.formatted(
                from.getVersionNumber(), to.getVersionNumber(),
                from.getVersionNumber(), esc(from.getStatus()), esc(from.getContentSha256()), fromShaOk ? "VALID" : "MISMATCH",
                to.getVersionNumber(), esc(to.getStatus()), esc(to.getContentSha256()), toShaOk ? "VALID" : "MISMATCH",
                esc(diffText)
        );
        return wrapLayout("YAML Diff", "policy", body, req);
    }

    private String buildLineDiff(String fromYaml, String toYaml) {
        String[] a = ConfigChecksumUtil.normalizeLineEndings(fromYaml).split("\n");
        String[] b = ConfigChecksumUtil.normalizeLineEndings(toYaml).split("\n");
        StringBuilder out = new StringBuilder();
        int max = Math.max(a.length, b.length);
        for (int i = 0; i < max; i++) {
            String la = i < a.length ? a[i] : null;
            String lb = i < b.length ? b[i] : null;
            if (la != null && la.equals(lb)) {
                out.append("  ").append(la).append("\n");
            } else {
                if (la != null) out.append("- ").append(la).append("\n");
                if (lb != null) out.append("+ ").append(lb).append("\n");
            }
        }
        return out.toString();
    }

    private String wrapLayout(String title, String active, String bodyHtml, HttpServletRequest req) {
        Object csrfObj = req == null ? null : req.getAttribute(AdminAuthFilter.ATTR_CSRF_TOKEN);
        String csrfToken = csrfObj == null ? "" : csrfObj.toString();
        return """
                <!DOCTYPE html>
                <html lang="vi">
                <head>
                  <meta charset="UTF-8"/>
                  <meta name="viewport" content="width=device-width, initial-scale=1.0"/>
                  <meta name="csrf-token" content="%s"/>
                  <title>%s — Co-pilot Control Plane</title>
                  <link rel="stylesheet" href="/styles.css"/>
                  <style>.safe-pre{white-space:pre-wrap;word-break:break-word;margin:0;font-size:12px;max-width:520px;}.btn-row{margin-top:6px;display:flex;gap:4px;flex-wrap:wrap;}</style>
                  <script>
                    function apiCall(url,method,body){
                      const csrf=document.querySelector('meta[name="csrf-token"]')?.content||'';
                      return fetch(url,{method,headers:{'Content-Type':'application/json','X-CSRF-Token':csrf},body:body?JSON.stringify(body):undefined});
                    }
                  </script>
                </head>
                <body>
                  <div class="layout">
                    <aside class="sidebar">
                      <div class="brand"><div class="brand-title">🤖 Co-pilot Control Plane</div><div class="brand-sub">Human-in-the-Loop UI</div></div>
                      <nav class="nav">
                        <a class="nav-item %s" href="/ui/jobs">📋 Jobs Triage</a>
                        <a class="nav-item %s" href="/ui/collectors">📡 Collector Health</a>
                        <a class="nav-item %s" href="/ui/audit">🛡 Audit &amp; Guardrails</a>
                        <a class="nav-item %s" href="/ui/policy">🧠 Policy Studio</a>
                        <a class="nav-item %s" href="/ui/delivery">📦 Delivery</a>
                        <a class="nav-item" href="/">⚡ Interactive SPA</a>
                      </nav>
                    </aside>
                    <main class="main">%s</main>
                  </div>
                </body>
                </html>
                """.formatted(
                esc(csrfToken),
                esc(title),
                "jobs".equals(active) ? "active" : "",
                "collectors".equals(active) ? "active" : "",
                "guardrails".equals(active) ? "active" : "",
                "policy".equals(active) ? "active" : "",
                "delivery".equals(active) ? "active" : "",
                bodyHtml
        );
    }

    private String shortHash(String hash) {
        if (hash == null || hash.isBlank()) {
            return "-";
        }
        return hash.length() > 12 ? hash.substring(0, 12) + "…" : hash;
    }

    private String esc(String raw) {
        return raw == null ? "" : HtmlUtils.htmlEscape(raw);
    }
}
