-- V25: Spec & Checklist alignment for Question fields, Scoring moderation, Safety Duty Block,
-- Annual HoD Role-Profile Approval, Attempt display language, Audio responses, and Password rotation.

ALTER TABLE question ADD COLUMN role_families VARCHAR(255) NOT NULL DEFAULT 'ALL';
ALTER TABLE question ADD COLUMN passage_id VARCHAR(60) NULL;
ALTER TABLE question ADD COLUMN passage_order INT NULL;
ALTER TABLE question ADD COLUMN marks DECIMAL(5,2) NOT NULL DEFAULT 1.00;
ALTER TABLE question ADD COLUMN negative_marks DECIMAL(5,2) NOT NULL DEFAULT 0.00;
ALTER TABLE question ADD COLUMN partial_credit BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE question ADD COLUMN exposure_count INT NOT NULL DEFAULT 0;
ALTER TABLE question ADD COLUMN note VARCHAR(500) NULL;

ALTER TABLE competency_score ADD COLUMN rating_level INT NULL;
ALTER TABLE competency_score ADD COLUMN moderation_status VARCHAR(24) NOT NULL DEFAULT 'RELEASED';
ALTER TABLE competency_score ADD COLUMN moderation_note VARCHAR(500) NULL;
ALTER TABLE competency_score ADD COLUMN moderated_by VARCHAR(30) NULL;
ALTER TABLE competency_score ADD COLUMN moderated_at DATETIME(6) NULL;
ALTER TABLE competency_score ADD COLUMN discrepancy_flagged BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE profile_summary ADD COLUMN moderation_status VARCHAR(24) NOT NULL DEFAULT 'RELEASED';
ALTER TABLE profile_summary ADD COLUMN moderated_by VARCHAR(30) NULL;
ALTER TABLE profile_summary ADD COLUMN moderated_at DATETIME(6) NULL;
ALTER TABLE profile_summary ADD COLUMN moderation_note VARCHAR(500) NULL;
ALTER TABLE profile_summary ADD COLUMN safety_duty_blocked BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE profile_summary ADD COLUMN safety_gate_opened_at DATETIME(6) NULL;
ALTER TABLE profile_summary ADD COLUMN safety_gate_closed_at DATETIME(6) NULL;
ALTER TABLE profile_summary ADD COLUMN safety_gate_closed_by VARCHAR(30) NULL;
ALTER TABLE profile_summary ADD COLUMN closure_notes VARCHAR(1000) NULL;

ALTER TABLE role_profile ADD COLUMN approval_status VARCHAR(20) NOT NULL DEFAULT 'APPROVED';
ALTER TABLE role_profile ADD COLUMN pending_base_level INT NULL;
ALTER TABLE role_profile ADD COLUMN proposed_by VARCHAR(30) NULL;
ALTER TABLE role_profile ADD COLUMN proposed_at DATETIME(6) NULL;
ALTER TABLE role_profile ADD COLUMN expires_at DATETIME(6) NULL;

ALTER TABLE attempt ADD COLUMN display_lang VARCHAR(10) NOT NULL DEFAULT 'EN';

ALTER TABLE attempt_item ADD COLUMN response_media_id BIGINT NULL;

ALTER TABLE employee ADD COLUMN must_change_password BOOLEAN NOT NULL DEFAULT FALSE;

INSERT INTO app_permission (code, description)
VALUES ('role_profile.approve', 'Approve annual role profiles for department');

INSERT INTO role_permission (role_code, permission_code)
VALUES ('hod', 'role_profile.approve');
