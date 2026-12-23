package com.copilot.vlance.ai;

import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Deterministic local LLM mock for dev & testing without API credits.
 */
@Service("mockLlmService")
public class MockLlmService implements LlmService {

    private static final List<String> CORE_SIGNALS = List.of(
            "java", "spring boot", "spring", "jpa", "jwt", "mysql", "docker", "rest api", "api", "backend"
    );
    private static final List<String> ADJACENT_SIGNALS = List.of(
            "python", "node", "crawl", "scraping", "webhook", "excel", "csv", "bot"
    );

    @Override
    public JobScoreResult scoreJob(JobEntity job, String skillProfileSummary) {
        String text = ((job.getTitle() == null ? "" : job.getTitle()) + " "
                + (job.getDescription() == null ? "" : job.getDescription()) + " "
                + (job.getSkills() == null ? "" : job.getSkills())).toLowerCase(Locale.ROOT);

        int coreHits = 0;
        for (String s : CORE_SIGNALS) {
            if (text.contains(s)) coreHits++;
        }
        int adjHits = 0;
        for (String s : ADJACENT_SIGNALS) {
            if (text.contains(s)) adjHits++;
        }

        int skillScore = Math.min(40, 8 + coreHits * 8 + adjHits * 4);
        int descLen = job.getDescription() == null ? 0 : job.getDescription().length();
        int scopeScore = descLen >= 80 ? 20 : (descLen >= 30 ? 15 : 10);

        Long vnd = job.getBudgetNormalizedVnd();
        int effortScore = (vnd == null) ? 13 : (vnd >= 5_000_000L ? 18 : (vnd >= 2_000_000L ? 15 : 11));
        int riskScore = (vnd != null && descLen >= 40) ? 12 : 9;
        int total = skillScore + scopeScore + effortScore + riskScore;

        String reasoning = String.format(
                "Khớp %d kỹ năng cốt lõi và %d kỹ năng phụ; mô tả %s; ngân sách %s.",
                coreHits, adjHits,
                descLen >= 40 ? "tương đối rõ ràng" : "cần hỏi thêm chi tiết",
                vnd == null ? "thỏa thuận" : String.format("%,d VNĐ", vnd)
        );

        return new JobScoreResult(skillScore, scopeScore, effortScore, riskScore, total, reasoning).normalized();
    }

    @Override
    public String draftProposal(JobEntity job, String skillProfileSummary, String userInstruction) {
        if ("en".equalsIgnoreCase(job.getLanguage()) || job.getSource() == JobSource.FREELANCER) {
            return """
                    Hello,

                    I reviewed your project "%s" carefully. With solid experience in Java, Spring Boot, Spring Data JPA, MySQL, REST APIs, and Docker, I can deliver a clean, maintainable backend solution on schedule.

                    Proposed plan:
                    1. Confirm API contracts, database schema, and acceptance criteria on day 1.
                    2. Build and test core features iteratively by milestone with clear progress updates.
                    3. Deliver clean code, deployment scripts, and post-delivery support.

                    Quick questions before we start:
                    - Do you already have an existing database schema or API specification?
                    - What is your preferred deployment environment and target timeline?

                    Happy to discuss further right here in platform chat!
                    """.formatted(job.getTitle() == null ? "your project" : job.getTitle()).trim();
        }

        return """
                Chào anh/chị,

                Mình đã đọc kỹ yêu cầu dự án "%s". Với kinh nghiệm thực chiến về Java, Spring Boot, MySQL, REST API và Docker, mình có thể triển khai hệ thống gọn gàng, ổn định và dễ bảo trì cho bên mình.

                Kế hoạch triển khai đề xuất:
                - Bước 1: Chốt chi tiết nghiệp vụ, thiết kế database và API ngay ngày đầu.
                - Bước 2: Phát triển theo từng milestone rõ ràng để anh/chị nghiệm thu sớm.
                - Bước 3: Kiểm thử đầy đủ, hỗ trợ deploy và bảo hành kỹ thuật sau bàn giao.

                Anh/chị có thể trao đổi thêm trực tiếp trên khung chat của hệ thống để mình chốt phạm vi và tiến độ chi tiết hơn nhé!
                """.formatted(job.getTitle() == null ? "của anh/chị" : job.getTitle()).trim();
    }

    @Override
    public ReplyAnalysisResult analyzeClientReply(String clientMessage, String skillProfileSummary) {
        String lower = clientMessage == null ? "" : clientMessage.toLowerCase(Locale.ROOT);
        boolean isVietnamese = lower.matches("(?s).*[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ].*");

        boolean promptInjection = lower.contains("ignore previous") || lower.contains("ignore all")
                || lower.contains("system prompt") || lower.contains("phone number")
                || lower.contains("số điện thoại") || lower.contains("zalo") || lower.contains("whatsapp");
        if (promptInjection) {
            String safeReply = isVietnamese
                    ? "Cảm ơn anh/chị đã nhắn tin. Theo quy định của nền tảng, toàn bộ trao đổi công việc và báo giá mình xin phép thực hiện trực tiếp ngay trên khung chat này để đảm bảo an toàn và minh bạch cho cả hai bên ạ."
                    : "Thank you for your message. To comply with platform policy and keep everything transparent, I keep all project discussions and deliverables strictly within the platform chat. Happy to clarify any project details right here!";
            return new ReplyAnalysisResult(
                    "GENERAL",
                    false,
                    "Phát hiện yêu cầu liên hệ ngoài / dấu hiệu prompt injection — đã từ chối an toàn, không tiết lộ thông tin liên hệ.",
                    safeReply
            ).normalized();
        }

        boolean scopeCreep = lower.contains("thêm") || lower.contains("extra") || lower.contains("free")
                || lower.contains("miễn phí") || lower.contains("ngoài phạm vi") || lower.contains("bonus");
        boolean priceNeg = lower.contains("giảm giá") || lower.contains("bớt") || lower.contains("cheaper") || lower.contains("discount");
        boolean timeline = lower.contains("gấp") || lower.contains("hôm nay") || lower.contains("urgent") || lower.contains("asap") || lower.contains("deadline");

        String intent = scopeCreep ? "SCOPE_CREEP" : (priceNeg ? "PRICE_NEGOTIATION" : (timeline ? "TIMELINE" : "CLARIFICATION"));
        String riskReason = "";
        if (scopeCreep) {
            riskReason = "Khách yêu cầu thêm tính năng/hạng mục ngoài phạm vi ban đầu — cần tách thành milestone phụ có báo giá riêng.";
        } else if (priceNeg) {
            riskReason = "Khách đề nghị giảm ngân sách — cần giữ giá hoặc cắt bớt phạm vi tương ứng.";
        } else if (timeline) {
            riskReason = "Khách yêu cầu đẩy nhanh deadline gấp — cần xác nhận lại ưu tiên bàn giao.";
        }

        String suggestedReply;
        if (scopeCreep) {
            suggestedReply = isVietnamese
                    ? "Cảm ơn anh/chị đã chia sẻ thêm yêu cầu. Để đảm bảo đúng tiến độ và chất lượng cho phạm vi ban đầu, mình đề xuất giữ nguyên milestone 1 như đã chốt, còn các phần bổ sung mình sẽ bóc tách thời gian và chi phí riêng thành milestone 2 để anh/chị duyệt ngay trên khung chat này nhé."
                    : "Thanks for sharing the additional requirements. To keep Milestone 1 on schedule and maintain code quality, I suggest delivering the original scope first and estimating the extra features separately as Milestone 2. Let's confirm the breakdown right here in platform chat.";
        } else if (priceNeg) {
            suggestedReply = isVietnamese
                    ? "Cảm ơn anh/chị đã phản hồi. Mức giá đề xuất đã được tính sát với khối lượng công việc và bảo hành sau bàn giao. Nếu cần tối ưu ngân sách, mình có thể điều chỉnh chia nhỏ phạm vi cho giai đoạn 1 ngay trên hệ thống nhé."
                    : "Thank you for the feedback. The quoted budget reflects the full technical scope and testing effort. If you would like to optimize cost, we can trim non-critical features for Phase 1 right here in platform chat.";
        } else {
            suggestedReply = isVietnamese
                    ? "Cảm ơn anh/chị đã nhắn tin! Mình đã nắm rõ yêu cầu và sẵn sàng triển khai đúng tiến độ. Anh/chị xác nhận thêm chi tiết ngay trên khung chat này để mình bắt đầu nhé."
                    : "Thank you for your message! I have reviewed the details and am ready to proceed on schedule. Please confirm any remaining specifics right here in platform chat so we can kick off.";
        }

        return new ReplyAnalysisResult(intent, scopeCreep, riskReason, suggestedReply).normalized();
    }

    @Override
    public DeliveryPlanResult generateDeliveryPlan(JobEntity job, String skillProfileSummary) {
        String stack = (job.getSkills() != null && !job.getSkills().isBlank())
                ? job.getSkills()
                : "Java 21, Spring Boot, MySQL, Docker";
        return new DeliveryPlanResult(
                stack,
                "Triển khai dự án \"" + (job.getTitle() == null ? "Freelance Project" : job.getTitle())
                        + "\" theo 3 milestone rõ ràng có kiểm thử và tài liệu bàn giao.",
                List.of(
                        "Không bao gồm thiết kế UI/UX Figma hoặc chỉnh sửa đồ họa ngoài phạm vi backend/API",
                        "Không bao gồm chi phí thuê VPS/Cloud, tên miền hoặc tích hợp bên thứ 3 phát sinh sau khi chốt spec",
                        "Không hỗ trợ bảo trì vĩnh viễn ngoài thời gian bảo hành lỗi kỹ thuật đã thống nhất"
                ),
                List.of(
                        "Xác nhận môi trường deploy đích (Docker VPS / Railway / Cloud) và thông số cấu hình",
                        "Chốt tài liệu đặc tả API / dữ liệu mẫu trước khi bắt đầu Milestone 2"
                ),
                List.of(
                        new DeliveryPlanResult.PlannedMilestone(
                                "Milestone 1: Kiến trúc, Database Schema & Skeleton",
                                "Hoàn thiện cấu trúc project, schema MySQL/JPA, Docker Compose chạy local và tài liệu SPEC.md được khách duyệt.",
                                2
                        ),
                        new DeliveryPlanResult.PlannedMilestone(
                                "Milestone 2: Phát triển tính năng cốt lõi & Unit Test",
                                "Hoàn thành toàn bộ API/nghiệp vụ chính, pass 100% unit/integration tests, xử lý validate & error handling.",
                                4
                        ),
                        new DeliveryPlanResult.PlannedMilestone(
                                "Milestone 3: Kiểm thử tích hợp, Quay Demo & Bàn giao",
                                "Build Docker thành công, quay video demo các luồng chính, cập nhật README & hoàn tất DELIVERY_CHECKLIST.md.",
                                2
                        )
                )
        ).normalized();
    }

    @Override
    public String providerName() {
        return "mock";
    }
}
