-- V32: Phase 6 monthly score history, so supervisors, HoDs and executives can see trends.
-- One row per person per month: their competency index and readiness at the end of that month
-- (the current month's row is refreshed whenever their results change, and every night).
CREATE TABLE score_snapshot (
  employee_id       BIGINT       NOT NULL,
  snapshot_month    DATE         NOT NULL,
  index_pct         DECIMAL(5,1) NULL,
  readiness         VARCHAR(20)  NOT NULL DEFAULT 'Not assessed',
  department        VARCHAR(120) NOT NULL DEFAULT '',
  reporting_officer VARCHAR(30)  NOT NULL DEFAULT '',
  captured_at       DATETIME     NOT NULL,
  PRIMARY KEY (employee_id, snapshot_month)
);
CREATE INDEX ix_snap_month_dept ON score_snapshot (snapshot_month, department);
CREATE INDEX ix_snap_month_officer ON score_snapshot (snapshot_month, reporting_officer);
