package com.copilot.vlance.config;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Lock-free thread-safe hot-reload holder (`AtomicReference`) for the active `skill-profile.yaml` snapshot,
 * including `activeVersionNumber` and `activeSha256`.
 */
@Component
public class SkillProfileHolder {

    private final AtomicReference<Snapshot> activeSnapshot;

    public SkillProfileHolder(SkillProfileProperties properties) {
        this.activeSnapshot = new AtomicReference<>(fromProperties(1, "", properties));
    }

    public Snapshot get() {
        return activeSnapshot.get();
    }

    public int getActiveVersionNumber() {
        return activeSnapshot.get().version();
    }

    public String getActiveSha256() {
        return activeSnapshot.get().sha256();
    }

    public void update(Snapshot newSnapshot) {
        if (newSnapshot != null) {
            activeSnapshot.set(newSnapshot);
        }
    }

    public static Snapshot fromProperties(int version, SkillProfileProperties p) {
        return fromProperties(version, "", p);
    }

    public static Snapshot fromProperties(int version, String sha256, SkillProfileProperties p) {
        return new Snapshot(
                version,
                sha256 == null ? "" : sha256,
                List.copyOf(p.getCoreSkills()),
                List.copyOf(p.getAdjacentSkills()),
                List.copyOf(p.getBlacklistedKeywords()),
                p.getMinBudgetVnd(),
                p.getUsdToVndRate(),
                p.getScoreThresholdNotify(),
                p.getScoreThresholdDraft(),
                p.isAllowNegotiableBudget()
        );
    }

    public static Snapshot fromValidated(int version, String sha256, SkillProfileYamlValidator.ValidatedProfile v) {
        return new Snapshot(
                version,
                sha256 == null ? "" : sha256,
                List.copyOf(v.coreSkills()),
                List.copyOf(v.adjacentSkills()),
                List.copyOf(v.blacklistedKeywords()),
                v.minBudgetVnd(),
                v.usdToVndRate(),
                v.scoreThresholdNotify(),
                v.scoreThresholdDraft(),
                v.allowNegotiableBudget()
        );
    }

    public record Snapshot(
            int version,
            String sha256,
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
