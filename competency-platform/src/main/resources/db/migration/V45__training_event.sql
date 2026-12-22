-- What a person did to train on a topic: downloaded a file, opened a link, finished a practice test.
-- Drives the training score and the "done" marks on the IDP page.
CREATE TABLE training_event (
    id              BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    employee_id     BIGINT       NOT NULL,
    competency_code VARCHAR(40)  NOT NULL,
    source          VARCHAR(20)  NOT NULL,
    ref_id          BIGINT       NULL,
    pct             DECIMAL(5,1) NULL,
    created_at      TIMESTAMP    NOT NULL
);
CREATE INDEX ix_training_event_emp ON training_event (employee_id, competency_code);
