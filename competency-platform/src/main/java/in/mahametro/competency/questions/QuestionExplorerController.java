package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import java.security.Principal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Question bank explorer: competencies -> sub-competencies -> question types -> questions -> one question.
 * The page loads once; every level is fetched as small JSON on demand (counts come from one grouped query,
 * questions 50 at a time), so the server does little work.
 * View: admin, Assessment Cell, programmer, reviewer / SME. Edit: admin, Cell, reviewer / SME (not programmer).
 * Sealed exam items show only their code and tags, never their wording, and cannot be edited.
 */
@Controller
@RequestMapping("/questions/explorer")
public class QuestionExplorerController {

    private static final String[] VIEW = {"access.manage", "question.manage", "question.write", "question.approve",
            "question.review", "question.language", "framework.manage"};
    private static final String[] EDIT = {"access.manage", "question.manage", "question.approve", "question.review"};
    private static final int PAGE = 50;

    private final CurrentUser currentUser;
    private final AccessService access;
    private final JdbcTemplate jdbc;
    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final AuditService audit;

    public QuestionExplorerController(CurrentUser currentUser, AccessService access, JdbcTemplate jdbc,
                                      QuestionRepository questions, QuestionOptionRepository options, AuditService audit) {
        this.currentUser = currentUser;
        this.access = access;
        this.jdbc = jdbc;
        this.questions = questions;
        this.options = options;
        this.audit = audit;
    }

    @GetMapping
    public String page(Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, VIEW);
        model.addAttribute("canEdit", access.hasAny(me.getId(), EDIT));
        model.addAttribute("activeTab", "explorer");
        return "questions/explorer";
    }

    /** Competencies with question counts (all statuses except retired), in one grouped query. */
    @GetMapping("/api/competencies")
    @ResponseBody
    public List<Map<String, Object>> competencies(Principal principal) {
        currentUser.requireAny(principal, VIEW);
        return jdbc.queryForList("""
                SELECT c.code AS code, c.name_en AS name, c.category AS category,
                       COUNT(q.id) AS total,
                       SUM(CASE WHEN q.status = 'APPROVED' THEN 1 ELSE 0 END) AS active,
                       (SELECT COUNT(*) FROM sub_competency s WHERE s.competency_code = c.code) AS subs
                FROM competency c
                LEFT JOIN question q ON q.competency_code = c.code AND q.status <> 'RETIRED'
                GROUP BY c.code, c.name_en, c.category
                ORDER BY c.code""");
    }

    /** Sub-competencies of one competency with counts; items not yet tagged are grouped as "Not tagged". */
    @GetMapping("/api/subs")
    @ResponseBody
    public List<Map<String, Object>> subs(@RequestParam String competency, Principal principal) {
        currentUser.requireAny(principal, VIEW);
        List<Map<String, Object>> rows = new ArrayList<>(jdbc.queryForList("""
                SELECT s.code AS code, s.name_en AS name, s.max_dod AS maxDod,
                       COUNT(q.id) AS total,
                       SUM(CASE WHEN q.status = 'APPROVED' THEN 1 ELSE 0 END) AS active,
                       COUNT(DISTINCT q.qtype) AS types
                FROM sub_competency s
                LEFT JOIN question q ON q.sub_competency_code = s.code AND q.status <> 'RETIRED'
                WHERE s.competency_code = ?
                GROUP BY s.code, s.name_en, s.max_dod, s.seq
                ORDER BY s.seq""", competency));
        Map<String, Object> untagged = jdbc.queryForMap("""
                SELECT COUNT(*) AS total, SUM(CASE WHEN status = 'APPROVED' THEN 1 ELSE 0 END) AS active,
                       COUNT(DISTINCT qtype) AS types
                FROM question WHERE competency_code = ? AND sub_competency_code IS NULL AND status <> 'RETIRED'""", competency);
        if (((Number) untagged.get("total")).longValue() > 0) {
            Map<String, Object> m = new LinkedHashMap<>(untagged);
            m.put("code", "-");
            m.put("name", "Not tagged to a sub-competency yet");
            m.put("maxDod", null);
            rows.add(m);
        }
        return rows;
    }

    /** Question types inside one sub-competency (or "-" for untagged items of a competency). */
    @GetMapping("/api/types")
    @ResponseBody
    public List<Map<String, Object>> types(@RequestParam String competency, @RequestParam String sub, Principal principal) {
        currentUser.requireAny(principal, VIEW);
        return "-".equals(sub)
                ? jdbc.queryForList("SELECT qtype AS type, COUNT(*) AS total FROM question WHERE competency_code = ? "
                        + "AND sub_competency_code IS NULL AND status <> 'RETIRED' GROUP BY qtype ORDER BY qtype", competency)
                : jdbc.queryForList("SELECT qtype AS type, COUNT(*) AS total FROM question WHERE sub_competency_code = ? "
                        + "AND status <> 'RETIRED' GROUP BY qtype ORDER BY qtype", sub);
    }

    /** One page of questions: code, short text, type, DoD, status. Sealed items show no text. */
    @GetMapping("/api/questions")
    @ResponseBody
    @Transactional(readOnly = true)
    public Map<String, Object> list(@RequestParam String competency, @RequestParam String sub,
                                    @RequestParam(defaultValue = "") String type,
                                    @RequestParam(defaultValue = "0") int page, Principal principal) {
        currentUser.requireAny(principal, VIEW);
        StringBuilder where = new StringBuilder(" status <> 'RETIRED' AND ");
        List<Object> args = new ArrayList<>();
        if ("-".equals(sub)) {
            where.append("competency_code = ? AND sub_competency_code IS NULL");
            args.add(competency);
        } else {
            where.append("sub_competency_code = ?");
            args.add(sub);
        }
        if (!type.isBlank()) {
            where.append(" AND qtype = ?");
            args.add(type);
        }
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM question WHERE" + where, Long.class, args.toArray());
        List<Long> ids = jdbc.queryForList("SELECT id FROM question WHERE" + where + " ORDER BY id LIMIT " + PAGE
                + " OFFSET " + Math.max(0, page) * PAGE, Long.class, args.toArray());
        Map<String, Object> out = new HashMap<>();
        out.put("total", total);
        out.put("page", page);
        out.put("pageSize", PAGE);
        out.put("items", rowsFor(ids));
        return out;
    }

    /** Search by code, wording, competency or sub-competency code. At most 50 results. */
    @GetMapping("/api/search")
    @ResponseBody
    @Transactional(readOnly = true)
    public List<Map<String, Object>> search(@RequestParam String q, Principal principal) {
        currentUser.requireAny(principal, VIEW);
        String term = q == null ? "" : q.trim();
        if (term.length() < 2) return List.of();
        String like = "%" + term.toUpperCase(Locale.ROOT) + "%";
        // Codes and tags are plain columns, so they are searched in the database.
        List<Long> ids = new ArrayList<>(jdbc.queryForList("""
                SELECT id FROM question WHERE status <> 'RETIRED' AND (UPPER(code) LIKE ? OR UPPER(competency_code) LIKE ?
                  OR UPPER(COALESCE(sub_competency_code, '')) LIKE ? OR UPPER(COALESCE(topic_no, '')) LIKE ?)
                ORDER BY id LIMIT 50""", Long.class, like, like, like, like));
        // Wording may be stored encrypted, so it is matched after loading (unsealed items only, capped).
        if (ids.size() < 50) {
            String low = term.toLowerCase(Locale.ROOT);
            for (Question x : questions.findAll()) {
                if (ids.size() >= 50) break;
                if (ids.contains(x.getId()) || Question.RETIRED.equalsIgnoreCase(x.getStatus()) || QuestionSeal.sealed(x)) continue;
                String stem = x.getStemEn() == null ? "" : x.getStemEn().toLowerCase(Locale.ROOT);
                if (stem.contains(low)) ids.add(x.getId());
            }
        }
        return rowsFor(ids);
    }

    /** Everything about one question for the pop-up. */
    @GetMapping("/api/question/{id:\\d+}")
    @ResponseBody
    @Transactional(readOnly = true)
    public Map<String, Object> one(@PathVariable Long id, Principal principal) {
        Employee me = currentUser.requireAny(principal, VIEW);
        Question q = questions.findById(id).orElseThrow(() -> new IllegalArgumentException("Question not found"));
        boolean sealed = QuestionSeal.sealed(q);
        Map<String, Object> m = new LinkedHashMap<>(summary(q));
        m.put("sealed", sealed);
        m.put("canEdit", !sealed && access.hasAny(me.getId(), EDIT));
        m.put("pool", q.getPool());
        m.put("bloom", q.getBloom());
        m.put("timeSeconds", q.getTimeSeconds());
        m.put("sourceRef", q.getSourceRef());
        if (sealed) {
            m.put("stemEn", QuestionSeal.SEALED_PLACEHOLDER);
            m.put("options", List.of());
            return m;
        }
        m.put("stemEn", q.getStemEn());
        m.put("stemMr", q.getStemMr());
        m.put("rationaleEn", q.getRationaleEn());
        QuestionView view = new QuestionView(q, List.of());
        m.put("mediaUrl", view.getMediaUrl());
        m.put("mediaKind", view.getMediaKind());
        List<Map<String, Object>> opts = new ArrayList<>();
        for (QuestionOption o : options.findByQuestionIdOrderByOrdAsc(q.getId())) {
            Map<String, Object> om = new LinkedHashMap<>();
            om.put("id", o.getId());
            om.put("textEn", o.getTextEn());
            om.put("textMr", o.getTextMr());
            om.put("correct", o.isCorrect());
            om.put("match", o.getMatchEn());
            om.put("misconception", o.getMisconception());
            opts.add(om);
        }
        m.put("options", opts);
        return m;
    }

    public record OptionEdit(Long id, String textEn, Boolean correct) {}

    public record QuestionEdit(String stemEn, String stemMr, String rationaleEn, List<OptionEdit> options) {}

    /** Saves wording, options and the correct answer. Admin, Cell and reviewers only; never sealed items. */
    @PostMapping("/api/question/{id:\\d+}")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> save(@PathVariable Long id, @RequestBody QuestionEdit edit, Principal principal) {
        Employee me = currentUser.requireAny(principal, VIEW);
        if (!access.hasAny(me.getId(), EDIT)) {
            throw new AccessDeniedException("Only the admin, Assessment Cell and reviewers can edit questions.");
        }
        Question q = questions.findById(id).orElseThrow(() -> new IllegalArgumentException("Question not found"));
        if (QuestionSeal.sealed(q)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Sealed exam items cannot be edited. Retire it and write a new one."));
        }
        if (edit.stemEn() == null || edit.stemEn().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "The question text cannot be empty."));
        }
        List<QuestionOption> current = options.findByQuestionIdOrderByOrdAsc(q.getId());
        if (edit.options() != null && !current.isEmpty()) {
            long correct = edit.options().stream().filter(o -> Boolean.TRUE.equals(o.correct())).count();
            String qt = q.getQtype() == null ? "single" : q.getQtype().toLowerCase(Locale.ROOT);
            if (List.of("single", "truefalse", "passage", "sjt").contains(qt) && correct != 1 && !"sjt".equals(qt)) {
                return ResponseEntity.badRequest().body(Map.of("error", "Mark exactly one correct option."));
            }
            for (OptionEdit oe : edit.options()) {
                for (QuestionOption o : current) {
                    if (o.getId().equals(oe.id())) {
                        if (oe.textEn() != null && !oe.textEn().isBlank()) o.setTextEn(oe.textEn().trim());
                        if (oe.correct() != null) o.setCorrect(oe.correct());
                    }
                }
            }
            options.saveAll(current);
        }
        q.setStemEn(edit.stemEn().trim());
        if (edit.stemMr() != null) q.setStemMr(edit.stemMr().trim());
        if (edit.rationaleEn() != null) q.setRationaleEn(edit.rationaleEn().trim());
        questions.save(q);
        audit.record(me.getEmpId(), "question_edited_explorer", "question", q.getCode() != null ? q.getCode() : q.getId().toString(),
                "wording/options edited from the question explorer");
        return ResponseEntity.ok(Map.of("ok", true));
    }

    private List<Map<String, Object>> rowsFor(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        Map<Long, Question> byId = new HashMap<>();
        questions.findAllById(ids).forEach(x -> byId.put(x.getId(), x));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Long id : ids) {
            Question x = byId.get(id);
            if (x != null) out.add(summary(x));
        }
        return out;
    }

    private Map<String, Object> summary(Question q) {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean sealed = QuestionSeal.sealed(q);
        String stem = sealed ? "Sealed exam item" : (q.getStemEn() == null ? "" : q.getStemEn());
        m.put("id", q.getId());
        m.put("code", q.getCode() != null ? q.getCode() : "#" + q.getId());
        m.put("text", stem.length() > 140 ? stem.substring(0, 140) + "…" : stem);
        m.put("type", q.getQtype());
        m.put("dod", q.getDod());
        m.put("status", q.getStatus());
        m.put("competency", q.getCompetencyCode());
        m.put("sub", q.getSubCompetencyCode());
        m.put("sealedItem", sealed);
        return m;
    }
}
