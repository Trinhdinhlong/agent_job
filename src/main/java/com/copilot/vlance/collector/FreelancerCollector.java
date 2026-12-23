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
 * Read-only collector for vn.freelancer.com with configurable URLs/selectors
 * and independent `enabled` flag in application.yml.
 */
@Component
public class FreelancerCollector implements PlatformJobCollector {

    private static final Logger log = LoggerFactory.getLogger(FreelancerCollector.class);

    private final CopilotProperties properties;
    private final FreelancerHtmlParser htmlParser;
    private final PlaywrightVlanceCollector playwrightHelper;
    private final AntiBanUtil antiBan;

    public FreelancerCollector(CopilotProperties properties,
                               FreelancerHtmlParser htmlParser,
                               PlaywrightVlanceCollector playwrightHelper,
                               AntiBanUtil antiBan) {
        this.properties = properties;
        this.htmlParser = htmlParser;
        this.playwrightHelper = playwrightHelper;
        this.antiBan = antiBan;
    }

    @Override
    public JobSource source() {
        return JobSource.FREELANCER;
    }

    @Override
    public boolean isEnabled() {
        return properties.getCollector().getFreelancer().isEnabled();
    }

    @Override
    public List<ScrapedJob> fetchNewJobs() {
        CopilotProperties.Collector globalCfg = properties.getCollector();
        CopilotProperties.PlatformConfig cfg = globalCfg.getFreelancer();
        if (!cfg.isEnabled()) {
            return List.of();
        }

        int timeoutMs = antiBan.clampTimeout(globalCfg.getTimeoutMs());
        Map<String, ScrapedJob> collected = new LinkedHashMap<>();

        for (String listUrl : cfg.getListUrls()) {
            try {
                List<ScrapedJob> pageJobs = fetchListingWithFallback(listUrl, cfg, timeoutMs);
                for (ScrapedJob job : pageJobs) {
                    if (collected.size() >= globalCfg.getMaxJobsPerScan()) {
                        break;
                    }
                    collected.putIfAbsent(job.externalId(), job);
                }
            } catch (Exception ex) {
                log.warn("[FreelancerCollector] Failed page {} (continuing safely): {}", listUrl, ex.getMessage());
            }
            antiBan.randomDelay(cfg.getMinDelayMs(), cfg.getMaxDelayMs());
        }
        return new ArrayList<>(collected.values());
    }

    private List<ScrapedJob> fetchListingWithFallback(String listUrl,
                                                      CopilotProperties.PlatformConfig cfg,
                                                      int timeoutMs) {
        try {
            log.info("[FreelancerCollector] Jsoup fetching (read-only) {}", listUrl);
            Document doc = Jsoup.connect(listUrl)
                    .userAgent(antiBan.nextUserAgent())
                    .timeout(timeoutMs)
                    .header("Accept-Language", "en-US,en;q=0.9,vi;q=0.8")
                    .get();
            List<ScrapedJob> parsed = htmlParser.parseListingPage(doc.outerHtml(), cfg.getBaseUrl(), cfg);
            if (!parsed.isEmpty()) {
                return parsed;
            }
        } catch (Exception ex) {
            log.warn("[FreelancerCollector] Jsoup fetch failed for {}: {}", listUrl, ex.getMessage());
        }

        return playwrightHelper.fetchPageHtml(listUrl, "en-US")
                .map(html -> htmlParser.parseListingPage(html, cfg.getBaseUrl(), cfg))
                .orElse(List.of());
    }
}
