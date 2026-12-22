# Supervisor, HOD and Executive logins: goal checklist

Date: 2026-12-21. Same rules as the employee close-out: phone first, no sideways scroll, a way home on every page.

Found by walking through DEMO-SUP, DEMO-HOD and DEMO-MGT on a phone-size screen (375 px).

## A. Their own IDP (supervisor and HOD also take tests)
- [x] A1. Supervisor and HOD can open **My IDP** (their own topics, search, training page), not only the team list.
- [x] A2. Tabs at the top of the IDP page: **My IDP** and **Team IDPs**.
- [x] A3. The "Training due" alert, the IDP menu link, the "My IDP" button on the home page and the training page all lead to My IDP. "Confirm Team IDPs" leads to the team list.
- [x] A4. Training score, "Practice done", "Training done" and the reset rule work for them exactly as for employees. Checked: the supervisor opened both links for Safety Culture and got 50%.

## B. Team IDP list (supervisor, HOD, executive)
- [x] B1. One row per person (their latest plan). Older plans appear only under the Proposed/Confirmed/Closed filters. The leader's own plan is not in the team list; it is under My IDP.
- [x] B2. A search box: name, staff ID or percentage.
- [x] B3. A **Training** column: each person's average training score, a bar and "x of y topics trained" (or "Training done").
- [x] B4. Back to Home at the top and the bottom.

## C. Notices and navigation (all three)
- [x] C1. Green or red save messages close on a left or right swipe on every page; a small nudge springs back. (The floating notices on employee pages already did this.)
- [x] C2. Back to Home at the top and the bottom of Score my team and Publish results. Back to Home at the bottom of Team, Department, Org, Staff results, Rate practical and Moderation (they already had one at the top).
- [x] C3. Signing in never lands on someone else's old training or plan link (that showed a "not found" page). It goes to Home.

## D. Phone layout
- [x] D1. The Staff results filter (search and dropdowns) stacks neatly: search on its own line, then two dropdowns per row.
- [x] D2. On Score my team, each person is a card with a full-width score box, remark and Save button.
- [x] D3. The number tiles on the Team, Department and Org dashboards sit two per row on a phone.
- [x] D4. Extra: the Department "Readiness Health" strip was cut off on the right. It now wraps.

## E. Bugs
- [x] E1. Publish results: the department picker did nothing (the site's security rule blocked it). Fixed and checked: choosing Operations reloads the page for Operations.
- [x] E2. Executive: "My Results" showed an empty "Not tested yet" page. People who don't take tests are now sent to Home.
- [x] E3. Extra: the executive's Publish results page said only "No staff found in this department". It now explains that each HoD publishes their own department, with a "See departments" button.

## F. Check
- [x] F1. Automated tests: 196 of 197 pass. The one failure is the old Gravitas test, which was failing before. The 2 new tests cover the leader IDP views and the executive redirect.
- [x] F2. Walked through the supervisor, HOD and executive logins in the browser at phone size. The Assessment Cell login was used only to test the department picker.

## Notes
- **Opening My IDP creates a plan.** The first time a supervisor or HOD opens My IDP, a plan is created for them from their scores, the same way it works for employees. Doing that created a plan for DEMO-SUP on this server.
- **Test progress was left on DEMO-SUP:** both Safety Culture links were opened, so that topic shows 50%.
- **Open question:** should executives also be able to publish results for any department? Right now only the HoD (and the Assessment Cell or admin) can.
