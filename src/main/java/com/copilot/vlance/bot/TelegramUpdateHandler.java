package com.copilot.vlance.bot;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.domain.ScanLog;
import com.copilot.vlance.domain.SearchGoalEntity;
import com.copilot.vlance.service.AgentChatService;
import com.copilot.vlance.service.DeliveryWorkerControlService;
import com.copilot.vlance.service.DeliveryWorkspaceService;
import com.copilot.vlance.service.GoalPlannerService;
import com.copilot.vlance.service.JobManagementService;
import com.copilot.vlance.service.JobPipelineService;
import com.copilot.vlance.service.KpiSummaryService;
import com.copilot.vlance.service.ReplyAssistService;
import com.copilot.vlance.service.TelegramLinkService;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class TelegramUpdateHandler {

    private static final Logger log = LoggerFactory.getLogger(TelegramUpdateHandler.class);

    private final TelegramApiClient apiClient;
    private final TelegramMessageFormatter formatter;
    private final InlineKeyboardFactory keyboardFactory;
    private final JobPipelineService pipelineService;
    private final JobManagementService managementService;
    private final ReplyAssistService replyAssistService;
    private final DeliveryWorkspaceService deliveryWorkspaceService;
    private final GoalPlannerService goalPlannerService;
    private final KpiSummaryService kpiSummaryService;
    private final TelegramLinkService telegramLinkService;
    private final CopilotProperties properties;
    private AgentChatService agentChatService;
    private DeliveryWorkerControlService deliveryWorkerControlService;
    private com.copilot.vlance.service.MultiAgentOrchestratorService multiAgentOrchestrator;
    private com.copilot.vlance.service.WebLearningService webLearningService;

    @Autowired(required = false)
    public void setMultiAgentOrchestrator(com.copilot.vlance.service.MultiAgentOrchestratorService orchestrator) {
        this.multiAgentOrchestrator = orchestrator;
    }

    @Autowired(required = false)
    public void setWebLearningService(com.copilot.vlance.service.WebLearningService webLearningService) {
        this.webLearningService = webLearningService;
    }

    @Autowired(required = false)
    public void setAgentChatService(AgentChatService agentChatService) {
        this.agentChatService = agentChatService;
    }

    @Autowired(required = false)
    public void setDeliveryWorkerControlService(DeliveryWorkerControlService deliveryWorkerControlService) {
        this.deliveryWorkerControlService = deliveryWorkerControlService;
    }

    public TelegramUpdateHandler(TelegramApiClient apiClient,
                                 TelegramMessageFormatter formatter,
                                 InlineKeyboardFactory keyboardFactory,
                                 JobPipelineService pipelineService,
                                 JobManagementService managementService,
                                 ReplyAssistService replyAssistService,
                                 DeliveryWorkspaceService deliveryWorkspaceService,
                                 GoalPlannerService goalPlannerService,
                                 KpiSummaryService kpiSummaryService,
                                 TelegramLinkService telegramLinkService,
                                 CopilotProperties properties) {
        this.apiClient = apiClient;
        this.formatter = formatter;
        this.keyboardFactory = keyboardFactory;
        this.pipelineService = pipelineService;
        this.managementService = managementService;
        this.replyAssistService = replyAssistService;
        this.deliveryWorkspaceService = deliveryWorkspaceService;
        this.goalPlannerService = goalPlannerService;
        this.kpiSummaryService = kpiSummaryService;
        this.telegramLinkService = telegramLinkService;
        this.properties = properties;
    }

    public void handleUpdate(JsonNode update) {
        if (update == null || update.isMissingNode()) {
            return;
        }
        if (update.has("callback_query")) {
            handleCallbackQuery(update.path("callback_query"));
        } else if (update.has("message")) {
            handleMessage(update.path("message"));
        }
    }

    /**
     * Handles updates polled directly by a department PM bot (e.g. Hana in the Facebook group or DM).
     * Each participating specialist + PM replies using their own Telegram bot account & avatar!
     */
    public void handleDepartmentBotUpdate(JsonNode update, String department) {
        if (update == null || !update.has("message") || multiAgentOrchestrator == null) {
            return;
        }
        JsonNode message = update.path("message");
        if (message.path("from").path("is_bot").asBoolean(false)) {
            return; // Never respond to other bots
        }
        String chatId = message.path("chat").path("id").asText("");
        String text = message.path("text").asText("").trim();
        boolean hasPhoto = message.has("photo") && message.path("photo").isArray() && message.path("photo").size() > 0;
        if (chatId.isBlank() || (text.isBlank() && !hasPhoto) || !isAuthorizedChat(chatId)) {
            return;
        }
        if (hasPhoto) {
            handlePhotoMessage(chatId, message, department, "fb_pm", properties.getTelegram().getHanaBotToken());
            return;
        }
        if (text.startsWith("/start")) {
            apiClient.sendHtmlMessageForDepartment(department, chatId,
                    "Dạ chào Sếp! Em là <b>Hana — PM Phòng Facebook</b> cùng đội ngũ <b>Analyst, Content, Growth</b> đã sẵn sàng phân tích và triển khai mảng Facebook cho Sếp ạ.");
            return;
        }
        if (handleStudyCommandIfMatched(chatId, text, department, "fb_pm")) {
            return;
        }
        TenantContext.setTenantId(TenantContext.DEFAULT_TENANT_ID);
        try {
            List<Map<String, Object>> turns = multiAgentOrchestrator.sendToRoomOrAgent(
                    department, "ROOM", text, "telegram:" + chatId, null, false);
            for (Map<String, Object> turn : turns) {
                String agentCode = String.valueOf(turn.get("agentCode"));
                String speaker = String.valueOf(turn.get("speakerName"));
                String content = String.valueOf(turn.get("content"));
                if (content.length() > 3600) {
                    content = content.substring(0, 3600) + "...";
                }
                String html = "<b>[" + formatter.escape(speaker) + "]</b>\n"
                        + formatter.escape(content)
                        .replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>")
                        .replaceAll("`([^`]+)`", "<code>$1</code>");
                apiClient.sendHtmlMessageForAgent(agentCode, department, chatId, html);
            }
        } finally {
            TenantContext.clear();
        }
    }

    private void handleMessage(JsonNode message) {
        String chatId = message.path("chat").path("id").asText("");
        String text = message.path("text").asText("").trim();
        boolean hasPhoto = message.has("photo") && message.path("photo").isArray() && message.path("photo").size() > 0;
        if (chatId.isBlank() || (text.isBlank() && !hasPhoto)) {
            return;
        }

        if (hasPhoto) {
            Optional<Long> resolvedTenant = telegramLinkService.resolveTenantIdForChat(chatId);
            if (resolvedTenant.isEmpty()) {
                if (!isAuthorizedChat(chatId)) {
                    return;
                }
                resolvedTenant = Optional.of(TenantContext.DEFAULT_TENANT_ID);
            }
            TenantContext.setTenantId(resolvedTenant.get());
            try {
                handlePhotoMessage(chatId, message, "FREELANCE", "roxy_pm", properties.getTelegram().getBotToken());
            } finally {
                TenantContext.clear();
            }
            return;
        }

        // One-time OTP linking: `/link <OTP>` works before chat is linked
        if (text.startsWith("/link")) {
            String otp = text.length() > 5 ? text.substring(5).trim() : "";
            telegramLinkService.verifyAndLink(otp, chatId).ifPresentOrElse(
                    linked -> apiClient.sendHtmlMessage(chatId,
                            "✅ Đã liên kết Telegram thành công với <b>Tenant #" + linked.getTenantId() + "</b>!", null),
                    () -> apiClient.sendHtmlMessage(chatId, "❌ Mã OTP không hợp lệ hoặc đã hết hạn.", null)
            );
            return;
        }

        Optional<Long> resolvedTenant = telegramLinkService.resolveTenantIdForChat(chatId);
        if (resolvedTenant.isEmpty()) {
            if (!isAuthorizedChat(chatId)) {
                return;
            }
            resolvedTenant = Optional.of(TenantContext.DEFAULT_TENANT_ID);
        }

        TenantContext.setTenantId(resolvedTenant.get());
        try {
            if (agentChatService != null) {
                agentChatService.recordMessage("TELEGRAM", "USER", text, null);
            }
            dispatchAuthorizedMessage(chatId, text);
        } finally {
            TenantContext.clear();
        }
    }

    private void dispatchAuthorizedMessage(String chatId, String text) {

        if (text.startsWith("/start") || text.startsWith("/help")) {
            apiClient.sendHtmlMessage(chatId, """
                    🤖 <b>Multi-Platform Freelance Co-pilot (vLance + Freelancer.com)</b>
                    <i>Human-in-the-Loop: Quét, lọc rule, chấm 4 tiêu chí, soạn nháp qua ContactGuard — KHÔNG tự gửi.</i>

                    <b>Các lệnh hỗ trợ:</b>
                    /scan — Quét job mới từ vLance &amp; Freelancer.com
                    /list — Top 10 job điểm cao (&gt;=55)
                    /job &lt;id&gt; — Xem chi tiết &amp; bản nháp job
                    /reply &lt;tin khách&gt; hoặc /reply &lt;jobId&gt; | &lt;tin khách&gt; — Phân tích scope-creep &amp; nháp trả lời qua Guard
                    /learn_draft &lt;jobId&gt; | &lt;bản chào giá đã sửa&gt; — Lưu văn phong thật để AI học
                    /start_job &lt;jobId&gt; — Phân rã milestone &amp; khởi tạo workspace SPEC.md / DELIVERY_CHECKLIST.md
                    /research &lt;chủ đề&gt; — Lên web tìm hiểu thật (có link nguồn) và lưu vào bộ nhớ riêng
                    /learn_url &lt;link&gt; — Đọc thật trang web/tài liệu và nạp kiến thức vào bộ nhớ riêng
                    /study_on | /study_off — Bật/tắt nhượng quyền mở Chrome tự lướt đọc &amp; học
                    /study &lt;chủ đề hoặc link&gt; — Mở Chrome trên máy Sếp lướt đọc thật và báo cáo lại
                    /delegate [jobId] — Nhượng quyền máy tính từ xa (chạy tuần tự việc còn dở, không song song)
                    /resume_worker [ghi chú sửa] — Cho phép Local Delivery Worker tiếp tục sau khi bạn xác thực/nghiệm thu
                    /approve_worker — Đồng ý cấp quyền truy cập app/thư mục cho Agent
                    /deny_worker [lý do] — Từ chối quyền (Agent tự tìm hướng giải quyết khác)
                    /pause_worker — Tạm dừng Local Delivery Worker ngay lập tức
                    /goal &lt;mục tiêu + ràng buộc&gt; — Lập kế hoạch tự động tìm việc (TTL 7 ngày)
                    /kpi hoặc /status — Xem KPI 7 ngày &amp; trạng thái ngân sách LLM hôm nay
                    /stats — Thống kê theo nền tảng &amp; trạng thái
                    """, null);
            return;
        }

        if (text.startsWith("/reply")) {
            String rawInput = text.length() > 6 ? text.substring(6).trim() : "";
            if (rawInput.isBlank()) {
                apiClient.sendHtmlMessage(chatId,
                        "Cú pháp: <code>/reply &lt;tin khách&gt;</code> hoặc <code>/reply &lt;jobId&gt; | &lt;tin khách&gt;</code>", null);
                return;
            }
            ReplyAssistService.GuardedReplyResult replyResult = replyAssistService.assistReply(rawInput);
            apiClient.sendHtmlMessage(chatId, formatter.formatReplyAnalysis(replyResult), null);
            return;
        }

        if (text.startsWith("/learn_draft")) {
            handleLearnDraftCommand(chatId, text.length() > 12 ? text.substring(12).trim() : "");
            return;
        }

        if (handleStudyCommandIfMatched(chatId, text, "FREELANCE", "roxy_pm")) {
            return;
        }

        if (text.startsWith("/research") || text.startsWith("/learn_url")) {
            if (agentChatService != null) {
                String dept = multiAgentOrchestrator != null ? multiAgentOrchestrator.detectDepartmentForText(text) : "FREELANCE";
                String aiReply = agentChatService.replyForTelegram(text, "telegram:" + chatId);
                String safeReply = aiReply == null ? "" : aiReply.trim();
                if (safeReply.length() > 3800) {
                    safeReply = safeReply.substring(0, 3800) + "\n...(Sếp xem đầy đủ trên Web UI ạ)";
                }
                String formattedHtml = formatter.escape(safeReply)
                        .replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>")
                        .replaceAll("`([^`]+)`", "<code>$1</code>");
                apiClient.sendHtmlMessageForDepartment(dept, chatId, formattedHtml);
            }
            return;
        }

        if (text.startsWith("/start_job")) {
            handleStartJobCommand(chatId, text.length() > 10 ? text.substring(10).trim() : "");
            return;
        }

        if (text.startsWith("/delegate")) {
            if (deliveryWorkerControlService == null) {
                apiClient.sendHtmlMessage(chatId, "Local Delivery Worker chưa sẵn sàng trên máy chủ.", null);
                return;
            }
            String arg = text.length() > 9 ? text.substring(9).trim() : "";
            Long preferredId = null;
            if (!arg.isBlank()) {
                try {
                    preferredId = Long.parseLong(arg.split("\\s+")[0]);
                } catch (NumberFormatException ignored) {
                }
            }
            deliveryWorkerControlService.delegateComputer(preferredId == null, preferredId, "telegram:" + chatId);
            return;
        }

        if (text.startsWith("/resume_worker")) {
            if (deliveryWorkerControlService == null) {
                apiClient.sendHtmlMessage(chatId, "Local Delivery Worker chưa được kích hoạt trên máy chủ.", null);
                return;
            }
            String note = text.length() > 14 ? text.substring(14).trim() : "";
            Map<String, Object> st = deliveryWorkerControlService.resume(note, "telegram:" + chatId);
            apiClient.sendHtmlMessage(chatId,
                    "Đã gửi lệnh <b>TIẾP TỤC</b> cho Local Delivery Worker (Trạng thái: <code>"
                            + st.get("status") + "</code>"
                            + (note.isBlank() ? "" : " | Ghi chú: " + formatter.escape(note)) + ").", null);
            return;
        }

        if (text.startsWith("/approve_worker")) {
            if (deliveryWorkerControlService != null) {
                Map<String, Object> st = deliveryWorkerControlService.decideApproval(true, null, "telegram:" + chatId);
                apiClient.sendHtmlMessage(chatId,
                        "Đã <b>ĐỒNG Ý</b> cấp quyền <code>" + formatter.escape(String.valueOf(st.get("approvalTarget")))
                                + "</code>. Agent đang tiếp tục chạy.", null);
            }
            return;
        }

        if (text.startsWith("/deny_worker")) {
            if (deliveryWorkerControlService != null) {
                String reason = text.length() > 12 ? text.substring(12).trim() : "";
                Map<String, Object> st = deliveryWorkerControlService.decideApproval(false, reason, "telegram:" + chatId);
                apiClient.sendHtmlMessage(chatId,
                        "Đã <b>TỪ CHỐI</b> quyền <code>" + formatter.escape(String.valueOf(st.get("approvalTarget")))
                                + "</code>. Agent sẽ không truy cập và tự tìm hướng giải quyết khác.", null);
            }
            return;
        }

        if (text.startsWith("/pause_worker")) {
            if (deliveryWorkerControlService != null) {
                deliveryWorkerControlService.setPermission(false, "telegram:" + chatId);
            }
            apiClient.sendHtmlMessage(chatId, "Đã <b>TẮT QUYỀN & TẠM DỪNG</b> Local Delivery Worker ngay lập tức.", null);
            return;
        }

        if (text.startsWith("/goal")) {
            String goalInput = text.length() > 5 ? text.substring(5).trim() : "";
            if (goalInput.isBlank()) {
                apiClient.sendHtmlMessage(chatId,
                        "Cú pháp: <code>/goal &lt;mục tiêu + ràng buộc&gt;</code> (mặc định TTL 7 ngày)", null);
                return;
            }
            SearchGoalEntity goal = goalPlannerService.createGoal(goalInput, 7, 3, "telegram", null, "TelegramBot");
            apiClient.sendHtmlMessage(chatId, """
                    🎯 <b>Đã tạo /goal #%d (ACTIVE)</b>
                    • <b>TTL:</b> %d ngày (hết hạn %s)
                    • <b>Nền tảng ưu tiên:</b> %s
                    • <b>Pages:</b> %d | <b>Max đổi/ngày:</b> %d
                    • <b>Queries:</b> <code>%s</code>
                    """.formatted(
                    goal.getId(),
                    goal.getTtlDays(),
                    goal.getExpiresAt(),
                    goal.getTargetPlatforms(),
                    goal.getPlannedMaxPages(),
                    goal.getMaxAdaptationsPerDay(),
                    goal.getGeneratedQueriesJson()
            ), null);
            return;
        }

        if (text.startsWith("/kpi") || text.startsWith("/status")) {
            KpiSummaryService.KpiSummary kpi = kpiSummaryService.getSummary(7);
            apiClient.sendHtmlMessage(chatId, formatter.formatKpiSummary(kpi), null);
            return;
        }

        if (text.startsWith("/scan")) {
            apiClient.sendHtmlMessage(chatId, "🔍 Đang quét job mới trên vLance &amp; Freelancer.com...", null);
            ScanLog logEntry = pipelineService.runScanPipeline();
            apiClient.sendHtmlMessage(chatId, """
                    ✅ <b>Hoàn tất quét</b> (%s)
                    • Tổng quét: %d
                    • Job mới: %d
                    • Qua rule lọc: %d
                    • Đã đẩy Telegram: %d
                    """.formatted(
                    formatter.escape(logEntry.getCollectorUsed()),
                    logEntry.getFetchedCount(),
                    logEntry.getNewCount(),
                    logEntry.getPassedRuleCount(),
                    logEntry.getNotifiedCount()
            ), null);
            return;
        }

        if (text.startsWith("/list")) {
            List<JobEntity> topJobs = managementService.getTopRecommendedJobs();
            if (topJobs.isEmpty()) {
                apiClient.sendHtmlMessage(chatId, "📭 Chưa có job nào đạt ngưỡng điểm (>=55). Gõ /scan để quét mới.", null);
                return;
            }
            StringBuilder sb = new StringBuilder("📋 <b>Top Job đề xuất:</b>\n\n");
            for (JobEntity j : topJobs) {
                sb.append("• <b>#").append(j.getId()).append("</b> [").append(j.getSource())
                        .append(" | ").append(j.getTotalScore()).append("đ | ").append(j.getStatus()).append("] ")
                        .append(formatter.escape(j.getTitle()))
                        .append(" — <i>").append(formatter.escape(j.getBudgetRaw())).append("</i>\n");
            }
            sb.append("\nGõ <code>/job &lt;id&gt;</code> để xem chi tiết.");
            apiClient.sendHtmlMessage(chatId, sb.toString(), null);
            return;
        }

        if (text.startsWith("/stats")) {
            Map<String, Object> stats = managementService.getDashboardStats();
            @SuppressWarnings("unchecked")
            Map<String, Long> bySource = (Map<String, Long>) stats.get("bySource");
            @SuppressWarnings("unchecked")
            Map<String, Long> byStatus = (Map<String, Long>) stats.get("byStatus");
            StringBuilder sb = new StringBuilder("📊 <b>Thống kê Co-pilot:</b>\n");
            sb.append("• Tổng job: <b>").append(stats.get("totalJobs")).append("</b>\n");
            sb.append("• Feedback events: <b>").append(stats.get("totalFeedbackEvents")).append("</b>\n");
            sb.append("• LLM Provider: <code>").append(stats.get("llmProvider")).append("</code>\n\n");
            sb.append("<b>Theo nền tảng:</b>\n");
            bySource.forEach((k, v) -> sb.append("• ").append(k).append(": ").append(v).append("\n"));
            sb.append("\n<b>Theo trạng thái:</b>\n");
            byStatus.forEach((k, v) -> sb.append("• ").append(k).append(": ").append(v).append("\n"));
            apiClient.sendHtmlMessage(chatId, sb.toString(), null);
            return;
        }

        if (text.startsWith("/job")) {
            String[] parts = text.split("\\s+");
            if (parts.length < 2) {
                apiClient.sendHtmlMessage(chatId, "Cú pháp: <code>/job &lt;id&gt;</code>", null);
                return;
            }
            try {
                Long jobId = Long.parseLong(parts[1]);
                Optional<JobEntity> opt = managementService.getJobById(jobId);
                if (opt.isEmpty()) {
                    apiClient.sendHtmlMessage(chatId, "❌ Không tìm thấy Job #" + jobId, null);
                    return;
                }
                JobEntity job = opt.get();
                apiClient.sendHtmlMessage(chatId, formatter.formatJobAlert(job), keyboardFactory.createJobActionKeyboard(job.getId()));
            } catch (NumberFormatException ex) {
                apiClient.sendHtmlMessage(chatId, "❌ ID job không hợp lệ.", null);
            }
            return;
        }

        // Natural-language chat on Telegram -> same Gemini AI brain & department bot token (Roxy vs Hana)
        if (agentChatService != null) {
            String dept = multiAgentOrchestrator != null ? multiAgentOrchestrator.detectDepartmentForText(text) : "FREELANCE";
            String aiReply = agentChatService.replyForTelegram(text, "telegram:" + chatId);
            String safeReply = aiReply == null ? "" : aiReply.trim();
            if (safeReply.length() > 3800) {
                safeReply = safeReply.substring(0, 3800) + "\n...(Sếp xem đầy đủ trên Web UI ạ)";
            }
            String formattedHtml = formatter.escape(safeReply)
                    .replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>")
                    .replaceAll("`([^`]+)`", "<code>$1</code>");
            apiClient.sendHtmlMessageForDepartment(dept, chatId, formattedHtml);
        }
    }

    private void handleLearnDraftCommand(String chatId, String payload) {
        int pipeIdx = payload.indexOf('|');
        if (pipeIdx <= 0) {
            apiClient.sendHtmlMessage(chatId,
                    "Cú pháp: <code>/learn_draft &lt;jobId&gt; | &lt;bản chào giá bạn đã sửa gửi thật&gt;</code>", null);
            return;
        }
        String idPart = payload.substring(0, pipeIdx).trim();
        String editedDraft = payload.substring(pipeIdx + 1).trim();
        try {
            Long jobId = Long.parseLong(idPart);
            FeedbackEventEntity saved = managementService.learnEditedProposal(jobId, editedDraft);
            apiClient.sendHtmlMessage(chatId,
                    "📚 Đã lưu mẫu chào giá thật (Event #" + saved.getId() + ") cho <b>Job #" + jobId
                            + "</b>. Co-pilot sẽ tham chiếu văn phong này ở các bản nháp tiếp theo!", null);
        } catch (Exception ex) {
            apiClient.sendHtmlMessage(chatId, "❌ Không thể lưu mẫu chào giá: " + formatter.escape(ex.getMessage()), null);
        }
    }

    private void handleStartJobCommand(String chatId, String idText) {
        if (idText.isBlank()) {
            apiClient.sendHtmlMessage(chatId, "Cú pháp: <code>/start_job &lt;jobId&gt;</code>", null);
            return;
        }
        try {
            Long jobId = Long.parseLong(idText.split("\\s+")[0]);
            DeliveryWorkspaceService.DeliveryKickoffResult res = deliveryWorkspaceService.startJobDelivery(jobId, "telegram");
            StringBuilder sb = new StringBuilder();
            sb.append("🚀 <b>Đã khởi tạo Delivery Workspace cho Job #").append(jobId).append("</b>\n");
            sb.append("• Trạng thái: <code>IN_PROGRESS</code>\n");
            sb.append("• Thư mục local: <code>").append(formatter.escape(res.workspace().getLocalPath())).append("</code>\n");
            sb.append("• Tech Stack: ").append(formatter.escape(res.workspace().getTechStack())).append("\n");
            sb.append("• File đã sinh: <code>SPEC.md</code>, <code>DELIVERY_CHECKLIST.md</code>, <code>README.md</code>, <code>.gitignore</code>\n\n");
            sb.append("<b>Milestones (").append(res.milestones().size()).append("):</b>\n");
            for (var m : res.milestones()) {
                sb.append("• <b>").append(formatter.escape(m.getTitle())).append("</b>\n");
            }
            apiClient.sendHtmlMessage(chatId, sb.toString(), null);
        } catch (Exception ex) {
            apiClient.sendHtmlMessage(chatId, "❌ Không thể khởi tạo workspace: " + formatter.escape(ex.getMessage()), null);
        }
    }

    private void handleCallbackQuery(JsonNode callbackQuery) {
        String callbackId = callbackQuery.path("id").asText("");
        String data = callbackQuery.path("data").asText("");
        String chatId = callbackQuery.path("message").path("chat").path("id").asText("");

        if (chatId.isBlank() || !isAuthorizedChat(chatId)) {
            apiClient.answerCallbackQuery(callbackId, "Không có quyền thao tác.");
            return;
        }

        String[] parts = data.split(":");
        if (parts.length != 2) {
            apiClient.answerCallbackQuery(callbackId, "Dữ liệu không hợp lệ.");
            return;
        }

        String action = parts[0];
        Long jobId;
        try {
            jobId = Long.parseLong(parts[1]);
        } catch (NumberFormatException ex) {
            apiClient.answerCallbackQuery(callbackId, "ID job không hợp lệ.");
            return;
        }

        try {
            switch (action) {
                case InlineKeyboardFactory.ACTION_APPLIED -> {
                    managementService.updateStatusWithFeedbackEvent(
                            jobId, JobStatus.APPLIED, "APPLIED_BY_USER",
                            FeedbackAction.APPLIED, "User clicked [Đã copy & Gửi]"
                    );
                    apiClient.answerCallbackQuery(callbackId, "Đã đánh dấu APPLIED cho Job #" + jobId);
                    apiClient.sendHtmlMessage(chatId, "🚀 Đã cập nhật <b>Job #" + jobId + " → APPLIED</b> và ghi nhận vào feedback_events.", null);
                }
                case InlineKeyboardFactory.ACTION_REJECT_PRICE_LOW -> {
                    managementService.updateStatusWithFeedbackEvent(
                            jobId, JobStatus.REJECTED, "PRICE_LOW",
                            FeedbackAction.REJECTED_PRICE_LOW, "User clicked [Bỏ qua - Giá thấp]"
                    );
                    apiClient.answerCallbackQuery(callbackId, "Đã bỏ qua (PRICE_LOW) Job #" + jobId);
                    apiClient.sendHtmlMessage(chatId, "💸 Đã cập nhật <b>Job #" + jobId + " → REJECTED</b> (<code>PRICE_LOW</code>).", null);
                }
                case InlineKeyboardFactory.ACTION_REJECT_WRONG_TECH -> {
                    managementService.updateStatusWithFeedbackEvent(
                            jobId, JobStatus.REJECTED, "WRONG_TECH",
                            FeedbackAction.REJECTED_WRONG_TECH, "User clicked [Bỏ qua - Sai tech]"
                    );
                    apiClient.answerCallbackQuery(callbackId, "Đã bỏ qua (WRONG_TECH) Job #" + jobId);
                    apiClient.sendHtmlMessage(chatId, "🚫 Đã cập nhật <b>Job #" + jobId + " → REJECTED</b> (<code>WRONG_TECH</code>).", null);
                }
                default -> apiClient.answerCallbackQuery(callbackId, "Thao tác không hỗ trợ.");
            }
        } catch (Exception ex) {
            log.error("[Telegram] Callback {} failed for job {}: {}", action, jobId, ex.getMessage());
            apiClient.answerCallbackQuery(callbackId, "Lỗi xử lý: " + ex.getMessage());
        }
    }

    private void handlePhotoMessage(String chatId, JsonNode message, String department, String agentCode, String botToken) {
        if (multiAgentOrchestrator == null) {
            return;
        }
        JsonNode photos = message.path("photo");
        String fileId = photos.get(photos.size() - 1).path("file_id").asText("");
        String caption = message.path("caption").asText("").trim();
        byte[] bytes = apiClient.downloadFileBytes(botToken, fileId);
        if (bytes == null || bytes.length == 0) {
            apiClient.sendHtmlMessageForDepartment(department, chatId,
                    "Dạ Sếp, em chưa tải được ảnh từ Telegram, Sếp gửi lại giúp em nhé!");
            return;
        }
        TenantContext.setTenantId(TenantContext.DEFAULT_TENANT_ID);
        try {
            String reply = multiAgentOrchestrator.handleImageMessage(
                    department, agentCode, caption, bytes, "image/jpeg", "telegram:" + chatId);
            String safeReply = reply == null ? "" : reply.trim();
            if (safeReply.length() > 3800) {
                safeReply = safeReply.substring(0, 3800) + "...";
            }
            String formattedHtml = formatter.escape(safeReply)
                    .replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>")
                    .replaceAll("`([^`]+)`", "<code>$1</code>");
            apiClient.sendHtmlMessageForAgent(agentCode, department, chatId, formattedHtml);
        } catch (Exception ex) {
            apiClient.sendHtmlMessageForDepartment(department, chatId,
                    "Dạ Sếp, phân tích ảnh vừa gặp lỗi tạm thời (" + formatter.escape(ex.getMessage()) + "). Sếp gửi lại giúp em nhé!");
        } finally {
            TenantContext.clear();
        }
    }

    private boolean isAuthorizedChat(String incomingChatId) {
        String configuredChatId = properties.getTelegram().getChatId();
        String configuredGroupId = properties.getTelegram().getGroupChatId();
        if ((configuredChatId == null || configuredChatId.isBlank())
                && (configuredGroupId == null || configuredGroupId.isBlank())) {
            return true;
        }
        String incoming = incomingChatId == null ? "" : incomingChatId.trim();
        boolean matchPersonal = configuredChatId != null && !configuredChatId.isBlank()
                && configuredChatId.trim().equals(incoming);
        boolean matchGroup = configuredGroupId != null && !configuredGroupId.isBlank()
                && configuredGroupId.trim().equals(incoming);
        boolean authorized = matchPersonal || matchGroup;
        if (!authorized) {
            log.warn("[Telegram] Dropped unauthorized request from chatId={} (allowedChatId/groupChatId mismatch)", incomingChatId);
        }
        return authorized;
    }

    private boolean handleStudyCommandIfMatched(String chatId, String text, String department, String agentCode) {
        if (webLearningService == null) return false;
        if (text.equals("/study_on")) {
            webLearningService.setStudyBrowserPermission(true, "telegram:" + chatId);
            apiClient.sendHtmlMessageForDepartment(department, chatId,
                    "Dạ Sếp, đã <b>BẬT nhượng quyền Trình duyệt tự học</b>. Sếp nhắn <code>/study &lt;chủ đề hoặc link&gt;</code> (và chạy <code>.\\local-browser-agent\\run-study.ps1</code> trên máy) để em mở Chrome lướt đọc và báo cáo lại ạ!");
            return true;
        }
        if (text.equals("/study_off")) {
            webLearningService.setStudyBrowserPermission(false, "telegram:" + chatId);
            apiClient.sendHtmlMessageForDepartment(department, chatId,
                    "Dạ Sếp, đã <b>THU HỒI nhượng quyền Trình duyệt tự học</b>.");
            return true;
        }
        if (text.startsWith("/study ")) {
            String topic = text.substring(7).trim();
            boolean ok = webLearningService.queueStudyBrowserTask(department, agentCode, topic, "telegram:" + chatId);
            if (!ok) {
                apiClient.sendHtmlMessageForDepartment(department, chatId,
                        "Dạ Sếp, quyền Trình duyệt tự học đang TẮT. Sếp nhắn <code>/study_on</code> trước rồi gửi lại <code>/study ...</code> giúp em ạ.");
            } else {
                apiClient.sendHtmlMessageForDepartment(department, chatId,
                        "Dạ Sếp, em đã nhận lệnh <b>mở Chrome lướt đọc &amp; học thật</b> về: <i>"
                                + formatter.escape(topic) + "</i>.\nSau khi đọc xong em sẽ tóm tắt kèm link nguồn thật báo cáo Sếp ạ!");
            }
            return true;
        }
        return false;
    }
}
