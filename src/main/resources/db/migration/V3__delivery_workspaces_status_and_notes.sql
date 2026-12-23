-- V3__delivery_workspaces_status_and_notes.sql
-- Phase 7: Delivery Workspaces status (IN_PROGRESS | IN_REVIEW | COMPLETED) and delivery_notes

ALTER TABLE job_workspaces
    ADD COLUMN workspace_status VARCHAR(32) NOT NULL DEFAULT 'IN_PROGRESS' AFTER tech_stack,
    ADD COLUMN delivery_notes TEXT NULL AFTER workspace_status,
    ADD COLUMN updated_at DATETIME(6) NULL AFTER created_at;
