package com.copilot.vlance.service;

import com.copilot.vlance.ai.JobScoringService;
import com.copilot.vlance.ai.LlmBudgetGuard;
import com.copilot.vlance.ai.LlmServiceRouter;
import com.copilot.vlance.ai.ProposalDraftService;
import com.copilot.vlance.bot.TelegramNotifier;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.filter.ContactGuardRegex;
import com.copilot.vlance.filter.FilterResult;
import com.copilot.vlance.filter.RuleBasedFilter;
import com.copilot.vlance.repository.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
public class JobWorkflowService {

    private static final Logger log = LoggerFactory.getLogger(JobWorkflowService.class);

    private final JobRepository jobRepository;
    private final RuleBasedFilter ruleBasedFilter;
    private final JobScoringService jobScoringService;
    private final ProposalDraftService proposalDraftService;
    private final ContactGuardRegex contactGuard;
    private final TelegramNotifier telegramNotifier;
    private final SkillProfileProperties skillProfile;
    private final CopilotProperties properties;
    private final AuditLogService auditLogService;

    public JobWorkflowService(JobRepository jobRepository,
                              RuleBasedFilter ruleBasedFilter,
                              JobScoringService jobScoringService,
                              ProposalDraftService proposalDraftService,
                              ContactGuardRegex contactGuard,
                              TelegramNotifier telegramNotifier,
                              SkillProfileProperties skillProfile,
                              CopilotProperties properties,
                              AuditLogService auditLogService) {
        this.jobRepository = jobRepository;
        this.ruleBasedFilter = ruleBasedFilter;
        this.jobScoringService = jobScoringService;
        this.proposalDraftService = proposalDraftService;
        this.contactGuard = contactGuard;
        this.telegramNotifier = telegramNotifier;
        this.skillProfile = skillProfile;
        this.properties = properties;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public JobWorkflowResult processJob(JobDto jobDto) {
        Long tenantId = TenantContext.currentTenantId();
        // 1. Dedupe by (tenant_id, source, external_id)
        Optional<JobEntity> existing = jobRepository.findByTenantIdAndSourceAndExternalId(
                tenantId, jobDto.source(), jobDto.externalId());
        if (existing.isPresent()) {
            log.debug("[Workflow] Duplicate skipped: (tenant={}, {}, {})", tenantId, jobDto.source(), jobDto.externalId());
            JobEntity entity = existing.get();
            return new JobWorkflowResult(entity, true, entity.getStatus() == JobStatus.FILTERED_OUT,
                    entity.getTotalScore() != null, entity.getProposalDraft() != null,
                    entity.isGuardrailPassed(), entity.getStatus() == JobStatus.NOTIFIED);
        }

        JobEntity job = jobDto.toEntity();
        job.setTenantId(tenantId);

        // 2. RuleBasedFilter (USD->VND normalization + blacklist + min_budget_vnd)
        FilterResult filterResult = ruleBasedFilter.evaluate(job);
        if (!filterResult.passed()) {
            job.setStatus(JobStatus.FILTERED_OUT);
            job.setAiReasoning(filterResult.rejectReason());
            job = jobRepository.save(job);
            return new JobWorkflowResult(job, false, true, false, false, true, false);
        }

        // 3. JobScoringService (LLM JSON 4 criteria) — gracefully pause LLM & keep status NEW if budget exceeded
        try {
            jobScoringService.score(job);
            job.setStatus(JobStatus.SCORED);
            job = jobRepository.save(job);
        } catch (LlmServiceRouter.BudgetExceededException budgetEx) {
            log.warn("[Workflow] LLM budget cap hit — saving job ({}, {}) as NEW without AI scoring.",
                    job.getSource(), job.getExternalId());
            job.setStatus(JobStatus.NEW);
            job.setAiReasoning("Paused: " + budgetEx.getMessage());
            job = jobRepository.save(job);
            return new JobWorkflowResult(job, false, false, false, false, true, false);
        }

        // 4. ProposalDraftService (only when totalScore >= 75) + ContactGuardRegex verification
        boolean drafted = false;
        if (proposalDraftService.shouldAutoDraft(job)) {
            proposalDraftService.generateAndGuardDraft(job, null);
            ContactGuardRegex.GuardResult guard = contactGuard.check(job.getProposalDraft());
            job.setGuardrailPassed(guard.passed());
            job = jobRepository.save(job);
            drafted = true;
            if (!guard.passed()) {
                auditLogService.record("system", "GUARDRAIL_BLOCK", "JOB", String.valueOf(job.getId()),
                        "Proposal draft blocked by ContactGuardRegex: " + String.join(", ", guard.violations()));
            }
        }

        // 5. Telegram notify (when totalScore >= 55 and NOT dry-run)
        boolean notified = false;
        if (!properties.getCollector().isDryRun()
                && job.getTotalScore() != null
                && job.getTotalScore() >= skillProfile.getScoreThresholdNotify()) {
            Optional<Long> msgId = telegramNotifier.notifyJobCandidate(job);
            if (msgId.isPresent()) {
                job.setTelegramMessageId(msgId.get());
                job.setStatus(JobStatus.NOTIFIED);
                job = jobRepository.save(job);
                notified = true;
            }
        }

        return new JobWorkflowResult(job, false, false, true, drafted, job.isGuardrailPassed(), notified);
    }

    public record JobWorkflowResult(
            JobEntity job,
            boolean deduplicated,
            boolean filteredOut,
            boolean scored,
            boolean drafted,
            boolean guardrailPassed,
            boolean telegramNotified
    ) {
    }
}
