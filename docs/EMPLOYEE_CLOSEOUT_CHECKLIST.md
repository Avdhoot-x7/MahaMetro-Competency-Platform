# Employee side close-out: goal checklist

Status key: [ ] to do · [x] done · [~] done with a note

## A. Test logic (most important)
- [x] A1. Answer is saved on "Save & Next". Cause found: the camera was removed from the exam screen, but the server still demanded a camera photo before accepting any answer, so every answer was silently refused. The leftover camera rule is now off everywhere. Checked in the database: the chosen option is stored, and reloading shows it.
- [x] A2. No conflict between autosave and Save & Next: the latest choice wins (checked by changing an answer twice). If the server ever refuses an answer, Save & Next now stays on the question and shows the reason instead of moving on silently.
- [x] A3. Time warnings (15 / 10 / 5 / 1 min) are small (about 190px wide on a phone) and drop from the very top of the screen.

## B. AI Studio (question programmer)
- [x] B1. Difficulty mix: Easy / Medium / Hard %, default 20 / 50 / 30, live split and colour bar, must add up to 100 (checked on screen and on the server).
- [x] B2. Normal 5-question preview gives 2 hard (DoD 4), 2 medium (DoD 3), 1 easy (DoD 2). Checked with a real preview.
- [x] B3. Batch size is a number field, 1–100 (was fixed at most 25).
- [x] B4. Revise loop: review → write changes under the review → "Apply changes & generate again" → repeat. Every round's notes are kept and sent together, and also with the final batch. "Start over" clears them.
- [~] B5. The final "generate full batch" save was not run in the browser, so no test drafts went into your bank. The split logic has its own automated test.

## C. Question Bank Explorer
- [x] C1. Search works across the whole bank (code, English or Marathi words, competency code). Cause: question text is encrypted in the database, so the old search could never match it. Sealed (approved exam) questions match by code only, so their wording stays hidden.

## D. Home page helper bot
- [x] D1. Angry conductor bot (red signal light, frown, steam) with a pointing hand when tests are pending: "Take your test now".
- [x] D2. Happy bot (green light, smile, waving, holding a training book) when no tests are left: "Let us do some training" (opens the IDP, or Practice if there is no plan).
- [x] D3. Drag it anywhere; flick it or push it off the edge and it flies away.
- [x] D4. Leaves by itself after 10 seconds; comes back on reload.

## E. IDP page
- [x] E1. One table of every topic needing training, lowest score first; safety topics marked red.
- [x] E2. Fits an Android screen with no sideways scroll (checked: page width = screen width). "Start training" opens the same study window as before; tapping the topic name opens its study material and wrong answers.
- [~] E3. A topic's page lists only that topic's wrong answers, and the result page lists all of them. Note: approved exam questions are sealed, so their wording is never shown back to employees (security rule from the requirements). Only unsealed and practice questions appear in these lists.

## F. My Results page
- [x] F1. Order: result card → readiness strip → test results → topic scores (topic scores moved to the end).
- [x] F2. Test results newest first, 5 at a time in the same space, with Newer / Older (1–5, 6–10, 11–12 checked).

## G. Practice page
- [x] G1. Small "Choose what to practise" dropdown under the heading, closed by default, closes when tapping elsewhere.
- [x] G2. Then the colour key, then "For my role" rows as before.

## H. Look and feel
- [x] H1. Station theme on employee pages: a metro route line with stations across the top of each page, station-sign section headings, a departure-board welcome card with a train running along the track, platform-indicator colours, and a yellow tactile platform edge at the bottom. Pure CSS and tiny inline drawings: nothing extra to download.
- [x] Notices on home and My Results are shorter and narrower, and appear at the top over the header.

## I. Checks
- [x] I1. Build passes. Automated tests: see the final message.
- [x] I2. Checked in the browser (desktop and phone size): saving answers, time warning position, bot (moods, drag, flick, 10-second exit), IDP table, results pager, practice dropdown, AI Studio mix and revise loop, QB search.
