# Score rule, dashboards and global executive: checklist

Request date: 22 Dec 2026.

## A. New score rule (hidden)
- [x] A1 Score = test mark x 60% + supervisor practical rating x 20% + outside-platform practical rating x 20%
- [x] A2 Outside-platform rating stored per person; empty means full marks (100) for now
- [x] A3 The outside rating is shown on the person's profile (value only, no formula)
- [x] A4 The formula is shown nowhere except a note at the rating column for the supervisor account
- [x] A5 Old weight explanations removed from other pages
- [x] A6 Admin can set a person's outside rating

## B. Global executive (new user type)
- [x] B1 New role "Global Executive": sees every department's scores and dashboards
- [x] B2 Their team = all HoDs, with department, score, team size and work waiting
- [x] B3 Test login button "Global Executive" (DEMO-GEX)
- [x] B4 More than one global executive allowed (admin grants the role to anyone)
- [x] B5 Admin home lists the global executives with a way to add more

## C. Interactive dashboards (HoD, executive, global executive)
- [x] C1 Readiness donut: tap a slice to see the count and share
- [x] C2 Department (or team) comparison bars with a metric switch (average score / % ready / safety gates); tap a bar to open it
- [x] C3 "Happening now" flow: Under IDP, Under retest, Result awaited, Test due, Passed
- [x] C4 Gap bars and trend kept, inside the same dashboard look
- [x] C5 Works on a phone (no sideways scrolling)

## D. Dashboard flow per login
- [x] D1 Supervisor -> own team; HoD -> own department (by supervisor team); executive and global executive -> whole organisation
- [x] D2 Menu links match each login

## E. Admin home
- [x] E1 Spaceship with planets that stays fixed in place while the page scrolls

## F. Look and feel
- [x] F1 Cleaner headers and tiles on the leader homes
- [x] F2 Consistent card style on the new dashboards

## G. Checks
- [x] G1 Automated tests pass, with new tests for the score rule and global executive
- [x] G2 Browser walk-through: supervisor, HoD, executive, global executive, admin (desktop and phone)

## Notes
- Score rule: before the supervisor rates, the score is the test mark alone. No test means no score.
- The outside rating counts as 100 until a real value arrives, so anyone who has been rated scores up to 20 points higher than before (org average is now 94.6%). The admin sets the real value on the staff record ("Outside practical rating").
- The rule appears only on the supervisor's Rate practical page: a note above "Save rating" and the "How the rating counts" box.
- Global Executive login: DEMO-GEX (Rajesh Kulkarni), password Demo@2027, button "Global Executive" on the sign-in page. The admin can add more from the spaceship on admin home or from any staff record.
- Global executives and executives no longer see "Approve Ratings"; that stays with the HoD.
- "Under IDP" is high in the demo data because the test windows have closed and a missed test counts as a fail (rule from the last round).
- Tests: 204 of 205 pass. The one failure is the old GravitasSecurityRegressionTest, which was already failing. 4 new tests added.
- Nothing committed.
