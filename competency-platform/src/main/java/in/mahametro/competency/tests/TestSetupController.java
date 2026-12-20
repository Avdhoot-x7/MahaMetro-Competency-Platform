package in.mahametro.competency.tests;

import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import java.security.Principal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The new test set-up (Assessment Cell and admin): name, Test or Retest, the areas questions come from
 * (competency / sub-competency / topic / sub-topic, several at once), number and type of questions, filters,
 * who takes it (departments and levels), the window, and rules. On "Create" the paper is fixed and can be
 * previewed and edited; "Create and publish" also opens it to candidates.
 */
@Controller
@RequestMapping("/admin/tests")
public class TestSetupController {

    private static final String[] MANAGE = {"test.manage", "access.manage"};
    private static final SecureRandom SEEDS = new SecureRandom();

    private final CurrentUser currentUser;
    private final TestService testService;
    private final TestPaperService papers;
    private final AssessmentTestRepository tests;
    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final in.mahametro.competency.framework.HierarchyService hierarchy;

    public TestSetupController(CurrentUser currentUser, TestService testService, TestPaperService papers,
                               AssessmentTestRepository tests, QuestionRepository questions, QuestionOptionRepository options,
                               JdbcTemplate jdbc, AuditService audit, in.mahametro.competency.framework.HierarchyService hierarchy) {
        this.currentUser = currentUser;
        this.testService = testService;
        this.papers = papers;
        this.tests = tests;
        this.questions = questions;
        this.options = options;
        this.jdbc = jdbc;
        this.audit = audit;
        this.hierarchy = hierarchy;
    }

    /** Data for the set-up form: the area tree with approved exam question counts, departments, earlier tests. */
    @GetMapping("/api/setup-data")
    @ResponseBody
    public Map<String, Object> setupData(Principal principal) {
        currentUser.requireAny(principal, MANAGE);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tree", hierarchy.tree());
        out.put("counts", papers.countsByNode());
        out.put("departments", jdbc.queryForList("SELECT DISTINCT department FROM employee WHERE active = TRUE AND department IS NOT NULL "
                + "AND department <> '' ORDER BY department", String.class));
        out.put("types", jdbc.queryForList("SELECT DISTINCT qtype FROM question WHERE status = 'APPROVED' AND pool = 'exam' ORDER BY qtype", String.class));
        out.put("earlierTests", jdbc.queryForList("SELECT id, code, title_en AS title FROM test WHERE kind <> 'PRACTICE' ORDER BY id DESC LIMIT 200"));
        return out;
    }

    /** Live count of questions that match the current choices. */
    @GetMapping("/api/available")
    @ResponseBody
    public Map<String, Object> available(@RequestParam(defaultValue = "") String scope, @RequestParam(defaultValue = "") String qtypes,
                                         @RequestParam(defaultValue = "") String dods, @RequestParam(required = false) Integer timeMin,
                                         @RequestParam(required = false) Integer timeMax, Principal principal) {
        currentUser.requireAny(principal, MANAGE);
        return papers.available(new TestPaperService.Filter(TestPaperService.split(scope), TestPaperService.split(qtypes),
                TestPaperService.split(dods).stream().filter(x -> x.matches("[1-5]")).map(Integer::valueOf).toList(), timeMin, timeMax));
    }

    @PostMapping("/setup")
    @Transactional
    public String create(@RequestParam("titleEn") String titleEn,
                         @RequestParam(value = "code", defaultValue = "") String code,
                         @RequestParam(value = "kind", defaultValue = "T0") String kind,
                         @RequestParam(value = "retestOf", required = false) Long retestOf,
                         @RequestParam(value = "scope", required = false) List<String> scope,
                         @RequestParam(value = "questionCount", defaultValue = "30") int questionCount,
                         @RequestParam(value = "allTypes", defaultValue = "false") boolean allTypes,
                         @RequestParam(value = "qtypes", required = false) List<String> qtypes,
                         @RequestParam(value = "dods", required = false) List<String> dods,
                         @RequestParam(value = "timeMin", required = false) Integer timeMin,
                         @RequestParam(value = "timeMax", required = false) Integer timeMax,
                         @RequestParam(value = "maxAttempts", defaultValue = "1") int maxAttempts,
                         @RequestParam(value = "departments", required = false) List<String> departments,
                         @RequestParam(value = "levels", required = false) List<String> levels,
                         @RequestParam(value = "startAt", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startAt,
                         @RequestParam(value = "endAt", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endAt,
                         @RequestParam(value = "durationMinutes", defaultValue = "0") int durationMinutes,
                         @RequestParam(value = "passPercent", defaultValue = "60") int passPercent,
                         @RequestParam(value = "instructionsEn", defaultValue = "") String instructionsEn,
                         @RequestParam(value = "requireFullscreen", defaultValue = "false") boolean requireFullscreen,
                         @RequestParam(value = "shuffleQuestions", defaultValue = "false") boolean shuffleQuestions,
                         @RequestParam(value = "shuffleOptions", defaultValue = "false") boolean shuffleOptions,
                         @RequestParam(value = "allowBack", defaultValue = "false") boolean allowBack,
                         @RequestParam(value = "maxTabSwitches", defaultValue = "3") int maxTabSwitches,
                         @RequestParam(value = "action", defaultValue = "create") String action,
                         Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, MANAGE);
        try {
            String title = titleEn == null ? "" : titleEn.trim();
            if (title.length() < 3) throw new IllegalArgumentException("Give the test a name.");
            if (scope == null || scope.isEmpty()) throw new IllegalArgumentException("Choose at least one competency, sub-competency, topic or sub-topic.");
            if (questionCount < 1 || questionCount > 300) throw new IllegalArgumentException("Number of questions must be 1 to 300.");
            if (passPercent < 1 || passPercent > 100) throw new IllegalArgumentException("Pass mark must be 1 to 100 %.");
            if (startAt != null && endAt != null && !startAt.isBefore(endAt)) throw new IllegalArgumentException("The end date must be after the start date.");
            String k = "T1".equalsIgnoreCase(kind) ? AssessmentTest.KIND_T1 : AssessmentTest.KIND_T0;
            if (AssessmentTest.KIND_T1.equals(k) && retestOf == null) throw new IllegalArgumentException("Choose which test this is a retest of.");
            List<String> lv = levels == null ? List.of() : levels.stream().filter(TestPaperService.LEVELS::contains).toList();

            AssessmentTest t = new AssessmentTest(code.isBlank() ? makeCode(title) : code.trim(), title, k, 60);
            t.setScopeTokens(String.join(",", scope.stream().filter(s -> s.matches("(C|S|T|ST):[A-Za-z0-9.]{1,20}")).toList()));
            t.setQtypes(allTypes || qtypes == null ? "" : String.join(",", qtypes));
            t.setDodFilter(dods == null ? "" : String.join(",", dods.stream().filter(x -> x.matches("[1-5]")).toList()));
            t.setTimeMin(timeMin != null && timeMin > 0 ? timeMin : null);
            t.setTimeMax(timeMax != null && timeMax > 0 ? timeMax : null);
            t.setMaxItems(questionCount);
            t.setItemsPerCompetency(questionCount);
            t.setMaxAttempts(Math.max(1, Math.min(10, maxAttempts)));
            t.setTargetType(AssessmentTest.TARGET_ORG);
            t.setTargetDepartments(departments == null ? "" : String.join(",", departments));
            t.setTargetLevels(String.join(",", lv));
            t.setRetestOfTestId(AssessmentTest.KIND_T1.equals(k) ? retestOf : null);
            t.setStartAt(startAt);
            t.setEndAt(endAt);
            t.setPassPercent(passPercent);
            t.setInstructionsEn(instructionsEn.trim());
            t.setRequireFullscreen(requireFullscreen);
            t.setRequireCamera(false);
            t.setShuffleQuestions(shuffleQuestions);
            t.setShuffleOptions(shuffleOptions);
            t.setShowFeedback(false);
            t.setAllowBack(allowBack);
            t.setMaxTabSwitches(Math.max(1, Math.min(20, maxTabSwitches)));

            // Check there are enough questions before saving anything.
            Map<String, Object> avail = papers.available(TestPaperService.Filter.of(t));
            long n = ((Number) avail.get("available")).longValue();
            if (n < questionCount) {
                throw new IllegalArgumentException("Only " + n + " approved exam questions match your choices; the test needs "
                        + questionCount + ". Choose more areas, relax the filters or lower the number of questions.");
            }
            long avgSecs = ((Number) avail.get("avgSeconds")).longValue();
            int minutes = durationMinutes > 0 ? Math.max(5, Math.min(360, durationMinutes))
                    : (int) Math.max(5, Math.min(360, Math.ceil(avgSecs * questionCount / 60.0 * 1.1)));
            t.setDurationMinutes(minutes);

            AssessmentTest saved = testService.createTest(t, actor);
            papers.buildPaper(saved, questionCount, SEEDS.nextLong());
            audit.record(actor.getEmpId(), "test_paper_built", "test", saved.getId().toString(), questionCount + " questions, answer key encrypted");
            if ("publish".equals(action)) {
                testService.publishTest(saved.getId(), actor);
                redirect.addFlashAttribute("successMsg", "Test " + saved.getCode() + " created and published.");
            } else {
                redirect.addFlashAttribute("successMsg", "Test " + saved.getCode() + " created as a draft. Preview it, make changes, then publish.");
                redirect.addFlashAttribute("openPreview", true);
            }
            return "redirect:/admin/tests/" + saved.getId();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
            return "redirect:/admin/tests/new";
        }
    }

    private String makeCode(String title) {
        String base = title.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (base.length() > 18) base = base.substring(0, 18).replaceAll("-$", "");
        String stamp = LocalDate.now().format(DateTimeFormatter.ofPattern("yyMMdd"));
        String code = (base.isEmpty() ? "TEST" : base) + "-" + stamp;
        int i = 2;
        String c = code;
        while (tests.existsByCode(c)) c = code + "-" + i++;
        return c;
    }

    /* ---------- Preview and edit of the fixed paper ---------- */

    private AssessmentTest load(Long id) {
        return tests.findById(id).orElseThrow(() -> new IllegalArgumentException("Test not found: " + id));
    }

    /** The whole paper with wording, options, the correct answers and solutions (for the preview window). */
    @GetMapping("/{id:\\d+}/api/paper")
    @ResponseBody
    @Transactional
    public Map<String, Object> paper(@PathVariable Long id, Principal principal) {
        Employee me = currentUser.requireAny(principal, MANAGE);
        AssessmentTest t = load(id);
        List<Map<String, Object>> slots = papers.slots(id);
        List<Long> ids = new ArrayList<>();
        slots.forEach(s -> { if (s.get("question_id") != null) ids.add(((Number) s.get("question_id")).longValue()); });
        Map<Long, Question> byId = new HashMap<>();
        questions.findAllById(ids).forEach(q -> byId.put(q.getId(), q));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> s : slots) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("slot", ((Number) s.get("slot")).intValue());
            Object qid = s.get("question_id");
            Question q = qid == null ? null : byId.get(((Number) qid).longValue());
            if (q != null) m.put("question", questionJson(q));
            out.add(m);
        }
        audit.record(me.getEmpId(), "test_preview_viewed", "test", id.toString(), t.getCode());
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("code", t.getCode());
        res.put("title", t.getTitleEn());
        res.put("kind", t.getKindLabel());
        res.put("durationMinutes", t.getDurationMinutes());
        res.put("status", t.getStatus());
        res.put("editable", AssessmentTest.STATUS_DRAFT.equalsIgnoreCase(t.getStatus()));
        res.put("slots", out);
        res.put("problems", papers.paperProblems(id));
        return res;
    }

    private Map<String, Object> questionJson(Question q) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", q.getId());
        m.put("code", q.getCode());
        m.put("type", q.getQtype());
        m.put("dod", q.getDod() != null ? q.getDod() : q.getTargetLevel());
        m.put("seconds", q.getTimeSeconds());
        m.put("status", q.getStatus());
        m.put("stem", q.getStemEn());
        m.put("stemMr", q.getStemMr());
        m.put("solution", q.getSolutionText() != null && !q.getSolutionText().isBlank() ? q.getSolutionText() : q.getRationaleEn());
        List<Map<String, Object>> opts = new ArrayList<>();
        for (QuestionOption o : options.findByQuestionIdOrderByOrdAsc(q.getId())) {
            Map<String, Object> om = new LinkedHashMap<>();
            om.put("id", o.getId());
            om.put("text", o.getTextEn());
            om.put("correct", o.isCorrect());
            om.put("why", o.getMisconception());
            opts.add(om);
        }
        m.put("options", opts);
        return m;
    }

    private void requireDraft(AssessmentTest t) {
        if (!AssessmentTest.STATUS_DRAFT.equalsIgnoreCase(t.getStatus())) {
            throw new IllegalStateException("The paper can only be changed while the test is a draft (before publishing).");
        }
    }

    @PostMapping("/{id:\\d+}/api/slot/{slot:\\d+}/clear")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> clear(@PathVariable Long id, @PathVariable int slot, Principal principal) {
        Employee me = currentUser.requireAny(principal, MANAGE);
        try {
            AssessmentTest t = load(id);
            requireDraft(t);
            papers.clearSlot(t, slot);
            audit.record(me.getEmpId(), "test_slot_cleared", "test", id.toString(), "slot " + slot);
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    public record Fill(Long questionId) {}

    @PostMapping("/{id:\\d+}/api/slot/{slot:\\d+}/fill")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> fill(@PathVariable Long id, @PathVariable int slot, @RequestBody Fill body, Principal principal) {
        Employee me = currentUser.requireAny(principal, MANAGE);
        try {
            AssessmentTest t = load(id);
            requireDraft(t);
            if (body == null || body.questionId() == null) throw new IllegalArgumentException("Choose a question.");
            papers.fillSlot(t, slot, body.questionId());
            audit.record(me.getEmpId(), "test_slot_filled", "test", id.toString(), "slot " + slot + " <- " + body.questionId());
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/{id:\\d+}/api/candidates")
    @ResponseBody
    public List<Map<String, Object>> candidates(@PathVariable Long id, @RequestParam(defaultValue = "") String q, Principal principal) {
        currentUser.requireAny(principal, MANAGE);
        return papers.candidates(load(id), q);
    }

    public record OptionEdit(Long id, String text, Boolean correct) {}

    public record QuestionEdit(String stem, String solution, List<OptionEdit> options) {}

    /** Edits a question's wording, answers and solution from the preview (draft tests only). Recorded in the audit log. */
    @PostMapping("/{id:\\d+}/api/question/{qid:\\d+}")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> editQuestion(@PathVariable Long id, @PathVariable Long qid, @RequestBody QuestionEdit e, Principal principal) {
        Employee me = currentUser.requireAny(principal, MANAGE);
        try {
            AssessmentTest t = load(id);
            requireDraft(t);
            Integer onPaper = jdbc.queryForObject("SELECT COUNT(*) FROM test_item WHERE test_id = ? AND question_id = ?", Integer.class, id, qid);
            if (onPaper == null || onPaper == 0) throw new IllegalArgumentException("That question is not on this paper.");
            Question q = questions.findById(qid).orElseThrow(() -> new IllegalArgumentException("Question not found"));
            if (e.stem() == null || e.stem().isBlank()) throw new IllegalArgumentException("The question text cannot be empty.");
            List<QuestionOption> current = options.findByQuestionIdOrderByOrdAsc(qid);
            if (e.options() != null) {
                for (OptionEdit oe : e.options()) {
                    for (QuestionOption o : current) {
                        if (o.getId().equals(oe.id())) {
                            if (oe.text() != null && !oe.text().isBlank()) o.setTextEn(oe.text().trim());
                            if (oe.correct() != null) o.setCorrect(oe.correct());
                        }
                    }
                }
                long correct = current.stream().filter(QuestionOption::isCorrect).count();
                if (correct < 1) throw new IllegalArgumentException("Mark at least one correct answer.");
                if (!"multi".equalsIgnoreCase(q.getQtype()) && !"sjt".equalsIgnoreCase(q.getQtype()) && correct != 1) {
                    throw new IllegalArgumentException("Mark exactly one correct answer.");
                }
                options.saveAll(current);
            }
            q.setStemEn(e.stem().trim());
            if (e.solution() != null) q.setSolutionText(e.solution().trim());
            questions.save(q);
            papers.refreshAnswerKey(t);
            audit.record(me.getEmpId(), "test_question_edited", "question", q.getCode(), "edited from the preview of test " + t.getCode());
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }
}
