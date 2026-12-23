package com.copilot.vlance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "scan_logs")
public class ScanLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "collector_used", length = 64)
    private String collectorUsed;

    @Column(name = "fetched_count", nullable = false)
    private int fetchedCount;

    @Column(name = "skipped_duplicate_count", nullable = false)
    private int skippedDuplicateCount;

    @Column(name = "filtered_out_count", nullable = false)
    private int filteredOutCount;

    @Column(name = "new_count", nullable = false)
    private int newCount;

    @Column(name = "passed_rule_count", nullable = false)
    private int passedRuleCount;

    @Column(name = "notified_count", nullable = false)
    private int notifiedCount;

    @Column(name = "dry_run", nullable = false)
    private boolean dryRun = false;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }

    public String getCollectorUsed() {
        return collectorUsed;
    }

    public void setCollectorUsed(String collectorUsed) {
        this.collectorUsed = collectorUsed;
    }

    public int getFetchedCount() {
        return fetchedCount;
    }

    public void setFetchedCount(int fetchedCount) {
        this.fetchedCount = fetchedCount;
    }

    public int getSkippedDuplicateCount() {
        return skippedDuplicateCount;
    }

    public void setSkippedDuplicateCount(int skippedDuplicateCount) {
        this.skippedDuplicateCount = skippedDuplicateCount;
    }

    public int getFilteredOutCount() {
        return filteredOutCount;
    }

    public void setFilteredOutCount(int filteredOutCount) {
        this.filteredOutCount = filteredOutCount;
    }

    public boolean isDryRun() {
        return dryRun;
    }

    public void setDryRun(boolean dryRun) {
        this.dryRun = dryRun;
    }

    public int getNewCount() {
        return newCount;
    }

    public void setNewCount(int newCount) {
        this.newCount = newCount;
    }

    public int getPassedRuleCount() {
        return passedRuleCount;
    }

    public void setPassedRuleCount(int passedRuleCount) {
        this.passedRuleCount = passedRuleCount;
    }

    public int getNotifiedCount() {
        return notifiedCount;
    }

    public void setNotifiedCount(int notifiedCount) {
        this.notifiedCount = notifiedCount;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
}
