package com.copilot.vlance.bot;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Builds Telegram inline keyboards for Human-in-the-Loop job triage:
 * - [Đã copy & Gửi]      -> APPLIED:<jobId>
 * - [Bỏ qua - Giá thấp]  -> REJECT_PRICE_LOW:<jobId>  (user_feedback = "PRICE_LOW")
 * - [Bỏ qua - Sai tech]  -> REJECT_WRONG_TECH:<jobId> (user_feedback = "WRONG_TECH")
 */
@Component
public class InlineKeyboardFactory {

    public static final String ACTION_APPLIED = "APPLIED";
    public static final String ACTION_REJECT_PRICE_LOW = "REJECT_PRICE_LOW";
    public static final String ACTION_REJECT_WRONG_TECH = "REJECT_WRONG_TECH";

    public List<List<Map<String, String>>> createJobActionKeyboard(Long jobId) {
        return List.of(
                List.of(
                        Map.of("text", "✅ Đã copy & Gửi", "callback_data", ACTION_APPLIED + ":" + jobId)
                ),
                List.of(
                        Map.of("text", "💸 Bỏ qua - Giá thấp", "callback_data", ACTION_REJECT_PRICE_LOW + ":" + jobId),
                        Map.of("text", "🚫 Bỏ qua - Sai tech", "callback_data", ACTION_REJECT_WRONG_TECH + ":" + jobId)
                )
        );
    }
}
