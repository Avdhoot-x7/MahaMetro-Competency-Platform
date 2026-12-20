-- V27: Wire verified visual and video media assets for D08-0003 and D08-0005 signal questions.

UPDATE question
SET media_ref = '/images/signal-at-danger.svg'
WHERE code = 'D08-0003'
  AND (media_ref IS NULL OR media_ref = '');

UPDATE question
SET media_ref = '/videos/signal-aspect-clip.mp4'
WHERE code = 'D08-0005'
  AND (media_ref IS NULL OR media_ref = '');
