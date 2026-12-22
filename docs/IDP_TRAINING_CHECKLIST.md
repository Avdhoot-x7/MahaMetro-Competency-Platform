# IDP training round: goal checklist

Status key: [ ] to do · [x] done · [~] done with a note

## A. My Results page
- [x] A1. Tapping the "Safety topics" tile shows only the safety topics and scrolls down to them in the topic table (groups opened).

## B. Top notifications
- [x] B1. Swiping a top notification left or right closes it (phone and mouse drag), as well as the cross.

## C. IDP page
- [x] C1. Search box: filter rows by topic name or by percentage (e.g. "safety", "40", "40%").
- [x] C2. "Back to Home" button at the start and at the end of the IDP section.
- [x] C3. Remove the note "Tap a topic name to see its study material…".

## D. Training page ("Start training")
- [x] D1. "Start training" opens a training page for that topic with 3 parts:
  1. Downloadable files with a Download button (starts the download of the uploaded document).
  2. Links with an Open link button.
  3. Practice test with a Start practice test button (opens that topic's practice directly).
- [x] D2. Any part that is missing: button greyed out with the label "Not available".
- [~] D3. Links can be web addresses or pages of this site (most uploaded links today are "/practice/…"). Download was checked by the automated test only: no file is uploaded on this server yet.

## E. Training score and "done"
- [x] E1. Each IDP row shows a training score built from the parts that exist:
  - Files: share of files downloaded.
  - Links: share of links opened.
  - Practice: best practice score for the topic.
  - The score is the average of the available parts only (if only 1 part exists, only that part counts).
- [x] E2. Practice done anywhere counts (from the IDP or straight from the Practice section) and marks "Practice done" on the row.
- [x] E3. When every available part is done, the row is marked "Training done".
- [x] E4. Built so other sources can be added later (one place lists the parts).
- [x] E5. Reset: when a new test covering the topic is set up for the person, that topic's training progress (downloads, links, practice results) starts again from zero.

## F. Checks
- [x] F1. Build passes; 194 of 195 automated tests pass (the 1 failure was already there). New tests cover the scoring, "done" and reset rules.
- [x] F2. Checked in the browser on phone size: safety tile, swipe-close, IDP search, training page, download/link/practice scoring, reset.
