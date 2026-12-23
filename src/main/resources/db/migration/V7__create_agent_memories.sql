-- V7__create_agent_memories.sql
-- Strictly isolated per-department & per-agent memory store to prevent cross-domain context pollution

CREATE TABLE IF NOT EXISTS agent_memories (
    id          BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id   BIGINT NOT NULL DEFAULT 1,
    department  VARCHAR(32) NOT NULL COMMENT 'FREELANCE | FACEBOOK',
    agent_code  VARCHAR(48) NOT NULL COMMENT 'roxy_pm, fl_scout, fl_writer, fl_dev, fl_qa, fb_pm, fb_analyst, fb_content, fb_growth',
    job_id      BIGINT NULL,
    memory_type VARCHAR(24) NOT NULL DEFAULT 'CONVERSATION' COMMENT 'CONVERSATION | LEARNED_RULE | HANDOFF',
    sender      VARCHAR(16) NOT NULL DEFAULT 'AGENT' COMMENT 'USER | AGENT | HANDOFF',
    content     TEXT NOT NULL,
    created_at  TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_agent_mem_scope (tenant_id, department, agent_code, memory_type, created_at),
    KEY idx_agent_mem_job (tenant_id, job_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
