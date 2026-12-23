package com.copilot.vlance.service;

import com.copilot.vlance.ai.LlmService;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.LogMasker;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.AgentMessageEntity;
import com.copilot.vlance.domain.FeedbackAction;
import com.copilot.vlance.domain.FeedbackEventEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.SearchGoalEntity;
import com.copilot.vlance.domain.TelegramLinkEntity;
import com.copilot.vlance.repository.AgentMessageRepository;
import com.copilot.vlance.repository.FeedbackEventRepository;
import com.copilot.vlance.repository.TelegramLinkRepository;
import org.springframework.beans.factory.annotation.Autowired;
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
 * Unified Web + Telegram conversation service with:
 * - Multi-turn conversation memory (injects recent chat history into LLM calls)
 * - Active learning from chat ("ghi nhớ: ...", "từ giờ ...", "tôi không làm ...") stored in `feedback_events`
 * - Direct Vietnamese action triggers ("quét việc vlance", "quét freelancer", etc.)
 * - Real Gemini / OpenAI / DeepSeek chat when configured + smart offline fallback
 * Strictly preserves Human-in-the-Loop guardrails.
 */
@Service
public class AgentChatService {

    private final AgentMessageRepository messageRepository;
    private final FeedbackEventRepository feedbackEventRepository;
    private final JobPipelineService pipelineService;
    private final JobManagementService managementService;
    private final ReplyAssistService replyAssistService;
    private final DeliveryWorkspaceService deliveryWorkspaceService;
    private final GoalPlannerService goalPlannerService;
    private final KpiSummaryService kpiSummaryService;
    private final TelegramLinkService telegramLinkService;
    private final TelegramLinkRepository telegramLinkRepository;
    private final BrowserAgentControlService browserAgentControl;
    private final AuditLogService auditLogService;
    private final LlmService llmService;
    private final SkillProfileProperties skillProfile;
    private final CopilotProperties properties;
    private MultiAgentOrchestratorService multiAgentOrchestrator;

    @Autowired(required = false)
    public void setMultiAgentOrchestrator(MultiAgentOrchestratorService multiAgentOrchestrator) {
        this.multiAgentOrchestrator = multiAgentOrchestrator;
    }

    public AgentChatService(AgentMessageRepository messageRepository,
                            FeedbackEventRepository feedbackEventRepository,
                            JobPipelineService pipelineService,
                            JobManagementService managementService,
                            ReplyAssistService replyAssistService,
                            DeliveryWorkspaceService deliveryWorkspaceService,
                            GoalPlannerService goalPlannerService,
                            KpiSummaryService kpiSummaryService,
                            TelegramLinkService telegramLinkService,
                            TelegramLinkRepository telegramLinkRepository,
                            BrowserAgentControlService browserAgentControl,
                            AuditLogService auditLogService,
                            LlmService llmService,
                            SkillProfileProperties skillProfile,
                            CopilotProperties properties) {
        this.messageRepository = messageRepository;
        this.feedbackEventRepository = feedbackEventRepository;
        this.pipelineService = pipelineService;
        this.managementService = managementService;
        this.replyAssistService = replyAssistService;
        this.deliveryWorkspaceService = deliveryWorkspaceService;
        this.goalPlannerService = goalPlannerService;
        this.kpiSummaryService = kpiSummaryService;
        this.telegramLinkService = telegramLinkService;
        this.telegramLinkRepository = telegramLinkRepository;
        this.browserAgentControl = browserAgentControl;
        this.auditLogService = auditLogService;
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

    /**
     * Handles natural-language conversation coming from Telegram using the exact same
     * Gemini AI brain, multi-turn memory, and learned user preferences as the Web UI.
     */
    @Transactional
    public String replyForTelegram(String rawMessage, String actor) {
        String text = rawMessage == null ? "" : rawMessage.trim();
        if (text.isBlank()) {
            return "Bạn cần mình hỗ trợ gì cứ nhắn nhé!";
        }
        String reply = handleNaturalWorkChat(text, actor);
        recordMessage("TELEGRAM", "AGENT", reply, null);
        return reply;
    }

    public Map<String, Object> getTelegramStatus() {
        CopilotProperties.Telegram tg = properties.getTelegram();
        String token = tg.getBotToken();
        boolean botConfigured = token != null && !token.isBlank() && !token.contains("your_");
        String chatId = tg.getChatId();
        boolean chatIdConfigured = chatId != null && !chatId.isBlank()
                && !"555000111".equals(chatId.trim()) && !"0".equals(chatId.trim());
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
                return String.format("Đã khởi tạo không gian bàn giao cho công việc #%d tại %s (%d mốc công việc).",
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

        return handleNaturalWorkChat(text, actor);
    }

    private String handleNaturalWorkChat(String text, String actor) {
        String lower = text.toLowerCase(Locale.ROOT);

        // 1. Direct natural action: "quét việc vlance" / "quét vlance"
        if (lower.contains("quét") && lower.contains("vlance")) {
            if (browserAgentControl.triggerScan(actor)) {
                return "Đã gửi lệnh quét vLance tới Local Browser Agent! Nếu bạn đang chạy `.\\local-browser-agent\\run-agent.ps1 -Watch`, trình duyệt sẽ tự mở trong vòng 5 giây để quét các việc IT còn hạn sát.";
            }
            return "Chưa thể quét vLance vì công tắc 'Tự thao tác trình duyệt' đang TẮT. Bạn vào mục 'Bộ quét & Chỉ số' bật công tắc đó lên rồi nhắn lại 'Quét việc vLance' hoặc bấm nút 'Quét vLance (Trình duyệt)'.";
        }

        // 2. Direct natural learning from user instructions ("ghi nhớ", "nhớ cho", "lưu ý", "từ giờ", "tôi không làm", "ưu tiên")
        boolean isRememberInstruction = lower.startsWith("ghi nhớ") || lower.startsWith("lưu ý")
                || lower.startsWith("từ giờ") || lower.contains("nhớ cho") || lower.contains("ghi nhớ:")
                || lower.contains("tôi không làm") || lower.contains("mình không làm") || lower.startsWith("ưu tiên");
        if (isRememberInstruction) {
            FeedbackEventEntity learned = new FeedbackEventEntity();
            learned.setTenantId(TenantContext.currentTenantId());
            learned.setAction(FeedbackAction.EDITED_PROPOSAL);
            learned.setNote("[CHAT_PREFERENCE] " + LogMasker.mask(text));
            learned.setExcludedFromFewShot(false);
            feedbackEventRepository.save(learned);
            auditLogService.record(actor, "CHAT_LEARNED_PREFERENCE", "MEMORY", String.valueOf(learned.getId()),
                    "Learned user preference from chat");
            if ("mock".equalsIgnoreCase(llmService.providerName())) {
                return "Dạ Sếp, em đã ghi nhớ kỹ vào bộ nhớ dài hạn của Roxy rồi ạ:\n- \"" + text + "\"";
            }
        }

        // 3. Client message reply drafting
        if (lower.startsWith("khách nhắn") || lower.startsWith("khach nhan")
                || lower.startsWith("khách hỏi") || lower.startsWith("client:")) {
            return formatReplyAssist(text);
        }

        // 4. Multi-Department Orchestrator (PM Roxy for Freelance + PM Hana for Facebook, strictly isolated memories)
        if (!"mock".equalsIgnoreCase(llmService.providerName())) {
            if (multiAgentOrchestrator != null) {
                try {
                    String routedReply = multiAgentOrchestrator.handleMessage(text, actor, buildTopJobsText());
                    if (routedReply != null && !routedReply.isBlank()) {
                        return routedReply;
                    }
                } catch (Exception ex) {
                    return "Dạ Sếp, kết nối AI vừa bị chập chờn tạm thời (" + ex.getMessage() + "). Sếp nhắn lại giúp em hoặc dùng /kpi, /list, /scan, /reply ạ.";
                }
            }
            String recentConversation = buildRecentConversationContext();
            String learnedNotes = buildLearnedPreferencesContext();
            String systemPrompt = """
                    Tên của em là Roxy — nhân viên kỹ thuật & trợ lý triển khai dự án chuyên nghiệp làm việc trực tiếp dưới quyền Sếp.
                    Quy tắc xưng hô BẮT BUỘC:
                    - Luôn gọi người dùng là "Sếp" và tự xưng là "em" (hoặc "Roxy").
                    - TUYỆT ĐỐI KHÔNG bao giờ gọi người dùng là "bạn" hay tự xưng là "tôi".
                    - Phong thái: lễ phép, chuyên nghiệp, chủ động, báo cáo ngắn gọn, đi thẳng vào việc, rõ ràng từng gạch đầu dòng (`- `). Không dùng ký hiệu trích dẫn `>` trong bản nháp chào giá.

                    Quy trình 3 bước khép kín Roxy đang vận hành cùng Sếp:
                    - Bước 1 (Quét & Đánh giá): Quét việc từ vLance / Freelancer → Roxy chấm điểm, đánh giá thẳng NÊN NHẬN hay KHÔNG NÊN NHẬN, và soạn sẵn bản chào giá sắc bén trình Sếp duyệt.
                    - Bước 2 (Sếp chốt với khách - Human-in-the-loop): Sếp trực tiếp gửi chào giá, trao đổi và chốt hợp đồng với khách trên sàn (Roxy hỗ trợ phân tích tin khách & soạn câu trả lời qua /reply; tuyệt đối không tự bấm gửi trên sàn hay chèn SĐT/email/Zalo vào chào giá).
                    - Bước 3 (Sếp xác nhận chốt & nhượng quyền → Roxy triển khai tuần tự trong Sandbox): Khi Sếp xác nhận chốt (`/start_job <mã>`) và nhượng quyền máy tính (`/delegate`), Roxy tự tạo thư mục dự án (`workspaces/<sàn>-<mã>/`), làm lần lượt từng việc một (không bao giờ chạy song song), xin phép Sếp qua Telegram trước mọi thao tác thư mục/app (`/approve_worker` / `/deny_worker`), xong từng mốc báo Sếp nghiệm thu (`REVIEW`) trước khi Sếp bàn giao cho khách.

                    Nguyên tắc cứng:
                    - Khi Sếp hỏi "Roxy có nhận được dự án này không?" / "Làm được không?", hãy hiểu là Sếp đang hỏi liệu em có đủ năng lực kỹ thuật để triển khai và hoàn thành dự án đó cho Sếp hay không.
                    - TUYỆT ĐỐI KHÔNG trả lời kiểu thoái thác "Tôi là Trợ lý AI...". Hãy trả lời thẳng thắn, tự tin như một nhân viên kỹ thuật giỏi:
                      1. Kết luận rõ: NÊN NHẬN / CẦN HỎI THÊM / KHÔNG NÊN NHẬN.
                      2. Nêu ngắn gọn kiến trúc, công nghệ, ước lượng thời gian và các phần Roxy sẽ code/test để trình Sếp nghiệm thu.
                      3. Đề xuất bước tiếp theo cho Sếp quyết định.
                    - Ghi nhớ và tuân thủ các quy tắc Sếp đã dặn bên dưới.

                    Hồ sơ kỹ năng:
                    %s

                    Những quy tắc Sếp đã dặn (bộ nhớ học từ giao tiếp):
                    %s

                    Top công việc hiện có trong hệ thống:
                    %s

                    Lịch sử hội thoại gần nhất:
                    %s
                    """.formatted(skillProfile.toPromptSummary(), learnedNotes, buildTopJobsText(), recentConversation);
            try {
                String aiReply = llmService.chat(systemPrompt, text);
                if (aiReply != null && !aiReply.isBlank()) {
                    return aiReply;
                }
            } catch (Exception ex) {
                return "Dạ Sếp, kết nối AI vừa bị chập chờn tạm thời (" + ex.getMessage() + "). Sếp nhắn lại giúp em hoặc dùng /kpi, /list, /scan, /reply ạ.";
            }
        }

        // 5. Offline fallback when LLM_PROVIDER=mock (no API key yet)
        String offlineNote = "\n\n(Hiện đang ở chế độ ngoại tuyến mock chưa gắn API AI. Để Trợ lý nói chuyện tự do và thông minh như Gemini thật, hãy lấy khóa miễn phí tại aistudio.google.com/apikey và điền LLM_PROVIDER=gemini + LLM_API_KEY vào file .env.)";

        if (lower.contains("làm gì") || lower.contains("lam gi") || lower.contains("giúp gì")
                || lower.contains("chào") || lower.contains("hello") || lower.equals("hi")) {
            return """
                    Chào bạn! Mình là Trợ lý Freelance của bạn. Bạn có thể nói chuyện trực tiếp với mình:
                    - Dạy mình thói quen của bạn: gõ "Ghi nhớ: tôi không làm Android, chỉ nhận Java Spring Boot từ 3 triệu"
                    - Quét việc vLance: gõ "Quét việc vLance"
                    - Xem việc ngon nhất: gõ /list hoặc bấm "Việc điểm cao (/list)"
                    - Nhờ soạn trả lời khách: gõ "Khách nhắn: <nội dung>"
                    - Tư vấn tối ưu hồ sơ & chốt việc: gõ "Tư vấn sửa hồ sơ vLance"
                    """.trim() + offlineNote;
        }

        if (lower.contains("việc") || lower.contains("job") || lower.contains("dự án") || lower.contains("tìm")) {
            return buildTopJobsText() + offlineNote;
        }

        if (lower.contains("hồ sơ") || lower.contains("profile") || lower.contains("chốt")
                || lower.contains("nhận việc") || lower.contains("báo giá") || lower.contains("chào giá")) {
            return """
                    Chiến lược tối ưu hồ sơ & chào giá để tăng tỷ lệ chốt việc Java/Spring Boot:
                    1. Tiêu đề hồ sơ nêu rõ kết quả: "Backend Java / Spring Boot / REST API & MySQL — Bàn giao nhanh, có Docker".
                    2. Chào giá 3 phần: nhắc thẳng bài toán của khách (2 câu) -> chia 2–3 mốc nghiệm thu -> đặt 2 câu hỏi kỹ thuật để khách phải trả lời.
                    3. Bạn có thể dạy thêm quy tắc riêng bằng cách nhắn: "Ghi nhớ: <quy tắc của bạn>".
                    """.trim() + offlineNote;
        }

        return """
                Mình đã nhận tin nhắn: "%s"
                Bạn có thể nhắn:
                - "Ghi nhớ: <quy tắc>" để dạy mình ưu tiên hoặc loại trừ loại việc
                - "Quét việc vLance" để kích hoạt trình duyệt quét vLance
                - "Khách nhắn: <nội dung>" để nhờ phân tích và soạn trả lời
                """.formatted(text).trim() + offlineNote;
    }

    private String buildRecentConversationContext() {
        List<AgentMessageEntity> recent = listRecentMessages(10);
        if (recent.isEmpty()) return "(Chưa có lịch sử)";
        StringBuilder sb = new StringBuilder();
        for (AgentMessageEntity m : recent) {
            sb.append(m.getSender()).append(": ").append(m.getContent()).append("\n");
        }
        return sb.toString().trim();
    }

    private String buildLearnedPreferencesContext() {
        List<FeedbackEventEntity> notes = feedbackEventRepository.findAll().stream()
                .filter(f -> !f.isExcludedFromFewShot()
                        && TenantContext.currentTenantId().equals(f.getTenantId())
                        && f.getNote() != null && f.getNote().startsWith("[CHAT_PREFERENCE]"))
                .toList();
        if (notes.isEmpty()) return "(Chưa có quy tắc tùy chỉnh từ chat)";
        StringBuilder sb = new StringBuilder();
        int start = Math.max(0, notes.size() - 10);
        for (int i = start; i < notes.size(); i++) {
            sb.append("- ").append(notes.get(i).getNote().replace("[CHAT_PREFERENCE] ", "")).append("\n");
        }
        return sb.toString().trim();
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
                Danh sách lệnh & cách giao tiếp:
                - Nhắn "Ghi nhớ: <quy tắc>" để dạy Trợ lý sở thích/ràng buộc của bạn
                - Nhắn "Quét việc vLance" để chạy trình duyệt cục bộ quét vLance
                - /kpi hoặc /status : Xem chỉ số 7 ngày & ngân sách AI
                - /scan : Quét Freelancer.com ngay
                - /list : Top 10 việc điểm cao
                - /job <mã> : Xem chi tiết & bản nháp chào giá
                - /reply <tin khách> : Soạn trả lời an toàn (chống phát sinh phạm vi & lọc liên hệ)
                - /goal <mục tiêu> : Tạo mục tiêu tìm việc dài hạn
                - /start_job <mã việc> : Tạo không gian bàn giao dự án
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

    public String getTopJobsSummaryText() {
        return buildTopJobsText();
    }

    private String buildTopJobsText() {
        List<JobEntity> jobs = managementService.getTopRecommendedJobs();
        if (jobs.isEmpty()) {
            return "Hiện chưa có công việc nào đạt ngưỡng điểm thông báo. Hãy bấm Quét việc mới (/scan) hoặc Quét vLance (Trình duyệt).";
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
