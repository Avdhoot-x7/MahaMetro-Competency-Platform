-- V26: Make the approved V17 competency question bank eligible for both formative practice drills
-- and official scheduled assessments (T0/T1/T2/T3) via PaperAssemblyService.

UPDATE question
SET pool = 'both'
WHERE status = 'APPROVED'
  AND pool = 'practice'
  AND topic_no IS NOT NULL
  AND topic_no <> '';
