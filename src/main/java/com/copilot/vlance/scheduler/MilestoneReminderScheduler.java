package com.copilot.vlance.scheduler;

import com.copilot.vlance.bot.TelegramApiClient;
import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.JobMilestoneEntity;
import com.copilot.vlance.domain.MilestoneStatus;
import com.copilot.vlance.repository.JobMilestoneRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Daily 09:00 AM reminder checking active milestones:
 * - Due within 48 hours (or overdue)
 * - OR elapsed time >= 50% of total duration while status is still TODO
 */
@Component
public class MilestoneReminderScheduler {

    private static final Logger log = LoggerFactory.getLogger(MilestoneReminderScheduler.class);

    private final JobMilestoneRepository milestoneRepository;
    private final TelegramApiClient telegramApiClient;
    private final CopilotProperties properties;

    public MilestoneReminderScheduler(JobMilestoneRepository milestoneRepository,
                                      TelegramApiClient telegramApiClient,
                                      CopilotProperties properties) {
        this.milestoneRepository = milestoneRepository;
        this.telegramApiClient = telegramApiClient;
        this.properties = properties;
    }

    @Scheduled(cron = "${copilot.milestone-reminder-cron:0 0 9 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void scheduledReminder() {
        if (!properties.isSchedulerEnabled()) {
            return;
        }
        checkAndSendReminders();
    }

    public ReminderReport checkAndSendReminders() {
        Instant now = Instant.now();
        List<JobMilestoneEntity> active = milestoneRepository.findByStatusNot(MilestoneStatus.DONE);
        List<MilestoneAlert> alerts = new ArrayList<>();

        for (JobMilestoneEntity m : active) {
            if (m.getDueDate() == null) {
                continue;
            }
            Duration remaining = Duration.between(now, m.getDueDate());
            boolean dueSoon = remaining.toHours() <= 48;

            boolean stalledTodo = false;
            if (m.getStatus() == MilestoneStatus.TODO && m.getCreatedAt() != null) {
                long totalSeconds = Duration.between(m.getCreatedAt(), m.getDueDate()).getSeconds();
                long elapsedSeconds = Duration.between(m.getCreatedAt(), now).getSeconds();
                if (totalSeconds > 0 && (elapsedSeconds * 2L) >= totalSeconds) {
                    stalledTodo = true;
                }
            }

            if (dueSoon || stalledTodo) {
                String reason = remaining.isNegative()
                        ? "QUÁ HẠN " + Math.abs(remaining.toHours()) + " giờ"
                        : (dueSoon ? "Sắp đến hạn (còn " + remaining.toHours() + " giờ)"
                        : "Đã qua >50% thời gian nhưng vẫn đang TODO");
                alerts.add(new MilestoneAlert(
                        m.getId(),
                        m.getJob().getId(),
                        m.getJob().getTitle(),
                        m.getTitle(),
                        m.getStatus().name(),
                        m.getDueDate(),
                        reason
                ));
            }
        }

        boolean telegramSent = false;
        String chatId = properties.getTelegram().getChatId();
        if (!alerts.isEmpty() && telegramApiClient.isReady() && chatId != null && !chatId.isBlank()) {
            StringBuilder sb = new StringBuilder("⏰ <b>CẢNH BÁO TIẾN ĐỘ MILESTONE</b>\n\n");
            for (MilestoneAlert a : alerts) {
                sb.append("• <b>Job #").append(a.jobId()).append("</b> — ").append(a.milestoneTitle())
                        .append(" [<code>").append(a.status()).append("</code>]\n")
                        .append("  ⚠️ ").append(a.reason()).append("\n");
            }
            telegramSent = telegramApiClient.sendHtmlMessage(chatId, sb.toString(), null).isPresent();
        }

        log.info("[MilestoneReminder] Checked {} active milestones -> {} alerts (telegramSent={})",
                active.size(), alerts.size(), telegramSent);
        return new ReminderReport(active.size(), alerts, telegramSent);
    }

    public record MilestoneAlert(
            Long milestoneId,
            Long jobId,
            String jobTitle,
            String milestoneTitle,
            String status,
            Instant dueDate,
            String reason
    ) {
    }

    public record ReminderReport(
            int activeChecked,
            List<MilestoneAlert> alerts,
            boolean telegramSent
    ) {
    }
}
