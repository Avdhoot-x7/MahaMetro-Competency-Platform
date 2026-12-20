-- V24: Separate Programmer draft_checked flag from SME review_checked & widen attempt_item.topic_no

ALTER TABLE question ADD COLUMN draft_checked TINYINT(1) NOT NULL DEFAULT 0;
ALTER TABLE attempt_item MODIFY COLUMN topic_no VARCHAR(60) NOT NULL;
