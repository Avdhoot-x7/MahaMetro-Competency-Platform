-- Practical rating from another platform (out of 100). Empty = not received yet, counted as full marks.
ALTER TABLE employee ADD COLUMN external_practical_rating DECIMAL(5,2) NULL;

-- Global Executive: sees every department's scores and dashboards; their team is all HoDs.
INSERT INTO app_role (code, name_en) VALUES ('global_executive', 'Global Executive');
INSERT INTO role_permission (role_code, permission_code) VALUES
  ('global_executive', 'org.view'),
  ('global_executive', 'department.view');
