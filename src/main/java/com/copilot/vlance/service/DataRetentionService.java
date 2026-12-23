package com.copilot.vlance.service;

import com.copilot.vlance.config.ConfigChecksumUtil;
import com.copilot.vlance.domain.AuditLogEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.JobRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * Post-Gate Data Retention & Cold Archive Service (disabled by default via `copilot.retention.enabled=false`).
 *
 * Strict guarantees:
 * 1. `raw_html` / inactive description pruning NEVER touches active jobs
 *    (only terminal inactive statuses: FILTERED_OUT, REJECTED, CANCELLED).
 * 2. `audit_logs` is strictly APPEND-ONLY: cold archives older records to `.jsonl.gz` + `.sha256`
 *    and NEVER executes DELETE or UPDATE on `audit_logs`.
 */
@Service
public class DataRetentionService {

    private static final Logger log = LoggerFactory.getLogger(DataRetentionService.class);
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC);

    private static final Set<JobStatus> PRUNABLE_INACTIVE_STATUSES = EnumSet.of(
            JobStatus.FILTERED_OUT,
            JobStatus.REJECTED,
            JobStatus.CANCELLED
    );

    private final JobRepository jobRepository;
    private final AuditLogRepository auditLogRepository;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    @Value("${copilot.retention.enabled:false}")
    private boolean enabled;

    @Value("${copilot.retention.dry-run:true}")
    private boolean defaultDryRun;

    @Value("${copilot.retention.raw-html-days:14}")
    private int rawHtmlRetentionDays;

    @Value("${copilot.retention.audit-archive-days:90}")
    private int auditArchiveDays;

    private Path rawHtmlDir = Path.of("data", "raw-html");
    private Path archiveDir = Path.of("data", "audit-archives");

    public DataRetentionService(JobRepository jobRepository,
                                AuditLogRepository auditLogRepository,
                                AuditLogService auditLogService,
                                ObjectMapper objectMapper) {
        this.jobRepository = jobRepository;
        this.auditLogRepository = auditLogRepository;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
    }

    public void setRawHtmlDir(Path dir) {
        this.rawHtmlDir = dir;
    }

    public void setArchiveDir(Path dir) {
        this.archiveDir = dir;
    }

    public void setRawHtmlRetentionDays(int days) {
        this.rawHtmlRetentionDays = Math.max(1, days);
    }

    public void setAuditArchiveDays(int days) {
        this.auditArchiveDays = Math.max(1, days);
    }

    @Scheduled(cron = "${copilot.retention.cron:0 30 3 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void scheduledRetention() {
        if (!enabled) {
            return;
        }
        RetentionReport report = runRetention(defaultDryRun, "system-scheduler");
        log.info("[DataRetention] Scheduled run complete: dryRun={}, prunedFiles={}, prunedInactiveJobs={}, archivedAuditRows={}",
                report.dryRun(), report.prunedRawHtmlFiles(), report.prunedInactiveJobDescriptions(), report.archivedAuditRows());
    }

    public RetentionReport runRetention(boolean dryRun, String actor) {
        Instant now = Instant.now();
        Instant rawCutoff = now.minus(Duration.ofDays(Math.max(1, rawHtmlRetentionDays)));
        Instant auditCutoff = now.minus(Duration.ofDays(Math.max(1, auditArchiveDays)));

        int prunedFiles = pruneOldRawHtmlFiles(rawCutoff, dryRun);
        int prunedJobs = pruneOldInactiveJobRawText(rawCutoff, dryRun);
        ArchiveResult archive = archiveOldAuditLogsAppendOnly(auditCutoff, dryRun);

        if (!dryRun) {
            auditLogService.record(
                    actor == null ? "system" : actor,
                    "RETENTION_ARCHIVE_RUN",
                    "SYSTEM",
                    "retention",
                    "prunedFiles=" + prunedFiles + ", prunedInactiveJobs=" + prunedJobs
                            + ", archivedAuditRows=" + archive.rowCount()
                            + ", archiveFile=" + (archive.archivePath() == null ? "none" : archive.archivePath().getFileName())
            );
        }

        return new RetentionReport(
                dryRun,
                rawHtmlRetentionDays,
                auditArchiveDays,
                prunedFiles,
                prunedJobs,
                archive.rowCount(),
                archive.archivePath() == null ? null : archive.archivePath().toString(),
                archive.sha256()
        );
    }

    private int pruneOldRawHtmlFiles(Instant cutoff, boolean dryRun) {
        if (rawHtmlDir == null || !Files.isDirectory(rawHtmlDir)) {
            return 0;
        }
        int count = 0;
        try (var stream = Files.list(rawHtmlDir)) {
            List<Path> files = stream.filter(Files::isRegularFile).toList();
            for (Path file : files) {
                Instant modified = Files.getLastModifiedTime(file).toInstant();
                if (modified.isBefore(cutoff)) {
                    count++;
                    if (!dryRun) {
                        Files.deleteIfExists(file);
                    }
                }
            }
        } catch (IOException ex) {
            log.warn("[DataRetention] Failed scanning rawHtmlDir {}: {}", rawHtmlDir, ex.getMessage());
        }
        return count;
    }

    private int pruneOldInactiveJobRawText(Instant cutoff, boolean dryRun) {
        List<JobEntity> all = jobRepository.findAll();
        int pruned = 0;
        for (JobEntity job : all) {
            if (!PRUNABLE_INACTIVE_STATUSES.contains(job.getStatus())) {
                continue; // Strictly preserve all active / applied / chatting / delivered jobs!
            }
            if (job.getCreatedAt() == null || !job.getCreatedAt().isBefore(cutoff)) {
                continue;
            }
            if (job.getDescription() != null && job.getDescription().length() > 160
                    && !job.getDescription().startsWith("[PRUNED]")) {
                pruned++;
                if (!dryRun) {
                    job.setDescription("[PRUNED] Raw description cleared by retention policy (" + rawHtmlRetentionDays + "d)");
                    jobRepository.save(job);
                }
            }
        }
        return pruned;
    }

    private ArchiveResult archiveOldAuditLogsAppendOnly(Instant cutoff, boolean dryRun) {
        List<AuditLogEntity> candidates = auditLogRepository.findAll().stream()
                .filter(a -> a.getCreatedAt() != null && a.getCreatedAt().isBefore(cutoff))
                .toList();
        if (candidates.isEmpty() || dryRun) {
            return new ArchiveResult(candidates.size(), null, null);
        }

        try {
            Files.createDirectories(archiveDir);
            String stamp = DATE_FMT.format(Instant.now());
            Path gzFile = archiveDir.resolve("audit_logs_archive_" + stamp + ".jsonl.gz");
            Path shaFile = archiveDir.resolve("audit_logs_archive_" + stamp + ".jsonl.gz.sha256");

            StringBuilder ndjson = new StringBuilder();
            for (AuditLogEntity a : candidates) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", a.getId());
                row.put("actor", a.getActor());
                row.put("actorType", a.getActorType());
                row.put("action", a.getAction());
                row.put("targetType", a.getTargetType());
                row.put("targetId", a.getTargetId());
                row.put("beforeHash", a.getBeforeHash());
                row.put("afterHash", a.getAfterHash());
                row.put("beforeJson", a.getBeforeJson());
                row.put("afterJson", a.getAfterJson());
                row.put("createdAt", a.getCreatedAt() == null ? null : a.getCreatedAt().toString());
                ndjson.append(objectMapper.writeValueAsString(row)).append("\n");
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
                gzip.write(ndjson.toString().getBytes(StandardCharsets.UTF_8));
            }
            byte[] gzBytes = baos.toByteArray();
            Files.write(gzFile, gzBytes);

            String sha256 = sha256Bytes(gzBytes);
            Files.writeString(shaFile, sha256 + "  " + gzFile.getFileName() + "\n", StandardCharsets.UTF_8);

            // NEVER DELETE/UPDATE audit_logs — append-only preserved!
            return new ArchiveResult(candidates.size(), gzFile, sha256);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to cold-archive audit_logs: " + ex.getMessage(), ex);
        }
    }

    private String sha256Bytes(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private record ArchiveResult(int rowCount, Path archivePath, String sha256) {
    }

    public record RetentionReport(
            boolean dryRun,
            int rawHtmlRetentionDays,
            int auditArchiveDays,
            int prunedRawHtmlFiles,
            int prunedInactiveJobDescriptions,
            int archivedAuditRows,
            String archiveFilePath,
            String archiveSha256
    ) {
    }
}
