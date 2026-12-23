package com.copilot.vlance.config;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Logback PatternLayout & utility that masks sensitive secrets from all console/file logs:
 * - Telegram bot tokens (`123456789:AA...` and `/bot<token>/`)
 * - LLM API keys (`AIza...`, `sk-...`, `key=...`)
 * - Sensitive headers (`Authorization: Bearer/Basic ...`, `Cookie: ...`, `Set-Cookie: ...`, `X-Admin-Key: ...`)
 */
public class LogMasker extends PatternLayout {

    private static final String REDACTED = "***REDACTED***";

    private static final List<MaskRule> RULES = List.of(
            // Telegram Bot API URL path: /bot<token>/
            new MaskRule(Pattern.compile("(?i)(/bot)([^/\\s\"']+)"), "$1" + REDACTED),
            // Raw Telegram Bot Token format: 8-12 digits : 25+ token chars
            new MaskRule(Pattern.compile("\\b\\d{8,12}:[A-Za-z0-9_-]{25,}\\b"), REDACTED),
            // Google Gemini API key (AIza...)
            new MaskRule(Pattern.compile("\\bAIza[0-9A-Za-z\\-_]{20,}\\b"), REDACTED),
            // OpenAI / DeepSeek style API key (sk-...)
            new MaskRule(Pattern.compile("\\bsk-[A-Za-z0-9\\-_]{16,}\\b"), REDACTED),
            // Query parameter key=... or token=... or api_key=...
            new MaskRule(Pattern.compile("(?i)([?&](?:key|api_key|apikey|token|secret)=)([^&\\s\"']+)"), "$1" + REDACTED),
            // Authorization header (Bearer / Basic)
            new MaskRule(Pattern.compile("(?i)(Authorization\\s*[:=]\\s*(?:Bearer|Basic)\\s+)([^\\s,;\"']+)"), "$1" + REDACTED),
            // X-Admin-Key / X-Telegram-Bot-Api-Secret-Token headers
            new MaskRule(Pattern.compile("(?i)((?:X-Admin-Key|X-Telegram-Bot-Api-Secret-Token)\\s*[:=]\\s*)([^\\s,;\"']+)"), "$1" + REDACTED),
            // Cookie / Set-Cookie headers
            new MaskRule(Pattern.compile("(?i)((?:Set-)?Cookie\\s*[:=]\\s*)([^\\r\\n]+)"), "$1" + REDACTED),
            // Key-value config dumps (botToken=..., apiKey=..., password=...)
            new MaskRule(Pattern.compile("(?i)((?:TELEGRAM_BOT_TOKEN|LLM_API_KEY|ADMIN_PASSWORD|ADMIN_API_KEY|botToken|apiKey)\\s*[:=]\\s*)([^\\s,;\"'\\]}]+)"), "$1" + REDACTED)
    );

    @Override
    public String doLayout(ILoggingEvent event) {
        return mask(super.doLayout(event));
    }

    public static String mask(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        String result = input;
        for (MaskRule rule : RULES) {
            result = rule.pattern().matcher(result).replaceAll(rule.replacement());
        }
        // Also mask exact runtime env values if present
        result = maskEnvValue(result, "TELEGRAM_BOT_TOKEN");
        result = maskEnvValue(result, "LLM_API_KEY");
        result = maskEnvValue(result, "ADMIN_PASSWORD");
        result = maskEnvValue(result, "ADMIN_API_KEY");
        return result;
    }

    private static String maskEnvValue(String text, String envName) {
        String val = System.getenv(envName);
        if (val != null && val.length() >= 6 && text.contains(val)) {
            return text.replace(val, REDACTED);
        }
        return text;
    }

    private record MaskRule(Pattern pattern, String replacement) {
    }
}
