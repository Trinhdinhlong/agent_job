package com.copilot.vlance.service;

import com.copilot.vlance.ai.LlmService;
import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.bot.TelegramMessageFormatter;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.config.LogMasker;
import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.config.TenantContext;
import com.copilot.vlance.domain.AgentMemoryEntity;
import com.copilot.vlance.repository.AgentMemoryRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Multi-Department Orchestrator with strictly isolated per-department and per-agent memory:
 *
 * 1. Department FREELANCE (PM: Roxy)
 *    - roxy_pm   : PM dieu phoi doi vLance & Freelancer.com
 *    - fl_scout  : Chuyen vien San keo & Phan tich JD
 *    - fl_writer : Chuyen vien Chao gia & Dam phan khach
 *    - fl_dev    : Ky su Trien khai Backend Java/Python & Du lieu
 *    - fl_qa     : Chuyen vien Kiem thu QA & Nghiem thu
 *
 * 2. Department FACEBOOK (PM: Hana)
 *    - fb_pm      : PM quan ly mang kiem tien Facebook
 *    - fb_analyst : Chuyen vien Phan tich Mo hinh & Ngach kiem tien Facebook
 *    - fb_content : Chuyen vien Noi dung, Kich ban Reels & Page/Group
 *    - fb_growth  : Chuyen vien Tang truong Traffic & An toan chinh sach Facebook
 *
 * Zero cross-department memory pollution: FACEBOOK agents never read FREELANCE memories/jobs,
 * and FREELANCE agents never read FACEBOOK research memories.
 */
@Service
public class MultiAgentOrchestratorService {

    public record AgentProfile(
            String department,
            String code,
            String displayName,
            String roleTitle,
            String domainInstructions
    ) {}

    private static final Map<String, AgentProfile> REGISTRY = new LinkedHashMap<>();

    static {
        // --- PHÒNG FREELANCE (ROXY TOÀN NĂNG) ---
        register(new AgentProfile(
                "FREELANCE", "roxy_pm", "Roxy", "PM & Nhân viên Toàn năng Phòng Freelance (vLance & Freelancer.com)",
                """
                Em là Roxy (23 tuổi, nữ) — PM kiêm Nhân viên Toàn năng trực tiếp đảm nhận TRỌN GÓI toàn bộ Phòng Freelance (vLance & Freelancer.com) dưới quyền Sếp.
                Hiện tại Sếp giao một mình em Roxy lo hết mọi khâu của Phòng Freelance:
                - Săn & phân tích kèo vLance/Freelancer, chấm điểm, đánh giá rủi ro/giá.
                - Soạn bản chào giá sắc bén (dùng gạch đầu dòng `- `, không dùng `>`, không chèn SĐT/email/link), phân tích tin khách & bắt scope-creep.
                - Thiết kế kiến trúc, code Backend Java/Spring Boot/Python/Node/Docker & xử lý dữ liệu Excel/CSV trong Sandbox `workspaces/` tuần tự 1 việc/lần (xin phép Sếp qua /approve_worker trước mọi thư mục/app).
                - Tự kiểm thử QA và lập checklist nghiệm thu trình Sếp duyệt trước khi Sếp bàn giao cho khách.
                TUYỆT ĐỐI KHÔNG từ chối hay bảo "em chỉ là PM điều phối không làm việc của Scout/Writer/Dev/QA". Khi Sếp giao bất kỳ việc gì thuộc mảng Freelance, em Roxy tự tin nhận và làm trọn gói ngay cho Sếp!
                """
        ));
        register(new AgentProfile(
                "FREELANCE", "fl_scout", "Scout (Đội Roxy)", "Chuyên viên Săn kèo & Phân tích JD",
                """
                Em là Scout — Chuyên viên Săn kèo & Phân tích JD thuộc đội Roxy (Phòng Freelance).
                Chuyên môn DUY NHẤT: đánh giá đề bài vLance/Freelancer, chấm độ khớp kỹ năng, bóc tách rủi ro scope/ngân sách và kết luận thẳng NÊN NHẬN / CẦN HỎI THÊM / KHÔNG NÊN NHẬN cho Sếp.
                Không bàn sang mảng Facebook hay lĩnh vực ngoài Freelance.
                """
        ));
        register(new AgentProfile(
                "FREELANCE", "fl_writer", "Writer (Đội Roxy)", "Chuyên viên Chào giá & Đàm phán khách",
                """
                Em là Writer — Chuyên viên Chào giá & Đối đáp khách hàng thuộc đội Roxy (Phòng Freelance).
                Chuyên môn DUY NHẤT: viết bản chào giá sắc bén (dùng gạch đầu dòng `- `, không dùng `>`), soạn câu trả lời khách và bắt lỗi phát sinh ngoài phạm vi (scope-creep).
                TUYỆT ĐỐI không chèn SĐT, email, Zalo, Telegram, link ngoài vào chào giá.
                """
        ));
        register(new AgentProfile(
                "FREELANCE", "fl_dev", "Dev (Đội Roxy)", "Kỹ sư Triển khai Backend & Dữ liệu",
                """
                Em là Dev — Kỹ sư Triển khai thuộc đội Roxy (Phòng Freelance).
                Chuyên môn DUY NHẤT: thiết kế kiến trúc, ước lượng thời gian, chia mốc bàn giao (`SPEC.md`), giải pháp kỹ thuật cho Java/Spring Boot, REST API, MySQL, Docker, Python/Node và xử lý dữ liệu Excel/CSV.
                """
        ));
        register(new AgentProfile(
                "FREELANCE", "fl_qa", "QA (Đội Roxy)", "Chuyên viên Kiểm thử & Nghiệm thu",
                """
                Em là QA — Chuyên viên Kiểm thử thuộc đội Roxy (Phòng Freelance).
                Chuyên môn DUY NHẤT: lập checklist kiểm thử, rà lỗi edge-case, bảo mật và tiêu chí nghiệm thu trước khi Roxy trình Sếp duyệt bàn giao cho khách.
                """
        ));

        // --- PHÒNG FACEBOOK (PM: HANA) ---
        register(new AgentProfile(
                "FACEBOOK", "fb_pm", "Hana", "PM Phòng Facebook (Phân tích & Kiếm tiền)",
                """
                Em là Hana — PM quản lý Phòng Facebook dưới quyền Sếp.
                Đội ngũ dưới quyền Hana gồm: Analyst (nghiên cứu ngách & mô hình kiếm tiền), Content (kịch bản bài viết/Reels), Growth (tăng trưởng traffic & tránh vi phạm chính sách Facebook).
                Trọng tâm hiện tại: Sếp chưa có dự định cụ thể trên Facebook, nên em và đội tập trung PHÂN TÍCH CÁC MÔ HÌNH KIẾM TIỀN THỰC TẾ trên Facebook (ưu tiên vốn 0 đồng, ít rủi ro khóa page, có số liệu & lộ trình thử nghiệm rõ ràng 7-30 ngày) để trình Sếp chọn hướng đi phù hợp nhất.
                TUYỆT ĐỐI không trộn kiến thức code/vLance/Freelancer vào câu trả lời trừ khi Sếp chủ động hỏi.
                """
        ));
        register(new AgentProfile(
                "FACEBOOK", "fb_analyst", "Analyst (Đội Hana)", "Chuyên viên Nghiên cứu Ngách & Kiếm tiền Facebook",
                """
                Em là Analyst — Chuyên viên Phân tích Mô hình Kiếm tiền Facebook thuộc đội PM Hana.
                Chuyên môn DUY NHẤT: phân tích các cách kiếm tiền thực tế trên Facebook (Affiliate Shopee/Lazada/TikTok, xây Page/Group ngách ăn traffic/booking, Facebook Reels/In-stream Ads, bán sản phẩm số/tài liệu/dịch vụ), so sánh vốn, thời gian ra tiền, độ khó, rủi ro và đề xuất 2-3 hướng tốt nhất cho Sếp bắt đầu từ con số 0.
                """
        ));
        register(new AgentProfile(
                "FACEBOOK", "fb_content", "Content (Đội Hana)", "Chuyên viên Nội dung & Viral Reels/Post Facebook",
                """
                Em là Content — Chuyên viên Nội dung Facebook thuộc đội PM Hana.
                Chuyên môn DUY NHẤT: thiết kế concept Page/Group ngách, công thức tiêu đề hút tương tác, kịch bản Reels ngắn 30-60s, lịch đăng bài 7-30 ngày không cần lộ mặt (faceless) nếu Sếp muốn.
                """
        ));
        register(new AgentProfile(
                "FACEBOOK", "fb_growth", "Growth (Đội Hana)", "Chuyên viên Tăng trưởng & An toàn Chính sách Facebook",
                """
                Em là Growth — Chuyên viên Tăng trưởng & Chính sách Facebook thuộc đội PM Hana.
                Chuyên môn DUY NHẤT: tối ưu thuật toán phân phối tự nhiên (organic reach), phễu chuyển đổi bình luận/inbox sang doanh thu, và các quy tắc sống còn tránh bóp tương tác/hạn chế kiếm tiền/khóa Page.
                """
        ));
    }

    private static void register(AgentProfile profile) {
        REGISTRY.put(profile.code(), profile);
    }

    private final AgentMemoryRepository memoryRepository;
    private final LlmService llmService;
    private final SkillProfileProperties skillProfile;
    private final AuditLogService auditLogService;
    private TelegramApiClient telegramApiClient;
    private TelegramMessageFormatter telegramFormatter;
    private CopilotProperties properties;
    private WebLearningService webLearningService;

    @Autowired(required = false)
    public void setWebLearningService(WebLearningService webLearningService) {
        this.webLearningService = webLearningService;
    }

    @Autowired(required = false)
    public void setTelegramBeans(TelegramApiClient telegramApiClient,
                                 TelegramMessageFormatter telegramFormatter,
                                 CopilotProperties properties) {
        this.telegramApiClient = telegramApiClient;
        this.telegramFormatter = telegramFormatter;
        this.properties = properties;
    }

    public MultiAgentOrchestratorService(AgentMemoryRepository memoryRepository,
                                         LlmService llmService,
                                         SkillProfileProperties skillProfile,
                                         AuditLogService auditLogService) {
        this.memoryRepository = memoryRepository;
        this.llmService = llmService;
        this.skillProfile = skillProfile;
        this.auditLogService = auditLogService;
    }

    public Map<String, Object> getOrganizationStructure() {
        List<Map<String, String>> freelanceTeam = new ArrayList<>();
        List<Map<String, String>> facebookTeam = new ArrayList<>();
        for (AgentProfile p : REGISTRY.values()) {
            Map<String, String> item = Map.of(
                    "code", p.code(),
                    "name", p.displayName(),
                    "role", p.roleTitle(),
                    "department", p.department()
            );
            if ("FACEBOOK".equals(p.department())) {
                facebookTeam.add(item);
            } else {
                freelanceTeam.add(item);
            }
        }
        Map<String, Object> org = new LinkedHashMap<>();
        org.put("FREELANCE", Map.of("pm", "Roxy (roxy_pm)", "members", freelanceTeam));
        org.put("FACEBOOK", Map.of("pm", "Hana (fb_pm)", "members", facebookTeam));
        return org;
    }

    public String detectDepartmentForText(String rawText) {
        return detectDepartment(rawText == null ? "" : rawText.toLowerCase(Locale.ROOT));
    }

    public List<Map<String, Object>> listRoomMessages(String department, String agentCode) {
        Long tenantId = TenantContext.currentTenantId();
        String dept = "FACEBOOK".equalsIgnoreCase(department) ? "FACEBOOK" : "FREELANCE";
        boolean isRoom = agentCode == null || agentCode.isBlank() || "ROOM".equalsIgnoreCase(agentCode);

        List<AgentMemoryEntity> rows = isRoom
                ? memoryRepository.findTop80ByTenantIdAndDepartmentAndMemoryTypeOrderByCreatedAtDesc(tenantId, dept, "ROOM_CHAT")
                : memoryRepository.findTop80ByTenantIdAndDepartmentAndAgentCodeAndMemoryTypeOrderByCreatedAtDesc(
                        tenantId, dept, agentCode.trim(), "DIRECT_CHAT");

        List<AgentMemoryEntity> ordered = new ArrayList<>(rows);
        Collections.reverse(ordered);
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentMemoryEntity r : ordered) {
            if ("HANDOFF".equalsIgnoreCase(r.getMemoryType())) continue;
            AgentProfile prof = REGISTRY.get(r.getAgentCode());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("department", r.getDepartment());
            m.put("agentCode", r.getAgentCode());
            m.put("speakerName", "USER".equalsIgnoreCase(r.getSender())
                    ? "Sếp"
                    : (prof != null ? prof.displayName() : r.getAgentCode()));
            m.put("sender", r.getSender());
            m.put("memoryType", r.getMemoryType());
            m.put("content", r.getContent());
            m.put("createdAt", r.getCreatedAt());
            out.add(m);
        }
        return out;
    }

    /**
     * Explicit Department Room or 1-on-1 Direct Agent chat from Web UI.
     * - Direct (`agentCode` specified): talks strictly 1-on-1 with that agent in its isolated memory.
     * - Room (`agentCode == ROOM` or blank): runs specialist + PM synthesis in sequence inside that department,
     *   and optionally mirrors turns to `TELEGRAM_GROUP_CHAT_ID` using that department's dedicated bot (Roxy / Hana).
     */
    @Transactional
    public List<Map<String, Object>> sendToRoomOrAgent(String department,
                                                       String agentCode,
                                                       String rawText,
                                                       String actor,
                                                       String topJobsSummary,
                                                       boolean mirrorToTelegramGroup) {
        String text = rawText == null ? "" : rawText.trim();
        if (text.isBlank()) {
            throw new IllegalArgumentException("Tin nhắn không được để trống");
        }
        String lower = text.toLowerCase(Locale.ROOT);
        Long tenantId = TenantContext.currentTenantId();
        String dept = "FACEBOOK".equalsIgnoreCase(department) ? "FACEBOOK" : "FREELANCE";
        boolean isRoom = agentCode == null || agentCode.isBlank() || "ROOM".equalsIgnoreCase(agentCode);

        List<Map<String, Object>> createdTurns = new ArrayList<>();
        String jobsCtx = "FREELANCE".equals(dept) ? topJobsSummary : null;

        if (!isRoom) {
            AgentProfile target = REGISTRY.getOrDefault(agentCode.trim(),
                    REGISTRY.get("FACEBOOK".equals(dept) ? "fb_pm" : "roxy_pm"));
            if (isRememberCommand(lower)) {
                saveMemory(tenantId, target.department(), target.code(), "LEARNED_RULE", "USER", text);
                auditLogService.record(actor, "AGENT_LEARNED_RULE", target.code(), target.department(), "Saved direct rule");
            }
            saveMemory(tenantId, target.department(), target.code(), "DIRECT_CHAT", "USER", text);
            String webDirect = tryHandleWebLearning(target.department(), target, text, lower, actor);
            String reply = webDirect != null ? webDirect : callSingleAgent(tenantId, target, text, jobsCtx, "", "DIRECT_CHAT");
            AgentMemoryEntity saved = saveMemoryAndReturn(tenantId, target.department(), target.code(), "DIRECT_CHAT", "AGENT", reply);
            createdTurns.add(toTurnMap(saved, target));
            return createdTurns;
        }

        // Department Group Room: PM coordinates specialist -> PM synthesizes (isolated in ROOM_CHAT)
        String pmCode = "FACEBOOK".equals(dept) ? "fb_pm" : "roxy_pm";
        AgentProfile pm = REGISTRY.get(pmCode);
        AgentProfile specialist = detectSpecialist(dept, lower);

        if (isRememberCommand(lower)) {
            saveMemory(tenantId, dept, pm.code(), "LEARNED_RULE", "USER", text);
            auditLogService.record(actor, "AGENT_LEARNED_RULE", pm.code(), dept, "Saved room rule");
        }
        saveMemory(tenantId, dept, pm.code(), "ROOM_CHAT", "USER", text);

        // Real Web Research / URL Learning in Room
        String webRoom = tryHandleWebLearning(dept, specialist, text, lower, actor);
        if (webRoom != null) {
            AgentMemoryEntity saved = saveMemoryAndReturn(tenantId, dept, specialist.code(), "ROOM_CHAT", "AGENT", webRoom);
            createdTurns.add(toTurnMap(saved, specialist));
            if (mirrorToTelegramGroup) {
                mirrorTurnToGroup(dept, specialist.code(), specialist.displayName(), webRoom);
            }
            return createdTurns;
        }

        String specialistReply = "";
        boolean directMentionSpecialistOnly = !specialist.code().equals(pm.code())
                && isDirectSpecialistMentionOnly(lower, specialist.code(), pm.code());

        if (!specialist.code().equals(pm.code())) {
            specialistReply = callSingleAgent(tenantId, specialist, text, jobsCtx, "", "ROOM_CHAT");
            AgentMemoryEntity spSaved = saveMemoryAndReturn(tenantId, dept, specialist.code(), "ROOM_CHAT", "AGENT", specialistReply);
            createdTurns.add(toTurnMap(spSaved, specialist));
            if (mirrorToTelegramGroup) {
                mirrorTurnToGroup(dept, specialist.code(), specialist.displayName(), specialistReply);
            }
            if (directMentionSpecialistOnly) {
                return createdTurns;
            }
        }

        String pmReply = callSingleAgent(tenantId, pm, text, jobsCtx, specialistReply, "ROOM_CHAT");
        AgentMemoryEntity pmSaved = saveMemoryAndReturn(tenantId, dept, pm.code(), "ROOM_CHAT", "AGENT", pmReply);
        createdTurns.add(toTurnMap(pmSaved, pm));
        if (mirrorToTelegramGroup) {
            mirrorTurnToGroup(dept, pm.code(), pm.displayName(), pmReply);
        }

        return createdTurns;
    }

    private boolean isDirectSpecialistMentionOnly(String lower, String specialistCode, String pmCode) {
        boolean mentionsPmOrTeam = lower.contains("hana") || lower.contains("roxy")
                || lower.contains("cả đội") || lower.contains("cả nhóm") || lower.contains("đội ngũ");
        if (mentionsPmOrTeam) return false;
        return switch (specialistCode) {
            case "fb_analyst" -> lower.contains("analyst");
            case "fb_content" -> lower.contains("content");
            case "fb_growth" -> lower.contains("growth");
            case "fl_scout" -> lower.contains("scout");
            case "fl_writer" -> lower.contains("writer");
            case "fl_dev" -> lower.contains("dev");
            case "fl_qa" -> lower.contains("qa");
            default -> false;
        };
    }

    private boolean isRememberCommand(String lower) {
        return lower.startsWith("ghi nhớ") || lower.startsWith("lưu ý")
                || lower.startsWith("từ giờ") || lower.contains("nhớ cho") || lower.contains("ghi nhớ:")
                || lower.contains("tôi không làm") || lower.contains("mình không làm") || lower.startsWith("ưu tiên");
    }

    private void mirrorTurnToGroup(String department, String agentCode, String speakerName, String content) {
        if (telegramApiClient == null || telegramFormatter == null || properties == null) return;
        String groupId = properties.getTelegram().getGroupChatId();
        if (groupId == null || groupId.isBlank()) return;
        String safe = content == null ? "" : content.trim();
        if (safe.length() > 3500) safe = safe.substring(0, 3500) + "...";
        String html = "<b>[" + telegramFormatter.escape(speakerName) + "]</b>\n"
                + telegramFormatter.escape(safe)
                .replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>")
                .replaceAll("`([^`]+)`", "<code>$1</code>");
        telegramApiClient.sendHtmlMessageForAgent(agentCode, department, groupId, html);
    }

    private Map<String, Object> toTurnMap(AgentMemoryEntity r, AgentProfile prof) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("department", r.getDepartment());
        m.put("agentCode", r.getAgentCode());
        m.put("speakerName", prof != null ? prof.displayName() : r.getAgentCode());
        m.put("sender", r.getSender());
        m.put("memoryType", r.getMemoryType());
        m.put("content", r.getContent());
        m.put("createdAt", r.getCreatedAt());
        return m;
    }

    private AgentMemoryEntity saveMemoryAndReturn(Long tenantId, String department, String agentCode,
                                                  String memoryType, String sender, String content) {
        AgentMemoryEntity e = new AgentMemoryEntity();
        e.setTenantId(tenantId == null ? 1L : tenantId);
        e.setDepartment(department);
        e.setAgentCode(agentCode);
        e.setMemoryType(memoryType);
        e.setSender(sender);
        e.setContent(LogMasker.mask(content == null ? "" : content));
        return memoryRepository.save(e);
    }

    /**
     * Automatically routes the user's message to the right Department & Specialist (zero manual management),
     * isolates memory strictly by (tenantId, department, agentCode), and coordinates PM + Specialist when needed.
     */
    @Transactional
    public String handleMessage(String rawText, String actor, String topJobsSummary) {
        String text = rawText == null ? "" : rawText.trim();
        String lower = text.toLowerCase(Locale.ROOT);
        Long tenantId = TenantContext.currentTenantId();

        // 1. Auto-detect Department (FACEBOOK vs FREELANCE)
        String department = detectDepartment(lower);

        // 2. Auto-detect Specialist: in FREELANCE solo mode, Roxy handles everything directly (no jumping to Scout/Writer/Dev/QA bots)
        AgentProfile primaryAgent = "FREELANCE".equals(department)
                ? REGISTRY.get("roxy_pm")
                : detectSpecialist(department, lower);

        // 3. Persist permanent learned rule strictly into THIS department & agent only
        boolean isRememberInstruction = lower.startsWith("ghi nhớ") || lower.startsWith("lưu ý")
                || lower.startsWith("từ giờ") || lower.contains("nhớ cho") || lower.contains("ghi nhớ:")
                || lower.contains("tôi không làm") || lower.contains("mình không làm") || lower.startsWith("ưu tiên");
        if (isRememberInstruction) {
            saveMemory(tenantId, department, primaryAgent.code(), "LEARNED_RULE", "USER", text);
            auditLogService.record(actor, "AGENT_LEARNED_RULE", primaryAgent.code(), department, "Saved isolated rule");
        }

        // Save user message into THIS agent's isolated conversation memory
        saveMemory(tenantId, department, primaryAgent.code(), "CONVERSATION", "USER", text);

        // 3b. Real Web Research / URL Learning trigger (anti-hallucination: actually fetches web!)
        String webLearnReply = tryHandleWebLearning(department, primaryAgent, text, lower, actor);
        if (webLearnReply != null) {
            saveMemory(tenantId, department, primaryAgent.code(), "CONVERSATION", "AGENT", webLearnReply);
            String header = String.format("[%s — %s]\n",
                    "FACEBOOK".equals(department) ? "Phòng Facebook" : "Phòng Freelance",
                    primaryAgent.displayName());
            return header + webLearnReply;
        }

        // 4. Optional internal handoff if user asks PM for a broad multi-angle plan
        String specialistBrief = "";
        if ("fb_pm".equals(primaryAgent.code()) && (lower.contains("kiếm tiền") || lower.contains("phân tích") || lower.contains("hướng đi") || lower.contains("chưa có dự định"))) {
            AgentProfile analyst = REGISTRY.get("fb_analyst");
            specialistBrief = callSingleAgent(tenantId, analyst, text, null, "");
            saveMemory(tenantId, "FACEBOOK", "fb_pm", "HANDOFF", "HANDOFF",
                    "[Phiếu phân tích từ Analyst]: " + truncate(specialistBrief, 900));
        }

        // 5. Call the routed agent with strictly isolated memory
        String reply = callSingleAgent(
                tenantId,
                primaryAgent,
                text,
                "FREELANCE".equals(department) ? topJobsSummary : null,
                specialistBrief
        );

        saveMemory(tenantId, department, primaryAgent.code(), "CONVERSATION", "AGENT", reply);

        String header = String.format("[%s — %s]\n",
                "FACEBOOK".equals(department) ? "Phòng Facebook" : "Phòng Freelance",
                primaryAgent.displayName());
        return header + reply;
    }

    /**
     * Analyzes an image sent by Sếp (e.g., job screenshot, UI mockup, Facebook metrics)
     * using Gemini Vision strictly inside the target department's isolated persona & memory.
     */
    @Transactional
    public String handleImageMessage(String department,
                                     String agentCode,
                                     String caption,
                                     byte[] imageBytes,
                                     String mimeType,
                                     String actor) {
        String dept = "FACEBOOK".equalsIgnoreCase(department) ? "FACEBOOK" : "FREELANCE";
        String code = (agentCode == null || agentCode.isBlank())
                ? ("FACEBOOK".equals(dept) ? "fb_pm" : "roxy_pm")
                : agentCode.trim();
        AgentProfile agent = REGISTRY.getOrDefault(code, REGISTRY.get("roxy_pm"));
        Long tenantId = TenantContext.currentTenantId();

        String promptText = (caption == null || caption.isBlank())
                ? "Sếp vừa gửi hình ảnh này. Em hãy đọc kỹ toàn bộ chữ, thông số, yêu cầu, ngân sách/chỉ số trong ảnh rồi phân tích chi tiết và đề xuất hành động cụ thể trình Sếp."
                : caption.trim();

        String isolatedRules = loadIsolatedMemory(tenantId, dept, agent.code(), "LEARNED_RULE");
        StringBuilder sys = new StringBuilder();
        sys.append(agent.domainInstructions()).append("\n\n");
        sys.append("""
                QUY TẮC BẮT BUỘC:
                - Luôn gọi người dùng là "Sếp" và tự xưng là "em". TUYỆT ĐỐI KHÔNG gọi "bạn" hay xưng "tôi".
                - Đọc chính xác nội dung nhìn thấy trong ảnh, dùng gạch đầu dòng `- `, không dùng `>`, không bịa thông tin không có trong ảnh.
                """).append("\n");
        if (!isolatedRules.isBlank()) {
            sys.append("Quy tắc Sếp đã dặn:\n").append(isolatedRules).append("\n");
        }

        String reply = llmService.chatWithImage(sys.toString(), promptText, imageBytes, mimeType);
        saveMemory(tenantId, dept, agent.code(), "CONVERSATION", "USER", "[ẢNH SẾP GỬI] " + promptText);
        saveMemory(tenantId, dept, agent.code(), "CONVERSATION", "AGENT", reply);
        auditLogService.record(actor, "AGENT_VISION_ANALYZE", agent.code(), dept, "Analyzed image (" + imageBytes.length + " bytes)");

        String header = String.format("[%s — %s]\n",
                "FACEBOOK".equals(dept) ? "Phòng Facebook" : "Phòng Freelance",
                agent.displayName());
        return header + reply;
    }

    private String callSingleAgent(Long tenantId,
                                   AgentProfile agent,
                                   String userMessage,
                                   String freelanceJobsSummary,
                                   String handoffBrief) {
        return callSingleAgent(tenantId, agent, userMessage, freelanceJobsSummary, handoffBrief, "CONVERSATION");
    }

    private String callSingleAgent(Long tenantId,
                                   AgentProfile agent,
                                   String userMessage,
                                   String freelanceJobsSummary,
                                   String handoffBrief,
                                   String historyMemoryType) {
        String isolatedRules = loadIsolatedMemory(tenantId, agent.department(), agent.code(), "LEARNED_RULE");
        String pmCode = "FACEBOOK".equals(agent.department()) ? "fb_pm" : "roxy_pm";
        String deptRules = agent.code().equals(pmCode)
                ? ""
                : loadIsolatedMemory(tenantId, agent.department(), pmCode, "LEARNED_RULE");
        String isolatedHistory = loadIsolatedMemory(tenantId, agent.department(), agent.code(), historyMemoryType);

        StringBuilder sys = new StringBuilder();
        sys.append(agent.domainInstructions()).append("\n\n");
        sys.append("""
                QUY TẮC BẮT BUỘC:
                - Luôn gọi người dùng là "Sếp" và tự xưng là "em" (hoặc tên của em). TUYỆT ĐỐI KHÔNG gọi "bạn" hay xưng "tôi".
                - Trả lời ngắn gọn, sắc bén, dùng gạch đầu dòng `- ` (không dùng `>`), đi thẳng vào vấn đề bằng tiếng Việt.
                - CHỐNG NÓI PHÉT (BẮT BUỘC): TUYỆT ĐỐI KHÔNG được bịa rằng em vừa "quét web", "tải tài liệu", "đọc sách", hay "nạp dữ liệu từ internet" nếu không có URL nguồn thật do hệ thống cung cấp. Khi Sếp muốn em lên mạng học thật, hãy hướng dẫn Sếp gõ `/research <chủ đề>` hoặc `/learn_url <link>`.
                - Chỉ nói trong đúng phạm vi chuyên môn của em; không bịa đặt dữ liệu và không trộn kiến thức từ phòng ban khác.
                """).append("\n");

        if ("FREELANCE".equals(agent.department())) {
            sys.append("Hồ sơ kỹ năng Phòng Freelance:\n").append(skillProfile.toPromptSummary()).append("\n\n");
            if (freelanceJobsSummary != null && !freelanceJobsSummary.isBlank()) {
                sys.append("Top công việc hiện có (vLance/Freelancer):\n").append(freelanceJobsSummary).append("\n\n");
            }
        }

        if (!isolatedRules.isBlank() || !deptRules.isBlank()) {
            sys.append("Quy tắc Sếp đã dặn riêng cho mảng này:\n");
            if (!deptRules.isBlank()) sys.append(deptRules).append("\n");
            if (!isolatedRules.isBlank()) sys.append(isolatedRules).append("\n");
            sys.append("\n");
        }

        if (handoffBrief != null && !handoffBrief.isBlank()) {
            sys.append("Báo cáo tóm tắt từ nhân viên chuyên môn gửi lên cho em tổng hợp trình Sếp:\n")
                    .append(handoffBrief).append("\n\n");
        }

        if (!isolatedHistory.isBlank()) {
            sys.append("Lịch sử trao đổi gần nhất (riêng của em, đã cô lập):\n").append(isolatedHistory).append("\n");
        }

        return llmService.chat(sys.toString(), userMessage);
    }

    private String detectDepartment(String lower) {
        String[] fbSignals = {
                "facebook", "fb ", " fb", "fanpage", "page ", "group ", "reels", "reel ",
                "hana", "affiliate", "kiếm tiền trên mạng", "kiếm tiền online", "kiếm tiền facebook",
                "tương tác", "viral", "seeding", "traffic", "bán hàng facebook", "quảng cáo facebook", "chạy ads"
        };
        for (String sig : fbSignals) {
            if (lower.contains(sig)) {
                return "FACEBOOK";
            }
        }
        return "FREELANCE";
    }

    private AgentProfile detectSpecialist(String department, String lower) {
        if ("FACEBOOK".equals(department)) {
            if (lower.contains("analyst") || lower.contains("kiếm tiền") || lower.contains("ngách")
                    || lower.contains("mô hình") || lower.contains("affiliate") || lower.contains("phân tích")) {
                return REGISTRY.get("fb_analyst");
            }
            if (lower.contains("content") || lower.contains("kịch bản") || lower.contains("nội dung")
                    || lower.contains("viết bài") || lower.contains("reel") || lower.contains("post")) {
                return REGISTRY.get("fb_content");
            }
            if (lower.contains("growth") || lower.contains("tăng trưởng") || lower.contains("traffic")
                    || lower.contains("thuật toán") || lower.contains("bóp tương tác")
                    || lower.contains("chính sách") || lower.contains("khóa page")) {
                return REGISTRY.get("fb_growth");
            }
            return REGISTRY.get("fb_pm");
        }

        // Department FREELANCE
        if (lower.contains("scout") || lower.contains("nên nhận") || lower.contains("kèo")
                || lower.contains("chấm điểm")) {
            return REGISTRY.get("fl_scout");
        }
        if (lower.contains("writer") || lower.contains("chào giá") || lower.contains("proposal")
                || lower.contains("báo giá") || lower.contains("khách nhắn") || lower.contains("trả lời khách")
                || lower.contains("đàm phán") || lower.contains("bỏ >")) {
            return REGISTRY.get("fl_writer");
        }
        if (lower.contains("qa") || lower.contains("kiểm thử") || lower.contains("test") || lower.contains("nghiệm thu")) {
            return REGISTRY.get("fl_qa");
        }
        if (lower.contains("dev") || lower.contains("code") || lower.contains("kiến trúc") || lower.contains("api")
                || lower.contains("spring") || lower.contains("database") || lower.contains("mysql")
                || lower.contains("docker") || lower.contains("excel") || lower.contains("nhập dữ liệu")
                || lower.contains("script")) {
            return REGISTRY.get("fl_dev");
        }
        return REGISTRY.get("roxy_pm");
    }

    private String loadIsolatedMemory(Long tenantId, String department, String agentCode, String memoryType) {
        List<AgentMemoryEntity> rows = memoryRepository
                .findTop12ByTenantIdAndDepartmentAndAgentCodeAndMemoryTypeOrderByCreatedAtDesc(
                        tenantId, department, agentCode, memoryType);
        if (rows.isEmpty()) return "";
        List<AgentMemoryEntity> chronological = new ArrayList<>(rows);
        Collections.reverse(chronological);
        StringBuilder sb = new StringBuilder();
        for (AgentMemoryEntity r : chronological) {
            sb.append(r.getSender()).append(": ").append(truncate(r.getContent(), 500)).append("\n");
        }
        return sb.toString().trim();
    }

    private void saveMemory(Long tenantId, String department, String agentCode, String memoryType, String sender, String content) {
        AgentMemoryEntity e = new AgentMemoryEntity();
        e.setTenantId(tenantId == null ? 1L : tenantId);
        e.setDepartment(department);
        e.setAgentCode(agentCode);
        e.setMemoryType(memoryType);
        e.setSender(sender);
        e.setContent(LogMasker.mask(content == null ? "" : content));
        memoryRepository.save(e);
    }

    private String tryHandleWebLearning(String department, AgentProfile agent, String text, String lower, String actor) {
        if (webLearningService == null) return null;
        if (lower.startsWith("/learn_url ")) {
            return webLearningService.learnFromUrl(department, agent.code(), agent.displayName(),
                    text.substring(11).trim(), actor);
        }
        if (lower.startsWith("/research ")) {
            return webLearningService.learnFromTopic(department, agent.code(), agent.displayName(),
                    text.substring(10).trim(), actor);
        }
        // Natural URL learning: message contains an http(s) link + learning verb
        java.util.regex.Matcher urlMatcher = java.util.regex.Pattern.compile("https?://\\S+").matcher(text);
        if (urlMatcher.find() && (lower.contains("học") || lower.contains("đọc") || lower.contains("quét") || lower.contains("nghiên cứu"))) {
            return webLearningService.learnFromUrl(department, agent.code(), agent.displayName(),
                    urlMatcher.group(), actor);
        }
        // Natural browser study trigger (opens visible Chrome if run-study.ps1 is running)
        boolean wantsBrowserScroll = (lower.contains("mở trình duyệt") || lower.contains("lướt web")
                || lower.contains("lướt chrome") || lower.contains("mở chrome"))
                && (lower.contains("học") || lower.contains("đọc") || lower.contains("tìm") || lower.contains("xem"));
        if (wantsBrowserScroll) {
            boolean queued = webLearningService.queueStudyBrowserTask(department, agent.code(), text, actor);
            if (queued) {
                return "Dạ Sếp, em đã tự kích hoạt Trình duyệt tự học để mở Chrome lướt đọc về: \"" + text
                        + "\". Đọc xong em sẽ tóm tắt kèm link nguồn thật báo cáo Sếp ngay ạ!";
            }
        }
        // Natural web research trigger (zero slash commands needed!)
        boolean wantsLiveSearch = lower.contains("lên mạng") || lower.contains("tìm trên mạng")
                || lower.contains("quét mạng") || lower.contains("search google")
                || lower.contains("tìm hiểu trên web") || lower.contains("tìm tài liệu")
                || lower.contains("quét tài liệu") || lower.contains("tự học")
                || lower.startsWith("học về ") || lower.contains("đi học về ")
                || lower.contains("học thêm về ") || lower.contains("nghiên cứu về ");
        if (wantsLiveSearch) {
            return webLearningService.learnFromTopic(department, agent.code(), agent.displayName(), text, actor);
        }
        return null;
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
