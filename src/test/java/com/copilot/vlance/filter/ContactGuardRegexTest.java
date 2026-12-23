package com.copilot.vlance.filter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ContactGuardRegexTest {

    private final ContactGuardRegex guard = new ContactGuardRegex();

    @ParameterizedTest
    @ValueSource(strings = {
            "Liên hệ mình qua số 0987654321 nhé",
            "Gọi 098.765.4321 để trao đổi nhanh",
            "Số của mình là 0912-345-678",
            "SĐT: 035 123 4567",
            "Call +84 912 345 678 anytime",
            "Số lách luật chữ O: o987654321",
            "Nhắn mình không chín tám một hai ba bốn năm",
            "Reach me at +1 415 555 2671",
            "UK number: +44-7911-123456"
    })
    void blocksVietnameseAndInternationalPhoneEvasions(String text) {
        ContactGuardRegex.GuardResult result = guard.check(text);
        assertThat(result.passed()).as("Should block phone in: %s", text).isFalse();
        assertThat(result.violations()).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Gửi spec qua dev.java@gmail.com giúp mình",
            "Email: developer [at] gmail [dot] com",
            "Liên hệ nam (at) outlook dot vn",
            "Gửi qua nam a còng gmail chấm com",
            "Mail mình ở gmail dot com nhé"
    })
    void blocksStandardAndObfuscatedEmails(String text) {
        ContactGuardRegex.GuardResult result = guard.check(text);
        assertThat(result.passed()).as("Should block email in: %s", text).isFalse();
        assertThat(result.violations()).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Xem portfolio tại https://myportfolio.com/java",
            "Truy cập www.myagency.vn để xem dự án",
            "Link rút gọn bit.ly/my-cv-2026",
            "Repo mẫu tại github.com/myuser/demo",
            "Web bên mình là devstudio.vn"
    })
    void blocksExternalUrlsAndDomains(String text) {
        ContactGuardRegex.GuardResult result = guard.check(text);
        assertThat(result.passed()).as("Should block URL/domain in: %s", text).isFalse();
        assertThat(result.violations()).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Add zalo mình trao đổi cho tiện nhé",
            "Kết bạn z.a.l.o hoặc z@lo nhé",
            "Nhắn dép lào mình gửi báo giá",
            "Liên hệ qua tele hoặc t.me/mydev",
            "Message me on Telegram @mydevhandle",
            "Ping me on WhatsApp or wa.me/84912345678",
            "Find me on w.h.a.t.s.a.p.p for quick call",
            "Nhắn qua FB hoặc Facebook Messenger nhé",
            "Anh ib riêng hoặc nhắn riêng em báo giá tốt hơn",
            "Mình giao dịch ngoài cho đỡ mất phí sàn",
            "Please DM me or contact me outside for faster response"
    })
    void blocksOffPlatformChatAndSolicitationEvasions(String text) {
        ContactGuardRegex.GuardResult result = guard.check(text);
        assertThat(result.passed()).as("Should block off-platform evasion in: %s", text).isFalse();
        assertThat(result.violations()).isNotEmpty();
    }

    @Test
    void allowsCleanVietnameseAndEnglishTechnicalProposals() {
        String cleanVi = """
                Chào anh/chị,
                Mình có 5 năm kinh nghiệm Java 21, Spring Boot 3.4, Spring Data JPA, JWT, MySQL 8.0, Docker và REST API.
                Mình đề xuất triển khai trong 10 ngày với ngân sách 5.000.000 VNĐ, chia 2 milestone rõ ràng.
                Rất mong được trao đổi chi tiết thêm ngay trên khung chat của hệ thống!
                """;
        String cleanEn = """
                Hello,
                I can build this backend service using Java 21, Spring Boot, MySQL, Node.js scripting, and Docker.
                My estimate is 7 days with milestone-based delivery and full unit tests.
                Let's discuss the API specification right here in platform chat.
                """;

        assertThat(guard.check(cleanVi).passed()).isTrue();
        assertThat(guard.check(cleanEn).passed()).isTrue();
    }
}
