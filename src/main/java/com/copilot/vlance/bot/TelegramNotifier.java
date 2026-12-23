package com.copilot.vlance.bot;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.JobEntity;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class TelegramNotifier {

    private final TelegramApiClient apiClient;
    private final TelegramMessageFormatter formatter;
    private final InlineKeyboardFactory keyboardFactory;
    private final CopilotProperties properties;

    public TelegramNotifier(TelegramApiClient apiClient,
                            TelegramMessageFormatter formatter,
                            InlineKeyboardFactory keyboardFactory,
                            CopilotProperties properties) {
        this.apiClient = apiClient;
        this.formatter = formatter;
        this.keyboardFactory = keyboardFactory;
        this.properties = properties;
    }

    public Optional<Long> notifyJobCandidate(JobEntity job) {
        String chatId = properties.getTelegram().getChatId();
        if (!apiClient.isReady() || chatId == null || chatId.isBlank()) {
            return Optional.empty();
        }
        String html = formatter.formatJobAlert(job);
        return apiClient.sendHtmlMessage(chatId, html, keyboardFactory.createJobActionKeyboard(job.getId()));
    }
}
