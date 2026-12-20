-- Registration requests record whether the email address and the mobile number were confirmed with a one-time code.
ALTER TABLE access_request ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE access_request ADD COLUMN mobile_verified BOOLEAN NOT NULL DEFAULT FALSE;

-- Best and latest practice score per person and competency. Drives the green tick on the practice list.
CREATE TABLE practice_score (
    employee_id     BIGINT       NOT NULL,
    competency_code VARCHAR(40)  NOT NULL,
    best_pct        DECIMAL(5,1) NOT NULL DEFAULT 0,
    last_pct        DECIMAL(5,1) NOT NULL DEFAULT 0,
    attempts        INT          NOT NULL DEFAULT 0,
    updated_at      TIMESTAMP    NULL,
    PRIMARY KEY (employee_id, competency_code)
);
