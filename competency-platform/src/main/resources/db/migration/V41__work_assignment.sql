-- Work the Assessment Cell sends to a programmer: write N questions for a competency / sub-competency / topic / sub-topic.
CREATE TABLE work_assignment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(200) NOT NULL,
    programmer_emp_id VARCHAR(40) NOT NULL,
    competency_code VARCHAR(8) NOT NULL,
    sub_code VARCHAR(8) NULL,
    topic_id BIGINT NULL,
    sub_topic_id BIGINT NULL,
    quantity INT NOT NULL DEFAULT 10,
    pool VARCHAR(10) NOT NULL DEFAULT 'exam',
    notes VARCHAR(1000) NOT NULL DEFAULT '',
    due_at DATETIME(6) NOT NULL,
    assigned_by VARCHAR(40) NOT NULL,
    status VARCHAR(12) NOT NULL DEFAULT 'SENT',
    created_at DATETIME(6) NOT NULL,
    done_at DATETIME(6) NULL
);
CREATE INDEX ix_work_assignment_prog ON work_assignment (programmer_emp_id, status);
CREATE INDEX ix_work_assignment_status ON work_assignment (status, due_at);
