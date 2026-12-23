package com.copilot.vlance.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Set;

/**
 * Structured Output JSON for `/reply` Scope-Creep & Client Reply Assistant:
 * - intent: CLARIFICATION | PRICE_NEGOTIATION | SCOPE_CREEP | TIMELINE | GENERAL
 * - isScopeCreep: boolean
 * - riskReason: concise explanation when scope creep or risk is detected
 * - suggestedReply: polite reply in the same language as the client's message
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReplyAnalysisResult(
        String intent,
        boolean isScopeCreep,
        String riskReason,
        String suggestedReply
) {
    private static final Set<String> VALID_INTENTS = Set.of(
            "CLARIFICATION", "PRICE_NEGOTIATION", "SCOPE_CREEP", "TIMELINE", "GENERAL"
    );

    public ReplyAnalysisResult normalized() {
        String normIntent = (intent == null || !VALID_INTENTS.contains(intent.trim().toUpperCase()))
                ? (isScopeCreep ? "SCOPE_CREEP" : "GENERAL")
                : intent.trim().toUpperCase();
        return new ReplyAnalysisResult(
                normIntent,
                isScopeCreep,
                riskReason == null ? "" : riskReason.trim(),
                suggestedReply == null ? "" : suggestedReply.trim()
        );
    }
}
