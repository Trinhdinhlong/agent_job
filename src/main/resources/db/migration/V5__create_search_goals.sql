-- V5__create_search_goals.sql
-- Autonomous Job-Search Planner (/goal)

CREATE TABLE IF NOT EXISTS search_goals (
    id                      BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id               BIGINT NOT NULL DEFAULT 1,
    goal_text               TEXT NOT NULL,
    status                  VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    ttl_days                INT NOT NULL DEFAULT 7,
    expires_at              DATETIME(6) NOT NULL,
    generated_queries_json  TEXT NULL,
    target_platforms        VARCHAR(100) NULL,
    planned_max_pages       INT NOT NULL DEFAULT 2,
    adaptations_today       INT NOT NULL DEFAULT 0,
    max_adaptations_per_day INT NOT NULL DEFAULT 3,
    last_adaptation_date    VARCHAR(16) NULL,
    last_adaptation_reason  VARCHAR(500) NULL,
    last_found_jobs_count   INT NOT NULL DEFAULT 0,
    created_by              VARCHAR(120) NOT NULL DEFAULT 'system',
    created_at              DATETIME(6) NOT NULL,
    updated_at              DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_search_goals_tenant_status (tenant_id, status),
    KEY idx_search_goals_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
