-- V2__create_audit_logs_and_config_versions.sql
-- MySQL 8.x Flyway migration for append-only audit logs and versioned skill-profile.yaml

CREATE TABLE IF NOT EXISTS audit_logs (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    actor           VARCHAR(120)    NOT NULL,
    actor_type      VARCHAR(32)     NOT NULL DEFAULT 'SYSTEM',
    action          VARCHAR(64)     NOT NULL,
    target_type     VARCHAR(64)     NOT NULL DEFAULT 'SYSTEM',
    target_id       VARCHAR(128)    NOT NULL DEFAULT '0',
    before_hash     CHAR(64)        NULL,
    after_hash      CHAR(64)        NULL,
    before_json     TEXT            NULL,
    after_json      TEXT            NULL,
    details         TEXT            NULL,
    request_ip      VARCHAR(64)     NULL,
    user_agent      VARCHAR(255)    NULL,
    created_at      DATETIME(6)     NOT NULL,
    PRIMARY KEY (id),
    KEY idx_audit_target (target_type, target_id, created_at),
    KEY idx_audit_actor_time (actor, created_at),
    KEY idx_audit_action_time (action, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS config_versions (
    id                       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    config_key               VARCHAR(64)     NOT NULL DEFAULT 'skill-profile.yaml',
    version_number           INT UNSIGNED    NOT NULL,
    content_yaml             MEDIUMTEXT      NOT NULL,
    content_sha256           CHAR(64)        NOT NULL,
    blacklisted_keywords_csv TEXT            NULL,
    change_summary           VARCHAR(500)    NOT NULL,
    source_proposal_id       BIGINT UNSIGNED NULL,
    status                   VARCHAR(24)     NOT NULL DEFAULT 'DRAFT',
    rollback_from_id         BIGINT UNSIGNED NULL,
    active_key               VARCHAR(64)     GENERATED ALWAYS AS (IF(status = 'ACTIVE', config_key, NULL)) STORED,
    created_by               VARCHAR(120)    NOT NULL,
    approved_by              VARCHAR(120)    NULL,
    approved_at              DATETIME(6)     NULL,
    created_at               DATETIME(6)     NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_config_version (config_key, version_number),
    UNIQUE KEY uk_single_active_config (active_key),
    KEY idx_config_status (config_key, status),
    CONSTRAINT fk_config_rollback_from
        FOREIGN KEY (rollback_from_id) REFERENCES config_versions (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
