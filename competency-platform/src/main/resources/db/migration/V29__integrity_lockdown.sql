-- V29: Phase 1 integrity lockdown
-- 1. Furthest question reached, so "no going back" is enforced by the server and not only by the page.
ALTER TABLE attempt ADD COLUMN furthest_pos INT NOT NULL DEFAULT 1;

-- 2. Accounts created by HR import or the admin screen were given a shared, published default password.
--    Everyone in those groups must choose their own password at next sign-in.
UPDATE employee SET must_change_password = TRUE WHERE source IN ('sap_hr', 'admin_ui');

-- 3. Fast lookup for the job that submits attempts whose time has run out.
CREATE INDEX ix_att_status_deadline ON attempt (status, deadline_at);
