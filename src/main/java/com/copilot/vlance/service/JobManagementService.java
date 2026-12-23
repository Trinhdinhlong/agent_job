package com.copilot.vlance.service;

import com.copilot.vlance.ai.LlmService;
import com.copilot.vlance.ai.ProposalDraftService;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.ProposalDraft;
import com.copilot.vlance.domain.ScanLog;
import com.copilot.vlance.repository.FeedbackEventRepository;
import com.copilot.vlance.repository.JobRepository;
import com.copilot.vlance.repository.ProposalDraftRepository;
import com.copilot.vlance.repository.ScanLogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class JobManagementService {

    private final JobRepository jobRepository;
    private final ProposalDraftRepository draftRepository;
    private final ScanLogRepository scanLogRepository;
    private final FeedbackEventRepository feedbackRepository;
    private final ProposalDraftService proposalDraftService;
    private final LlmService llmService;
    private final CopilotProperties properties;
    private final SkillProfileProperties skillProfile;

    public JobManagementService(JobRepository jobRepository,
                                ProposalDraftRepository draftRepository,
                                ScanLogRepository scanLogRepository,
                                FeedbackEventRepository feedbackRepository,
                                ProposalDraftService proposalDraftService,
                                LlmService llmService,
                                CopilotProperties properties,
                                SkillProfileProperties skillProfile) {
        this.jobRepository = jobRepository;
        this.draftRepository = draftRepository;
        this.scanLogRepository = scanLogRepository;
        this.feedbackRepository = feedbackRepository;
        this.proposalDraftService = proposalDraftService;
        this.llmService = llmService;
        this.properties = properties;
        this.skillProfile = skillProfile;
    }

    public List<JobEntity> getRecentJobs() {
        return jobRepository.findTop20ByOrderByCreatedAtDesc();
    }

    public List<JobEntity> getTopRecommendedJobs() {
        return jobRepository.findTop10ByTotalScoreGreaterThanEqualOrderByTotalScoreDescCreatedAtDesc(
                skillProfile.getScoreThresholdNotify()
        );
    }

    public Optional<JobEntity> getJobById(Long id) {
        return jobRepository.findById(id);
    }

    public List<ProposalDraft> getDraftHistory(Long jobId) {
        return draftRepository.findByJobIdOrderByVersionDesc(jobId);
    }

    public List<ScanLog> getRecentScans() {
        return scanLogRepository.findTop10ByOrderByStartedAtDesc();
    }

    @Transactional
    public JobEntity updateStatus(Long jobId, JobStatus newStatus, String userFeedback) {
        JobEntity job = jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Job not found: " + jobId));
        job.setStatus(newStatus);
        if (userFeedback != null && !userFeedback.isBlank()) {
            job.setUserFeedback(userFeedback);
        }
        return jobRepository.save(job);
    }

    @Transactional
    public JobEntity updateStatusWithFeedbackEvent(Long jobId,
                                                   JobStatus newStatus,
                                                   String userFeedback,
                                                   FeedbackAction action,
                                                   String note) {
        JobEntity job = updateStatus(jobId, newStatus, userFeedback);
        FeedbackEventEntity event = new FeedbackEventEntity();
        event.setJob(job);
        event.setAction(action);
        event.setNote(note);
        feedbackRepository.save(event);
        return job;
    }

    @Transactional
    public FeedbackEventEntity learnEditedProposal(Long jobId, String editedDraft) {
        if (editedDraft == null || editedDraft.isBlank()) {
            throw new IllegalArgumentException("Nội dung chào giá đã sửa không được để trống.");
        }
        JobEntity job = jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Job not found: " + jobId));

        FeedbackEventEntity event = new FeedbackEventEntity();
        event.setJob(job);
        event.setAction(FeedbackAction.EDITED_PROPOSAL);
        event.setOriginalDraft(job.getProposalDraft());
        event.setEditedDraft(editedDraft.trim());
        event.setNote("Learned via /learn_draft");
        return feedbackRepository.save(event);
    }

    @Transactional
    public ProposalDraft redraftProposal(Long jobId, String userInstruction) {
        JobEntity job = jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException("Job not found: " + jobId));
        ProposalDraft draft = proposalDraftService.generateAndGuardDraft(job, userInstruction);
        jobRepository.save(job);
        return draft;
    }

    public Map<String, Object> getDashboardStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalJobs", jobRepository.count());

        Map<String, Long> bySource = new LinkedHashMap<>();
        for (JobSource src : JobSource.values()) {
            bySource.put(src.name(), jobRepository.countBySource(src));
        }
        stats.put("bySource", bySource);

        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (JobStatus status : JobStatus.values()) {
            byStatus.put(status.name(), jobRepository.countByStatus(status));
        }
        stats.put("byStatus", byStatus);
        stats.put("totalFeedbackEvents", feedbackRepository.count());
        stats.put("llmProvider", llmService.providerName());
        stats.put("telegramEnabled", properties.getTelegram().isEnabled());
        return stats;
    }
}
