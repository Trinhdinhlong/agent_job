package com.copilot.vlance.ai;

import com.copilot.vlance.domain.JobEntity;

/**
 * Abstraction for AI providers (Gemini, OpenAI, DeepSeek, Mock)
 * supporting JSON Structured Output for 4-criteria scoring, proposal drafting,
 * and client reply / scope-creep analysis.
 */
public interface LlmService {

    JobScoreResult scoreJob(JobEntity job, String skillProfileSummary);

    String draftProposal(JobEntity job, String skillProfileSummary, String userInstruction);

    ReplyAnalysisResult analyzeClientReply(String clientMessage, String skillProfileSummary);

    DeliveryPlanResult generateDeliveryPlan(JobEntity job, String skillProfileSummary);

    default String chat(String systemPrompt, String userMessage) {
        return "";
    }

    default String chatWithImage(String systemPrompt, String userMessage, byte[] imageBytes, String mimeType) {
        return chat(systemPrompt, userMessage);
    }

    default WebResearchResult researchWithWebSearch(String systemPrompt, String query) {
        return new WebResearchResult(chat(systemPrompt, query), java.util.List.of());
    }

    record WebSource(String title, String url) {}
    record WebResearchResult(String answer, java.util.List<WebSource> sources) {}

    String providerName();
}
