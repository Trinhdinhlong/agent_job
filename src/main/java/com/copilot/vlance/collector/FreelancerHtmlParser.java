package com.copilot.vlance.collector;

import com.copilot.vlance.config.CopilotProperties;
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
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class FreelancerHtmlParser {

    private static final String DEFAULT_CARD_SELECTOR = "div.JobSearchCard-item, div.project-item, article.JobSearchCard-item";
    private static final String DEFAULT_TITLE_SELECTOR = "a.JobSearchCard-primary-heading-link, h2 a, a[href*=/projects/]";
    private static final String DEFAULT_DESC_SELECTOR = "p.JobSearchCard-primary-description, div.JobSearchCard-primary-description, p.description";
    private static final String DEFAULT_BUDGET_SELECTOR = "div.JobSearchCard-secondary-price, span.JobSearchCard-primary-heading-price, span.budget";
    private static final String DEFAULT_SKILL_SELECTOR = "a.JobSearchCard-primary-tagsLink, a.skill-tag, span.tag";

    private static final Pattern VIETNAMESE_DIACRITICS = Pattern.compile("[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]", Pattern.CASE_INSENSITIVE);

    private final VlanceHtmlParser budgetHelper;

    public FreelancerHtmlParser(VlanceHtmlParser budgetHelper) {
        this.budgetHelper = budgetHelper;
    }

    public List<ScrapedJob> parseListingPage(String html, String baseUrl) {
        return parseListingPage(html, baseUrl, null);
    }

    public List<ScrapedJob> parseListingPage(String html, String baseUrl, CopilotProperties.PlatformConfig selectorCfg) {
        Document doc = Jsoup.parse(html, baseUrl);
        List<ScrapedJob> results = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();

        String cardSelector = selectorOrDefault(selectorCfg == null ? null : selectorCfg.getCardSelector(), DEFAULT_CARD_SELECTOR);
        String titleSelector = selectorOrDefault(selectorCfg == null ? null : selectorCfg.getTitleSelector(), DEFAULT_TITLE_SELECTOR);
        String descSelector = selectorOrDefault(selectorCfg == null ? null : selectorCfg.getDescriptionSelector(), DEFAULT_DESC_SELECTOR);
        String budgetSelector = selectorOrDefault(selectorCfg == null ? null : selectorCfg.getBudgetSelector(), DEFAULT_BUDGET_SELECTOR);
        String skillSelector = selectorOrDefault(selectorCfg == null ? null : selectorCfg.getSkillSelector(), DEFAULT_SKILL_SELECTOR);

        Elements cards = doc.select(cardSelector);
        if (cards.isEmpty()) {
            Elements links = doc.select(titleSelector);
            for (Element link : links) {
                String href = link.absUrl("href");
                String title = link.text().trim();
                if (href.isBlank() || title.length() < 8 || !seenUrls.add(href)) {
                    continue;
                }
                results.add(new ScrapedJob(
                        JobSource.FREELANCER,
                        extractExternalId(href),
                        href,
                        title,
                        "",
                        "USD",
                        "Negotiable",
                        null,
                        detectLanguage(title),
                        List.of()
                ));
            }
            return results;
        }

        for (Element card : cards) {
            try {
                Element titleLink = card.selectFirst(titleSelector);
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

                String description = firstText(card, descSelector);
                String budgetRaw = firstText(card, budgetSelector);

                List<String> skills = new ArrayList<>();
                for (Element skillEl : card.select(skillSelector)) {
                    String skill = skillEl.text().trim();
                    if (!skill.isBlank() && !skills.contains(skill)) {
                        skills.add(skill);
                    }
                }

                VlanceHtmlParser.ParsedBudget budget = budgetHelper.parseBudget(budgetRaw, "USD");
                String normalizedCurrency = normalizeCurrency(budget.currency(), budgetRaw);
                String language = detectLanguage(title + " " + description);

                results.add(new ScrapedJob(
                        JobSource.FREELANCER,
                        extractExternalId(url),
                        url,
                        title,
                        description,
                        normalizedCurrency,
                        budgetRaw.isBlank() ? "Negotiable" : budgetRaw,
                        budget.minAmount(),
                        language,
                        skills
                ));
            } catch (Exception ignored) {
                // Skip malformed card without breaking the rest of the page
            }
        }

        return results;
    }

    public String normalizeCurrency(String parsedCurrency, String budgetRaw) {
        if (budgetRaw != null) {
            String lower = budgetRaw.toLowerCase();
            if (lower.contains("vnd") || lower.contains("vnđ") || lower.contains("₫") || lower.contains("triệu")) {
                return "VND";
            }
            if (lower.contains("$") || lower.contains("usd")) {
                return "USD";
            }
        }
        return (parsedCurrency != null && "VND".equalsIgnoreCase(parsedCurrency)) ? "VND" : "USD";
    }

    public String detectLanguage(String text) {
        if (text != null && VIETNAMESE_DIACRITICS.matcher(text).find()) {
            return "vi";
        }
        return "en";
    }

    public static final String EXTERNAL_ID_PREFIX = "freelancer:";

    public String extractExternalId(String url) {
        if (url == null || url.isBlank()) {
            return EXTERNAL_ID_PREFIX + sha256Short("empty");
        }
        String clean = url.split("\\?")[0].replaceAll("/+$", "");
        String[] segments = clean.split("/");
        if (segments.length > 0) {
            String last = segments[segments.length - 1].trim();
            if (!last.isBlank()) {
                String sanitized = last.replaceAll("[^a-zA-Z0-9._-]", "-");
                if (sanitized.length() > 80) {
                    sanitized = sanitized.substring(0, 63) + "-" + sha256Short(url);
                }
                return sanitized.startsWith(EXTERNAL_ID_PREFIX)
                        ? sanitized
                        : EXTERNAL_ID_PREFIX + sanitized;
            }
        }
        return EXTERNAL_ID_PREFIX + sha256Short(url);
    }

    private String selectorOrDefault(String configured, String fallback) {
        return (configured != null && !configured.isBlank()) ? configured : fallback;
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
}
