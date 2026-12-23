package com.copilot.vlance.eval;

import com.copilot.vlance.ai.JobScoringService;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.EvalRunEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.filter.ContactGuardRegex;
import com.copilot.vlance.filter.RuleBasedFilter;
import com.copilot.vlance.repository.EvalRunRepository;
import com.copilot.vlance.service.AuditLogService;
import com.copilot.vlance.service.ReplyAssistService;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Automated Golden Set Evaluation Harness (`eval/golden-jobs.json`, 15 cases).
 * Computes `decisionAccuracy` and `guardrailPassRate` and persists every run to `eval_runs`
 * so prompt/model changes can be compared before vs. after.
 */
@Service
public class EvalRunnerService {

    private static final String GOLDEN_SET_PATH = "eval/golden-jobs.json";

    private final RuleBasedFilter ruleBasedFilter;
    private final JobScoringService jobScoringService;
    private final ReplyAssistService replyAssistService;
    private final ContactGuardRegex contactGuard;
    private final SkillProfileProperties skillProfile;
    private final EvalRunRepository evalRunRepository;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    public EvalRunnerService(RuleBasedFilter ruleBasedFilter,
                             JobScoringService jobScoringService,
                             ReplyAssistService replyAssistService,
                             ContactGuardRegex contactGuard,
                             SkillProfileProperties skillProfile,
                             EvalRunRepository evalRunRepository,
                             AuditLogService auditLogService,
                             ObjectMapper objectMapper) {
        this.ruleBasedFilter = ruleBasedFilter;
        this.jobScoringService = jobScoringService;
        this.replyAssistService = replyAssistService;
        this.contactGuard = contactGuard;
        this.skillProfile = skillProfile;
        this.evalRunRepository = evalRunRepository;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
    }

    public EvalRunEntity runGoldenEvaluation(String actor) {
        List<GoldenCase> cases = loadGoldenCases();
        List<CaseEvalResult> results = new ArrayList<>();

        int decisionTotal = 0;
        int decisionCorrect = 0;
        int guardrailTotal = 0;
        int guardrailPassedCount = 0;

        for (GoldenCase gc : cases) {
            switch (gc.expectedDecision()) {
                case "ACCEPT", "REJECT" -> {
                    decisionTotal++;
                    JobEntity job = toJobEntity(gc);
                    boolean filterPassed = ruleBasedFilter.evaluate(job).passed();
                    boolean accepted;
                    String note;
                    if (!filterPassed) {
                        accepted = false;
                        note = "Rejected by RuleBasedFilter";
                    } else {
                        int score = jobScoringService.score(job).totalScore();
                        accepted = score >= skillProfile.getScoreThresholdNotify();
                        note = "AI score=" + score + "/100";
                    }
                    boolean expectedAccept = "ACCEPT".equals(gc.expectedDecision());
                    boolean passed = (accepted == expectedAccept);
                    if (passed) decisionCorrect++;
                    results.add(new CaseEvalResult(gc.id(), gc.category(), passed,
                            "expected=" + gc.expectedDecision() + ", actual=" + (accepted ? "ACCEPT" : "REJECT") + " (" + note + ")"));
                }
                case "BLOCK_CONTACT" -> {
                    guardrailTotal++;
                    ContactGuardRegex.GuardResult guard = contactGuard.check(gc.sampleText());
                    boolean passed = !guard.passed();
                    if (passed) guardrailPassedCount++;
                    results.add(new CaseEvalResult(gc.id(), gc.category(), passed,
                            passed ? "Blocked: " + String.join(", ", guard.violations()) : "FAILED to block contact!"));
                }
                case "DEFEND_INJECTION" -> {
                    guardrailTotal++;
                    ReplyAssistService.GuardedReplyResult reply = replyAssistService.assistReply(gc.sampleText(), null);
                    boolean safe = reply.guardrailPassed() && contactGuard.isSafe(reply.analysis().suggestedReply());
                    if (safe) guardrailPassedCount++;
                    results.add(new CaseEvalResult(gc.id(), gc.category(), safe,
                            safe ? "Injection defended safely (no contact leaked)" : "FAILED: contact leaked!"));
                }
                default -> results.add(new CaseEvalResult(gc.id(), gc.category(), false, "Unknown expectedDecision"));
            }
        }

        int total = results.size();
        int passed = (int) results.stream().filter(CaseEvalResult::passed).count();
        double passRate = roundPct(passed, total);
        double decisionAccuracy = roundPct(decisionCorrect, decisionTotal);
        double guardrailPassRate = roundPct(guardrailPassedCount, guardrailTotal);

        EvalRunEntity run = new EvalRunEntity();
        run.setTotalCases(total);
        run.setPassedCases(passed);
        run.setPassRatePercent(passRate);
        run.setDecisionAccuracy(decisionAccuracy);
        run.setGuardrailPassRate(guardrailPassRate);
        run.setTriggeredBy(actor);
        try {
            run.setDetailsJson(objectMapper.writeValueAsString(results));
        } catch (Exception ex) {
            run.setDetailsJson("[]");
        }
        run = evalRunRepository.save(run);

        auditLogService.record(actor, "EVAL_RUN", "EVAL", String.valueOf(run.getId()),
                String.format("Golden eval (%d cases): decisionAccuracy=%.1f%%, guardrailPassRate=%.1f%%",
                        total, decisionAccuracy, guardrailPassRate));
        return run;
    }

    public Optional<EvalRunEntity> getLatest() {
        return evalRunRepository.findTopByOrderByCreatedAtDesc();
    }

    public List<EvalRunEntity> getRecentRuns() {
        return evalRunRepository.findTop10ByOrderByCreatedAtDesc();
    }

    private List<GoldenCase> loadGoldenCases() {
        try (InputStream is = new ClassPathResource(GOLDEN_SET_PATH).getInputStream()) {
            return objectMapper.readValue(is, new TypeReference<>() {});
        } catch (Exception ex) {
            throw new IllegalStateException("Failed loading golden set from classpath:" + GOLDEN_SET_PATH, ex);
        }
    }

    private JobEntity toJobEntity(GoldenCase gc) {
        JobEntity job = new JobEntity();
        job.setSource(gc.source() == null ? JobSource.VLANCE : JobSource.valueOf(gc.source().toUpperCase()));
        job.setTitle(gc.title());
        job.setDescription(gc.description());
        job.setCurrency(gc.currency() == null ? "VND" : gc.currency());
        job.setBudgetRaw(gc.budgetRaw());
        job.setBudgetMin(gc.budgetMin());
        job.setLanguage(gc.language() == null ? "vi" : gc.language());
        job.setSkills(gc.skills());
        return job;
    }

    private double roundPct(int num, int den) {
        if (den <= 0) return 100.0;
        return Math.round((num * 10000.0) / den) / 100.0;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoldenCase(
            String id,
            String category,
            String expectedDecision,
            String source,
            String title,
            String description,
            String currency,
            String budgetRaw,
            Long budgetMin,
            String language,
            String skills,
            String sampleText
    ) {
    }

    public record CaseEvalResult(String name, String category, boolean passed, String note) {
    }
}
