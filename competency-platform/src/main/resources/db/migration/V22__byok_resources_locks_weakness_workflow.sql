-- V22: BYOK AI Provider Config, Knowledge Resources, Concurrency Section Locks, Weakness Remediation Loop & 2-Way Review Workflow

CREATE TABLE ai_provider_config (
  id             BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  owner_emp_id   VARCHAR(40)  NOT NULL,
  provider       VARCHAR(30)  NOT NULL,
  model_name     VARCHAR(100) NOT NULL DEFAULT '',
  api_endpoint   VARCHAR(500) NOT NULL DEFAULT '',
  encrypted_key  VARCHAR(1000) NOT NULL DEFAULT '',
  key_hint       VARCHAR(30)  NOT NULL DEFAULT '',
  active         BOOLEAN      NOT NULL DEFAULT TRUE,
  updated_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  CONSTRAINT uq_ai_provider_owner UNIQUE (owner_emp_id, provider)
);

CREATE TABLE knowledge_resource (
  id              BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  title           VARCHAR(250)  NOT NULL,
  department      VARCHAR(120)  NOT NULL DEFAULT 'ALL',
  section_key     VARCHAR(60)   NOT NULL DEFAULT 'train_ops',
  competency_code VARCHAR(16)   NOT NULL DEFAULT '',
  source_ref      VARCHAR(300)  NOT NULL DEFAULT '',
  file_name       VARCHAR(250)  NOT NULL DEFAULT '',
  file_type       VARCHAR(20)   NOT NULL DEFAULT 'PASTE',
  extracted_text  LONGTEXT      NOT NULL,
  char_count      INT           NOT NULL DEFAULT 0,
  uploaded_by     VARCHAR(40)   NOT NULL,
  created_at      DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
CREATE INDEX ix_kr_section ON knowledge_resource (section_key, department);

CREATE TABLE section_lock (
  id                 BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  role_kind          VARCHAR(20)  NOT NULL,
  section_key        VARCHAR(60)  NOT NULL,
  locked_by_emp_id   VARCHAR(40)  NOT NULL,
  locked_by_name     VARCHAR(160) NOT NULL DEFAULT '',
  notes              VARCHAR(500) NOT NULL DEFAULT '',
  locked_at          DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  CONSTRAINT uq_section_lock UNIQUE (role_kind, section_key)
);

CREATE TABLE weakness_remediation_log (
  id                  BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  section_key         VARCHAR(60)  NOT NULL,
  competency_code     VARCHAR(16)  NOT NULL DEFAULT '',
  department          VARCHAR(120) NOT NULL DEFAULT '',
  misconception_summary VARCHAR(1000) NOT NULL DEFAULT '',
  error_rate_pct      DOUBLE       NOT NULL DEFAULT 0.0,
  generated_count     INT          NOT NULL DEFAULT 0,
  triggered_by        VARCHAR(40)  NOT NULL,
  created_at          DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);

ALTER TABLE question MODIFY COLUMN status VARCHAR(32) NOT NULL DEFAULT 'SUBMITTED';
ALTER TABLE question MODIFY COLUMN topic_no VARCHAR(60) NOT NULL DEFAULT '';
ALTER TABLE question_history MODIFY COLUMN from_status VARCHAR(32) NOT NULL;
ALTER TABLE question_history MODIFY COLUMN to_status VARCHAR(32) NOT NULL;

ALTER TABLE question ADD COLUMN department VARCHAR(120) NOT NULL DEFAULT '';
ALTER TABLE question ADD COLUMN review_comment TEXT NULL;
ALTER TABLE question ADD COLUMN source_resource_id BIGINT NULL;
ALTER TABLE question ADD COLUMN weakness_target TEXT NULL;
ALTER TABLE question ADD COLUMN preview_approved BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE question ADD COLUMN review_checked BOOLEAN NOT NULL DEFAULT FALSE;
