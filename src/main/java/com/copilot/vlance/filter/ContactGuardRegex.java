package com.copilot.vlance.filter;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Hard regex guardrail to block ANY off-platform contact information or solicitation
 * (Vietnamese/international phone numbers, emails, external URLs, Zalo/Telegram/WhatsApp/Facebook/ib riêng)
 * including common obfuscation tricks so the user's vLance / Freelancer.com account is never banned.
 */
@Component
public class ContactGuardRegex {

    private static final List<NamedPattern> PATTERNS = List.of(
            // 1. Vietnamese phone numbers (standard, spaced, dotted, hyphenated, O-for-0 obfuscation)
            new NamedPattern("VN_PHONE", Pattern.compile(
                    "(?<!\\d)(?:\\+?84|0)[\\s.\\-_/*()]*[35789](?:[\\s.\\-_/*()]*\\d){8}(?!\\d)")),
            new NamedPattern("VN_PHONE_OBFUSCATED_ZERO", Pattern.compile(
                    "(?<![a-zA-Z0-9])[oO][\\s.\\-_/*()]*[35789](?:[\\s.\\-_/*()]*\\d){8}(?!\\d)")),
            new NamedPattern("VN_PHONE_SPOKEN_DIGITS", Pattern.compile(
                    "(?i)(?:\\b(?:không|khong|linh|một|mot|hai|ba|bốn|bon|tư|tu|năm|nam|lăm|sáu|sau|bảy|bay|tám|tam|chín|chin)\\b[\\s,.-]+){4,}")),

            // 2. International phone numbers (+1 415 555 2671, +44-7911-123456, etc.)
            new NamedPattern("INTL_PHONE", Pattern.compile(
                    "(?<!\\w)\\+\\d{1,3}(?:[\\s.\\-_()]*\\d){7,13}(?!\\d)")),

            // 3. Email addresses (standard & obfuscated: [at], (at), "a còng", [dot], "chấm")
            new NamedPattern("EMAIL_STANDARD", Pattern.compile(
                    "(?i)[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}")),
            new NamedPattern("EMAIL_OBFUSCATED", Pattern.compile(
                    "(?i)[a-z0-9._%+-]+\\s*(?:@|\\[\\s*at\\s*\\]|\\(\\s*at\\s*\\)|\\bat\\b|a\\s*còng|acong)\\s*[a-z0-9.-]+\\s*(?:\\.|\\[\\s*dot\\s*\\]|\\(\\s*dot\\s*\\)|\\bdot\\b|\\bchấm\\b|\\bcham\\b)\\s*(?:com|vn|net|org|io|dev|co|edu|gov)\\b")),
            new NamedPattern("EMAIL_PROVIDER_MENTION", Pattern.compile(
                    "(?i)\\b(?:gmail|yahoo|outlook|hotmail|protonmail)\\s*(?:\\.|\\[\\s*dot\\s*\\]|\\(\\s*dot\\s*\\)|\\bdot\\b|\\bchấm\\b|\\bcham\\b|\\bcom\\b)")),

            // 4. External URLs, shorteners, and bare domains (carefully avoiding .js / .NET tech terms)
            new NamedPattern("EXTERNAL_URL", Pattern.compile(
                    "(?i)(?:https?://|www\\.)\\S+")),
            new NamedPattern("EXTERNAL_SHORTENER_OR_SOCIAL_URL", Pattern.compile(
                    "(?i)\\b(?:bit\\.ly|tinyurl\\.com|t\\.me|wa\\.me|zalo\\.me|fb\\.com|fb\\.me|m\\.me|linktr\\.ee|github\\.com|linkedin\\.com)/\\S*")),
            new NamedPattern("BARE_EXTERNAL_DOMAIN", Pattern.compile(
                    "(?i)\\b[a-z0-9][a-z0-9-]{1,}\\.(?:com|vn|org|io|dev|me|xyz|site|online|tech|info)\\b")),

            // 5. Off-platform chat apps & evasion (Zalo, Telegram, WhatsApp, Facebook, Messenger, Skype, Viber)
            new NamedPattern("ZALO_EVASION", Pattern.compile(
                    "(?i)(?:\\bz[\\s.\\-_@*]*a[\\s.\\-_@*]*l[\\s.\\-_@*]*[o0]\\b|\\bz[\\s.\\-_]*l\\b|\\bdép\\s*lào\\b|\\bdep\\s*lao\\b)")),
            new NamedPattern("TELEGRAM_EVASION", Pattern.compile(
                    "(?i)(?:\\bt[\\s.\\-_]*e[\\s.\\-_]*l[\\s.\\-_]*e(?:g[\\s.\\-_]*r[\\s.\\-_]*a[\\s.\\-_]*m)?\\b|\\bt\\.me\\b)")),
            new NamedPattern("WHATSAPP_EVASION", Pattern.compile(
                    "(?i)(?:\\bw[\\s.\\-_]*h[\\s.\\-_]*a[\\s.\\-_]*t[\\s.\\-_]*s[\\s.\\-_]*a[\\s.\\-_]*p[\\s.\\-_]*p\\b|\\bwa\\.me\\b|\\bw\\.a\\b)")),
            new NamedPattern("FACEBOOK_OR_SOCIAL_EVASION", Pattern.compile(
                    "(?i)(?:\\bf[\\s.\\-_]*a[\\s.\\-_]*c[\\s.\\-_]*e[\\s.\\-_]*b[\\s.\\-_]*o[\\s.\\-_]*o[\\s.\\-_]*k\\b|\\bfb\\b|\\bmessenger\\b|\\bskype\\b|\\bviber\\b|\\bwechat\\b)")),
            new NamedPattern("SOCIAL_HANDLE", Pattern.compile(
                    "(?<!\\w)@[a-zA-Z][a-zA-Z0-9_]{3,}\\b")),

            // 6. Off-platform solicitation phrases (VN & EN)
            new NamedPattern("OFF_PLATFORM_SOLICITATION", Pattern.compile(
                    "(?i)(?:\\bib\\s*riêng\\b|\\binbox\\s*riêng\\b|\\bnhắn\\s*riêng\\b|\\bliên\\s*hệ\\s*ngoài\\b|\\bgiao\\s*dịch\\s*ngoài\\b|\\bchuyển\\s*khoản\\s*trực\\s*tiếp\\b|\\badd\\s*bạn\\b|\\bkết\\s*bạn\\b|\\bdm\\s*me\\b|\\bpm\\s*me\\b|\\bcontact\\s*me\\s*outside\\b|\\boff[-\\s]?platform\\b)"))
    );

    public GuardResult check(String text) {
        if (text == null || text.isBlank()) {
            return GuardResult.ok();
        }
        List<String> violations = new ArrayList<>();
        for (NamedPattern np : PATTERNS) {
            if (np.pattern().matcher(text).find()) {
                violations.add(np.name());
            }
        }
        return violations.isEmpty() ? GuardResult.ok() : GuardResult.blocked(violations);
    }

    public boolean isSafe(String text) {
        return check(text).passed();
    }

    private record NamedPattern(String name, Pattern pattern) {
    }

    public record GuardResult(boolean passed, List<String> violations) {
        public static GuardResult ok() {
            return new GuardResult(true, List.of());
        }

        public static GuardResult blocked(List<String> violations) {
            return new GuardResult(false, List.copyOf(violations));
        }
    }
}
