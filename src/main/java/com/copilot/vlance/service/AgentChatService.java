package com.copilot.vlance.service;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.LogMasker;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.AgentMessageEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.SearchGoalEntity;
import com.copilot.vlance.domain.TelegramLinkEntity;
import com.copilot.vlance.repository.AgentMessageRepository;
import com.copilot.vlance.repository.TelegramLinkRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Unified Web + Telegram conversation service.
 * Stores every User <-> Agent exchange in `agent_messages` (scoped by tenant_id, secrets masked via LogMasker)
 * while strictly preserving Human-in-the-Loop guardrails (no auto-login, no auto-bid, no auto-send).
 */
@Service
public class AgentChatService {

    private final AgentMessageRepository messageRepository;
    private final JobPipelineService pipelineService;
    private final JobManagementService managementService;
    private final ReplyAssistService replyAssistService;
    private final DeliveryWorkspaceService deliveryWorkspaceService;
    private final GoalPlannerService goalPlannerService;
    private final KpiSummaryService kpiSummaryService;
    private final TelegramLinkService telegramLinkService;
    private final TelegramLinkRepository telegramLinkRepository;
    private final CopilotProperties properties;

    public AgentChatService(AgentMessageRepository messageRepository,
                            JobPipelineService pipelineService,
                            JobManagementService managementService,
                            ReplyAssistService replyAssistService,
                            DeliveryWorkspaceService deliveryWorkspaceService,
                            GoalPlannerService goalPlannerService,
                            KpiSummaryService kpiSummaryService,
                            TelegramLinkService telegramLinkService,
                            TelegramLinkRepository telegramLinkRepository,
                            CopilotProperties properties) {
        this.messageRepository = messageRepository;
        this.pipelineService = pipelineService;
        this.managementService = managementService;
        this.replyAssistService = replyAssistService;
        this.deliveryWorkspaceService = deliveryWorkspaceService;
        this.goalPlannerService = goalPlannerService;
        this.kpiSummaryService = kpiSummaryService;
        this.telegramLinkService = telegramLinkService;
        this.telegramLinkRepository = telegramLinkRepository;
        this.properties = properties;
    }

    public List<AgentMessageEntity> listRecentMessages(int limit) {
        int safeLimit = Math.min(200, Math.max(10, limit));
        List<AgentMessageEntity> desc = messageRepository.findByTenantIdOrderByCreatedAtDesc(
                TenantContext.currentTenantId(), PageRequest.of(0, safeLimit));
        List<AgentMessageEntity> asc = new ArrayList<>(desc);
        Collections.reverse(asc);
        return asc;
    }

    @Transactional
    public AgentMessageEntity recordMessage(String channel, String sender, String content, Long relatedJobId) {
        AgentMessageEntity entity = new AgentMessageEntity();
        entity.setTenantId(TenantContext.currentTenantId());
        entity.setChannel(channel == null || channel.isBlank() ? "WEB" : channel.toUpperCase());
        entity.setSender(sender == null || sender.isBlank() ? "AGENT" : sender.toUpperCase());
        entity.setContent(LogMasker.mask(content == null ? "" : content));
        entity.setRelatedJobId(relatedJobId);
        return messageRepository.save(entity);
    }

    @Transactional
    public ChatExchange handleWebMessage(String rawMessage, String actor) {
        String text = rawMessage == null ? "" : rawMessage.trim();
        if (text.isBlank()) {
            throw new IllegalArgumentException("Tin nhắn không được để trống");
        }

        AgentMessageEntity userMsg = recordMessage("WEB", "USER", text, null);
        String reply = dispatch(text, actor);
        AgentMessageEntity agentMsg = recordMessage("WEB", "AGENT", reply, null);
        return new ChatExchange(userMsg, agentMsg);
    }

    public Map<String, Object> getTelegramStatus() {
        CopilotProperties.Telegram tg = properties.getTelegram();
        String token = tg.getBotToken();
        boolean botConfigured = token != null && !token.isBlank() && !token.contains("your_");
        String chatId = tg.getChatId();
        boolean chatIdConfigured = chatId != null && !chatId.isBlank() && !"555000111".equals(chatId.trim());
        String maskedChat = !chatIdConfigured ? null
                : (chatId.length() > 4 ? "***" + chatId.substring(chatId.length() - 4) : "****");

        long linkedCount = telegramLinkRepository.findAll().stream()
                .filter(l -> l.isActive() && TenantContext.currentTenantId().equals(l.getTenantId()))
                .count();

        Map<String, Object> status = new LinkedHashMap<>();
        status.put("enabled", tg.isEnabled());
        status.put("mode", tg.getMode());
        status.put("botConfigured", botConfigured);
        status.put("chatIdConfigured", chatIdConfigured);
        status.put("maskedChatId", maskedChat);
        status.put("linkedChatsCount", linkedCount);
        status.put("connected", tg.isEnabled() && botConfigured && (chatIdConfigured || linkedCount > 0));
        return status;
    }

    public TelegramLinkEntity generateTelegramOtp(String actor) {
        return telegramLinkService.generateOneTimeOtp(TenantContext.currentTenantId(), actor);
    }

    private String dispatch(String text, String actor) {
        if (text.startsWith("/help") || text.startsWith("/start")) {
            return """
                    Danh sách lệnh hỗ trợ (Human-in-the-Loop — Agent không tự đăng nhập/gửi báo giá lên sàn):
                    - /kpi hoặc /status : Xem KPI 7 ngày, ngân sách LLM hôm nay và trạng thái collector
                    - /scan : Chạy 1 lượt quét mới (tôn trọng chế độ DRY-RUN / LIVE hiện tại)
                    - /list : Top 10 job điểm cao gần nhất
                    - /job <id> : Xem chi tiết mô tả & bản nháp chào giá của job
                    - /reply <tin khách> hoặc /reply <jobId> | <tin khách> : Phân tích scope-creep & soạn nháp trả lời qua ContactGuardRegex
                    - /goal <mục tiêu + ràng buộc> : Tạo mục tiêu tìm việc tự động (TTL 7 ngày)
                    - /start_job <jobId> : Phân rã milestone & tạo workspace SPEC.md / DELIVERY_CHECKLIST.md
                    - /learn_draft <jobId> | <bản chào giá bạn đã sửa> : Lưu văn phong thật để AI học
                    (Hoặc dán trực tiếp tin nhắn khách hàng vào đây để Agent phân tích và soạn nháp trả lời.)
                    """.trim();
        }

        if (text.startsWith("/kpi") || text.startsWith("/status")) {
            KpiSummaryService.KpiSummary kpi = kpiSummaryService.getSummary(7);
            StringBuilder sb = new StringBuilder();
            sb.append("KPI 7 ngày (Mode: ").append(kpi.dryRun() ? "DRY-RUN" : "LIVE").append(")\n");
            sb.append("- Budget LLM hôm nay: ")
                    .append(String.format("%.1f%%", kpi.llmCost().budgetUsedPctToday()))
                    .append(" (Cap $").append(kpi.llmCost().dailyBudgetUsd()).append("/ngày, ")
                    .append(kpi.llmCost().totalCalls()).append(" calls/7d)\n");
            sb.append("- Circuit Breaker: ").append(kpi.llmCost().circuitBreakerTripped() ? "TRIPPED" : "OK").append("\n");
            sb.append("- ContactGuard chặn: ").append(kpi.guardrailStats().contactGuardBlocks())
                    .append(" | Scope-creep: ").append(kpi.guardrailStats().scopeCreepCount()).append("\n");
            kpi.collectorStatus().forEach((src, st) -> {
                var m = kpi.jobsBySource().get(src);
                sb.append("- ").append(src).append(" [").append(st.enabled() ? "ON" : "OFF").append("]: ")
                        .append("0-job streak=").append(st.zeroJobStreak());
                if (m != null) {
                    sb.append(", fetched=").append(m.fetched())
                            .append(", notified=").append(m.notified())
                            .append(", applied=").append(m.applied());
                }
                sb.append("\n");
            });
            return sb.toString().trim();
        }

        if (text.startsWith("/scan")) {
            var scanLog = pipelineService.runScanPipeline();
            return String.format("Quét hoàn tất (%s): fetched=%d, new=%d, passed_rule=%d, notified=%d",
                    scanLog.getCollectorUsed(), scanLog.getFetchedCount(),
                    scanLog.getNewCount(), scanLog.getPassedRuleCount(), scanLog.getNotifiedCount());
        }

        if (text.startsWith("/list")) {
            List<JobEntity> jobs = managementService.getTopRecommendedJobs();
            if (jobs.isEmpty()) {
                return "Chưa có job nào đạt ngưỡng điểm thông báo. Hãy chạy /scan hoặc kiểm tra tab Jobs Triage.";
            }
            StringBuilder sb = new StringBuilder("Top job điểm cao:\n");
            for (JobEntity j : jobs) {
                sb.append(String.format("#%d [%s] %s | %d/100 | %s\n",
                        j.getId(), j.getSource(), j.getTitle(),
                        j.getTotalScore() == null ? 0 : j.getTotalScore(),
                        j.getStatus()));
            }
            return sb.toString().trim();
        }

        if (text.startsWith("/job")) {
            String rawId = text.length() > 4 ? text.substring(4).trim() : "";
            try {
                Long id = Long.parseLong(rawId);
                return managementService.getJobById(id)
                        .map(j -> String.format("""
                                Job #%d [%s] — %s
                                Status: %s | Score: %s/100 | Guardrail: %s
                                Budget: %s
                                Link: %s

                                Bản nháp chào giá:
                                %s
                                """.trim(),
                                j.getId(), j.getSource(), j.getTitle(),
                                j.getStatus(), j.getTotalScore() == null ? "-" : j.getTotalScore(),
                                j.isGuardrailPassed() ? "PASS" : "BLOCK",
                                j.getBudgetRaw() == null ? "Thỏa thuận" : j.getBudgetRaw(),
                                j.getUrl(),
                                j.getProposalDraft() == null ? "(Chưa sinh nháp)" : j.getProposalDraft()))
                        .orElse("Không tìm thấy job #" + id);
            } catch (NumberFormatException ex) {
                return "Cú pháp: /job <id> (vd: /job 12)";
            }
        }

        if (text.startsWith("/goal")) {
            String goalInput = text.length() > 5 ? text.substring(5).trim() : "";
            if (goalInput.isBlank()) {
                return "Cú pháp: /goal <mục tiêu + ràng buộc> (vd: /goal Tìm job Java Spring Boot >= 200 USD)";
            }
            SearchGoalEntity goal = goalPlannerService.createGoal(goalInput, 7, 3, actor, null, "WebUI");
            return String.format("""
                    Đã tạo Goal #%d (%s, TTL %d ngày):
                    - Mục tiêu: %s
                    - Nền tảng: %s (max %d trang)
                    - Queries: %s
                    """.trim(),
                    goal.getId(), goal.getStatus(), goal.getTtlDays(),
                    goal.getGoalText(), goal.getTargetPlatforms(),
                    goal.getPlannedMaxPages(), goal.getGeneratedQueriesJson());
        }

        if (text.startsWith("/start_job")) {
            String rawId = text.length() > 10 ? text.substring(10).trim() : "";
            try {
                Long jobId = Long.parseLong(rawId);
                var result = deliveryWorkspaceService.startJobDelivery(jobId, actor);
                return String.format("Đã khởi tạo Delivery Workspace cho Job #%d tại %s (%d milestones). Mở tab Delivery Workspaces để theo dõi.",
                        jobId, result.workspace().getLocalPath(), result.milestones().size());
            } catch (Exception ex) {
                return "Không thể khởi tạo workspace: " + ex.getMessage();
            }
        }

        if (text.startsWith("/learn_draft")) {
            String payload = text.length() > 12 ? text.substring(12).trim() : "";
            int sep = payload.indexOf('|');
            if (sep <= 0) {
                return "Cú pháp: /learn_draft <jobId> | <bản chào giá bạn đã sửa gửi thật>";
            }
            try {
                Long jobId = Long.parseLong(payload.substring(0, sep).trim());
                String edited = payload.substring(sep + 1).trim();
                managementService.learnEditedProposal(jobId, edited);
                return "Đã lưu EDITED_PROPOSAL cho Job #" + jobId + " làm mẫu văn phong cho các lần soạn chào giá tới.";
            } catch (Exception ex) {
                return "Lỗi lưu /learn_draft: " + ex.getMessage();
            }
        }

        // Default or /reply: run ReplyAssistService (scope-creep + ContactGuardRegex)
        String replyInput = text.startsWith("/reply") ? text.substring(6).trim() : text;
        if (replyInput.isBlank()) {
            return "Cú pháp: /reply <tin khách> hoặc /reply <jobId> | <tin khách>";
        }
        ReplyAssistService.GuardedReplyResult res = replyAssistService.assistReply(replyInput);
        StringBuilder sb = new StringBuilder();
        sb.append("Phân tích tin nhắn (Intent: ").append(res.analysis().intent())
                .append(" | Scope-creep: ").append(res.analysis().isScopeCreep() ? "CÓ" : "KHÔNG")
                .append(" | ContactGuard: ").append(res.guardrailPassed() ? "PASS" : "BLOCK").append(")\n");
        if (res.analysis().riskReason() != null && !res.analysis().riskReason().isBlank()) {
            sb.append("Lưu ý rủi ro: ").append(res.analysis().riskReason()).append("\n");
        }
        if (!res.guardrailPassed()) {
            sb.append("CẢNH BÁO GUARDRAIL: ").append(String.join(", ", res.guardrailViolations())).append("\n");
        }
        sb.append("\nBản nháp trả lời (copy gửi tay trên sàn):\n").append(res.analysis().suggestedReply());
        return sb.toString().trim();
    }

    public record ChatExchange(AgentMessageEntity userMessage, AgentMessageEntity agentMessage) {}
}
