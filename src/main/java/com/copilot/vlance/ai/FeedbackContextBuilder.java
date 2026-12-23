package com.copilot.vlance.ai;

import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.repository.FeedbackEventRepository;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Builds balanced, length-bounded few-shot memory context from `feedback_events`
 * WITHOUT ever modifying static policy (`skill-profile.yaml`).
 * - Scoring context: up to 3 APPLIED, 3 REJECTED_PRICE_LOW, 3 REJECTED_WRONG_TECH (most recent per group).
 * - Proposal style guide: up to 2 most recent EDITED_PROPOSAL pairs (original_draft -> edited_draft).
 */
@Service
public class FeedbackContextBuilder {

    public static final int MAX_PER_ACTION_GROUP = 3;
    public static final int MAX_STYLE_PAIRS = 2;
    public static final int MAX_DESC_SNIPPET_CHARS = 120;
    public static final int MAX_SCORING_CONTEXT_CHARS = 2_200;
    public static final int MAX_STYLE_CONTEXT_CHARS = 2_000;
    public static final int MAX_DRAFT_SNIPPET_CHARS = 420;

    private final FeedbackEventRepository feedbackRepository;

    public FeedbackContextBuilder(FeedbackEventRepository feedbackRepository) {
        this.feedbackRepository = feedbackRepository;
    }

    public String buildScoringPreferenceContext() {
        List<FeedbackEventEntity> applied = limit(
                feedbackRepository.findTop3ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction.APPLIED), MAX_PER_ACTION_GROUP);
        List<FeedbackEventEntity> lowPrice = limit(
                feedbackRepository.findTop3ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction.REJECTED_PRICE_LOW), MAX_PER_ACTION_GROUP);
        List<FeedbackEventEntity> wrongTech = limit(
                feedbackRepository.findTop3ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction.REJECTED_WRONG_TECH), MAX_PER_ACTION_GROUP);

        if (applied.isEmpty() && lowPrice.isEmpty() && wrongTech.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("=== User Preference Examples (Balanced Few-Shot Memory) ===\n");
        appendGroup(sb, "APPLIED (User liked & applied)", applied);
        appendGroup(sb, "REJECTED_PRICE_LOW (User skipped due to low budget)", lowPrice);
        appendGroup(sb, "REJECTED_WRONG_TECH (User skipped due to mismatched tech)", wrongTech);

        return truncateHard(sb.toString().trim(), MAX_SCORING_CONTEXT_CHARS);
    }

    public String buildProposalStyleGuideContext() {
        List<FeedbackEventEntity> edits = limit(
                feedbackRepository.findTop2ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction.EDITED_PROPOSAL), MAX_STYLE_PAIRS);
        if (edits.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("=== User Proposal Style Guide (Recent Real Edits) ===\n");
        int idx = 1;
        for (FeedbackEventEntity ev : edits) {
            if (ev.getEditedDraft() == null || ev.getEditedDraft().isBlank()) {
                continue;
            }
            sb.append("Example #").append(idx++).append(":\n");
            if (ev.getOriginalDraft() != null && !ev.getOriginalDraft().isBlank()) {
                sb.append("  Original AI Draft: ").append(truncateInline(ev.getOriginalDraft(), MAX_DRAFT_SNIPPET_CHARS)).append("\n");
            }
            sb.append("  User Final Sent Draft: ").append(truncateInline(ev.getEditedDraft(), MAX_DRAFT_SNIPPET_CHARS)).append("\n");
        }
        return truncateHard(sb.toString().trim(), MAX_STYLE_CONTEXT_CHARS);
    }

    private void appendGroup(StringBuilder sb, String header, List<FeedbackEventEntity> events) {
        if (events.isEmpty()) {
            return;
        }
        sb.append("\n[").append(header).append("]\n");
        for (FeedbackEventEntity ev : events) {
            JobEntity job = ev.getJob();
            if (job == null) {
                continue;
            }
            String line = String.format("- [%s] %s | Budget: %s | Skills: %s | Desc: %s%n",
                    job.getSource(),
                    truncateInline(job.getTitle(), 80),
                    job.getBudgetRaw() == null ? "N/A" : job.getBudgetRaw(),
                    truncateInline(job.getSkills(), 60),
                    truncateInline(job.getDescription(), MAX_DESC_SNIPPET_CHARS));
            if (sb.length() + line.length() > MAX_SCORING_CONTEXT_CHARS) {
                break;
            }
            sb.append(line);
        }
    }

    private <T> List<T> limit(List<T> list, int max) {
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        return list.size() <= max ? list : list.subList(0, max);
    }

    private String truncateInline(String text, int maxLen) {
        if (text == null || text.isBlank()) {
            return "N/A";
        }
        String compact = text.replaceAll("\\s+", " ").trim();
        if (compact.length() <= maxLen) {
            return compact;
        }
        return compact.substring(0, Math.max(0, maxLen - 3)) + "...";
    }

    private String truncateHard(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, Math.max(0, maxLen - 3)) + "...";
    }
}
