package com.copilot.vlance.filter;

import java.util.List;

public record FilterResult(
        boolean passed,
        String rejectReason,
        List<String> failedRules
) {
    public static FilterResult ok() {
        return new FilterResult(true, null, List.of());
    }

    public static FilterResult rejected(List<String> reasons) {
        return new FilterResult(false, String.join("; ", reasons), List.copyOf(reasons));
    }
}
