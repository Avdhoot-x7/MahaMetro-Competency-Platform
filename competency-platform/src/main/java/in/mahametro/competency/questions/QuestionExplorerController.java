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
 * Approved exam items are sealed for everyone except the super admin, who sees and may edit every question.
 */
@Controller
@RequestMapping("/questions/explorer")
public class QuestionExplorerController {

    private static final String[] VIEW = {"access.manage", "question.manage", "question.write", "question.approve",
            "question.review", "question.language", "framework.manage"};
    private static final String[] EDIT = {"access.manage", "question.manage", "question.approve", "question.review"};
    private static final String[] STRUCTURE = {"access.manage", "question.manage", "framework.manage"};
    private static final int PAGE = 50;

    private final CurrentUser currentUser;
    private final AccessService access;
    private final JdbcTemplate jdbc;
    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final AuditService audit;
    private final in.mahametro.competency.framework.HierarchyService hierarchy;

    public QuestionExplorerController(CurrentUser currentUser, AccessService access, JdbcTemplate jdbc,
                                      QuestionRepository questions, QuestionOptionRepository options, AuditService audit,
                                      in.mahametro.competency.framework.HierarchyService hierarchy) {
        this.hierarchy = hierarchy;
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
        model.addAttribute("canStructure", access.hasAny(me.getId(), STRUCTURE));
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
        Employee me = currentUser.requireAny(principal, VIEW);
        // The super admin also sees retired questions; everyone else sees only live ones.
        StringBuilder where = new StringBuilder(access.isSuperAdmin(me.getId()) ? " " : " status <> 'RETIRED' AND ");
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
        out.put("items", rowsFor(ids, access.isSuperAdmin(me.getId())));
        return out;
    }

    /**
     * Searches the whole bank by code, English or Marathi wording, competency or sub-competency code.
     * Sealed exam questions match on their code only (their wording stays hidden from all but the super admin).
     */
    @GetMapping("/api/search")
    @ResponseBody
    @Transactional(readOnly = true)
    public Map<String, Object> search(@RequestParam(defaultValue = "") String q, Principal principal) {
        Employee me = currentUser.requireAny(principal, VIEW);
        boolean superAdmin = access.isSuperAdmin(me.getId());
        String term = q == null ? "" : q.trim();
        Map<String, Object> out = new HashMap<>();
        if (term.length() < 2) {
            out.put("items", List.of());
            out.put("total", 0);
            return out;
        }
        if (term.length() > 100) term = term.substring(0, 100);
        // Question wording is encrypted at rest, so it cannot be matched in SQL: the bank is read through JPA
        // (which decrypts it) and matched here. Newest first, at most 50 results.
        String needle = term.toLowerCase(java.util.Locale.ROOT);
        List<Map<String, Object>> items = new ArrayList<>();
        List<Question> all = questions.findAll(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "id"));
        for (Question x : all) {
            if (!superAdmin && Question.RETIRED.equals(x.getStatus())) continue;
            String codes = ((x.getCode() == null ? "" : x.getCode()) + " " + (x.getCompetencyCode() == null ? "" : x.getCompetencyCode()) + " "
                    + (x.getSubCompetencyCode() == null ? "" : x.getSubCompetencyCode())).toLowerCase(java.util.Locale.ROOT);
            boolean hit = codes.contains(needle);
            if (!hit && (superAdmin || !QuestionSeal.sealed(x))) {
                String words = ((x.getStemEn() == null ? "" : x.getStemEn()) + " " + (x.getStemMr() == null ? "" : x.getStemMr()))
                        .toLowerCase(java.util.Locale.ROOT);
                hit = words.contains(needle);
            }
            if (!hit) continue;
            items.add(summary(x, superAdmin));
            if (items.size() >= 50) break;
        }
        out.put("items", items);
        out.put("total", items.size());
        return out;
    }

    /** Everything about one question for the pop-up. */
    @GetMapping("/api/question/{id:\\d+}")
    @ResponseBody
    @Transactional(readOnly = true)
    public Map<String, Object> one(@PathVariable Long id, Principal principal) {
        Employee me = currentUser.requireAny(principal, VIEW);
        Question q = questions.findById(id).orElseThrow(() -> new IllegalArgumentException("Question not found"));
        boolean superAdmin = access.isSuperAdmin(me.getId());
        boolean sealed = QuestionSeal.sealed(q);
        boolean hidden = sealed && !superAdmin;
        Map<String, Object> m = new LinkedHashMap<>(summary(q, superAdmin));
        m.put("sealed", hidden);
        m.put("sealedButShown", sealed && superAdmin);
        m.put("canEdit", (!sealed || superAdmin) && access.hasAny(me.getId(), EDIT));
        m.put("canRetire", access.hasAny(me.getId(), EDIT) && !Question.RETIRED.equalsIgnoreCase(q.getStatus()));
        m.put("pool", q.getPool());
        m.put("bloom", q.getBloom());
        m.put("timeSeconds", q.getTimeSeconds());
        m.put("sourceRef", q.getSourceRef());
        m.put("topicId", q.getTopicId());
        m.put("subTopicId", q.getSubTopicId());
        m.put("solutionText", hidden ? null : q.getSolutionText());
        if (hidden) {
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

    public record QuestionEdit(String stemEn, String stemMr, String rationaleEn, String solutionText, List<OptionEdit> options,
                               Integer dod, Integer timeSeconds, String sub, Long topicId, Long subTopicId, String pool) {}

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
        boolean superAdmin = access.isSuperAdmin(me.getId());
        if (QuestionSeal.sealed(q) && !superAdmin) {
            return ResponseEntity.badRequest().body(Map.of("error", "Approved exam items can only be changed by the super admin. Retire it and write a new one."));
        }
        if (edit.dod() != null && (edit.dod() < 1 || edit.dod() > 5)) {
            return ResponseEntity.badRequest().body(Map.of("error", "DoD must be between 1 and 5."));
        }
        if (edit.timeSeconds() != null && (edit.timeSeconds() < 10 || edit.timeSeconds() > 1800)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Time must be between 10 and 1800 seconds."));
        }
        String newSub = edit.sub() == null ? q.getSubCompetencyCode() : (edit.sub().isBlank() ? null : edit.sub().trim());
        if (newSub != null) {
            Integer okSub = jdbc.queryForObject("SELECT COUNT(*) FROM sub_competency WHERE code = ? AND competency_code = ?",
                    Integer.class, newSub, q.getCompetencyCode());
            if (okSub == null || okSub == 0) {
                return ResponseEntity.badRequest().body(Map.of("error", "That sub-competency is not under " + q.getCompetencyCode() + "."));
            }
        }
        String placement = hierarchy.checkPlacement(newSub, edit.topicId(), edit.subTopicId());
        if (placement != null) return ResponseEntity.badRequest().body(Map.of("error", placement));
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
        if (edit.solutionText() != null) q.setSolutionText(edit.solutionText().trim());
        if (edit.dod() != null) q.setDod(edit.dod());
        if (edit.timeSeconds() != null) q.setTimeSeconds(edit.timeSeconds());
        if (edit.pool() != null && !edit.pool().isBlank() && !QuestionSeal.sealed(q)) q.setPool(edit.pool());
        q.setSubCompetencyCode(newSub);
        q.setTopicId(edit.topicId());
        q.setSubTopicId(edit.subTopicId());
        questions.save(q);
        audit.record(me.getEmpId(), superAdmin && QuestionSeal.sealed(q) ? "sealed_question_edited_superadmin" : "question_edited_explorer",
                "question", q.getCode() != null ? q.getCode() : q.getId().toString(),
                "edited from the question explorer (wording, options, DoD " + q.getDod() + ", " + q.getTimeSeconds() + " s, sub " + newSub + ")");
        return ResponseEntity.ok(Map.of("ok", true));
    }

    public record RetireRequest(String reason) {}

    /** Retires a question: it stays on record but is never used in a paper again. */
    @PostMapping("/api/question/{id:\\d+}/retire")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> retire(@PathVariable Long id, @RequestBody(required = false) RetireRequest body, Principal principal) {
        Employee me = currentUser.requireAny(principal, VIEW);
        if (!access.hasAny(me.getId(), EDIT)) {
            throw new AccessDeniedException("Only the admin, Assessment Cell and reviewers can retire questions.");
        }
        Question q = questions.findById(id).orElseThrow(() -> new IllegalArgumentException("Question not found"));
        String reason = body == null || body.reason() == null ? "" : body.reason().trim();
        q.setStatus(Question.RETIRED);
        if (!reason.isEmpty()) q.setReviewComment("Retired: " + reason);
        questions.save(q);
        audit.record(me.getEmpId(), "question_retired", "question", q.getCode() != null ? q.getCode() : q.getId().toString(), reason);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** The full Competency -> Sub-competency -> Topic -> Sub-topic tree, for drop-downs. */
    @GetMapping("/api/tree")
    @ResponseBody
    public List<Map<String, Object>> tree(Principal principal) {
        currentUser.requireAny(principal, VIEW);
        return hierarchy.tree();
    }

    public record NodeRequest(String level, String parent, Long parentTopicId, String name, String category, Integer maxDod) {}

    /** Adds a competency, sub-competency, topic or sub-topic. Admin and Assessment Cell only. */
    @PostMapping("/api/node")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> addNode(@RequestBody NodeRequest r, Principal principal) {
        Employee me = currentUser.requireAny(principal, STRUCTURE);
        try {
            String level = r.level() == null ? "" : r.level();
            Object created = switch (level) {
                case "competency" -> hierarchy.addCompetency(r.name(), r.category());
                case "sub" -> hierarchy.addSub(r.parent(), r.name(), r.maxDod());
                case "topic" -> hierarchy.addTopic(r.parent(), null, r.name());
                case "subtopic" -> hierarchy.addTopic(null, r.parentTopicId(), r.name());
                default -> throw new IllegalArgumentException("Choose what to add.");
            };
            audit.record(me.getEmpId(), "hierarchy_added", level, String.valueOf(created), r.name());
            return ResponseEntity.ok(Map.of("ok", true, "created", created));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private List<Map<String, Object>> rowsFor(List<Long> ids, boolean superAdmin) {
        if (ids.isEmpty()) return List.of();
        Map<Long, Question> byId = new HashMap<>();
        questions.findAllById(ids).forEach(x -> byId.put(x.getId(), x));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Long id : ids) {
            Question x = byId.get(id);
            if (x != null) out.add(summary(x, superAdmin));
        }
        return out;
    }

    private Map<String, Object> summary(Question q, boolean superAdmin) {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean sealed = QuestionSeal.sealed(q) && !superAdmin;
        String stem = sealed ? "Approved exam question (wording visible to the super admin only)" : (q.getStemEn() == null ? "" : q.getStemEn());
        m.put("id", q.getId());
        m.put("code", q.getCode() != null ? q.getCode() : "#" + q.getId());
        m.put("text", stem.length() > 140 ? stem.substring(0, 140) + "…" : stem);
        m.put("type", q.getQtype());
        m.put("dod", q.getDod());
        m.put("status", q.getStatus());
        m.put("competency", q.getCompetencyCode());
        m.put("sub", q.getSubCompetencyCode());
        m.put("sealedItem", sealed);
        m.put("time", q.getTimeSeconds());
        m.put("pool", q.getPool());
        return m;
    }
}
