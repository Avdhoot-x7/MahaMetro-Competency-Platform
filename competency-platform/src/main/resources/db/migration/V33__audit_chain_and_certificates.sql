-- V33: Phase 7 approval pack.

-- 1. Tamper-evident audit trail. Each new audit line stores the fingerprint (SHA-256) of the line
--    before it, so deleting or editing any line breaks the chain and the "Verify audit trail" check
--    shows exactly where. Lines written before this change have no fingerprint and are reported as such.
ALTER TABLE audit_log ADD COLUMN prev_hash VARCHAR(64) NOT NULL DEFAULT '';
ALTER TABLE audit_log ADD COLUMN row_hash VARCHAR(64) NOT NULL DEFAULT '';

CREATE TABLE audit_chain_head (
  id        INT          NOT NULL PRIMARY KEY,
  last_id   BIGINT       NOT NULL DEFAULT 0,
  last_hash VARCHAR(64)  NOT NULL DEFAULT ''
);
INSERT INTO audit_chain_head (id, last_id, last_hash) VALUES (1, 0, '');

-- 2. Certificates of assessment with a public verification code.
CREATE TABLE certificate (
  code        VARCHAR(20)  NOT NULL PRIMARY KEY,
  attempt_id  BIGINT       NOT NULL,
  employee_id BIGINT       NOT NULL,
  issued_at   DATETIME     NOT NULL,
  revoked     BOOLEAN      NOT NULL DEFAULT FALSE,
  CONSTRAINT uq_certificate_attempt UNIQUE (attempt_id)
);
