-- V38: question timing by DoD, and the super admin.
--
-- 1. dod_timing: the time a question gets when it is created, by its DoD (difficulty level), and how much
--    is added when nobody answers it. After at least `min_presentations` people have been shown a question
--    and none of them answered it, its time goes up by `step_seconds`, never beyond `max_seconds`.
CREATE TABLE dod_timing (
  dod                INT NOT NULL PRIMARY KEY,
  base_seconds       INT NOT NULL,
  step_seconds       INT NOT NULL,
  max_seconds        INT NOT NULL,
  min_presentations  INT NOT NULL DEFAULT 3
);
INSERT INTO dod_timing (dod, base_seconds, step_seconds, max_seconds, min_presentations) VALUES
  (1, 45, 10, 120, 3),
  (2, 60, 15, 180, 3),
  (3, 90, 20, 240, 3),
  (4, 120, 30, 360, 3),
  (5, 150, 45, 480, 3);

ALTER TABLE question ADD COLUMN time_adjusted_at DATETIME(6) NULL;
ALTER TABLE question ADD COLUMN time_bumps INT NOT NULL DEFAULT 0;

-- 2. Departments as their own list, so the super admin can add one before anyone is in it.
CREATE TABLE department (
  id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
  name        VARCHAR(120) NOT NULL,
  created_by  VARCHAR(40)  NOT NULL DEFAULT '',
  created_at  DATETIME(6)  NOT NULL
);
CREATE UNIQUE INDEX ux_department_name ON department (name);

-- 3. Permission for the super admin's organisation view (add departments and people). The superadmin role
--    (from V4) already passes every permission check; this lets the right be granted to others too.
INSERT INTO app_permission (code, description) VALUES ('org.manage', 'Add departments and people from the organisation view');
