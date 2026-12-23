package com.copilot.vlance.filter;

import com.copilot.vlance.config.SkillProfileProperties;
import com.copilot.vlance.domain.JobEntity;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Deterministic hard filter executed BEFORE AI scoring:
 * 1. Normalizes budget to VND (converting USD using usd_to_vnd_rate).
 * 2. Checks blacklisted_keywords from skill-profile.yaml.
 * 3. Checks min_budget_vnd threshold.
 */
@Service
public class RuleBasedFilter {

    private final SkillProfileProperties skillProfile;

    public RuleBasedFilter(SkillProfileProperties skillProfile) {
        this.skillProfile = skillProfile;
    }

    public FilterResult evaluate(JobEntity job) {
        List<String> failures = new ArrayList<>();

        Long normalizedVnd = normalizeBudgetToVnd(job.getBudgetMin(), job.getCurrency());
        job.setBudgetNormalizedVnd(normalizedVnd);

        // 1. Check blacklisted keywords across title, description, skills
        String searchable = buildSearchableText(job);
        List<String> blacklist = skillProfile.getBlacklistedKeywords();
        if (blacklist != null) {
            for (String keyword : blacklist) {
                if (keyword != null && !keyword.isBlank()) {
                    String kw = keyword.toLowerCase(Locale.ROOT).trim();
                    if (searchable.contains(kw)) {
                        failures.add("[BLACKLIST] Chứa từ khóa bị loại trừ: '" + keyword + "'");
                    }
                }
            }
        }

        // 2. Check minimum budget in VND
        if (normalizedVnd == null) {
            if (!skillProfile.isAllowNegotiableBudget()) {
                failures.add("[BUDGET] Không cho phép ngân sách thỏa thuận");
            }
        } else if (normalizedVnd < skillProfile.getMinBudgetVnd()) {
            failures.add(String.format("[BUDGET] Ngân sách quy đổi %,d VNĐ < tối thiểu %,d VNĐ",
                    normalizedVnd, skillProfile.getMinBudgetVnd()));
        }

        return failures.isEmpty() ? FilterResult.ok() : FilterResult.rejected(failures);
    }

    public Long normalizeBudgetToVnd(Long budgetMin, String currency) {
        if (budgetMin == null) {
            return null;
        }
        if (currency != null && "USD".equalsIgnoreCase(currency.trim())) {
            return Math.multiplyExact(budgetMin, skillProfile.getUsdToVndRate());
        }
        return budgetMin;
    }

    private String buildSearchableText(JobEntity job) {
        StringBuilder sb = new StringBuilder();
        if (job.getTitle() != null) sb.append(job.getTitle()).append(' ');
        if (job.getDescription() != null) sb.append(job.getDescription()).append(' ');
        if (job.getSkills() != null) sb.append(job.getSkills());
        return sb.toString().toLowerCase(Locale.ROOT);
    }
}
