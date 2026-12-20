-- V30: Phase 2 sealed question bank
-- 1. A question is in exactly one pool. Practice shows answers and explanations, so an item used in practice
--    can never be used in an official paper. Items V26 had marked 'both' are split evenly between the pools.
UPDATE question SET pool = 'exam' WHERE pool = 'both' AND MOD(id, 2) = 0;
UPDATE question SET pool = 'practice' WHERE pool = 'both';
UPDATE question SET pool = 'exam' WHERE pool NOT IN ('exam', 'practice');

-- 2. Question wording, options and solutions are stored encrypted (AES-256-GCM). Encrypted text is longer
--    than the plain text, so the short text columns are widened.
ALTER TABLE question MODIFY COLUMN stem_en TEXT NOT NULL;
ALTER TABLE question MODIFY COLUMN stem_mr TEXT NULL;
ALTER TABLE question MODIFY COLUMN solution_text TEXT NULL;
ALTER TABLE question_option MODIFY COLUMN text_en TEXT NOT NULL;
ALTER TABLE question_option MODIFY COLUMN match_en TEXT NULL;
ALTER TABLE question_option MODIFY COLUMN match_mr TEXT NULL;
