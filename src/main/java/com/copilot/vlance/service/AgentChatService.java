package com.copilot.vlance.service;

import com.copilot.vlance.ai.LlmService;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.LogMasker;
import com.copilot.vlance.config.SkillProfileProperties;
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
import java.util.Locale;
import java.util.Map;

/**
 * Unified Web + Telegram conversation service.
 * Supports slash commands AND natural Vietnamese work conversation backed by LlmService (Gemini/OpenAI/DeepSeek)
 * with an intelligent offline fallback when `LLM_PROVIDER=mock`.
 * Strictly preserves Human-in-the-Loop guardrails (no auto-login, no auto-bid, no auto-send).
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
    private final LlmService llmService;
    private final SkillProfileProperties skillProfile;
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
                            LlmService llmService,
                            SkillProfileProperties skillProfile,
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
        this.llmService = llmService;
        this.skillProfile = skillProfile;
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
            return buildHelpText();
        }

        if (text.startsWith("/kpi") || text.startsWith("/status")) {
            return buildKpiText();
        }

        if (text.startsWith("/scan")) {
            var scanLog = pipelineService.runScanPipeline();
            return String.format("Quét hoàn tất (%s): lấy về %d tin, mới %d, qua bộ lọc %d, thông báo %d.",
                    scanLog.getCollectorUsed(), scanLog.getFetchedCount(),
                    scanLog.getNewCount(), scanLog.getPassedRuleCount(), scanLog.getNotifiedCount());
        }

        if (text.startsWith("/list")) {
            return buildTopJobsText();
        }

        if (text.startsWith("/job")) {
            String rawId = text.length() > 4 ? text.substring(4).trim() : "";
            try {
                Long id = Long.parseLong(rawId);
                return managementService.getJobById(id)
                        .map(j -> String.format("""
                                Công việc #%d [%s] — %s
                                Trạng thái: %s | Điểm: %s/100 | An toàn liên hệ: %s
                                Ngân sách: %s
                                Link: %s

                                Bản nháp chào giá:
                                %s
                                """.trim(),
                                j.getId(), j.getSource(), j.getTitle(),
                                j.getStatus(), j.getTotalScore() == null ? "-" : j.getTotalScore(),
                                j.isGuardrailPassed() ? "ĐẠT" : "CẢNH BÁO",
                                j.getBudgetRaw() == null ? "Thỏa thuận" : j.getBudgetRaw(),
                                j.getUrl(),
                                j.getProposalDraft() == null ? "(Chưa sinh nháp)" : j.getProposalDraft()))
                        .orElse("Không tìm thấy công việc #" + id);
            } catch (NumberFormatException ex) {
                return "Cú pháp: /job <mã> (vd: /job 12)";
            }
        }

        if (text.startsWith("/goal")) {
            String goalInput = text.length() > 5 ? text.substring(5).trim() : "";
            if (goalInput.isBlank()) {
                return "Cú pháp: /goal <mục tiêu + ràng buộc> (vd: /goal Tìm việc Java Spring Boot >= 200 USD)";
            }
            SearchGoalEntity goal = goalPlannerService.createGoal(goalInput, 7, 3, actor, null, "WebUI");
            return String.format("""
                    Đã tạo mục tiêu #%d (%s, hiệu lực %d ngày):
                    - Mục tiêu: %s
                    - Sàn ưu tiên: %s (tối đa %d trang)
                    - Từ khóa sinh ra: %s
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
                return String.format("Đã khởi tạo không gian bàn giao cho công việc #%d tại %s (%d mốc công việc). Mở mục Bàn giao dự án để theo dõi.",
                        jobId, result.workspace().getLocalPath(), result.milestones().size());
            } catch (Exception ex) {
                return "Không thể khởi tạo bàn giao: " + ex.getMessage();
            }
        }

        if (text.startsWith("/learn_draft")) {
            String payload = text.length() > 12 ? text.substring(12).trim() : "";
            int sep = payload.indexOf('|');
            if (sep <= 0) {
                return "Cú pháp: /learn_draft <mã việc> | <bản chào giá bạn đã sửa gửi thật>";
            }
            try {
                Long jobId = Long.parseLong(payload.substring(0, sep).trim());
                String edited = payload.substring(sep + 1).trim();
                managementService.learnEditedProposal(jobId, edited);
                return "Đã lưu mẫu chào giá thật cho công việc #" + jobId + " để Trợ lý học văn phong của bạn.";
            } catch (Exception ex) {
                return "Lỗi lưu /learn_draft: " + ex.getMessage();
            }
        }

        if (text.startsWith("/reply")) {
            String replyInput = text.substring(6).trim();
            if (replyInput.isBlank()) {
                return "Cú pháp: /reply <tin nhắn khách> hoặc /reply <mã việc> | <tin nhắn khách>";
            }
            return formatReplyAssist(replyInput);
        }

        // Natural conversation with the Freelance Co-pilot!
        return handleNaturalWorkChat(text);
    }

    private String handleNaturalWorkChat(String text) {
        String lower = text.toLowerCase(Locale.ROOT);

        // If user explicitly pasted a client message to draft a reply
        if (lower.startsWith("khách nhắn") || lower.startsWith("khach nhan")
                || lower.startsWith("khách hỏi") || lower.startsWith("client:")) {
            return formatReplyAssist(text);
        }

        // If a real LLM provider (Gemini / OpenAI / DeepSeek) is configured, use it for genuine free-form work coaching!
        if (!"mock".equalsIgnoreCase(llmService.providerName())) {
            String systemPrompt = """
                    Bạn là Trợ lý Freelance chuyên nghiệp (Human-in-the-Loop) hỗ trợ lập trình viên Java/Spring Boot nhận việc trên vLance.vn và Freelancer.com.
                    Nguyên tắc cứng:
                    - Trả lời tự nhiên, ngắn gọn, đi thẳng vào việc bằng tiếng Việt.
                    - KHÔNG bao giờ đề xuất tự đăng nhập hay tự bấm gửi chào giá tự động lên sàn (tránh khóa tài khoản).
                    - KHÔNG chèn số điện thoại, email, Zalo, Facebook hay link ngoài vào mẫu chào giá.
                    - Dựa trên hồ sơ kỹ năng và danh sách việc thực tế hiện có dưới đây để tư vấn cụ thể:

                    Hồ sơ kỹ năng hiện tại:
                    %s

                    Top công việc hiện có trong hệ thống:
                    %s
                    """.formatted(skillProfile.toPromptSummary(), buildTopJobsText());
            try {
                String aiReply = llmService.chat(systemPrompt, text);
                if (aiReply != null && !aiReply.isBlank()) {
                    return aiReply;
                }
            } catch (Exception ex) {
                return "Gọi AI gặp lỗi tạm thời (" + ex.getMessage() + "). Bạn vẫn có thể dùng các lệnh /kpi, /list, /scan, /reply hoặc /goal.";
            }
        }

        // Intelligent Vietnamese offline assistant when LLM_PROVIDER=mock
        String offlineNote = "\n\n(Lưu ý: Hiện đang chạy chế độ ngoại tuyến mock. Để Trợ lý trả lời sâu bằng AI Gemini thật, hãy đặt LLM_PROVIDER=gemini và LLM_API_KEY trong file .env.)";

        if (lower.contains("làm gì") || lower.contains("lam gi") || lower.contains("giúp gì")
                || lower.contains("chào") || lower.contains("hello") || lower.equals("hi")) {
            return """
                    Chào bạn! Mình là Trợ lý Freelance của bạn. Mình hỗ trợ bạn toàn bộ quy trình tìm và chốt việc trên vLance & Freelancer.com:
                    1. Quét & chấm điểm việc mới phù hợp Java / Spring Boot / MySQL / Docker (/scan và /list).
                    2. Soạn sẵn bản chào giá chuẩn (tự động chặn lọt SĐT/email/Zalo để không bị khóa nick) ở mục Duyệt công việc.
                    3. Phân tích tin nhắn khách & bắt lỗi phát sinh ngoài phạm vi (gõ /reply <tin khách> hoặc "Khách nhắn: ...").
                    4. Lập mục tiêu tìm việc dài hạn (/goal <mục tiêu>) và chia mốc bàn giao dự án (/start_job <mã việc>).
                    5. Tư vấn tối ưu hồ sơ (profile) và chiến lược báo giá để tăng tỷ lệ chốt việc.

                    Bạn muốn mình quét việc mới (/scan), xem danh sách việc đang có (/list), hay tư vấn sửa hồ sơ vLance/Freelancer?
                    """.trim() + offlineNote;
        }

        if (lower.contains("việc") || lower.contains("job") || lower.contains("dự án") || lower.contains("tìm")) {
            return buildTopJobsText()
                    + "\n\nBạn có thể gõ /scan để quét mẻ mới hoặc /job <mã> để xem chi tiết & bản nháp chào giá."
                    + offlineNote;
        }

        if (lower.contains("hồ sơ") || lower.contains("profile") || lower.contains("chốt")
                || lower.contains("nhận việc") || lower.contains("báo giá") || lower.contains("chào giá")) {
            return """
                    Để tăng mạnh tỷ lệ nhận việc Java/Spring Boot trên vLance & Freelancer.com:
                    1. Tiêu đề hồ sơ rõ ràng theo kết quả: "Lập trình viên Backend Java / Spring Boot / REST API & MySQL — Bàn giao nhanh, có Docker".
                    2. Portfolio tối thiểu 2–3 dự án thật (chụp màn hình kiến trúc API, Swagger, Dashboard, ghi rõ bài toán & kết quả).
                    3. Khi gửi chào giá:
                       - 2 câu đầu nhắc thẳng bài toán khách đang nêu (chứng minh đã đọc kỹ, không copy mẫu chung).
                       - Đề xuất chia 2–3 mốc nghiệm thu rõ ràng thay vì báo giá cục.
                       - Đặt 2 câu hỏi kỹ thuật sắc bén để khách phải nhắn lại.
                    4. Trên vLance, kiểm tra số dư Credit vì các việc IT chất lượng thường yêu cầu Credit để nộp hồ sơ.

                    Nếu bạn đang nhắm 1 dự án cụ thể, hãy dán mô tả dự án hoặc gõ /job <mã> để mình phân tích chi tiết!
                    """.trim() + offlineNote;
        }

        return """
                Mình đã nhận tin nhắn của bạn: "%s"

                Bạn có thể trao đổi trực tiếp theo các hướng sau:
                - Xem việc đang có: gõ /list hoặc bấm nút "Việc điểm cao (/list)"
                - Quét việc mới ngay: gõ /scan
                - Nhờ soạn trả lời tin nhắn khách: gõ /reply <nội dung khách nhắn>
                - Đặt mục tiêu tìm việc: gõ /goal Tìm việc Java Spring Boot >= 200 USD
                - Xem chỉ số & ngân sách: gõ /kpi
                """.formatted(text).trim() + offlineNote;
    }

    private String formatReplyAssist(String replyInput) {
        ReplyAssistService.GuardedReplyResult res = replyAssistService.assistReply(replyInput);
        StringBuilder sb = new StringBuilder();
        sb.append("Phân tích tin nhắn khách (Ý định: ").append(res.analysis().intent())
                .append(" | Phát sinh ngoài phạm vi: ").append(res.analysis().isScopeCreep() ? "CÓ" : "KHÔNG")
                .append(" | Bộ lọc liên hệ: ").append(res.guardrailPassed() ? "ĐẠT" : "CHẶN").append(")\n");
        if (res.analysis().riskReason() != null && !res.analysis().riskReason().isBlank()) {
            sb.append("Lưu ý rủi ro: ").append(res.analysis().riskReason()).append("\n");
        }
        if (!res.guardrailPassed()) {
            sb.append("CẢNH BÁO AN TOÀN: ").append(String.join(", ", res.guardrailViolations())).append("\n");
        }
        sb.append("\nBản nháp trả lời (sao chép gửi tay trên sàn):\n").append(res.analysis().suggestedReply());
        return sb.toString().trim();
    }

    private String buildHelpText() {
        return """
                Danh sách lệnh hỗ trợ (Trợ lý luôn giữ chế độ duyệt tay an toàn — không tự đăng nhập/gửi báo giá lên sàn):
                - /kpi hoặc /status : Xem chỉ số 7 ngày, ngân sách AI hôm nay và trạng thái bộ quét
                - /scan : Quét tin mới ngay
                - /list : Top 10 công việc điểm cao nhất
                - /job <mã> : Xem chi tiết & bản nháp chào giá của công việc
                - /reply <tin khách> hoặc /reply <mã việc> | <tin khách> : Phân tích phát sinh phạm vi & soạn nháp trả lời an toàn
                - /goal <mục tiêu + ràng buộc> : Tạo mục tiêu tìm việc tự động (7 ngày)
                - /start_job <mã việc> : Tạo không gian bàn giao SPEC.md & danh sách mốc công việc
                - /learn_draft <mã việc> | <bản chào giá bạn đã sửa> : Lưu văn phong thật để Trợ lý học

                Ngoài lệnh, bạn có thể nhắn tiếng Việt bình thường để hỏi về danh sách việc, tối ưu hồ sơ hoặc chiến lược chào giá.
                """.trim();
    }

    private String buildKpiText() {
        KpiSummaryService.KpiSummary kpi = kpiSummaryService.getSummary(7);
        StringBuilder sb = new StringBuilder();
        sb.append("Chỉ số 7 ngày (Chế độ: ").append(kpi.dryRun() ? "Chạy thử DRY-RUN" : "Chạy thật LIVE").append(")\n");
        sb.append("- Ngân sách AI hôm nay: ")
                .append(String.format("%.1f%%", kpi.llmCost().budgetUsedPctToday()))
                .append(" (Giới hạn $").append(kpi.llmCost().dailyBudgetUsd()).append("/ngày, ")
                .append(kpi.llmCost().totalCalls()).append(" lượt gọi/7 ngày)\n");
        sb.append("- Ngắt mạch chi phí: ").append(kpi.llmCost().circuitBreakerTripped() ? "ĐÃ NGẮT" : "Bình thường").append("\n");
        sb.append("- Chặn lọt liên hệ: ").append(kpi.guardrailStats().contactGuardBlocks())
                .append(" | Phát sinh phạm vi: ").append(kpi.guardrailStats().scopeCreepCount()).append("\n");
        kpi.collectorStatus().forEach((src, st) -> {
            var m = kpi.jobsBySource().get(src);
            sb.append("- ").append(src).append(" [").append(st.enabled() ? "BẬT" : "TẮT").append("]: ")
                    .append("chuỗi 0 việc=").append(st.zeroJobStreak());
            if (m != null) {
                sb.append(", lấy về=").append(m.fetched())
                        .append(", thông báo=").append(m.notified())
                        .append(", đã gửi=").append(m.applied());
            }
            sb.append("\n");
        });
        return sb.toString().trim();
    }

    private String buildTopJobsText() {
        List<JobEntity> jobs = managementService.getTopRecommendedJobs();
        if (jobs.isEmpty()) {
            return "Hiện chưa có công việc nào đạt ngưỡng điểm thông báo trong cơ sở dữ liệu. Hãy bấm Quét việc mới (/scan) hoặc kiểm tra mục Duyệt công việc.";
        }
        StringBuilder sb = new StringBuilder("Top công việc điểm cao:\n");
        for (JobEntity j : jobs) {
            sb.append(String.format("#%d [%s] %s | %d/100 | %s\n",
                    j.getId(), j.getSource(), j.getTitle(),
                    j.getTotalScore() == null ? 0 : j.getTotalScore(),
                    j.getStatus()));
        }
        return sb.toString().trim();
    }

    public record ChatExchange(AgentMessageEntity userMessage, AgentMessageEntity agentMessage) {}
}
