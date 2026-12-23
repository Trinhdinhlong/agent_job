package com.copilot.vlance.ai;

import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.JobEntity;
import org.springframework.stereotype.Service;

/**
 * Evaluates a JobEntity against static policy (`skill-profile.yaml`)
 * enriched with balanced few-shot User Preference Examples from `FeedbackContextBuilder`.
 */
@Service
public class JobScoringService {

    private final LlmService llmService;
    private final SkillProfileProperties skillProfile;
    private final FeedbackContextBuilder feedbackContextBuilder;

    public JobScoringService(LlmService llmService,
                             SkillProfileProperties skillProfile,
                             FeedbackContextBuilder feedbackContextBuilder) {
        this.llmService = llmService;
        this.skillProfile = skillProfile;
        this.feedbackContextBuilder = feedbackContextBuilder;
    }

    public JobScoreResult score(JobEntity job) {
        StringBuilder context = new StringBuilder(skillProfile.toPromptSummary());
        String fewShot = feedbackContextBuilder.buildScoringPreferenceContext();
        if (!fewShot.isBlank()) {
            context.append("\n\n").append(fewShot);
        }

        JobScoreResult result = llmService.scoreJob(job, context.toString()).normalized();
        job.setSkillMatchScore(result.skillMatchScore());
        job.setScopeClarityScore(result.scopeClarityScore());
        job.setEffortBudgetScore(result.effortBudgetScore());
        job.setRiskScore(result.riskScore());
        job.setTotalScore(result.totalScore());
        job.setAiReasoning(result.aiReasoning());
        return result;
    }
}
