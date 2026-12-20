-- New test set-up: what the questions come from (competency / sub-competency / topic / sub-topic), filters,
-- who takes it (departments and levels), retest settings, and a fixed paper built when the test is created.
ALTER TABLE test ADD COLUMN scope_tokens TEXT NULL;
ALTER TABLE test ADD COLUMN qtypes VARCHAR(300) NOT NULL DEFAULT '';
ALTER TABLE test ADD COLUMN dod_filter VARCHAR(20) NOT NULL DEFAULT '';
ALTER TABLE test ADD COLUMN time_min INT NULL;
ALTER TABLE test ADD COLUMN time_max INT NULL;
ALTER TABLE test ADD COLUMN target_departments TEXT NULL;
ALTER TABLE test ADD COLUMN target_levels VARCHAR(100) NOT NULL DEFAULT '';
ALTER TABLE test ADD COLUMN retest_of_test_id BIGINT NULL;
ALTER TABLE test ADD COLUMN answer_key_enc TEXT NULL;
ALTER TABLE test ADD COLUMN paper_frozen BOOLEAN NOT NULL DEFAULT FALSE;

-- The fixed paper: one row per slot. question_id NULL = an empty slot waiting for a question.
CREATE TABLE test_item (
    test_id BIGINT NOT NULL,
    slot INT NOT NULL,
    question_id BIGINT NULL,
    PRIMARY KEY (test_id, slot)
);
CREATE INDEX ix_test_item_question ON test_item (question_id);

-- Indexes the paper builder and dashboards rely on at 25k+ users.
CREATE INDEX ix_question_pick ON question (status, pool, competency_code, sub_competency_code);
CREATE INDEX ix_question_topic_ids ON question (topic_id, sub_topic_id);
