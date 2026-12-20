package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import java.security.Principal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Assign work: the Assessment Cell (and admin) sends a programmer a job to write N questions for a competency,
 * sub-competency, topic or sub-topic, with a deadline. Progress is counted from the questions the programmer
 * adds in that place after the job was sent; a job leaves the "Sent" list when it is complete.
 * Programmers see their own jobs on the same page ("My work").
 */
@Controller
@RequestMapping("/questions/assign")
public class WorkAssignmentController {

    private static final String[] CELL = {"question.manage", "access.manage"};

    private final CurrentUser currentUser;
    private final AccessService access;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final in.mahametro.competency.framework.HierarchyService hierarchy;

    public WorkAssignmentController(CurrentUser currentUser, AccessService access, JdbcTemplate jdbc, AuditService audit,
                                    in.mahametro.competency.framework.HierarchyService hierarchy) {
        this.currentUser = currentUser;
        this.access = access;
        this.jdbc = jdbc;
        this.audit = audit;
        this.hierarchy = hierarchy;
    }

    @GetMapping
    @Transactional
    public String page(Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, "question.manage", "access.manage", "question.write");
        boolean cell = access.hasAny(me.getId(), CELL);
        autoComplete();
        model.addAttribute("isCell", cell);
        model.addAttribute("activeTab", "assign");
        if (cell) {
            model.addAttribute("programmers", jdbc.queryForList("""
                    SELECT DISTINCT e.emp_id AS empId, e.name_en AS name, e.department AS department
                    FROM employee e JOIN employee_role r ON r.employee_id = e.id
                    WHERE r.role_code = 'programmer' AND e.active = TRUE ORDER BY e.name_en"""));
            model.addAttribute("sent", rows("status = 'SENT'", List.of()));
            model.addAttribute("done", rows("status = 'DONE' AND done_at > ?", List.of(Timestamp.valueOf(LocalDateTime.now().minusDays(30)))));
            model.addAttribute("tree", hierarchy.tree());
        }
        model.addAttribute("mine", rows("status = 'SENT' AND programmer_emp_id = ?", List.of(me.getEmpId())));
        return "questions/assign";
    }

    @PostMapping
    @Transactional
    public String send(@RequestParam String title, @RequestParam String programmer, @RequestParam String competency,
                       @RequestParam(defaultValue = "") String sub, @RequestParam(required = false) Long topicId,
                       @RequestParam(required = false) Long subTopicId, @RequestParam(defaultValue = "10") int quantity,
                       @RequestParam(defaultValue = "exam") String pool,
                       @RequestParam(defaultValue = "3") int dueAmount, @RequestParam(defaultValue = "days") String dueUnit,
                       @RequestParam(defaultValue = "") String notes, Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, CELL);
        String t = title.trim();
        if (t.length() < 3) return fail(redirect, "Give the job a title.");
        Integer prog = jdbc.queryForObject("SELECT COUNT(*) FROM employee e JOIN employee_role r ON r.employee_id = e.id "
                + "WHERE e.emp_id = ? AND r.role_code = 'programmer'", Integer.class, programmer);
        if (prog == null || prog == 0) return fail(redirect, "Choose a programmer from the list.");
        Integer comp = jdbc.queryForObject("SELECT COUNT(*) FROM competency WHERE code = ?", Integer.class, competency);
        if (comp == null || comp == 0) return fail(redirect, "Choose a competency.");
        String subCode = sub.isBlank() ? null : sub.trim();
        if (subCode != null) {
            Integer ok = jdbc.queryForObject("SELECT COUNT(*) FROM sub_competency WHERE code = ? AND competency_code = ?", Integer.class, subCode, competency);
            if (ok == null || ok == 0) return fail(redirect, "That sub-competency is not under " + competency + ".");
        }
        String placement = hierarchy.checkPlacement(subCode, subCode == null ? null : topicId, subCode == null ? null : subTopicId);
        if (placement != null) return fail(redirect, placement);
        if (quantity < 1 || quantity > 500) return fail(redirect, "Number of questions must be 1 to 500.");
        if (dueAmount < 1 || dueAmount > 365) return fail(redirect, "The deadline number must be 1 to 365.");
        Duration d = switch (dueUnit) {
            case "hours" -> Duration.ofHours(dueAmount);
            case "weeks" -> Duration.ofDays(7L * dueAmount);
            default -> Duration.ofDays(dueAmount);
        };
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("""
                INSERT INTO work_assignment (title, programmer_emp_id, competency_code, sub_code, topic_id, sub_topic_id, quantity,
                  pool, notes, due_at, assigned_by, status, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,'SENT',?)""",
                t.length() > 200 ? t.substring(0, 200) : t, programmer, competency, subCode,
                subCode == null ? null : topicId, subCode == null || topicId == null ? null : subTopicId, quantity,
                QuestionSeal.normalisePool(pool), notes.length() > 1000 ? notes.substring(0, 1000) : notes,
                Timestamp.valueOf(now.plus(d)), me.getEmpId(), Timestamp.valueOf(now));
        audit.record(me.getEmpId(), "work_assigned", "work_assignment", programmer, t + " (" + quantity + " questions)");
        redirect.addFlashAttribute("successMsg", "Sent to " + programmer + ".");
        return "redirect:/questions/assign";
    }

    /** The programmer (or the Cell) marks a job done; it leaves the Sent list. */
    @PostMapping("/{id:\\d+}/done")
    @Transactional
    public String done(@PathVariable Long id, Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.manage", "access.manage", "question.write");
        Map<String, Object> job = jdbc.queryForList("SELECT programmer_emp_id FROM work_assignment WHERE id = ?", id)
                .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Job not found"));
        if (!access.hasAny(me.getId(), CELL) && !me.getEmpId().equalsIgnoreCase(String.valueOf(job.get("programmer_emp_id")))) {
            throw new AccessDeniedException("This job is not yours.");
        }
        jdbc.update("UPDATE work_assignment SET status = 'DONE', done_at = ? WHERE id = ? AND status = 'SENT'",
                Timestamp.valueOf(LocalDateTime.now()), id);
        audit.record(me.getEmpId(), "work_completed", "work_assignment", String.valueOf(id), "");
        redirect.addFlashAttribute("successMsg", "Marked as complete.");
        return "redirect:/questions/assign";
    }

    @PostMapping("/{id:\\d+}/cancel")
    @Transactional
    public String cancel(@PathVariable Long id, Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, CELL);
        jdbc.update("UPDATE work_assignment SET status = 'CANCELLED', done_at = ? WHERE id = ? AND status = 'SENT'",
                Timestamp.valueOf(LocalDateTime.now()), id);
        audit.record(me.getEmpId(), "work_cancelled", "work_assignment", String.valueOf(id), "");
        redirect.addFlashAttribute("successMsg", "Job withdrawn.");
        return "redirect:/questions/assign";
    }

    /** Jobs whose question count is reached are completed automatically. */
    private void autoComplete() {
        for (Map<String, Object> r : rows("status = 'SENT'", List.of())) {
            if (((Number) r.get("progress")).intValue() >= ((Number) r.get("quantity")).intValue()) {
                jdbc.update("UPDATE work_assignment SET status = 'DONE', done_at = ? WHERE id = ?",
                        Timestamp.valueOf(LocalDateTime.now()), r.get("id"));
            }
        }
    }

    private List<Map<String, Object>> rows(String where, List<Object> args) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList("""
                SELECT w.*, e.name_en AS programmer_name, c.name_en AS competency_name, s.name_en AS sub_name,
                       t.name_en AS topic_name, st.name_en AS subtopic_name
                FROM work_assignment w
                LEFT JOIN employee e ON e.emp_id = w.programmer_emp_id
                LEFT JOIN competency c ON c.code = w.competency_code
                LEFT JOIN sub_competency s ON s.code = w.sub_code
                LEFT JOIN competency_topic t ON t.id = w.topic_id
                LEFT JOIN competency_topic st ON st.id = w.sub_topic_id
                WHERE """ + where + " ORDER BY w.due_at", args.toArray())) {
            Map<String, Object> m = new LinkedHashMap<>(r);
            StringBuilder scope = new StringBuilder(String.valueOf(r.get("competency_code")));
            String where2 = "competency_code = ?";
            List<Object> a = new ArrayList<>(List.of(r.get("competency_code")));
            if (r.get("sub_code") != null) { scope.append(" › ").append(r.get("sub_name")); where2 = "sub_competency_code = ?"; a = new ArrayList<>(List.of(r.get("sub_code"))); }
            if (r.get("topic_id") != null) { scope.append(" › ").append(r.get("topic_name")); where2 += " AND topic_id = ?"; a.add(r.get("topic_id")); }
            if (r.get("sub_topic_id") != null) { scope.append(" › ").append(r.get("subtopic_name")); where2 += " AND sub_topic_id = ?"; a.add(r.get("sub_topic_id")); }
            a.add(r.get("programmer_emp_id"));
            a.add(r.get("created_at"));
            Integer progress = jdbc.queryForObject("SELECT COUNT(*) FROM question WHERE " + where2
                    + " AND author_emp_id = ? AND created_at >= ? AND status <> 'REJECTED'", Integer.class, a.toArray());
            m.put("scope", scope.toString());
            m.put("progress", progress == null ? 0 : progress);
            LocalDateTime due = toLdt(r.get("due_at"));
            long hours = due == null ? 0 : Duration.between(LocalDateTime.now(), due).toHours();
            m.put("overdue", hours < 0);
            m.put("dueText", hours < 0 ? "Deadline crossed " + (Math.max(1, -hours / 24)) + " day(s) ago"
                    : (hours < 24 ? "Due in " + Math.max(1, hours) + " h" : "Due in " + (hours / 24) + " day(s)"));
            m.put("sentAt", toLdt(r.get("created_at")));
            m.put("dueAt", due);
            out.add(m);
        }
        return out;
    }

    private static LocalDateTime toLdt(Object o) {
        if (o instanceof Timestamp ts) return ts.toLocalDateTime();
        if (o instanceof LocalDateTime l) return l;
        return null;
    }

    private static String fail(RedirectAttributes redirect, String msg) {
        redirect.addFlashAttribute("errorMsg", msg);
        return "redirect:/questions/assign";
    }
}
