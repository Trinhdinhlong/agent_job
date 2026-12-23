package com.copilot.vlance.domain;

import java.math.BigDecimal;

public enum SubscriptionPlan {
    FREE(new BigDecimal("0.25"), 1, 20),
    STARTER(new BigDecimal("1.50"), 2, 100),
    PRO(new BigDecimal("5.00"), 5, 500);

    private final BigDecimal defaultDailyBudgetUsd;
    private final int defaultMaxActiveSources;
    private final int defaultMaxJobsPerDay;

    SubscriptionPlan(BigDecimal defaultDailyBudgetUsd, int defaultMaxActiveSources, int defaultMaxJobsPerDay) {
        this.defaultDailyBudgetUsd = defaultDailyBudgetUsd;
        this.defaultMaxActiveSources = defaultMaxActiveSources;
        this.defaultMaxJobsPerDay = defaultMaxJobsPerDay;
    }

    public BigDecimal getDefaultDailyBudgetUsd() {
        return defaultDailyBudgetUsd;
    }

    public int getDefaultMaxActiveSources() {
        return defaultMaxActiveSources;
    }

    public int getDefaultMaxJobsPerDay() {
        return defaultMaxJobsPerDay;
    }
}
