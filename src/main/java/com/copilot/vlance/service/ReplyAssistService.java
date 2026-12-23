package com.copilot.vlance.service;

import com.copilot.vlance.ai.LlmService;
import com.copilot.vlance.ai.PromptBuilder;
import com.copilot.vlance.ai.ReplyAnalysisResult;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.filter.ContactGuardRegex;
import com.copilot.vlance.repository.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * `/reply` & Scope-Creep Detector service:
 * - Accepts `<clientMessage>` or `<jobId> | <clientMessage>`
 * - Isolates untrusted client message & job description in explicit XML delimiters
 * - Calls LlmService for structured JSON (intent, isScopeCreep, riskReason, suggestedReply)
 * - Runs suggestedReply through ContactGuardRegex before returning to Telegram
 */
@Service
public class ReplyAssistService {

    private static final Logger log = LoggerFactory.getLogger(ReplyAssistService.class);

    private final LlmService llmService;
    private final PromptBuilder promptBuilder;
    private final SkillProfileProperties skillProfile;
    private final ContactGuardRegex contactGuard;
    private final JobRepository jobRepository;
    private final AuditLogService auditLogService;

    public ReplyAssistService(LlmService llmService,
                              PromptBuilder promptBuilder,
                              SkillProfileProperties skillProfile,
                              ContactGuardRegex contactGuard,
                              JobRepository jobRepository,
                              AuditLogService auditLogService) {
        this.llmService = llmService;
        this.promptBuilder = promptBuilder;
        this.skillProfile = skillProfile;
        this.contactGuard = contactGuard;
        this.jobRepository = jobRepository;
        this.auditLogService = auditLogService;
    }

    public GuardedReplyResult assistReply(String rawInput) {
        ParsedReplyInput parsed = parseInput(rawInput);
        JobEntity jobContext = parsed.jobId() == null ? null : jobRepository.findById(parsed.jobId()).orElse(null);
        return assistReply(parsed.clientMessage(), jobContext);
    }

    public GuardedReplyResult assistReply(String clientMessage, JobEntity jobContext) {
        String isolatedPayload = promptBuilder.wrapUntrustedClientMessage(clientMessage, jobContext);
        ReplyAnalysisResult analysis = llmService.analyzeClientReply(isolatedPayload, skillProfile.toPromptSummary()).normalized();

        ContactGuardRegex.GuardResult guard = contactGuard.check(analysis.suggestedReply());
        if (!guard.passed()) {
            log.warn("[ReplyAssist] ContactGuardRegex BLOCKED suggested reply! Violations: {}", guard.violations());
            if (auditLogService != null) {
                auditLogService.record("system", "GUARDRAIL_BLOCK", "REPLY",
                        jobContext == null ? "none" : String.valueOf(jobContext.getId()),
                        "Reply blocked by ContactGuardRegex: " + String.join(", ", guard.violations()));
            }
        }
        if (analysis.isScopeCreep() && auditLogService != null) {
            auditLogService.record("system", "SCOPE_CREEP_ALERT", "REPLY",
                    jobContext == null ? "none" : String.valueOf(jobContext.getId()),
                    "Scope-creep detected: " + analysis.riskReason());
        }

        return new GuardedReplyResult(
                jobContext == null ? null : jobContext.getId(),
                analysis,
                guard.passed(),
                guard.violations()
        );
    }

    ParsedReplyInput parseInput(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            return new ParsedReplyInput(null, "");
        }
        int pipeIdx = rawInput.indexOf('|');
        if (pipeIdx > 0) {
            String left = rawInput.substring(0, pipeIdx).trim();
            String right = rawInput.substring(pipeIdx + 1).trim();
            if (left.matches("\\d+") && !right.isBlank()) {
                return new ParsedReplyInput(Long.parseLong(left), right);
            }
        }
        return new ParsedReplyInput(null, rawInput.trim());
    }

    public record ParsedReplyInput(Long jobId, String clientMessage) {
    }

    public record GuardedReplyResult(
            Long jobId,
            ReplyAnalysisResult analysis,
            boolean guardrailPassed,
            List<String> guardrailViolations
    ) {
    }
}
