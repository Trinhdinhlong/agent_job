-- V4__multi_tenant_config_and_audit.sql
-- Phase 8: Multi-tenant isolation for audit_logs, config_versions, policy_proposals + max_scans_per_day

ALTER TABLE audit_logs
    ADD COLUMN tenant_id BIGINT NOT NULL DEFAULT 1 AFTER id,
    ADD INDEX idx_audit_tenant_time (tenant_id, created_at);

ALTER TABLE config_versions
    ADD COLUMN tenant_id BIGINT NOT NULL DEFAULT 1 AFTER id,
    DROP INDEX uk_config_version,
    DROP INDEX uk_single_active_config,
    ADD UNIQUE KEY uk_config_version (tenant_id, config_key, version_number),
    ADD UNIQUE KEY uk_single_active_config (tenant_id, active_key),
    ADD INDEX idx_config_tenant_status (tenant_id, config_key, status);

ALTER TABLE policy_proposals
    ADD COLUMN tenant_id BIGINT NOT NULL DEFAULT 1 AFTER id,
    ADD INDEX idx_policy_proposal_tenant (tenant_id, status);

ALTER TABLE tenant_subscriptions
    ADD COLUMN max_scans_per_day INT NOT NULL DEFAULT 48 AFTER max_jobs_per_day;
