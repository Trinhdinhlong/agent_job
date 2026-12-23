package com.copilot.vlance.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LogMaskerTest {

    @Test
    void masksTelegramTokensApiKeysAndSensitiveHeaders() {
        String telegramToken = "123456789:AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsaw";
        String geminiKey = "AIzaSyD9x8y7z6w5v4u3t2s1r0q9p8o7n6m5";
        String openAiKey = "sk-proj-1234567890abcdef1234567890";

        String logLine = String.join(" | ",
                "POST https://api.telegram.org/bot" + telegramToken + "/sendMessage",
                "rawToken=" + telegramToken,
                "url=https://generativelanguage.googleapis.com/v1beta/models/gemini:generateContent?key=" + geminiKey,
                "openai=" + openAiKey,
                "Authorization: Bearer " + openAiKey,
                "Authorization: Basic YWRtaW46c2VjcmV0",
                "X-Admin-Key: super-admin-key-999",
                "Cookie: JSESSIONID=abc123; auth=xyz789"
        );

        String masked = LogMasker.mask(logLine);

        assertThat(masked)
                .doesNotContain(telegramToken)
                .doesNotContain(geminiKey)
                .doesNotContain(openAiKey)
                .doesNotContain("YWRtaW46c2VjcmV0")
                .doesNotContain("super-admin-key-999")
                .doesNotContain("JSESSIONID=abc123")
                .contains("***REDACTED***");
    }

    @Test
    void leavesNormalOperationalLogsUnchanged() {
        String clean = "[Scanner][VLANCE] fetched=12 / skipped(duplicate)=4 / filtered_out=3 / notified=2";
        assertThat(LogMasker.mask(clean)).isEqualTo(clean);
    }
}
