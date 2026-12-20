-- Phase 1: Identity separation (operational assessees vs system admin / governance), test proctoring controls, and login/access request queue
ALTER TABLE employee ADD COLUMN account_category VARCHAR(30) NOT NULL DEFAULT 'OPERATIONAL_STAFF';
ALTER TABLE employee ADD COLUMN is_assessee BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE test ADD COLUMN max_tab_switches INT NOT NULL DEFAULT 3;
ALTER TABLE test ADD COLUMN require_fullscreen BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE test ADD COLUMN require_camera BOOLEAN NOT NULL DEFAULT FALSE;

-- Separate System Administrator from evaluated operational workforce
UPDATE employee
SET account_category = 'SYSTEM_ADMIN',
    is_assessee = FALSE,
    role_family_code = NULL,
    grade_code = NULL,
    designation = 'Super Administrator',
    department = 'IT & System Administration'
WHERE UPPER(emp_id) = 'ADMIN';

-- Mark executive management, proctors, programmers, SMEs, and assessment cell as non-assessee governance accounts
UPDATE employee
SET account_category = 'GOVERNANCE_STAFF',
    is_assessee = FALSE
WHERE emp_id IN ('DEMO-MGT', 'DEMO-CELL', 'DEMO-PROC', 'DEMO-SME', 'DEMO-PROG')
   OR (emp_id BETWEEN 'EMP-084' AND 'EMP-100');

-- Clean erroneous baseline competency scores, summaries, and IDP items seeded onto non-assessees
DELETE FROM competency_score
WHERE employee_id IN (SELECT id FROM employee WHERE is_assessee = FALSE);

DELETE FROM profile_summary
WHERE employee_id IN (SELECT id FROM employee WHERE is_assessee = FALSE);

DELETE FROM development_plan_item
WHERE plan_id IN (
  SELECT id FROM development_plan
  WHERE employee_id IN (SELECT id FROM employee WHERE is_assessee = FALSE)
);

DELETE FROM development_plan
WHERE employee_id IN (SELECT id FROM employee WHERE is_assessee = FALSE);

-- Void any stuck in-progress attempts on temporary smoke tests & close leftover integration test rows
UPDATE attempt
SET status = 'VOID',
    flag_reason = 'Archived verification test session cleared during platform stabilization'
WHERE status = 'IN_PROGRESS'
  AND test_id IN (
    SELECT id FROM test
    WHERE code LIKE 'TEST-LIVE-%'
       OR code LIKE 'TEST-IDP-%'
       OR code LIKE 'TEST-PROC-%'
       OR code = 'TEST-LOAD-2027'
  );

UPDATE test
SET status = 'CLOSED'
WHERE code LIKE 'TEST-LIVE-%'
   OR code LIKE 'TEST-IDP-%'
   OR code LIKE 'TEST-PROC-%'
   OR code = 'TEST-LOAD-2027';

-- Access, Login Unlock, Password Reset, Profile Change & Exam Reopen Request Queue
CREATE TABLE access_request (
  id             BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  request_type   VARCHAR(40)   NOT NULL,
  emp_id         VARCHAR(30)   NOT NULL DEFAULT '',
  requester_name VARCHAR(160)  NOT NULL DEFAULT '',
  email          VARCHAR(160)  NOT NULL DEFAULT '',
  mobile         VARCHAR(20)   NOT NULL DEFAULT '',
  department     VARCHAR(120)  NOT NULL DEFAULT '',
  designation    VARCHAR(160)  NOT NULL DEFAULT '',
  requested_role VARCHAR(40)   NOT NULL DEFAULT '',
  target_id      BIGINT        NULL,
  payload_json   VARCHAR(4000) NOT NULL DEFAULT '',
  reason         VARCHAR(1000) NOT NULL DEFAULT '',
  status         VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
  reviewed_by    VARCHAR(30)   NOT NULL DEFAULT '',
  review_note    VARCHAR(1000) NOT NULL DEFAULT '',
  reviewed_at    DATETIME(6)   NULL,
  created_at     DATETIME(6)   NOT NULL
);

CREATE INDEX ix_ar_status_created ON access_request (status, created_at);
CREATE INDEX ix_ar_emp ON access_request (emp_id);
