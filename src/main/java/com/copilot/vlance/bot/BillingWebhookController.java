package com.copilot.vlance.bot;

import com.copilot.vlance.service.BillingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Payment webhook receiver (VietQR / SePay / LemonSqueezy) with HMAC-SHA256 signature verification
 * and strict idempotency via `idempotency_key`.
 */
@RestController
@RequestMapping("/api/billing")
public class BillingWebhookController {

    private final BillingService billingService;
    private final ObjectMapper objectMapper;

    public BillingWebhookController(BillingService billingService, ObjectMapper objectMapper) {
        this.billingService = billingService;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/webhook")
    public ResponseEntity<?> onPaymentWebhook(
            @RequestHeader(value = "X-Billing-Signature", required = false) String signature,
            @RequestBody String rawBody) {

        if (!billingService.verifySignature(rawBody, signature)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Invalid billing webhook signature"));
        }

        try {
            BillingService.PaymentWebhookPayload payload = objectMapper.readValue(
                    rawBody, BillingService.PaymentWebhookPayload.class);
            if (payload.tenantId() == null || payload.idempotencyKey() == null || payload.idempotencyKey().isBlank()
                    || payload.plan() == null || payload.provider() == null || payload.amount() == null) {
                return ResponseEntity.badRequest().body(Map.of("error", "Missing required payment fields"));
            }
            BillingService.PaymentWebhookResult result = billingService.processVerifiedPayment(payload);
            return ResponseEntity.ok(result);
        } catch (Exception ex) {
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid webhook payload: " + ex.getMessage()));
        }
    }
}
