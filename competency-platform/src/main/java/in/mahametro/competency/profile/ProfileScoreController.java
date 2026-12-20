package in.mahametro.competency.profile;

import in.mahametro.competency.access.CurrentUser;
import java.security.Principal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Profile scores for the Assessment Cell and admin: find people, see their system score and what it is made of. */
@Controller
public class ProfileScoreController {

    private static final String[] VIEW = {"access.manage", "test.manage", "employee.manage"};
    private static final int PAGE = 40;

    private final CurrentUser currentUser;
    private final ProfileScoreService scores;
    private final JdbcTemplate jdbc;

    public ProfileScoreController(CurrentUser currentUser, ProfileScoreService scores, JdbcTemplate jdbc) {
        this.currentUser = currentUser;
        this.scores = scores;
        this.jdbc = jdbc;
    }

    @GetMapping("/profile-scores")
    public String page(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String dept,
                       @RequestParam(defaultValue = "0") int page, Principal principal, Model model) {
        currentUser.requireAny(principal, VIEW);
        int p = Math.max(0, page);
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder("active = TRUE AND is_assessee = TRUE");
        if (!q.isBlank()) {
            where.append(" AND (UPPER(emp_id) LIKE ? OR UPPER(name_en) LIKE ?)");
            String like = "%" + q.trim().toUpperCase(java.util.Locale.ROOT) + "%";
            args.add(like);
            args.add(like);
        }
        if (!dept.isBlank()) {
            where.append(" AND department = ?");
            args.add(dept.trim());
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM employee WHERE " + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(PAGE);
        pageArgs.add(p * PAGE);
        List<Map<String, Object>> people = jdbc.queryForList("SELECT id, emp_id, name_en, designation, department FROM employee WHERE "
                + where + " ORDER BY name_en LIMIT ? OFFSET ?", pageArgs.toArray());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> e : people) {
            Map<String, Object> r = new LinkedHashMap<>(e);
            r.put("score", scores.score(((Number) e.get("id")).longValue()));
            rows.add(r);
        }
        model.addAttribute("rows", rows);
        model.addAttribute("total", total == null ? 0 : total);
        model.addAttribute("page", p);
        model.addAttribute("pages", total == null ? 1 : Math.max(1, (total + PAGE - 1) / PAGE));
        model.addAttribute("q", q);
        model.addAttribute("dept", dept);
        model.addAttribute("departments", jdbc.queryForList("SELECT DISTINCT department FROM employee WHERE active = TRUE AND department IS NOT NULL "
                + "AND department <> '' ORDER BY department", String.class));
        return "profile/scores";
    }
}
