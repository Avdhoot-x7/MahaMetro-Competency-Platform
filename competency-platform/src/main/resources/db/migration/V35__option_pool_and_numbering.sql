-- V35: Phase 2 item and option model (SRS v4 D1, QB-05, QB-12, QB-13, QB-14).
-- 1. Every attempt item is now one instance (QB-13): an instance code, plus room for the values a formula
--    template generates (used from Phase 3). The options shown and their order are already in
--    attempt_item.shuffled_option_ids; with the option pool that list holds only the 4 shown options.
-- 2. Each paper gets a question set number, unique across the platform (QB-14), shown on the receipt.
-- 3. One counter table for the platform's serial numbers (question sets, item codes per competency).

ALTER TABLE attempt_item ADD COLUMN instance_code VARCHAR(64) NULL;
ALTER TABLE attempt_item ADD COLUMN generated_values TEXT NULL;
CREATE INDEX ix_attempt_item_question ON attempt_item (question_id);

ALTER TABLE attempt ADD COLUMN question_set_no VARCHAR(40) NULL;
CREATE UNIQUE INDEX uq_attempt_question_set_no ON attempt (question_set_no);

CREATE TABLE numbering_sequence (
  seq_key     VARCHAR(64) NOT NULL,
  next_value  BIGINT      NOT NULL,
  CONSTRAINT pk_numbering_sequence PRIMARY KEY (seq_key)
);

INSERT INTO numbering_sequence (seq_key, next_value) VALUES ('QSET', 1);
