package com.copilot.vlance.service;

import com.copilot.vlance.domain.AuditLogEntity;
import com.copilot.vlance.domain.JobEntity;
import com.copilot.vlance.domain.JobSource;
import com.copilot.vlance.domain.JobStatus;
import com.copilot.vlance.repository.AuditLogRepository;
import com.copilot.vlance.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:retention_test;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "copilot.telegram.enabled=false",
        "copilot.scheduler-enabled=false",
        "copilot.retention.enabled=false"
})
class DataRetentionServiceTest {

    @Autowired
    private DataRetentionService retentionService;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @TempDir
    Path tempDir;

    private Path rawDir;
    private Path archiveDir;

    @BeforeEach
    void setUp() throws Exception {
        rawDir = tempDir.resolve("raw-html");
        archiveDir = tempDir.resolve("audit-archives");
        Files.createDirectories(rawDir);
        Files.createDirectories(archiveDir);
        retentionService.setRawHtmlDir(rawDir);
        retentionService.setArchiveDir(archiveDir);
        retentionService.setRawHtmlRetentionDays(14);
        retentionService.setAuditArchiveDays(90);

        jobRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM audit_logs");
    }

    @Test
    void dryRunRetention_countsCandidatesWithoutDeletingFilesOrMutatingJobsOrAudit() throws Exception {
        Path oldHtml = rawDir.resolve("old-page.html");
        Files.writeString(oldHtml, "<html>old</html>", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(oldHtml, FileTime.from(Instant.now().minus(Duration.ofDays(30))));

        JobEntity activeOld = seedJob("active-old", JobStatus.IN_PROGRESS, 30);
        JobEntity inactiveOld = seedJob("inactive-old", JobStatus.FILTERED_OUT, 30);
        seedOldAudit(120);

        DataRetentionService.RetentionReport dryReport = retentionService.runRetention(true, "ops-admin");
        assertTrue(dryReport.dryRun());
        assertEquals(1, dryReport.prunedRawHtmlFiles());
        assertEquals(1, dryReport.prunedInactiveJobDescriptions());
        assertEquals(1, dryReport.archivedAuditRows());
        assertNull(dryReport.archiveFilePath());

        // Nothing deleted or modified in dry-run
        assertTrue(Files.exists(oldHtml));
        assertFalse(jobRepository.findById(activeOld.getId()).orElseThrow().getDescription().startsWith("[PRUNED]"));
        assertFalse(jobRepository.findById(inactiveOld.getId()).orElseThrow().getDescription().startsWith("[PRUNED]"));
        assertEquals(1, auditLogRepository.findAll().size());
    }

    @Test
    void liveRetention_prunesOnlyExpiredInactiveAndArchivesAuditAppendOnlyWithChecksum() throws Exception {
        Path oldHtml = rawDir.resolve("expired.html");
        Path freshHtml = rawDir.resolve("fresh.html");
        Files.writeString(oldHtml, "<html>expired</html>", StandardCharsets.UTF_8);
        Files.writeString(freshHtml, "<html>fresh</html>", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(oldHtml, FileTime.from(Instant.now().minus(Duration.ofDays(25))));

        JobEntity activeOld = seedJob("active-job", JobStatus.APPLIED, 45);
        JobEntity inactiveOld = seedJob("rejected-job", JobStatus.REJECTED, 45);
        AuditLogEntity oldAudit = seedOldAudit(120);

        DataRetentionService.RetentionReport report = retentionService.runRetention(false, "ops-admin");
        assertFalse(report.dryRun());
        assertEquals(1, report.prunedRawHtmlFiles());
        assertEquals(1, report.prunedInactiveJobDescriptions());
        assertEquals(1, report.archivedAuditRows());
        assertNotNull(report.archiveFilePath());
        assertNotNull(report.archiveSha256());

        // Old raw HTML removed, fresh raw HTML kept
        assertFalse(Files.exists(oldHtml));
        assertTrue(Files.exists(freshHtml));

        // Active job untouched, old inactive job description pruned
        assertFalse(jobRepository.findById(activeOld.getId()).orElseThrow().getDescription().startsWith("[PRUNED]"));
        assertTrue(jobRepository.findById(inactiveOld.getId()).orElseThrow().getDescription().startsWith("[PRUNED]"));

        // Cold archive + .sha256 exist and audit_logs rows are 100% preserved (append-only!)
        Path gzPath = Path.of(report.archiveFilePath());
        Path shaPath = Path.of(report.archiveFilePath() + ".sha256");
        assertTrue(Files.exists(gzPath));
        assertTrue(Files.exists(shaPath));
        assertTrue(Files.readString(shaPath, StandardCharsets.UTF_8).startsWith(report.archiveSha256()));
        assertTrue(auditLogRepository.findById(oldAudit.getId()).isPresent(), "audit_logs MUST remain append-only (never deleted)");
        assertEquals(2, auditLogRepository.findAll().size()); // oldAudit + RETENTION_ARCHIVE_RUN
    }

    private JobEntity seedJob(String extId, JobStatus status, int ageDays) {
        JobEntity job = new JobEntity();
        job.setSource(JobSource.VLANCE);
        job.setExternalId(extId);
        job.setTitle("Job " + extId);
        job.setUrl("https://www.vlance.vn/" + extId);
        job.setDescription("X".repeat(250));
        job.setStatus(status);
        job = jobRepository.save(job);
        jdbcTemplate.update("UPDATE jobs SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(ageDays))), job.getId());
        return jobRepository.findById(job.getId()).orElseThrow();
    }

    private AuditLogEntity seedOldAudit(int ageDays) {
        AuditLogEntity saved = auditLogService.record("admin", "POLICY_APPROVE", "CONFIG_VERSION", "1", "Old audit");
        jdbcTemplate.update("UPDATE audit_logs SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(ageDays))), saved.getId());
        return auditLogRepository.findById(saved.getId()).orElseThrow();
    }
}
