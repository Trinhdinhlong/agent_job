package com.copilot.vlance.service;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.BillingOrderEntity;
import com.copilot.vlance.domain.SubscriptionPlan;
import com.copilot.vlance.domain.TenantSubscriptionEntity;
import com.copilot.vlance.repository.BillingOrderRepository;
import com.copilot.vlance.repository.TenantSubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Billing & Subscription service supporting VietQR/SePay and LemonSqueezy webhooks:
 * - Verifies HMAC-SHA256 webhook signature before processing.
 * - Enforces strict idempotency via UNIQUE `idempotency_key` in `billing_orders`.
 * - Activates/extends `tenant_subscriptions` (+30 days) ONLY once per verified transaction.
 * - Records every subscription change in `audit_logs`.
 */
@Service
public class BillingService {

    private final BillingOrderRepository orderRepository;
    private final TenantSubscriptionRepository subscriptionRepository;
    private final AuditLogService auditLogService;
    private final CopilotProperties properties;

    public BillingService(BillingOrderRepository orderRepository,
                          TenantSubscriptionRepository subscriptionRepository,
                          AuditLogService auditLogService,
                          CopilotProperties properties) {
        this.orderRepository = orderRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.auditLogService = auditLogService;
        this.properties = properties;
    }

    public boolean verifySignature(String rawPayload, String providedSignature) {
        String secret = properties.getBilling().getWebhookSecret();
        if (secret == null || secret.isBlank() || providedSignature == null || providedSignature.isBlank()) {
            return false;
        }
        String expected = computeHmacSha256Hex(rawPayload, secret);
        String cleanProvided = providedSignature.startsWith("sha256=")
                ? providedSignature.substring(7).trim()
                : providedSignature.trim();
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                cleanProvided.toLowerCase().getBytes(StandardCharsets.UTF_8)
        );
    }

    public static String computeHmacSha256Hex(String payload, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal((payload == null ? "" : payload).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(raw);
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC-SHA256 calculation failed", ex);
        }
    }

    @Transactional
    public PaymentWebhookResult processVerifiedPayment(PaymentWebhookPayload payload) {
        // 1. Strict idempotency check
        Optional<BillingOrderEntity> existing = orderRepository.findByIdempotencyKey(payload.idempotencyKey());
        if (existing.isPresent()) {
            TenantSubscriptionEntity sub = subscriptionRepository.findByTenantId(payload.tenantId()).orElse(null);
            return new PaymentWebhookResult(true, existing.get(), sub);
        }

        // 2. Persist PAID order
        Instant now = Instant.now();
        BillingOrderEntity order = new BillingOrderEntity();
        order.setTenantId(payload.tenantId());
        order.setIdempotencyKey(payload.idempotencyKey());
        order.setProvider(payload.provider().toUpperCase());
        order.setPlan(payload.plan());
        order.setAmount(payload.amount());
        order.setCurrency(payload.currency() == null || payload.currency().isBlank() ? "VND" : payload.currency().toUpperCase());
        order.setStatus("PAID");
        order.setExternalTxId(payload.externalTxId());
        order.setPaidAt(now);
        order = orderRepository.save(order);

        // 3. Activate or extend tenant subscription (+30 days)
        TenantSubscriptionEntity sub = subscriptionRepository.findByTenantId(payload.tenantId())
                .orElseGet(() -> {
                    TenantSubscriptionEntity s = new TenantSubscriptionEntity();
                    s.setTenantId(payload.tenantId());
                    return s;
                });
        SubscriptionPlan plan = payload.plan();
        sub.setPlan(plan);
        sub.setDailyLlmBudgetUsd(plan.getDefaultDailyBudgetUsd());
        sub.setMaxActiveSources(plan.getDefaultMaxActiveSources());
        sub.setMaxJobsPerDay(plan.getDefaultMaxJobsPerDay());
        sub.setStatus("ACTIVE");

        Instant baseExpiry = (sub.getExpiresAt() != null && sub.getExpiresAt().isAfter(now)) ? sub.getExpiresAt() : now;
        sub.setExpiresAt(baseExpiry.plus(Duration.ofDays(30)));
        sub = subscriptionRepository.save(sub);

        // 4. Audit log
        if (auditLogService != null) {
            auditLogService.record("billing-" + order.getProvider().toLowerCase(),
                    "SUBSCRIPTION_UPGRADED",
                    "TENANT",
                    String.valueOf(payload.tenantId()),
                    "Plan=" + plan + ", idempotencyKey=" + payload.idempotencyKey()
                            + ", tx=" + payload.externalTxId() + ", expiresAt=" + sub.getExpiresAt());
        }

        return new PaymentWebhookResult(false, order, sub);
    }

    public record PaymentWebhookPayload(
            Long tenantId,
            String idempotencyKey,
            String provider,
            SubscriptionPlan plan,
            BigDecimal amount,
            String currency,
            String externalTxId
    ) {
    }

    public record PaymentWebhookResult(
            boolean duplicate,
            BillingOrderEntity order,
            TenantSubscriptionEntity subscription
    ) {
    }
}
