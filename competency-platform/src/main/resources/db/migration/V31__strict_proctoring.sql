-- V31: Phase 4 strict proctoring. All checks below are made by the server, not only by the exam page.

-- Attempt: when the server last heard from the exam page and its camera, the opening photo,
-- the time-out after too many alerts, and which question is open (to measure time per question on the server).
ALTER TABLE attempt ADD COLUMN last_heartbeat_at DATETIME NULL;
ALTER TABLE attempt ADD COLUMN last_snapshot_at DATETIME NULL;
ALTER TABLE attempt ADD COLUMN start_photo_media_id BIGINT NULL;
ALTER TABLE attempt ADD COLUMN paused_until DATETIME NULL;
ALTER TABLE attempt ADD COLUMN offline_seconds INT NOT NULL DEFAULT 0;
ALTER TABLE attempt ADD COLUMN camera_missing_seconds INT NOT NULL DEFAULT 0;
ALTER TABLE attempt ADD COLUMN current_pos INT NULL;
ALTER TABLE attempt ADD COLUMN current_pos_entered_at DATETIME NULL;
ALTER TABLE attempt ADD COLUMN client_ip VARCHAR(64) NOT NULL DEFAULT '';

-- Time each question was actually open, measured by the server.
ALTER TABLE attempt_item ADD COLUMN server_seconds INT NOT NULL DEFAULT 0;

-- Test: an optional start PIN read out by the invigilator, and an optional list of allowed office networks.
ALTER TABLE test ADD COLUMN start_pin VARCHAR(12) NOT NULL DEFAULT '';
ALTER TABLE test ADD COLUMN allowed_networks VARCHAR(500) NOT NULL DEFAULT '';

-- Webcam is compulsory for every official T1, T2 and T3 test.
UPDATE test SET require_camera = TRUE WHERE kind IN ('T1', 'T2', 'T3');

CREATE INDEX ix_att_status_heartbeat ON attempt (status, last_heartbeat_at);
