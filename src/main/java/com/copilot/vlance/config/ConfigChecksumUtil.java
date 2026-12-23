package com.copilot.vlance.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Deterministic SHA-256 hex (lowercase, UTF-8, LF-normalized) utility for config integrity checks.
 */
public final class ConfigChecksumUtil {

    private ConfigChecksumUtil() {
    }

    public static String normalizeLineEndings(String content) {
        if (content == null) {
            return "";
        }
        return content.replace("\r\n", "\n").replace("\r", "\n");
    }

    public static String sha256Hex(String content) {
        String normalized = normalizeLineEndings(content);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    public static boolean matches(String content, String expectedSha256) {
        if (expectedSha256 == null || expectedSha256.isBlank()) {
            return false;
        }
        return sha256Hex(content).equalsIgnoreCase(expectedSha256.trim());
    }
}
