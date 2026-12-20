-- Daily activity counters used by the system profile score: one row per person, day and kind
-- (login, result_view, review_view, idp_view). Small even at 1 lakh users.
CREATE TABLE activity_day (
    employee_id BIGINT      NOT NULL,
    activity_date DATE        NOT NULL,
    kind        VARCHAR(20) NOT NULL,
    n           INT         NOT NULL DEFAULT 1,
    PRIMARY KEY (employee_id, activity_date, kind)
);
CREATE INDEX ix_activity_day_day ON activity_day (activity_date);
