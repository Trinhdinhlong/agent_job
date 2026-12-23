package com.copilot.vlance.config;

import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Safe YAML validator for `skill-profile.yaml` using SnakeYAML SafeConstructor
 * (blocks arbitrary Java class deserialization).
 *
 * Required rules:
 * - core_skills / core-skills: non-empty list of non-blank strings
 * - min_budget_vnd / min-budget-vnd: number >= 0
 * - score_threshold_notify / score-threshold-notify: integer in [0, 100]
 * - score_threshold_draft / score-threshold-draft: integer in [0, 100] and >= score_threshold_notify
 */
@Component
public class SkillProfileYamlValidator {

    public ValidatedProfile validate(String yamlContent) {
        if (yamlContent == null || yamlContent.isBlank()) {
            throw new ConfigValidationException("YAML content cannot be empty");
        }

        Object parsed;
        try {
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            options.setMaxAliasesForCollections(50);
            Yaml yaml = new Yaml(new SafeConstructor(options));
            parsed = yaml.load(yamlContent);
        } catch (Exception ex) {
            throw new ConfigValidationException("Invalid YAML syntax or unsafe construct: " + ex.getMessage(), ex);
        }

        if (!(parsed instanceof Map<?, ?> root)) {
            throw new ConfigValidationException("YAML root must be a key-value map");
        }

        Object sectionObj = root.containsKey("skill-profile")
                ? root.get("skill-profile")
                : (root.containsKey("skill_profile") ? root.get("skill_profile") : root);
        if (!(sectionObj instanceof Map<?, ?> cfg)) {
            throw new ConfigValidationException("Missing 'skill-profile' section in YAML");
        }

        List<String> coreSkills = parseStringList(firstPresent(cfg, "core_skills", "core-skills"));
        if (coreSkills.isEmpty()) {
            throw new ConfigValidationException("YAML validation failed: 'core_skills' must be a non-empty list");
        }

        List<String> adjacentSkills = parseStringList(firstPresent(cfg, "adjacent_skills", "adjacent-skills"));
        List<String> blacklistedKeywords = parseStringList(firstPresent(cfg, "blacklisted_keywords", "blacklisted-keywords"));

        long minBudgetVnd = requireLong(cfg, "min_budget_vnd", "min-budget-vnd");
        if (minBudgetVnd < 0) {
            throw new ConfigValidationException("YAML validation failed: 'min_budget_vnd' must be >= 0");
        }

        long usdToVndRate = optionalLong(cfg, "usd_to_vnd_rate", "usd-to-vnd-rate", 25500L);
        if (usdToVndRate <= 0) {
            throw new ConfigValidationException("YAML validation failed: 'usd_to_vnd_rate' must be > 0");
        }

        int scoreNotify = requireInt(cfg, "score_threshold_notify", "score-threshold-notify");
        if (scoreNotify < 0 || scoreNotify > 100) {
            throw new ConfigValidationException("YAML validation failed: 'score_threshold_notify' must be between 0 and 100");
        }

        int scoreDraft = requireInt(cfg, "score_threshold_draft", "score-threshold-draft");
        if (scoreDraft < 0 || scoreDraft > 100) {
            throw new ConfigValidationException("YAML validation failed: 'score_threshold_draft' must be between 0 and 100");
        }
        if (scoreDraft < scoreNotify) {
            throw new ConfigValidationException("YAML validation failed: 'score_threshold_draft' (" + scoreDraft
                    + ") must be >= 'score_threshold_notify' (" + scoreNotify + ")");
        }

        Object allowNegObj = firstPresent(cfg, "allow_negotiable_budget", "allow-negotiable-budget");
        boolean allowNegotiable = allowNegObj instanceof Boolean b ? b : true;

        return new ValidatedProfile(
                List.copyOf(coreSkills),
                List.copyOf(adjacentSkills),
                List.copyOf(blacklistedKeywords),
                minBudgetVnd,
                usdToVndRate,
                scoreNotify,
                scoreDraft,
                allowNegotiable
        );
    }

    private Object firstPresent(Map<?, ?> map, String k1, String k2) {
        return map.containsKey(k1) ? map.get(k1) : map.get(k2);
    }

    private List<String> parseStringList(Object obj) {
        List<String> result = new ArrayList<>();
        if (obj instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && !item.toString().isBlank()) {
                    result.add(item.toString().trim());
                }
            }
        }
        return result;
    }

    private long requireLong(Map<?, ?> map, String k1, String k2) {
        Object val = firstPresent(map, k1, k2);
        if (!(val instanceof Number num)) {
            throw new ConfigValidationException("YAML validation failed: '" + k1 + "' must be a number");
        }
        return num.longValue();
    }

    private long optionalLong(Map<?, ?> map, String k1, String k2, long defaultVal) {
        Object val = firstPresent(map, k1, k2);
        if (val == null) {
            return defaultVal;
        }
        if (!(val instanceof Number num)) {
            throw new ConfigValidationException("YAML validation failed: '" + k1 + "' must be a number");
        }
        return num.longValue();
    }

    private int requireInt(Map<?, ?> map, String k1, String k2) {
        Object val = firstPresent(map, k1, k2);
        if (!(val instanceof Number num)) {
            throw new ConfigValidationException("YAML validation failed: '" + k1 + "' must be an integer");
        }
        return num.intValue();
    }

    public record ValidatedProfile(
            List<String> coreSkills,
            List<String> adjacentSkills,
            List<String> blacklistedKeywords,
            long minBudgetVnd,
            long usdToVndRate,
            int scoreThresholdNotify,
            int scoreThresholdDraft,
            boolean allowNegotiableBudget
    ) {
    }
}
