package com.copilot.vlance.collector;

import com.copilot.vlance.config.CopilotProperties;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.WaitUntilState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Shared read-only Playwright Java fallback helper for JS-rendered pages.
 * Strictly read-only: only navigates and reads DOM HTML, never interacts with forms/bids.
 */
@Component
public class PlaywrightVlanceCollector {

    private static final Logger log = LoggerFactory.getLogger(PlaywrightVlanceCollector.class);

    private final CopilotProperties properties;

    public PlaywrightVlanceCollector(CopilotProperties properties) {
        this.properties = properties;
    }

    public Optional<String> fetchPageHtml(String url, String locale) {
        if (!properties.getCollector().isPlaywrightFallbackEnabled()) {
            return Optional.empty();
        }
        CopilotProperties.Collector cfg = properties.getCollector();
        try (Playwright playwright = Playwright.create();
             Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
             BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                     .setUserAgent(cfg.getUserAgent())
                     .setLocale(locale));
             Page page = context.newPage()) {

            page.setDefaultTimeout(cfg.getTimeoutMs());
            log.info("[Playwright] Read-only fallback navigation to {}", url);
            page.navigate(url, new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
            return Optional.ofNullable(page.content());
        } catch (Throwable ex) {
            log.warn("[Playwright] Fallback failed for {}: {}", url, ex.getMessage());
            return Optional.empty();
        }
    }
}
