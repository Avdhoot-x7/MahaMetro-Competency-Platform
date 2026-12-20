# Requirements notes and next-phase plan (from the 5 documents of 11 Dec 2026)

Prepared 12 Dec 2026. Covers the five documents added on 11 Dec 2026, checked against the Java 17 / Spring Boot / MySQL code at commit `5ce00e6`.

| # | Document | What it is |
|---|----------|------------|
| 1 | `MahaMetro_Competency_Platform_Requirement_Specification_v4 (1).docx` (SRS v4, 6 Nov) | Addendum to the SRS. It **governs** wherever it overlaps other documents. Requirement IDs REG, MD, QB, GEN, TST, DEL, SCR, BHV, DSH, AUT, NFR, plus Appendix A (260 sub-competencies with max DoD) |
| 2 | `Question_Bank_Generation_and_Assessment_Spec (2).docx` (QB spec v2, 18 Nov) | Developer spec for the AI generator, the R1–R10 checks, item analysis and the 20 behaviour measures. **New in v2:** §11 bank-build strategy and §12 master questions and variants, plus standards fixes G1–G12 |
| 3 | `MahaMetro_SubCompetency_Role_Marking (1).xlsx` | Sheet for SMEs to mark the required level (0–5) per sub-competency × role family |
| 4 | `QUESTION_WRITING_GUIDE.pdf` (CoE v1.3) | The 10 writing rules, worked examples, a checklist, and the item-analysis thresholds |
| 5 | `Student Characterization Through Online MCQ-Based Examinations.pdf` | 20 behaviour methods in 5 groups, reported under 6 categories, with priority on methods 9–16 |

---

## 1. Key requirements

### 1.1 Agreed decisions (SRS v4 §2, 6 Nov review)
| # | Decision |
|---|----------|
| D1 | A single-correct item has a pool of **1 correct + 5 distractors**. Each instance shows 4 options: the key plus 3 random distractors, in shuffled order. The same candidate never gets the same combination twice |
| D2 | Claude generates the items. SMEs review, correct and approve every item before use |
| D3 | **200 items per sub-competency per role family** (50 practice, 150 final) |
| D4 | 5 DoD levels set by SMEs, then recalibrated from response data. Time per item depends on DoD |
| D5 | All 20 characterization methods are implemented, with priority on 9–16 (solution engagement and learning) |
| D6 | Self-registration first. SAP becomes the master source later (phase 2) |
| D7 | Claude produces audio and video items. SMEs validate them and send corrections against timestamps |

### 1.2 Structure
- 44 approved competencies (6 Core, 7 Behavioural, 31 Domain) plus **8 proposed project competencies D32–D39**.
- **260 sub-competencies**, 5 per competency, coded `D07.3`. 85 are safety-critical sub-competencies; 17 competencies are safety-critical.
- Each sub-competency has a **max DoD (2–5)**. Every sub-competency still has DoD 1 and DoD 2 items. Only 6 stop at DoD 2: C02.1, C02.2, C03.1, D03.5, D23.5 and D30.1.
- Hierarchy: Competency → Sub-competency → Topic → Sub-topic, with bilingual names.
- 16 role families plus 3 proposed project families: **PCV, PSI, PTC** (PJ is narrowed).
- Organisation: Department → Section → Designation → Role family. Reporting line: candidate → supervisor → HoD.

### 1.3 DoD (SRS §6.3 and Appendix A)
| DoD | Tests | Time (SRS) | Bloom (QB §5) | Band | Expected p |
|-----|-------|-----------|---------------|------|-----------|
| 1 | Recall | 45 s | Remember | easy | 0.75–0.85 |
| 2 | Understanding / simple application | 60 s | Understand | easy | 0.65–0.80 |
| 3 | Routine application | 90 s | Apply | medium | 0.50–0.70 |
| 4 | Analysis, fault finding | 120 s | Analyse | hard | 0.40–0.60 |
| 5 | Judgement in complex or emergency cases | 180 s | Analyse | hard | 0.30–0.50 |

- Media items add the clip length. Passages add 3 s per 10 words.
- Difficulty must come from the **situation**: more interacting conditions, closer distractors, multi-step reasoning. Tricky wording, double negatives, rare facts and long reading are not allowed.

### 1.4 Question formats and logic (SRS §6.1, QB §4 and §6)
| Format | Pool written | Shown | Scoring |
|--------|-------------|-------|---------|
| Single | 1 + 5 distractors | 4 (key + 3 random) | 1/0, no negative marking |
| Multi | up to 4 correct + 5 distractors | 4, of which 1–3 correct | (correct ticked − wrong ticked) ÷ correct shown, floor 0 |
| SJT | 4 graded options | 4 | Weight of the chosen option (e.g. 1.0 / 0.3 / 0.2 / 0) |
| Match | 6 pairs | 4 pairs, right side shuffled | Share of correct pairs |
| True/False | ≥ 3 true + 3 false statement versions | 1 | 1/0 |
| Sequence | steps | all | Share in the correct position |
| Numeric | template (formula, ranges, units, rounding) | new values per instance | 1 if within tolerance |
| Fill blank | accepted answers in EN and MR | — | Unmatched text goes to manual scoring |
| Paragraph | 1 passage + 3–5 linked items (QB says 2–4) | all together | Per linked item |
| Audio/video | clip + any format | — | As for the format; replay limit of 2 in final tests |
| short_text, audio_response | rubric | — | Marked by the Cell |

Content categories are a separate tag: basic concept, formula, SJT, real-time scenario, safety, procedure/SOP, equipment/fault-finding.

### 1.5 Writing rules R1–R10 (guide v1.3 and QB §4). Block = never reaches review; warn = shown to the reviewer
- **R1** Starts from a real job situation (stem ≥ 25 words; flag "What is" or "Define"). *warn*
- **R2** Tests one point (one competency, at most one "?"). *block*
- **R3** Every distractor has a `misconception`. *block*
- **R4** Option count by type. *block* (SRS D1 changes this to a pool of 6.)
- **R5** Longest ÷ shortest option ≤ 1.5, in EN and MR separately; the key is not the unique longest. *warn*
- **R6** No all/none of the above or "both A and B", including the Marathi forms. *block*
- **R7** No absolute words in distractors, no hedge words only in the key, no stem word echoed only in the key. *warn*
- **R8** No negative stem; if one is needed, a single capitalised NOT. *warn*
- **R9** `source_ref` (must match the reference library) and a rationale are present. *block*
- **R10** Full Marathi, with technical terms kept in English. *block* if empty, *warn* if the length ratio is off. A back-translation check also runs.
- Duplicates: SRS says > 85% similarity in the same sub-topic. QB says > 0.90 embedding similarity.
- Safety-critical competencies always get `needs_sme_validation = true`.

### 1.6 Item lifecycle, review and generation
- SRS lifecycle: AI draft → SME review → Reviewer approval → Active → Under revision → Retired. Every change is versioned.
- Review routes (QB §11 step 7):
  - Exam, safety-critical: **2 independent SMEs**, then a language editor, then Cell approval.
  - Exam, other: 1 SME + 1 peer, then a language editor, then the Cell.
  - Practice: 1 SME, then a language editor, then the Cell on a 10% sample.
- Generation: batches of 5 per competency, level and type; JSON-only output; prompt is versioned; temperature 0.3 for rules items and 0.7 for SJT; 1 retry with the validator's messages. Inputs: a **reference library** and a **misconception library (10–20 per sub-competency)**. Draft 1.5× the matrix count.
- SME screen shows the draft beside its cited source passage, with one-click accept, edit or reject. Rejection reasons feed back into the prompt.
- Capacity: about 100 items per SME per week.
- **Master questions and variants (QB §12):** an `ItemModel` holds slots, constraints, a `key_rule` (formula or SME-signed decision table) and an option pool with `correct_when` and `plausible_when`. It expands into 3–5 variants from a reproducible seed.
  - Variant kinds: surface, decision, calculation.
  - A family counts as **one item** for pool size and exposure, never sits in both practice and exam, and never appears twice in one test.
  - A surface variant of a family the person has already seen is never served. Decision and calculation variants of a seen family are allowed only in a later cycle.
  - Sampled review: 15% of variants, at least 3 per family. For safety-critical models, every decision variant is reviewed.
- Enemy groups: items in one group never appear in the same test.
- Excel template generator (GEN-09 to GEN-12): drop-downs, a hidden version and unit code, an import report, and accepted rows go to review only. Bank export uses the same template.

### 1.7 Numbering
- Item: `D07-03-4-0118` (competency, sub-competency, DoD, serial), with `v2`, `v3` added on edit.
- Instance: item ID plus an instance serial. Stores the options shown, their order and the generated values.
- Question set: `RF05-F-2026H2-000342` (role family, P or F, cycle, serial). Unique across the platform.

### 1.8 Tests, blueprint and safety
- Practice: any time, unlimited, solutions shown (default after submission), not proctored, does not count.
- Final: scheduled window, entry closes 15 minutes after start, one attempt, proctored, counts. Shows topic-level feedback only.
- Blueprint per sub-competency sets the item count and the format, category and DoD mix. It is versioned and needs reviewer approval.
- DoD mix: SRS says **20% at L−1, 50% at L, 30% at L+1**, capped at the sub-competency's max DoD.
- QB adds:
  - 30/50/20 easy/medium/hard;
  - ≥ 60% Apply or Analyse, ≤ 15% Remember;
  - ≥ 4 items per safety-critical competency (8–10 in decision tests);
  - exposure under 30%;
  - 5–10% unscored **pretest** items;
  - comparable versions (mean expected p within ±0.05).
- If the bank cannot meet a blueprint, assembly stops and the Cell is alerted before the window opens.
- **Safety section** is mandatory for role families with safety-critical competencies. Pass mark 80%.
  - Failing it is a **red flag**: readiness becomes Red and the overall result cannot be Pass.
  - Alerts go to the candidate, supervisor, HoD and Safety within 15 minutes, with escalation after 2 working days.
  - An automatic remedial plan is created, followed by a retest.

### 1.9 Delivery and scoring
- Every answer and change saves immediately; the attempt resumes after a disconnection.
- Overall timer, with an optional hard per-item lock per section.
- Question palette, mark for review, forward-only sections, EN/MR toggle per item (the language used is recorded).
- Full screen. Tab, copy and idle events are logged; 5 events flag the attempt.
- Auto-submit, then a receipt with the question set number.
- Competency score 0–100, DoD-weighted, then mapped to a level using the panel's `cut_score` table (no hard-coded cuts). Gap = required − attained.
- Safety-critical with a practical: attained level = min(composite, practical). Within 1 SEM of the cut → **Borderline**.
- Retest: 2 per competency per cycle, 14 days apart, only after a completed remedial plan, always a new version.
- Challenges within 3 days; an upheld challenge rescores everyone who received that item.
- Decision tests need KR-20 ≥ 0.80, or results are held.

### 1.10 Item analysis
- Nightly job:
  - p-value and point-biserial; flags are provisional at 20 responses and confirmed at 100;
  - p < 0.30 or > 0.85, or r < 0.20 → back to the panel; r < 0 → removed at once;
  - a distractor chosen by < 5% → replace it; a distractor with positive correlation → check for a second key;
  - band two steps away from the generation band → review the level.
- Per cycle: KR-20 / alpha and SEM, Mantel-Haenszel DIF (language, gender, age band, department; category C is removed), weighted kappa for double-marked practicals, and 2PL IRT once there are 200 responses.

### 1.11 Behaviour (characterization PDF, SRS §10, QB §7)
- 20 measures A1–E4, grouped under 6 headings. Flag cut-offs are listed in QB §7.
- Events: item_enter/leave, answer_set/change, mark_review, solution_open/item_view/close, practice_start, plus SRS extras (answer cleared, language switch, media play, focus, idle, scroll depth, return visits).
- Bands are shown against role-family peers. They appear only after **3 tests or 60 items**.
- A5 (guessing) and E1 (rule compliance) are visible to the Cell only until reviewed.
- **Never changes a score** and is never used alone for a decision. Consent is shown at registration and before each test. Retention: snapshots 90 days, events 3 years.

### 1.12 Registration, automation, dashboards and NFRs
- Registration form: Name, Employee ID, Section, Qualification, Department, Designation.
  - OTP on mobile or email; the record stays Pending (practice only) until the Cell or supervisor approves it.
  - Extended profile after approval. A designation change triggers role-change test assignment.
- Expected progression milestones at 6, 12 and 24 months. Traffic lights: On track / Behind / Critical.
- Assessment calendar: half-yearly cycles; tests are assigned automatically; papers are assembled 24 h before the window.
- Automatic triggers: new joiner gets T0 within 30 days; role change within 30 days; recertification every 12 months for safety-critical competencies; project milestone triggers (D35, D36, D38).
- Notifications by in-app, email and SMS: reminders at 7 days, 1 day and 1 hour; results; red flags; weekly HoD digest; low-bank alerts.
- NFRs: 5,000 users, 500 concurrent; next item < 1 s; answer save < 500 ms; dashboards < 3 s; DPDP Act; CERT-In audit; Devanagari rendering; mobile for practice and dashboards.

---

## 2. Conflicts between the documents (need a ruling; SRS v4 governs by default)

| # | Topic | SRS v4 | QB spec v2 / guide | Suggested ruling |
|---|-------|--------|--------------------|------------------|
| X1 | Options for single | Pool of 6, show 4 (D1) | Write 4 (R4); variants come from item models | Pool of 6. R4 check = pool ≥ 6; show 4 |
| X2 | Difficulty fields | DoD 1–5 | `target_level` + `difficulty_band` | DoD = target_level; keep band as derived |
| X3 | Time per item | By DoD (45–180 s) + 10% buffer | By qtype (45–180 s) × 1.2 | By DoD (SRS); qtype adds the media or passage allowance |
| X4 | Item code | `D07-03-4-0118` | `D01-0142`, `D04.2-M007` | SRS format for items; `<sub>-M###` for models |
| X5 | Recalibration | Propose at 50 responses; discrimination < 0.15 | Provisional at 20, confirmed at 100; r < 0.20 | QB thresholds (they match the guide) |
| X6 | Blueprint DoD mix | 20/50/30 at L−1/L/L+1 | 1 item each at L−1/L/L+1; 30/50/20 easy/medium/hard; Bloom mix | SRS percentages, with QB Bloom and safety minimums as constraints |
| X7 | Bank size | 200 per unit (60 for the pilot) | Waves; 50–80 for wave 1; counted in families | Waves per QB §11; 200 as the ceiling |
| X8 | Pools | Item is Practice **or** Final | Pool practice / exam / both | Remove "both"; enforce family and enemy separation |
| X9 | Lifecycle | AI draft → SME → Reviewer → Active → Under revision → Retired | draft → review → approved → retired | SRS states, mapped from the current statuses |
| X10 | Final-test solutions | Never item by item | T0: shown after the window closes | Open decision O5. Default: SRS (topic feedback only) |
| X11 | Behaviour bands | Developing / Steady / Strong; ≥ 3 tests | Strong / Typical / Needs attention vs peers | One band set (pick one), with the SRS minimum data rule |
| X12 | Idle and violations | Idle > 3 min; flag after 5 events | Idle > 5 min; `max_tab_switches` | Configurable per test, with SRS defaults |
| X13 | Passage size | 3–5 linked items | 2–4 | 2–5 |
| X14 | Stack | Says FastAPI / PostgreSQL / Keycloak | Refers to models.py / importers.py | Keep Java / Spring / MySQL; treat the Python as pseudocode. **Tell the client** |
| X15 | Multi options | Up to 4 correct + 5 distractors, show 4 | ≥ 5 options | SRS pool; show 4 with 1–3 correct |

---

## 3. Marking sheet status
- 260 sub-competency rows: 35 Behavioural, 30 Core, 155 Domain, 40 project (proposed). 85 are safety-critical.
- **Only 2 of 19 role families are marked: COM and IT.** The other 17 are blank.
- Over-max-DoD cells (orange; these need practical or supervisor confirmation): COM 25, IT 36.
- The sheet implies 73,000 items for COM and IT alone (before shared Core and Behavioural items). This supports the waves approach (X7).
- **Action:** chase marking for the pilot families. The plan below needs the pilot families' marking at minimum.

---

## 4. Gap analysis against the current build

| Area | Already built | Missing |
|------|---------------|---------|
| Item model | qtype, bilingual stem, rationale, source_ref, numeric/accepted answers/rubric, difficulty_band, origin, gen_*, qc_warnings, p/r/stats_n, pool, exposure, passage, option misconception/weight/seq/match | **sub_competency_code, topic/sub-topic, DoD, content category, family_id, enemy_group, variant_kind/values, irt_a/b, dif_flags, instance table** |
| Masters | — | `sub_competency` table (260 rows + max DoD + reference and misconception libraries), `item_model` table, expansion engine |
| Option pool (D1) | 4-option items | 6-option pool, per-instance draw, no repeated combination per candidate, R4/R5 rework |
| Validator R1–R10 | `QuestionQualityValidator` | Pool-of-6 rule, MR back-translation, 85/90% duplicate check |
| Generator | `AiQuestionGeneratorService`, BYOK, resource library | Batch-of-5 prompt per spec, model mode, misconception library input, source-beside-draft SME view, rejection feedback |
| Review | Approval, section locks, history | 2-SME route for safety-critical, language editor role, sampled variant review, Under-revision state |
| Excel | Employee and question import | Generated template per unit with drop-downs, hidden version, bank export |
| Tests | Blueprint/rule (competency + level), kinds PRACTICE/T0/T1–T3/EVENT, proctoring | Sub-competency rules, DoD/format/category mix, Bloom constraints, **safety section**, decision flag, reliability/SEM, pretest_pct, comparable versions, question-set number, calendar, entry window |
| Scoring | Competency score, cut scores, moderation, manual scoring | DoD weighting, Borderline/SEM, practical marks + kappa, red flag, retest rules, challenge and rescore |
| Behaviour | All 20 measures A1–E4 under 6 headings, A5/E1 masking, event log | SRS extra events (language, media, idle, scroll, clear), min-data rule, peer comparison check |
| Analytics | p, point-biserial, nightly job | 20/100 confirmation, distractor analysis, KR-20, DIF, kappa, IRT |
| Registration | Access requests, employee import | Self-registration form, OTP, Pending state, master data (Department → Section → Designation, Qualification), expected progression, versioned role profiles |
| Framework data | 44 competencies, 16 families | D32–D39, PCV/PSI/PTC, 260 sub-competencies, sub-competency-level role profile from the marking sheet |
| Automation and notifications | Expired-attempt sweeper, item-analysis scheduler | Assessment calendar, auto-assignment, triggers (joiner, role change, recert), email/SMS/in-app notifications, escalation, retention job |

---

## 5. Plan for the next procedure

Work is in phases, each one shippable on its own. Flyway migrations continue from **V34**.

### Phase 0: confirm inputs (Maha Metro / CoE; runs alongside Phase 1)
1. Rulings on conflicts X1–X15 and open decisions O1–O10 (send §2 of this note).
2. Pilot role families (wave 1: C01, D01–D05, D13 for 2 pilot departments) and their **completed marking sheet**.
3. Master lists (departments, sections, designations → family, qualifications) and the reporting hierarchy.
4. Reference documents and misconception lists for the wave-1 sub-competencies. IT approval to send them to Claude.
5. SME, reviewer and language-editor panels with weekly capacity. SMS and email gateway details.

### Phase 1: structure foundation (about 1 week)
> **Status 12 Dec 2026: built.** Includes migration `V34__sub_competency_structure.sql`, the pages `/admin/framework/sub-competencies` and `/admin/framework/role-marking`, and `SubCompetencyPhase1Test`. The real marking workbook imports cleanly: COM has 158 required, IT has 207, and 25 and 36 cells respectively are above max DoD. Still open: Marathi names for the 260 sub-competencies (language editor), and backfilling `sub_competency_code` on existing questions (done with the Phase 2 editor).

- V34: `sub_competency` table (code, competency, EN/MR names, safety-critical, max DoD, DoD 4–5 descriptor, reference docs, misconceptions). Seed all 260 from Appendix A.
- Add D32–D39 (marked proposed) and the PCV, PSI and PTC families.
- V35: `role_profile_sub` (family × sub-competency × required level), versioned. Build an **importer for the marking xlsx** that loads COM and IT now and the other families as they arrive.
- Topic and sub-topic tables. Add `sub_competency_code`, `topic`, `dod`, `content_category` to `question`. Backfill existing items.
- Admin UI to browse, edit and approve sub-competencies and their libraries.

### Phase 2: item and option model (about 1–1.5 weeks)
> **Status 18 Dec 2026: built.** Migration `V35__option_pool_and_numbering.sql`; tests `OptionDrawTest` and `ItemModelPhase2Test`.
> - **Option pool (D1, QB-05):** `OptionDraw` shows 4 options per instance: single = correct + 3 of the distractors; multi = 4 with 1–3 correct; match = 4 of the pairs. The same candidate never gets a combination twice while unused ones remain, and the correct option is never the only longest one shown. Items with 4 options or fewer show them all, so the current bank works unchanged. Used in official papers and practice drills. Marking counts only the options shown.
> - **Instances (QB-13):** no separate table. Each `attempt_item` is the instance: options shown in order (`shuffled_option_ids`), `instance_code` (item code + `-I` + serial) and `generated_values` (for Phase 3 templates).
> - **Question set number (QB-14):** `attempt.question_set_no`, e.g. `SC-F-2026H2-000001`, from one platform-wide counter (`numbering_sequence`). Shown on the submission receipt.
> - **Item code (QB-12):** `ItemCodeService` gives `D07-03-4-0118`-style codes when an item is tagged with sub-competency and DoD. The serial is per competency. The code is fixed after approval. Version suffix shown as `…v2`.
> - **Tagging:** the editor has sub-competency, topic, sub-topic and content category, with DoD = target level, capped by max DoD (FR-28). The new page `/questions/tagging` bulk-tags existing items, including sealed exam items (by code only).
> - **Editor pool:** drafts can add and remove options, so authors can write 6-option pools.
> - **Lifecycle (X9):** shown in SRS words (AI draft, Draft, SME review, Active, Under revision, Rejected, Retired). The stored statuses are unchanged. The separate Reviewer approval step comes with Phase 3 review routes.
> - **Validator:** D1 pool warnings (single < 6, multi distractors < 3 or correct > 4, match < 6 pairs). Near-duplicate check: a warning above 90% alike; variations of the same item are skipped. It uses word similarity for now. Phase 3 adds embeddings and drops duplicates automatically in generation.
> - **Practice/final separation (X8):** already enforced by V30.
> - **Moved to Phase 3:**
>   - true/false version pools (3 true + 3 false statements), which need the item-model engine;
>   - MR back-translation check (needs the AI);
>   - distractor analysis per instance (Phase 5).
- Option pool (D1): single items with 6 options. Add an `attempt_item_instance` table (options shown, order, generated values, instance ID).
- Per-instance draw, with a rule that the same candidate never gets the same combination twice.
- Multi, match (6 → 4) and T/F version pools.
- New item code and question-set number generators (X4).
- Lifecycle states per SRS (X9), and practice/final separation (X8).
- Update `QuestionQualityValidator` for the pool rules, the duplicate check and the MR back-translation hook. Unit tests for every qtype's scoring.

### Phase 3: generation and review pipeline (about 1.5 weeks)
- Rewrite the prompt to match QB §8: batches of 5, reference and misconception inputs, avoid-stems list, JSON schema validation, one retry, logging.
- `item_model` table plus a seeded expansion engine (`ItemModelExpander`) for calculation and decision variants. Family and enemy group fields.
- SME review screen showing the draft beside its cited source, with accept/edit/reject and reason codes fed back into the prompt.
- Review routes: 2 SMEs for safety-critical items, a language-editor role, sampled variant review.
- Excel template generator per unit (Apache POI: drop-downs, hidden version sheet), import report, bank export.
- Weekly production report: pipeline, backlog, rejection rate by rule, readiness.

> **Status (18 Dec 2026): Phase 3 built.** Migration V36. Tests: `ReviewPipelinePhase3Test` (9) and `FormulaTemplateTest` (7).
> - **Generation per sub-competency:** the Studio has a sub-competency picker, which sets:
>   - the competency;
>   - the DoD, capped at the unit's max DoD;
>   - the misconception library, used for the wrong options;
>   - the reference documents;
>   - the high-DoD task.
>
>   Drafts are tagged with the sub-competency and DoD and get structured codes. R4 now asks for a 6-option pool (1 correct + 5 wrong). Reviewers' rejection reasons from the last 90 days go into the prompt.
> - **Duplicates (GEN-05):** a generated or imported draft is dropped when either:
>   - its stem and key match an existing item, or
>   - it is more than 85% alike to an Active item of the same sub-topic or sub-competency.
>
>   Word similarity for now; embeddings are not added.
>
>   The built-in demo engine's templated drafts are only logged, not dropped. Marking now ignores any selected option the instance did not show (found by `DeliveryServiceTest`).
> - **Review desk (`/questions/review-desk`):**
>   - a queue by stage, grouped by sub-competency;
>   - the item screen shows the draft beside the stored source passage (`question.source_excerpt`, picked from the reference text when the draft is saved), with Accept, Send back and Reject;
>   - a reason code is required to reject; 12 codes are tied to rules R1 to R10;
>   - every decision is stored in `question_review_note`.
> - **Review routes** (`app.review.multi-stage`, on by default; off in the test profile so older tests keep one-step approval):
>
>   | Item | Route |
>   |---|---|
>   | Exam, safety-critical | 2 different SMEs → language editor → Cell |
>   | Exam, other | SME + a second reviewer → language editor → Cell |
>   | Practice | 1 SME → language editor (the Cell samples) |
>
>   - The item stays SUBMITTED until the last sign-off, and every approve button follows the route.
>   - Send-back, reject and recall clear the sign-offs.
>   - New role: `language_editor`, with permission `question.language`.
> - **Formula templates (GEN-04):** numeric items can carry a JSON template: variables with ranges and steps, constraints, formula, decimals, tolerance.
>   - The template is checked on save.
>   - Each exam instance draws its own values into `attempt_item.generated_values`; the stem shows them through `{{name}}` placeholders, and the answer is marked against the value computed for that instance.
>   - A small built-in parser evaluates the formula; no script engine is used.
> - **Excel per unit (GEN-09 to 12):** template and export links are on Framework → Sub-competencies.
>   - The template has drop-downs (format, DoD up to max, content category), 5 wrong-answer columns, and a hidden `_meta` sheet with version UT-1 and the unit code.
>   - The import refuses a file of the wrong unit or version, DoD above max, unknown categories, duplicates, and exported bank rows.
>   - Accepted rows go to review only. The export lists sealed items by code only.
> - **Production report (`/questions/production-report`):** for each week, the page shows:
>   - drafted, sent to review, approved, sent back and rejected, per competency;
>   - what waits at each stage;
>   - rejection reasons;
>   - SME capacity (100 items per SME per week, configurable), weeks to clear, and No SME warnings;
>   - each sub-competency's Active pool against a target (`app.production.target-per-sub`, default 30), with "to draft" = 1.5× the gap.
> - **Not done, moved on:**
>   - `item_model` with decision tables, surface and decision variant families, enemy groups and sampled variant review (Phase 4, with assembly);
>   - true/false statement pools;
>   - the MR back-translation check is still only the existing hook;
>   - practice drills do not yet use formula templates;
>   - result review pages show the stem without the instance's values;
>   - the review notes do not yet feed a per-rule rejection rate for the validator.

### Phase 4: blueprint, assembly and safety (about 1.5 weeks)
- Blueprint rules per sub-competency, with DoD/format/category mix and Bloom and safety minimums. Assembler with exposure, family and enemy limits, pretest seeding, and the comparable-version check.
- Duration from DoD timing + buffer. Entry window. Test receipt with the question-set number.
- Mandatory safety section, 80% pass mark, red-flag state that forces Red readiness, remedial plan and retest link.
- Assessment calendar entity (cycles, windows) and auto-assignment / paper assembly jobs (24 h before the window).

### Phase 5: scoring and analytics (about 1 week)
- DoD-weighted competency score, Borderline via SEM, KR-20/alpha per test, holds for decision tests.
- Practical marks table and weighted kappa. Retest rules (2 per cycle, 14 days, remedial plan done).
- Item challenges and rescoring.
- Nightly item analysis: 20/100 confirmation, distractor shares, band mismatch, variant vs family p. DIF per cycle. IRT later (once there are 200 responses).

### Phase 6: registration, master data and notifications (about 1.5 weeks)
- Self-registration with OTP, Pending → approval queue, extended profile, audit of every change.
- Master data CRUD (Department → Section → Designation → Family, qualification), expected-progression milestones, traffic-light stage.
- Notification service (in-app now; email and SMS adapters once gateway details arrive), reminders, red-flag escalation, HoD weekly digest.
- Triggers: joiner, role change, recertification. Retention job.

### Phase 7: behaviour completion and dashboards (about 1 week)
- Extra SRS events (language, media, idle, focus, clear, scroll depth, return visits).
- Minimum-data rule (3 tests or 60 items). One band vocabulary (X11).
- Dashboards:
  - Cell: bank coverage per sub-competency vs target, by DoD;
  - HoD: behind-stage, red flags;
  - all dashboards filterable and exportable to Excel and PDF.

### Phase 8: verification against acceptance criteria
- Walk through SRS §14.4 (8 scenarios) and QB §10 (about 40 checklist items) on the test server.
- Load test against NFR-02 (500 concurrent users).

**Suggested start:** Phase 1 needs no client input beyond what is already in the documents, since Appendix A and the marking sheet are enough to seed it. It unblocks every later phase.
