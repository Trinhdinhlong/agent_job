-- V6__create_agent_messages.sql
-- Unified conversation log between User and Agent across Web UI and Telegram

CREATE TABLE IF NOT EXISTS agent_messages (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    tenant_id       BIGINT          NOT NULL DEFAULT 1,
    channel         VARCHAR(16)     NOT NULL DEFAULT 'WEB',
    sender          VARCHAR(16)     NOT NULL,
    content         TEXT            NOT NULL,
    related_job_id  BIGINT          NULL,
    created_at      DATETIME(6)     NOT NULL,
    PRIMARY KEY (id),
    KEY idx_agent_msg_tenant_time (tenant_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
