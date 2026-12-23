package com.copilot.vlance.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Structured Output JSON from `smartModel` decomposing a job into 2-4 milestones
 * with acceptance criteria, out-of-scope boundaries, and client risks to clarify.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeliveryPlanResult(
        String techStack,
        String summary,
        List<String> outOfScope,
        List<String> clientRisksToClarify,
        List<PlannedMilestone> milestones
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PlannedMilestone(
            String title,
            String acceptanceCriteria,
            int estimatedDays
    ) {
    }

    public DeliveryPlanResult normalized() {
        List<PlannedMilestone> safeMilestones = (milestones == null || milestones.isEmpty())
                ? List.of(
                        new PlannedMilestone("Milestone 1: Setup & Core Architecture", "Repo setup, DB schema, and core endpoints verified.", 2),
                        new PlannedMilestone("Milestone 2: Feature Implementation & Delivery", "All features tested, demo recorded, and handover docs ready.", 4)
                )
                : milestones.stream().limit(4).toList();
        return new DeliveryPlanResult(
                (techStack == null || techStack.isBlank()) ? "Java 21, Spring Boot, MySQL, Docker" : techStack.trim(),
                summary == null ? "" : summary.trim(),
                outOfScope == null ? List.of() : outOfScope,
                clientRisksToClarify == null ? List.of() : clientRisksToClarify,
                safeMilestones
        );
    }
}
