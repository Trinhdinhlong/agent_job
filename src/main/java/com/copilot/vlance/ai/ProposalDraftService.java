package com.copilot.vlance.ai;

import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.ProposalDraft;
import com.copilot.vlance.filter.ContactGuardRegex;
import com.copilot.vlance.repository.ProposalDraftRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Generates tailored proposals ONLY when totalScore >= score_threshold_draft (75)
 * (or on explicit user redraft), matching job language (vi/en) and platform source (VLANCE/FREELANCER).
 * Injects up to 2 recent EDITED_PROPOSAL style guide pairs from FeedbackContextBuilder,
 * and enforces ContactGuardRegex before saving proposal_draft & guardrail_passed.
 */
@Service
public class ProposalDraftService {

    private static final Logger log = LoggerFactory.getLogger(ProposalDraftService.class);

    private final LlmService llmService;
    private final SkillProfileProperties skillProfile;
    private final FeedbackContextBuilder feedbackContextBuilder;
    private final ContactGuardRegex contactGuard;
    private final ProposalDraftRepository draftRepository;

    public ProposalDraftService(LlmService llmService,
                                SkillProfileProperties skillProfile,
                                FeedbackContextBuilder feedbackContextBuilder,
                                ContactGuardRegex contactGuard,
                                ProposalDraftRepository draftRepository) {
        this.llmService = llmService;
        this.skillProfile = skillProfile;
        this.feedbackContextBuilder = feedbackContextBuilder;
        this.contactGuard = contactGuard;
        this.draftRepository = draftRepository;
    }

    public boolean shouldAutoDraft(JobEntity job) {
        return job.getTotalScore() != null && job.getTotalScore() >= skillProfile.getScoreThresholdDraft();
    }

    public ProposalDraft generateAndGuardDraft(JobEntity job, String userInstruction) {
        StringBuilder profileWithStyle = new StringBuilder(skillProfile.toPromptSummary());
        String styleGuide = feedbackContextBuilder.buildProposalStyleGuideContext();
        if (!styleGuide.isBlank()) {
            profileWithStyle.append("\n\n").append(styleGuide);
        }

        String draftText = llmService.draftProposal(job, profileWithStyle.toString(), userInstruction);
        ContactGuardRegex.GuardResult guard = contactGuard.check(draftText);

        if (!guard.passed()) {
            log.warn("[ProposalDraftService] Draft for job #{} failed ContactGuardRegex ({}). Retrying strictly...",
                    job.getId(), guard.violations());
            String strictInstruction = (userInstruction == null ? "" : userInstruction + " | ")
                    + "CRITICAL: Previous draft violated ContactGuardRegex (" + String.join(", ", guard.violations())
                    + "). Remove ALL phone numbers, emails, URLs, domains, and off-platform chat mentions.";
            draftText = llmService.draftProposal(job, profileWithStyle.toString(), strictInstruction);
            guard = contactGuard.check(draftText);
        }

        job.setProposalDraft(draftText);
        job.setGuardrailPassed(guard.passed());

        int nextVersion = (job.getId() == null) ? 1 : draftRepository.countByJobId(job.getId()) + 1;
        ProposalDraft entity = new ProposalDraft();
        entity.setJob(job);
        entity.setVersion(nextVersion);
        entity.setProvider(llmService.providerName());
        entity.setInstruction(userInstruction == null || userInstruction.isBlank() ? "Auto draft (>=75)" : userInstruction);
        entity.setContent(draftText);
        entity.setGuardrailPassed(guard.passed());
        return draftRepository.save(entity);
    }
}
