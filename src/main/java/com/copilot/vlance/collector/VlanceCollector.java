package com.copilot.vlance.collector;

import com.copilot.vlance.config.CopilotProperties;
import com.copilot.vlance.domain.JobSource;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only collector for vLance.vn using Jsoup (SSR primary) + Playwright fallback.
 * Uses AntiBanUtil for User-Agent rotation, randomized delays (1500-5000ms),
 * 10-15s timeouts, and per-page/per-job exception isolation.
 */
@Component
public class VlanceCollector implements PlatformJobCollector {

    private static final Logger log = LoggerFactory.getLogger(VlanceCollector.class);

    private final CopilotProperties properties;
    private final VlanceHtmlParser htmlParser;
    private final PlaywrightVlanceCollector playwrightHelper;
    private final AntiBanUtil antiBan;

    public VlanceCollector(CopilotProperties properties,
                           VlanceHtmlParser htmlParser,
                           PlaywrightVlanceCollector playwrightHelper,
                           AntiBanUtil antiBan) {
        this.properties = properties;
        this.htmlParser = htmlParser;
        this.playwrightHelper = playwrightHelper;
        this.antiBan = antiBan;
    }

    @Override
    public JobSource source() {
        return JobSource.VLANCE;
    }

    @Override
    public boolean isEnabled() {
        return properties.getCollector().getVlance().isEnabled();
    }

    @Override
    public List<ScrapedJob> fetchNewJobs() {
        CopilotProperties.Collector globalCfg = properties.getCollector();
        CopilotProperties.PlatformConfig cfg = globalCfg.getVlance();
        if (!cfg.isEnabled()) {
            return List.of();
        }

        int timeoutMs = antiBan.clampTimeout(globalCfg.getTimeoutMs());
        Map<String, ScrapedJob> collected = new LinkedHashMap<>();

        for (String listUrl : cfg.getListUrls()) {
            try {
                List<ScrapedJob> pageJobs = fetchListingWithFallback(listUrl, cfg.getBaseUrl(), timeoutMs);
                for (ScrapedJob job : pageJobs) {
                    if (collected.size() >= globalCfg.getMaxJobsPerScan()) {
                        break;
                    }
                    collected.putIfAbsent(job.externalId(), job);
                }
            } catch (Exception ex) {
                log.warn("[VlanceCollector] Failed page {} (continuing safely): {}", listUrl, ex.getMessage());
            }
            antiBan.randomDelay(cfg.getMinDelayMs(), cfg.getMaxDelayMs());
        }

        if (!globalCfg.isFetchDetailPages()) {
            return new ArrayList<>(collected.values());
        }

        List<ScrapedJob> enriched = new ArrayList<>();
        for (ScrapedJob job : collected.values()) {
            enriched.add(fetchDetailSafely(job, timeoutMs));
            antiBan.randomDelay(cfg.getMinDelayMs(), cfg.getMaxDelayMs());
        }
        return enriched;
    }

    private List<ScrapedJob> fetchListingWithFallback(String listUrl, String baseUrl, int timeoutMs) {
        try {
            log.info("[VlanceCollector] Jsoup fetching (read-only) {}", listUrl);
            Document doc = Jsoup.connect(listUrl)
                    .userAgent(antiBan.nextUserAgent())
                    .timeout(timeoutMs)
                    .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8")
                    .get();
            List<ScrapedJob> parsed = htmlParser.parseListingPage(doc.outerHtml(), baseUrl);
            if (!parsed.isEmpty()) {
                return parsed;
            }
        } catch (Exception ex) {
            log.warn("[VlanceCollector] Jsoup fetch failed for {}: {}", listUrl, ex.getMessage());
        }

        return playwrightHelper.fetchPageHtml(listUrl, "vi-VN")
                .map(html -> htmlParser.parseListingPage(html, baseUrl))
                .orElse(List.of());
    }

    private ScrapedJob fetchDetailSafely(ScrapedJob job, int timeoutMs) {
        try {
            Document doc = Jsoup.connect(job.url())
                    .userAgent(antiBan.nextUserAgent())
                    .timeout(timeoutMs)
                    .header("Accept-Language", "vi-VN,vi;q=0.9")
                    .get();
            return htmlParser.enrichFromDetailPage(job, doc.outerHtml());
        } catch (Exception ex) {
            log.debug("[VlanceCollector] Skipping detail enrichment for {}: {}", job.url(), ex.getMessage());
            return job;
        }
    }
}
