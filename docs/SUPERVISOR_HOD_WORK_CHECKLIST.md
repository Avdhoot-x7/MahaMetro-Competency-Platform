# Supervisor and HoD work: checklist

Request date: 21 Dec 2026. Logins covered: supervisor (DEMO-SUP), HoD (DEMO-HOD), employee (for the retest flow).

## A. Supervisor home
- [x] A1 Team scores first: team score, people behind the goal, safety gates, tests given out of tests available
- [x] A2 "Behind the goal" table: name, score, safety gates, tests given x of y, status
- [x] A3 Tap a row to open it: every test given (date, score, pass / fail), IDP training % and topics done
- [x] A4 Charts moved below the table

## B. Helper bot for supervisor and HoD
- [x] B1 Same bot as the employee page: drag to move, flick away, leaves after 10 seconds
- [x] B2 Angry when work is waiting, happy when all is done
- [x] B3 Supervisor messages: tests waiting (opens Assessments), practice (opens Practice), rate practical (opens My Team, scrolls to Rate practical)
- [x] B4 HoD messages: tests waiting, ratings waiting for approval (no rate-practical line: the HoD has no rating permission, see notes)
- [x] B5 Messages sorted by time left (most urgent first)

## C. 7-day deadlines
- [x] C1 Rating a practical: due 7 days after the person's latest test; shows "x days left" or "Overdue"
- [x] C2 HoD approval of a rating: due 7 days after it was saved; shows "x days left" or "Overdue"

## D. Rate practical
- [x] D1 People with no test yet cannot be rated: grey button, and the server refuses it too
- [x] D2 After saving: "You rated 80% to Rohan on C01" with "Rate another" and "Back to Home"
- [x] D3 Expandable "How the rating counts (L1 to L5)" box at the end, with real weights and worked examples
- [x] D4 The word "moderation" replaced by "Pending HoD approval" / "Approved"
- [x] D5 My Team page has a "Rate practical" section the bot scrolls to

## E. Removed
- [x] E1 "Score my team" removed (menu link and page; old link goes to Rate practical)
- [x] E2 Team IDP approval removed: no Proposed / Confirmed / Closed filters, no Confirm button
- [x] E3 HoD "Publish results" becomes "Approve ratings" (pending practical ratings only)

## F. Test, fail, IDP, retest flow
- [x] F1 Test results show on dashboards only after the test window ends
- [x] F2 Retest made automatically for every test that someone failed
- [x] F3 Retest opens on (original end date + 14 days); its window is as long as the original one
- [x] F4 Same name (+ "Retest"), topics, number of questions, timing, pass mark and settings; different questions where the bank allows
- [x] F5 Only people who failed can see the retest
- [x] F6 Retest can be started only after the person's IDP training is at 100%
- [x] F7 Status shown in team and department lists: "Under IDP", then "Under retest"

## G. Checks
- [x] G1 Automated tests pass (plus new tests for the new rules)
- [x] G2 Browser walk-through as supervisor and HoD, at phone size

## Notes
- Score my team is gone. HoD "Publish results" is now "Approve ratings". It lists only practical ratings, grouped by supervisor, each with a 7-day timer. There is an Approve button per rating and "Approve all" per supervisor.
- Test results now count on dashboards only after the test's closing date. A background job releases them every 5 minutes. A test with no closing date shows at once.
- Practical ratings count only after HoD approval.
- "Has taken a test" also counts a test score that was imported or recorded earlier, not just an attempt on this site.
- Retests are made by a background job (every 10 minutes) for tests that ended with at least one fail. A retest is made once per test and is not made for a retest. People who missed the test without sitting it don't get a retest, because only people who sat and failed can see it.
- The HoD has no "rate practical" permission, so the HoD bot shows tests and approvals only.
- Executive login unchanged this round. The question from last round (executives publishing for all departments) no longer applies, because only practical ratings are approved now.
- Tests: 201 of 202 pass. The only failure is the old Gravitas security test, which was already failing before. 4 new tests are in SupervisorWorkTest.
- Data added to the dev database during the check: a practical rating of 80% for Asha Kulkarni (DEMO-EMP1) on B01, pending HoD approval.
