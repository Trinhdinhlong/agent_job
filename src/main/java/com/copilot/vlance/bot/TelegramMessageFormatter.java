package com.copilot.vlance.bot;

import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.scheduler.PolicyDigestScheduler;
import com.copilot.vlance.service.KpiSummaryService;
import com.copilot.vlance.service.ReplyAssistService;
import org.springframework.stereotype.Component;

import java.text.NumberFormat;
import java.util.Locale;

@Component
public class TelegramMessageFormatter {

    private static final Locale VI_LOCALE = Locale.forLanguageTag("vi-VN");

    public String formatJobAlert(JobEntity job) {
        String badge = scoreBadge(job.getTotalScore());
        String budgetDisplay = formatBudgetCompact(job);
        String scoreDisplay = job.getTotalScore() == null ? "N/A" : job.getTotalScore() + "/100";

        StringBuilder sb = new StringBuilder();
        sb.append(badge).append(" <b>[").append(job.getSource()).append("] ")
                .append(escape(job.getTitle()))
                .append(" | ").append(escape(budgetDisplay))
                .append(" | ").append(scoreDisplay)
                .append("</b>\n");

        sb.append("<i>#").append(job.getId())
                .append(" • Skill ").append(job.getSkillMatchScore()).append("/40")
                .append(" | Scope ").append(job.getScopeClarityScore()).append("/25")
                .append(" | Budget ").append(job.getEffortBudgetScore()).append("/20")
                .append(" | Risk ").append(job.getRiskScore()).append("/15</i>\n");

        if (job.getAiReasoning() != null && !job.getAiReasoning().isBlank()) {
            sb.append("\n🧠 <b>Lý do:</b> ").append(escape(job.getAiReasoning())).append("\n");
        }

        sb.append("🔗 <a href=\"").append(escape(job.getUrl())).append("\">Link gốc (")
                .append(job.getSource()).append(")</a>\n");

        if (job.getProposalDraft() != null && !job.getProposalDraft().isBlank()) {
            if (!job.isGuardrailPassed()) {
                sb.append("\n🔴 <b>CẢNH BÁO ĐỎ (GUARDRAIL FAILED):</b> Bản nháp chứa dấu hiệu thông tin liên hệ ngoài (SĐT/email/link/Zalo/Tele...). <b>KHÔNG copy gửi nguyên văn!</b>\n");
            } else {
                sb.append("\n✍️ <b>Bản nháp chào giá</b> (🛡 Guard: PASS):\n");
            }
            sb.append("<pre>").append(escape(job.getProposalDraft())).append("</pre>\n");
        }

        return sb.toString().trim();
    }

    public String formatReplyAnalysis(ReplyAssistService.GuardedReplyResult result) {
        var a = result.analysis();
        StringBuilder sb = new StringBuilder();
        sb.append(a.isScopeCreep() ? "🚨 <b>CẢNH BÁO SCOPE-CREEP" : "✅ <b>PHÂN TÍCH TIN KHÁCH")
                .append(" | Intent: <code>").append(escape(a.intent())).append("</code></b>");
        if (result.jobId() != null) {
            sb.append(" (Job #").append(result.jobId()).append(")");
        }
        sb.append("\n");

        if (a.riskReason() != null && !a.riskReason().isBlank()) {
            sb.append("⚠️ <b>Rủi ro:</b> ").append(escape(a.riskReason())).append("\n");
        }

        if (!result.guardrailPassed()) {
            sb.append("\n🔴 <b>CẢNH BÁO ĐỎ (GUARDRAIL FAILED):</b> Phát hiện vi phạm ")
                    .append(escape(String.join(", ", result.guardrailViolations())))
                    .append(" — <b>TUYỆT ĐỐI KHÔNG copy gửi nguyên văn!</b>\n");
        } else {
            sb.append("\n💬 <b>Nháp trả lời</b> (🛡 ContactGuard: PASS):\n");
        }
        sb.append("<pre>").append(escape(a.suggestedReply())).append("</pre>");
        return sb.toString();
    }

    public String formatWeeklyDigest(PolicyDigestScheduler.WeeklyDigestReport report) {
        StringBuilder sb = new StringBuilder();
        sb.append("📊 <b>WEEKLY POLICY DIGEST (7 ngày qua)</b>\n\n");
        sb.append("• Tổng job đã quét: <b>").append(report.totalJobsScanned()).append("</b>\n");
        sb.append("• Đạt ngưỡng thông báo (&gt;=55): <b>").append(report.jobsReachedThreshold()).append("</b>\n");
        sb.append("• Đã apply (<code>APPLIED</code>): <b>").append(report.appliedCount()).append("</b>\n");
        sb.append("• Bỏ qua do giá thấp (<code>REJECTED_PRICE_LOW</code>): <b>").append(report.rejectedPriceLowCount()).append("</b>\n");
        sb.append("• Bỏ qua do sai tech (<code>REJECTED_WRONG_TECH</code>): <b>").append(report.rejectedWrongTechCount()).append("</b>\n");
        sb.append("• Mẫu chào giá đã học (<code>EDITED_PROPOSAL</code>): <b>").append(report.editedProposalCount()).append("</b>\n");

        if (!report.suggestedBlacklistKeywords().isEmpty()) {
            sb.append("\n💡 <b>Gợi ý cân nhắc thêm vào <code>blacklisted_keywords</code> (skill-profile.yaml):</b>\n");
            for (var item : report.suggestedBlacklistKeywords()) {
                sb.append("• <code>").append(escape(item.keyword())).append("</code> (xuất hiện ").append(item.count()).append(" lần)\n");
            }
            sb.append("\n<i>Lưu ý: Co-pilot KHÔNG tự sửa file cấu hình — bạn tự quyết định cập nhật vào skill-profile.yaml.</i>");
        } else {
            sb.append("\n✅ Chưa có từ khóa sai tech nào lặp lại đáng chú ý tuần này.");
        }
        return sb.toString();
    }

    public String formatKpiSummary(KpiSummaryService.KpiSummary kpi) {
        var all = kpi.jobsBySource().get("ALL");
        var rej = kpi.rejectBreakdown();
        var guard = kpi.guardrailStats();
        var cost = kpi.llmCost();
        String budgetBadge = cost.circuitBreakerTripped() ? "🔴 PAUSED (Chạm trần)" : "🟢 OK";

        StringBuilder collectors = new StringBuilder();
        kpi.collectorStatus().forEach((src, st) -> collectors.append("• ")
                .append(src).append(": ").append(st.enabled() ? "ON" : "OFF")
                .append(" | 0-job streak: ").append(st.zeroJobStreak())
                .append("\n"));

        return """
                📈 <b>KPI SUMMARY (%d ngày qua)</b>
                • Notified: <b>%d</b> | Applied: <b>%d</b> | Rejected: <b>%d</b> (Giá thấp %d, Sai tech %d)
                • Guardrail blocked: <b>%d</b> | Scope-Creep: <b>%d</b>
                • Precision Proxy: <b>%s</b>
                • Chi phí LLM: <b>$%s</b> (%d calls | TB <b>$%s</b>/job thông báo)

                💰 <b>Daily Budget hôm nay:</b> %s
                • Đã chi: <b>$%s / $%s</b> (%.1f%%) | Mode: <code>%s</code>

                📡 <b>Collectors:</b>
                %s""".formatted(
                kpi.windowDays(),
                all.notified(),
                all.applied(),
                all.rejected(),
                rej.PRICE_LOW(),
                rej.WRONG_TECH(),
                guard.contactGuardBlocks(),
                guard.scopeCreepCount(),
                kpi.precisionProxy().value() == null ? "N/A" : kpi.precisionProxy().value() + "%",
                cost.totalCostUsd().toPlainString(),
                cost.totalCalls(),
                cost.avgCostPerNotifiedJobUsd().toPlainString(),
                budgetBadge,
                cost.spentUsdToday().toPlainString(),
                cost.dailyBudgetUsd().toPlainString(),
                cost.budgetUsedPctToday(),
                kpi.dryRun() ? "DRY-RUN" : "LIVE",
                collectors.toString().trim()
        );
    }

    public String formatVnd(Long amount) {
        if (amount == null) {
            return "Thỏa thuận";
        }
        return NumberFormat.getNumberInstance(VI_LOCALE).format(amount) + " VNĐ";
    }

    public String escape(String text) {
        if (text == null) {
            return "";
        }
        return text
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private String formatBudgetCompact(JobEntity job) {
        String raw = (job.getBudgetRaw() == null || job.getBudgetRaw().isBlank()) ? "Thỏa thuận" : job.getBudgetRaw();
        if ("USD".equalsIgnoreCase(job.getCurrency()) && job.getBudgetNormalizedVnd() != null) {
            return raw + " (~" + formatVnd(job.getBudgetNormalizedVnd()) + ")";
        }
        return raw;
    }

    private String scoreBadge(Integer score) {
        if (score == null) return "⚪";
        if (score >= 75) return "🔥";
        if (score >= 55) return "🟢";
        return "🟡";
    }
}
