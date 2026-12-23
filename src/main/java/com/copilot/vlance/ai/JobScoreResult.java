package com.copilot.vlance.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 4-criteria structured scoring output from LLM (total 0-100):
 * - skillMatchScore: 0-40
 * - scopeClarityScore: 0-25
 * - effortBudgetScore: 0-20
 * - riskScore: 0-15
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JobScoreResult(
        int skillMatchScore,
        int scopeClarityScore,
        int effortBudgetScore,
        int riskScore,
        int totalScore,
        String aiReasoning
) {
    public JobScoreResult normalized() {
        int skill = clamp(skillMatchScore, 0, 40);
        int scope = clamp(scopeClarityScore, 0, 25);
        int effort = clamp(effortBudgetScore, 0, 20);
        int risk = clamp(riskScore, 0, 15);
        int total = skill + scope + effort + risk;
        return new JobScoreResult(
                skill,
                scope,
                effort,
                risk,
                total,
                aiReasoning == null ? "" : aiReasoning.trim()
        );
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
