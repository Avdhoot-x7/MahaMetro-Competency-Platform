-- V36: Phase 3 generation and review pipeline (SRS v4 GEN-02 to GEN-05, QB spec sections 8, 11 and 12).
-- 1. The reference passage an AI draft was written from, shown beside the draft on the SME screen (GEN-03).
-- 2. Formula templates (GEN-04): the approved formula, value ranges and rounding, as JSON. Each instance gets
--    its own values (attempt_item.generated_values, added in V35).
-- 3. Review routes by risk (QB section 11, step 7): who signed off at each stage.
--    Exam safety-critical: 2 SMEs independently; other exam items: SME + a second reviewer;
--    practice: 1 SME. Then the language editor checks the Marathi, and the Cell gives final approval.
-- 4. Review notes with a reason code for every decision, so rejection reasons feed later prompts (GEN-03).
-- 5. A language editor role.

ALTER TABLE question ADD COLUMN source_excerpt TEXT NULL;
ALTER TABLE question ADD COLUMN template_spec TEXT NULL;
ALTER TABLE question ADD COLUMN sme1_emp_id VARCHAR(40) NULL;
ALTER TABLE question ADD COLUMN sme1_at DATETIME(6) NULL;
ALTER TABLE question ADD COLUMN sme2_emp_id VARCHAR(40) NULL;
ALTER TABLE question ADD COLUMN sme2_at DATETIME(6) NULL;
ALTER TABLE question ADD COLUMN language_emp_id VARCHAR(40) NULL;
ALTER TABLE question ADD COLUMN language_at DATETIME(6) NULL;

CREATE TABLE question_review_note (
  id                   BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
  question_id          BIGINT       NOT NULL,
  competency_code      VARCHAR(8)   NOT NULL,
  sub_competency_code  VARCHAR(12)  NULL,
  origin               VARCHAR(20)  NOT NULL DEFAULT '',
  reviewer_emp_id      VARCHAR(40)  NOT NULL,
  stage                VARCHAR(16)  NOT NULL,
  decision             VARCHAR(16)  NOT NULL,
  reason_code          VARCHAR(30)  NULL,
  comment_text         VARCHAR(1000) NOT NULL DEFAULT '',
  created_at           DATETIME(6)  NOT NULL
);
CREATE INDEX ix_review_note_question ON question_review_note (question_id);
CREATE INDEX ix_review_note_comp ON question_review_note (competency_code, created_at);

INSERT INTO app_role (code, name_en) VALUES ('language_editor', 'Language editor (checks Marathi)');
INSERT INTO app_permission (code, description) VALUES ('question.language', 'Check and sign off the Marathi text of items');
INSERT INTO role_permission (role_code, permission_code) VALUES ('language_editor', 'question.language');
INSERT INTO role_permission (role_code, permission_code) VALUES ('cell', 'question.language');
