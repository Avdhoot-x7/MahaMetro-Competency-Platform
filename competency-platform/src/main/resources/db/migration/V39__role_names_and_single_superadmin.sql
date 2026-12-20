-- Plain names for roles people asked about, and the single super admin rule.
UPDATE app_role SET name_en = 'Leadership: views dashboards and reports only' WHERE code = 'management';
UPDATE app_role SET name_en = 'Marathi checker: checks the Marathi wording of questions' WHERE code = 'language_editor';
UPDATE app_role SET name_en = 'Super administrator (only one account)' WHERE code = 'superadmin';
UPDATE app_role SET name_en = 'Assessment Cell: runs tests and the question bank' WHERE code = 'cell';
UPDATE app_role SET name_en = 'Programmer: writes and uploads questions' WHERE code = 'programmer';
UPDATE app_role SET name_en = 'Subject expert: reviews and approves questions' WHERE code = 'subject_expert';
UPDATE app_role SET name_en = 'Proctor: watches live tests' WHERE code = 'proctor';
UPDATE app_role SET name_en = 'Head of Department' WHERE code = 'hod';
UPDATE app_role SET name_en = 'Supervisor' WHERE code = 'supervisor';
UPDATE app_role SET name_en = 'Employee' WHERE code = 'employee';

-- The Assessment Cell no longer manages staff records or access requests (Staff Master and Requests are admin only).
DELETE FROM role_permission WHERE role_code = 'cell' AND permission_code = 'employee.manage';
