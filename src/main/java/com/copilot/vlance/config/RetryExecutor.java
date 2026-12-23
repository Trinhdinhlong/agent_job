package com.copilot.vlance.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;

import java.util.function.Supplier;

/**
 * Exponential backoff retry helper (max 2 retries) for transient network errors,
 * HTTP 429 rate-limits, and HTTP 5xx responses from LLM / Telegram APIs.
 */
@Component
public class RetryExecutor {

    private static final Logger log = LoggerFactory.getLogger(RetryExecutor.class);

    public static final int MAX_RETRIES = 2;
    public static final long INITIAL_BACKOFF_MS = 500L;

    public <T> T executeWithRetry(String operationName, Supplier<T> supplier) {
        return executeWithRetry(operationName, MAX_RETRIES, INITIAL_BACKOFF_MS, supplier);
    }

    public <T> T executeWithRetry(String operationName, int maxRetries, long initialBackoffMs, Supplier<T> supplier) {
        int attempt = 0;
        while (true) {
            try {
                return supplier.get();
            } catch (RuntimeException ex) {
                if (attempt >= maxRetries || !isRetryable(ex)) {
                    throw ex;
                }
                attempt++;
                long backoffMs = initialBackoffMs * (1L << (attempt - 1));
                log.warn("[Retry] {} failed (attempt {}/{}): {}. Retrying in {} ms...",
                        operationName, attempt, maxRetries, ex.getMessage(), backoffMs);
                sleepQuietly(backoffMs);
            }
        }
    }

    private boolean isRetryable(Throwable ex) {
        if (ex instanceof ResourceAccessException) {
            return true;
        }
        if (ex instanceof HttpStatusCodeException httpEx) {
            int status = httpEx.getStatusCode().value();
            return status == 429 || status >= 500;
        }
        Throwable cause = ex.getCause();
        return cause != null && cause != ex && isRetryable(cause);
    }

    private void sleepQuietly(long millis) {
        if (millis <= 0) return;
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
