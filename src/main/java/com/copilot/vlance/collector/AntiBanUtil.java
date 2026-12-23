package com.copilot.vlance.collector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Anti-ban utilities for polite, read-only scraping:
 * - Randomized human-like delays (default 1500-5000ms)
 * - Rotating pool of common desktop browser User-Agents
 * - Safe timeout clamping (10-15s)
 */
@Component
public class AntiBanUtil {

    private static final Logger log = LoggerFactory.getLogger(AntiBanUtil.class);

    public static final long DEFAULT_MIN_DELAY_MS = 1_500L;
    public static final long DEFAULT_MAX_DELAY_MS = 5_000L;
    public static final int MIN_TIMEOUT_MS = 10_000;
    public static final int MAX_TIMEOUT_MS = 15_000;

    private static final List<String> USER_AGENTS = List.of(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:132.0) Gecko/20100101 Firefox/132.0",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0",
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    );

    private final AtomicInteger rotationIndex = new AtomicInteger(0);

    public long randomDelay() {
        return randomDelay(DEFAULT_MIN_DELAY_MS, DEFAULT_MAX_DELAY_MS);
    }

    public long randomDelay(long minMs, long maxMs) {
        long safeMin = Math.max(0L, minMs);
        long safeMax = Math.max(safeMin, maxMs);
        if (safeMax == 0L) {
            return 0L;
        }
        long delayMs = (safeMin == safeMax) ? safeMin : ThreadLocalRandom.current().nextLong(safeMin, safeMax + 1);
        try {
            log.debug("[AntiBan] Sleeping {} ms", delayMs);
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        return delayMs;
    }

    public String nextUserAgent() {
        int idx = Math.floorMod(rotationIndex.getAndIncrement(), USER_AGENTS.size());
        return USER_AGENTS.get(idx);
    }

    public String randomUserAgent() {
        int idx = ThreadLocalRandom.current().nextInt(USER_AGENTS.size());
        return USER_AGENTS.get(idx);
    }

    public int clampTimeout(int configuredTimeoutMs) {
        if (configuredTimeoutMs < MIN_TIMEOUT_MS) {
            return MIN_TIMEOUT_MS;
        }
        return Math.min(configuredTimeoutMs, MAX_TIMEOUT_MS);
    }

    public List<String> getUserAgents() {
        return USER_AGENTS;
    }
}
