-- V1__init_core_tables.sql
-- Core schema for Freelance Co-pilot Agent (MySQL 8.0)

CREATE TABLE IF NOT EXISTS jobs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    source VARCHAR(32) NOT NULL,
    external_id VARCHAR(128) NOT NULL,
    title VARCHAR(500) NOT NULL,
    url VARCHAR(1000) NOT NULL,
    description TEXT,
    skills VARCHAR(1000),
    currency VARCHAR(16) NOT NULL,
    budget_raw VARCHAR(255),
    budget_min BIGINT,
    budget_normalized_vnd BIGINT,
    language VARCHAR(16) NOT NULL,
    status VARCHAR(32) NOT NULL,
    skill_match_score INT,
    scope_clarity_score INT,
    effort_budget_score INT,
    risk_score INT,
    total_score INT,
    ai_reasoning TEXT,
    proposal_draft TEXT,
    guardrail_passed BIT(1) NOT NULL DEFAULT b'1',
    user_feedback VARCHAR(500),
    review_tag VARCHAR(32),
    telegram_message_id BIGINT,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_jobs_tenant_source_external_id (tenant_id, source, external_id),
    KEY idx_jobs_tenant_status (tenant_id, status),
    KEY idx_jobs_status (status),
    KEY idx_jobs_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS scan_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    started_at DATETIME(6) NOT NULL,
    finished_at DATETIME(6),
    collector_used VARCHAR(64) NOT NULL,
    fetched_count INT NOT NULL DEFAULT 0,
    skipped_duplicate_count INT NOT NULL DEFAULT 0,
    filtered_out_count INT NOT NULL DEFAULT 0,
    new_count INT NOT NULL DEFAULT 0,
    passed_rule_count INT NOT NULL DEFAULT 0,
    notified_count INT NOT NULL DEFAULT 0,
    dry_run BIT(1) NOT NULL DEFAULT b'0',
    error_message TEXT,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS feedback_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    job_id BIGINT,
    action VARCHAR(32) NOT NULL,
    note TEXT,
    original_draft TEXT,
    edited_draft TEXT,
    excluded_from_few_shot BIT(1) NOT NULL DEFAULT b'0',
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_feedback_tenant_action (tenant_id, action, created_at),
    KEY idx_feedback_action_created (action, created_at),
    KEY idx_feedback_created (created_at),
    CONSTRAINT fk_feedback_events_job FOREIGN KEY (job_id) REFERENCES jobs(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS policy_proposals (
    id BIGINT NOT NULL AUTO_INCREMENT,
    proposed_keyword VARCHAR(128) NOT NULL,
    source_reason VARCHAR(255),
    occurrence_count INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    policy_version INT,
    backup_snapshot TEXT,
    reviewed_by VARCHAR(100),
    reviewed_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_policy_proposal_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS llm_usage_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    job_id BIGINT,
    task_type VARCHAR(32) NOT NULL,
    provider VARCHAR(32) NOT NULL,
    model VARCHAR(64) NOT NULL,
    input_tokens INT NOT NULL DEFAULT 0,
    output_tokens INT NOT NULL DEFAULT 0,
    estimated_cost_usd DECIMAL(12,6) NOT NULL DEFAULT 0.000000,
    latency_ms BIGINT NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL,
    error_message VARCHAR(500),
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_llm_usage_tenant_created (tenant_id, created_at),
    KEY idx_llm_usage_created (created_at),
    KEY idx_llm_usage_task_type (task_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS eval_runs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    total_cases INT NOT NULL,
    passed_cases INT NOT NULL,
    pass_rate_percent DOUBLE NOT NULL,
    decision_accuracy DOUBLE NOT NULL,
    guardrail_pass_rate DOUBLE NOT NULL,
    details_json TEXT,
    triggered_by VARCHAR(100),
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_eval_runs_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS job_milestones (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    job_id BIGINT NOT NULL,
    title VARCHAR(300) NOT NULL,
    acceptance_criteria TEXT,
    due_date DATETIME(6),
    status VARCHAR(32) NOT NULL,
    evidence_url TEXT,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_milestone_tenant (tenant_id),
    KEY idx_milestone_job (job_id),
    KEY idx_milestone_status_due (status, due_date),
    CONSTRAINT fk_job_milestones_job FOREIGN KEY (job_id) REFERENCES jobs(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS job_workspaces (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL DEFAULT 1,
    job_id BIGINT NOT NULL,
    local_path VARCHAR(512) NOT NULL,
    tech_stack VARCHAR(300),
    spec_md TEXT,
    checklist_md TEXT,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_job_workspaces_job (job_id),
    KEY idx_workspace_tenant (tenant_id),
    CONSTRAINT fk_job_workspaces_job FOREIGN KEY (job_id) REFERENCES jobs(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS skill_profiles (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    core_skills TEXT,
    adjacent_skills TEXT,
    blacklisted_keywords TEXT,
    min_budget_vnd BIGINT NOT NULL DEFAULT 1000000,
    usd_to_vnd_rate BIGINT NOT NULL DEFAULT 25500,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY idx_skill_profiles_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS tenant_subscriptions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    plan VARCHAR(32) NOT NULL,
    daily_llm_budget_usd DECIMAL(10,4) NOT NULL,
    max_active_sources INT NOT NULL,
    max_jobs_per_day INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    expires_at DATETIME(6),
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY idx_tenant_sub_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS billing_orders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    provider VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    plan VARCHAR(32) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    currency VARCHAR(16) NOT NULL,
    status VARCHAR(32) NOT NULL,
    external_tx_id VARCHAR(128),
    paid_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_billing_idempotency (idempotency_key),
    KEY idx_billing_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS telegram_links (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id BIGINT NOT NULL,
    telegram_chat_id VARCHAR(64),
    otp_token VARCHAR(64),
    active BIT(1) NOT NULL DEFAULT b'0',
    expires_at DATETIME(6),
    linked_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY idx_tg_link_otp (otp_token),
    UNIQUE KEY idx_tg_link_chat (telegram_chat_id),
    KEY idx_tg_link_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS proposal_drafts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    job_id BIGINT NOT NULL,
    version INT NOT NULL,
    provider VARCHAR(64),
    instruction VARCHAR(500),
    content TEXT NOT NULL,
    guardrail_passed BIT(1) NOT NULL DEFAULT b'1',
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_proposal_drafts_job (job_id),
    CONSTRAINT fk_proposal_drafts_job FOREIGN KEY (job_id) REFERENCES jobs(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
