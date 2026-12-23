package com.copilot.vlance.bot;

import com.copilot.vlance.service.JobDto;
import com.copilot.vlance.service.JobWorkflowService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test endpoint to simulate an incoming job JSON and exercise the entire workflow:
 * dedupe -> RuleBasedFilter -> JobScoringService -> ProposalDraftService -> ContactGuardRegex -> DB -> Telegram.
 */
@RestController
@RequestMapping("/api/test")
public class MockJobController {

    private final JobWorkflowService jobWorkflowService;

    public MockJobController(JobWorkflowService jobWorkflowService) {
        this.jobWorkflowService = jobWorkflowService;
    }

    @PostMapping("/mock-job")
    public JobWorkflowService.JobWorkflowResult submitMockJob(@Valid @RequestBody JobDto jobDto) {
        return jobWorkflowService.processJob(jobDto);
    }
}
