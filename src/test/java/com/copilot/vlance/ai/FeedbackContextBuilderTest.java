package com.copilot.vlance.ai;

import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.repository.FeedbackEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FeedbackContextBuilderTest {

    @Mock
    private FeedbackEventRepository feedbackRepository;

    private FeedbackContextBuilder builder;

    @BeforeEach
    void setUp() {
        builder = new FeedbackContextBuilder(feedbackRepository);
    }

    @Test
    void buildScoringPreferenceContext_balancesGroupsAndRespectsCountAndLengthLimits() {
        // Simulate oversized lists (5 per group) with huge descriptions to prove caps & truncation work
        when(feedbackRepository.findTop3ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction.APPLIED))
                .thenReturn(mockEvents(FeedbackAction.APPLIED, 5, "Java Spring Boot Backend ", 500));
        when(feedbackRepository.findTop3ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction.REJECTED_PRICE_LOW))
                .thenReturn(mockEvents(FeedbackAction.REJECTED_PRICE_LOW, 5, "Cheap API Task ", 500));
        when(feedbackRepository.findTop3ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction.REJECTED_WRONG_TECH))
                .thenReturn(mockEvents(FeedbackAction.REJECTED_WRONG_TECH, 5, "WordPress PHP Theme ", 500));

        String context = builder.buildScoringPreferenceContext();

        assertThat(context).isNotBlank();
        assertThat(context.length()).isLessThanOrEqualTo(FeedbackContextBuilder.MAX_SCORING_CONTEXT_CHARS);

        // Balanced: all 3 groups present
        assertThat(context).contains("[APPLIED");
        assertThat(context).contains("[REJECTED_PRICE_LOW");
        assertThat(context).contains("[REJECTED_WRONG_TECH");

        // Capped at max 3 per group (entries #4 and #5 must NOT appear)
        assertThat(context).contains("Java Spring Boot Backend #1");
        assertThat(context).contains("Java Spring Boot Backend #3");
        assertThat(context).doesNotContain("Java Spring Boot Backend #4");
        assertThat(context).doesNotContain("Cheap API Task #4");
        assertThat(context).doesNotContain("WordPress PHP Theme #4");
    }

    @Test
    void buildProposalStyleGuideContext_capsAtTwoRecentPairsAndBoundsLength() {
        List<FeedbackEventEntity> edits = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            FeedbackEventEntity ev = new FeedbackEventEntity();
            ev.setAction(FeedbackAction.EDITED_PROPOSAL);
            ev.setOriginalDraft("Original AI draft #" + i + " " + "x".repeat(600));
            ev.setEditedDraft("Edited human proposal #" + i + " " + "y".repeat(600));
            edits.add(ev);
        }
        when(feedbackRepository.findTop2ByActionAndExcludedFromFewShotFalseOrderByCreatedAtDesc(FeedbackAction.EDITED_PROPOSAL))
                .thenReturn(edits);

        String styleContext = builder.buildProposalStyleGuideContext();

        assertThat(styleContext).isNotBlank();
        assertThat(styleContext.length()).isLessThanOrEqualTo(FeedbackContextBuilder.MAX_STYLE_CONTEXT_CHARS);
        assertThat(styleContext).contains("Example #1:");
        assertThat(styleContext).contains("Example #2:");
        assertThat(styleContext).doesNotContain("Example #3:");
    }

    private List<FeedbackEventEntity> mockEvents(FeedbackAction action, int count, String titlePrefix, int descLen) {
        List<FeedbackEventEntity> list = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            JobEntity job = new JobEntity();
            job.setSource(JobSource.VLANCE);
            job.setTitle(titlePrefix + "#" + i);
            job.setBudgetRaw("5.000.000 VNĐ");
            job.setSkills("Java, Spring Boot");
            job.setDescription("D".repeat(descLen));

            FeedbackEventEntity ev = new FeedbackEventEntity();
            ev.setAction(action);
            ev.setJob(job);
            list.add(ev);
        }
        return list;
    }
}
