-- V37: team scoring and result publishing (replaces departmental "moderation").
-- After test results come in, each supervisor gives every member of their team a work score (1-10)
-- with a remark and sends the scored ones to the HoD. The HoD reads them, can send any back with a
-- comment, and publishes the rest. Publishing releases that employee's pending test results, so their
-- profile updates. Employees not yet scored stay pending; they do not hold up anyone else.

CREATE TABLE team_rating (
  id                 BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
  employee_id        BIGINT        NOT NULL,
  supervisor_emp_id  VARCHAR(40)   NOT NULL,
  department         VARCHAR(120)  NOT NULL DEFAULT '',
  work_score         INT           NOT NULL,
  remark             VARCHAR(1000) NOT NULL DEFAULT '',
  status             VARCHAR(16)   NOT NULL,
  hod_emp_id         VARCHAR(40)   NULL,
  hod_comment        VARCHAR(1000) NOT NULL DEFAULT '',
  scored_at          DATETIME(6)   NOT NULL,
  submitted_at       DATETIME(6)   NULL,
  published_at       DATETIME(6)   NULL
);
CREATE INDEX ix_team_rating_emp ON team_rating (employee_id, status);
CREATE INDEX ix_team_rating_sup ON team_rating (supervisor_emp_id, status);
CREATE INDEX ix_team_rating_dept ON team_rating (department, status);

-- Test outcome on the profile: each official test has a pass mark. A person passes only with a published
-- result at or above it; a missed (window closed, not taken) or failed required test makes the profile Red.
ALTER TABLE test ADD COLUMN pass_percent INT NOT NULL DEFAULT 60;
ALTER TABLE profile_summary ADD COLUMN test_outcome VARCHAR(16) NULL;
