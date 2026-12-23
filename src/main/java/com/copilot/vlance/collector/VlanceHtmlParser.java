package com.copilot.vlance.collector;

import com.copilot.vlance.domain.JobSource;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class VlanceHtmlParser {

    private static final Pattern NUMBER_PATTERN = Pattern.compile("(\\d+(?:[.,]\\d+)*)");
    private static final Pattern JOB_ID_IN_URL = Pattern.compile("-(\\d+)(?:\\.html)?(?:\\?.*)?$");

    public List<ScrapedJob> parseListingPage(String html, String baseUrl) {
        Document doc = Jsoup.parse(html, baseUrl);
        List<ScrapedJob> results = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();

        Elements jobBlocks = doc.select("div.block-job, div.job-item, article.job-item, div.fr-info, li.job-item");
        if (jobBlocks.isEmpty()) {
            Elements anchors = doc.select("a[href*=/viec-lam-], a[href*=/du-an-]");
            for (Element anchor : anchors) {
                String href = anchor.absUrl("href");
                String title = anchor.text().trim();
                if (href.isBlank() || title.length() < 8 || !seenUrls.add(href)) {
                    continue;
                }
                results.add(new ScrapedJob(
                        JobSource.VLANCE,
                        extractExternalId(href),
                        href,
                        title,
                        "",
                        "VND",
                        "Thỏa thuận",
                        null,
                        "vi",
                        List.of()
                ));
            }
            return results;
        }

        for (Element block : jobBlocks) {
            Element titleLink = block.selectFirst("h2 a, h3 a, a.job-title, a[href*=/viec-lam-], a[href*=/du-an-]");
            if (titleLink == null) {
                continue;
            }
            String url = titleLink.absUrl("href");
            if (url.isBlank()) {
                url = normalizeUrl(baseUrl, titleLink.attr("href"));
            }
            String title = titleLink.text().trim();
            if (url.isBlank() || title.isBlank() || !seenUrls.add(url)) {
                continue;
            }

            String description = firstText(block, "div.job-description, p.description, div.description, p.job-desc, div.body-content");
            String budgetRaw = firstText(block, "span.budget, div.budget, span.price, div.job-budget, span.salary");

            List<String> skills = new ArrayList<>();
            for (Element skillEl : block.select("a.skill-tag, span.skill-tag, a.tag, span.tag, ul.skills li")) {
                String skill = skillEl.text().trim();
                if (!skill.isBlank() && !skills.contains(skill)) {
                    skills.add(skill);
                }
            }

            ParsedBudget budget = parseBudget(budgetRaw, "VND");

            results.add(new ScrapedJob(
                    JobSource.VLANCE,
                    extractExternalId(url),
                    url,
                    title,
                    description,
                    budget.currency(),
                    budgetRaw.isBlank() ? "Thỏa thuận" : budgetRaw,
                    budget.minAmount(),
                    "vi",
                    skills
            ));
        }
        return results;
    }

    public ScrapedJob enrichFromDetailPage(ScrapedJob baseJob, String detailHtml) {
        Document doc = Jsoup.parse(detailHtml, baseJob.url());
        String fullDescription = firstText(doc,
                "div.description-content, div.job-detail-description, div.block-description, div#job-description, article.job-description");
        String budgetRaw = firstText(doc, "div.job-budget, span.budget-value, div.budget");

        List<String> skills = new ArrayList<>();
        for (Element skillEl : doc.select("div.skill-list a, a.skill-tag, span.skill-tag, ul.skills li")) {
            String skill = skillEl.text().trim();
            if (!skill.isBlank() && !skills.contains(skill)) {
                skills.add(skill);
            }
        }

        ParsedBudget budget = parseBudget(budgetRaw, baseJob.currency());
        return baseJob.withEnrichedDetail(
                fullDescription,
                skills,
                budgetRaw,
                budget.minAmount(),
                budget.currency()
        );
    }

    public ParsedBudget parseBudget(String raw, String defaultCurrency) {
        if (raw == null || raw.isBlank()) {
            return new ParsedBudget(defaultCurrency, null, null);
        }
        String normalized = raw.toLowerCase(Locale.ROOT).trim();
        if (normalized.contains("thỏa thuận") || normalized.contains("thoa thuan") || normalized.contains("negotiable")) {
            return new ParsedBudget(defaultCurrency, null, null);
        }

        String currency;
        if (normalized.contains("$") || normalized.contains("usd")) {
            currency = "USD";
        } else if (normalized.contains("vnd") || normalized.contains("vnđ") || normalized.contains("₫")
                || normalized.contains("triệu") || normalized.contains("trieu")) {
            currency = "VND";
        } else {
            currency = defaultCurrency;
        }
        boolean isMillionUnit = "VND".equals(currency)
                && (normalized.contains("triệu") || normalized.contains("trieu") || normalized.contains("tr"));
        boolean isThousandUnit = "VND".equals(currency) && !isMillionUnit
                && (normalized.contains("nghìn") || normalized.contains("ngàn"));

        List<Long> values = new ArrayList<>();
        Matcher matcher = NUMBER_PATTERN.matcher(normalized);
        while (matcher.find()) {
            Long parsed = parseNumber(matcher.group(1), currency, isMillionUnit, isThousandUnit);
            if (parsed != null && parsed > 0) {
                values.add(parsed);
            }
        }

        if (values.isEmpty()) {
            return new ParsedBudget(currency, null, null);
        }
        if (values.size() == 1) {
            return new ParsedBudget(currency, values.get(0), values.get(0));
        }
        return new ParsedBudget(currency, Math.min(values.get(0), values.get(1)), Math.max(values.get(0), values.get(1)));
    }

    public String extractExternalId(String url) {
        if (url == null || url.isBlank()) {
            return sha256Short("empty");
        }
        Matcher matcher = JOB_ID_IN_URL.matcher(url);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return sha256Short(url);
    }

    private Long parseNumber(String token, String currency, boolean isMillionUnit, boolean isThousandUnit) {
        try {
            if (isMillionUnit) {
                return Math.round(Double.parseDouble(token.replace(',', '.')) * 1_000_000L);
            }
            if (isThousandUnit) {
                return Math.round(Double.parseDouble(token.replace(',', '.')) * 1_000L);
            }
            if ("USD".equals(currency)) {
                String clean = token.replace(",", "");
                return Math.round(Double.parseDouble(clean));
            }
            return Long.parseLong(token.replace(".", "").replace(",", ""));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String firstText(Element root, String cssQuery) {
        Element el = root.selectFirst(cssQuery);
        return el == null ? "" : el.text().trim();
    }

    private String normalizeUrl(String baseUrl, String href) {
        if (href == null || href.isBlank()) {
            return "";
        }
        if (href.startsWith("http://") || href.startsWith("https://")) {
            return href;
        }
        String cleanBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return href.startsWith("/") ? cleanBase + href : cleanBase + "/" + href;
    }

    private String sha256Short(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public record ParsedBudget(String currency, Long minAmount, Long maxAmount) {
    }
}
