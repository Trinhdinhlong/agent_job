package com.copilot.vlance.collector;

import com.copilot.vlance.domain.JobSource;

import java.util.List;

/**
 * Multi-platform read-only job collector adapter.
 * Human-in-the-Loop guarantee: implementations MUST ONLY read public listings/details
 * and NEVER login, submit bids, or send chat messages on any platform.
 */
public interface PlatformJobCollector {

    JobSource source();

    List<ScrapedJob> fetchNewJobs();

    default boolean isEnabled() {
        return true;
    }
}
