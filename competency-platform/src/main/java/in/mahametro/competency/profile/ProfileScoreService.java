package in.mahametro.competency.profile;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * System profile score out of 100, worked out from several things a person does. Each part has a fixed
 * maximum and stops there: opening practice 100 times scores no more than doing the required practice once,
 * and logging in every day scores no more than logging in regularly. The supervisor's rating is one part and
 * can never be more than 10 of the 100 points.
 */
@Service
public class ProfileScoreService {

    /** One part of the score. */
    public record Factor(String name, String explain, double points, int max, String detail, boolean noData) {
        public int percent() { return max == 0 ? 0 : (int) Math.round(points * 100.0 / max); }
        public String shown() { return String.format(java.util.Locale.ROOT, "%.1f / %d", points, max); }
    }

    public record ProfileScore(double total, List<Factor> factors) {
        public long rounded() { return Math.round(total); }
        public String band() { return total >= 75 ? "Strong" : total >= 50 ? "Steady" : total >= 30 ? "Needs attention" : "Low"; }
    }

    static final int TEST = 30, PASS = 10, PRACTICE = 12, READING = 8, LOGINS = 6, ENGAGE = 6, BEHAVIOUR = 8, TIMING = 10, SUPERVISOR = 10;

    private final JdbcTemplate jdbc;

    public ProfileScoreService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
    private static double round1(double v) { return Math.round(v * 10) / 10.0; }
    private static long n(Object o) { return o == null ? 0 : ((Number) o).longValue(); }

    @Transactional(readOnly = true)
    public ProfileScore score(Long employeeId) {
        List<Factor> f = new ArrayList<>();

        // Official attempts (not practice) that are finished, with the test's pass mark and window.
        List<Map<String, Object>> attempts = jdbc.queryForList(
                "SELECT a.id, a.test_id, a.percent, a.tab_switches, a.status, a.started_at, t.pass_percent, t.start_at, t.end_at "
                + "FROM attempt a JOIN test t ON t.id = a.test_id WHERE a.employee_id = ? AND a.kind <> 'PRACTICE' "
                + "AND a.status IN ('SUBMITTED','SCORED','FLAGGED') ORDER BY a.id", employeeId);

        // 1. Real test score: average of the best result in each test.
        Map<Object, Double> best = new java.util.HashMap<>();
        Map<Object, Integer> passMark = new java.util.HashMap<>();
        for (Map<String, Object> a : attempts) {
            if (a.get("percent") == null) continue;
            double p = ((BigDecimal) a.get("percent")).doubleValue();
            best.merge(a.get("test_id"), p, Math::max);
            passMark.put(a.get("test_id"), ((Number) a.get("pass_percent")).intValue());
        }
        double avg = best.values().stream().mapToDouble(Double::doubleValue).average().orElse(0);
        f.add(new Factor("Test results", "Average of the best score in each official test", round1(TEST * clamp(avg / 100)), TEST,
                best.isEmpty() ? "No official test yet" : String.format(java.util.Locale.ROOT, "%.0f%% average over %d test(s)", avg, best.size()), best.isEmpty()));

        // 2. Passing.
        long passed = best.entrySet().stream().filter(e -> e.getValue() >= passMark.getOrDefault(e.getKey(), 60)).count();
        f.add(new Factor("Passing", "Share of official tests passed", round1(best.isEmpty() ? 0 : PASS * (double) passed / best.size()), PASS,
                best.isEmpty() ? "No official test yet" : passed + " of " + best.size() + " passed", best.isEmpty()));

        // 3. Practice coverage: sub-competencies practised out of those the role needs (practising more of the same adds nothing).
        Map<String, Object> emp = jdbc.queryForMap("SELECT role_family_code FROM employee WHERE id = ?", employeeId);
        long required = n(jdbc.queryForObject("SELECT COUNT(DISTINCT sub_competency_code) FROM role_profile_sub WHERE role_family_code = ? "
                + "AND approval_status = 'APPROVED'", Long.class, emp.get("role_family_code")));
        long covered;
        if (required > 0) {
            covered = n(jdbc.queryForObject("SELECT COUNT(DISTINCT q.sub_competency_code) FROM attempt a JOIN attempt_item i ON i.attempt_id = a.id "
                    + "JOIN question q ON q.id = i.question_id WHERE a.employee_id = ? AND a.kind = 'PRACTICE' AND i.answered_at IS NOT NULL "
                    + "AND q.sub_competency_code IN (SELECT sub_competency_code FROM role_profile_sub WHERE role_family_code = ? AND approval_status = 'APPROVED')",
                    Long.class, employeeId, emp.get("role_family_code")));
        } else {
            required = 5;   // no role profile yet: practising five different competencies counts as full
            covered = n(jdbc.queryForObject("SELECT COUNT(DISTINCT i.competency_code) FROM attempt a JOIN attempt_item i ON i.attempt_id = a.id "
                    + "WHERE a.employee_id = ? AND a.kind = 'PRACTICE' AND i.answered_at IS NOT NULL", Long.class, employeeId));
        }
        f.add(new Factor("Practice coverage", "Areas practised out of those the role needs", round1(PRACTICE * clamp((double) covered / required)), PRACTICE,
                Math.min(covered, required) + " of " + required + " areas", covered == 0));

        // 4. Reading the questions: answers given after a sensible reading time (not clicked in a couple of seconds).
        Map<String, Object> rd = jdbc.queryForMap("SELECT COUNT(*) AS answered, COALESCE(SUM(CASE WHEN i.time_spent_seconds >= GREATEST(5, q.time_seconds * 0.2) "
                + "THEN 1 ELSE 0 END), 0) AS readOk FROM attempt a JOIN attempt_item i ON i.attempt_id = a.id JOIN question q ON q.id = i.question_id "
                + "WHERE a.employee_id = ? AND a.kind <> 'PRACTICE' AND i.answered_at IS NOT NULL", employeeId);
        long answered = n(rd.get("answered")), readOk = n(rd.get("readOk"));
        f.add(new Factor("Reading the questions", "Answers given after reading, not rushed", round1(answered == 0 ? 0 : READING * (double) readOk / answered), READING,
                answered == 0 ? "No answers yet" : readOk + " of " + answered + " answers read properly", answered == 0));

        // 5. Logging in regularly: distinct days in the last 90 days, full at 12 days.
        LocalDate since90 = LocalDate.now().minusDays(90);
        long loginDays = n(jdbc.queryForObject("SELECT COUNT(*) FROM activity_day WHERE employee_id = ? AND kind = 'login' AND activity_date >= ?", Long.class, employeeId, since90));
        f.add(new Factor("Regular use", "Days logged in during the last 90 days (full at 12)", round1(LOGINS * clamp(loginDays / 12.0)), LOGINS,
                loginDays + " day(s)", loginDays == 0));

        // 6. Learning from results: days the person opened results, the answer review or their development plan (full at 8).
        long engageDays = n(jdbc.queryForObject("SELECT COUNT(DISTINCT activity_date) FROM activity_day WHERE employee_id = ? AND kind IN ('result_view','review_view','idp_view') "
                + "AND activity_date >= ?", Long.class, employeeId, LocalDate.now().minusDays(180)));
        long solutionOpens = n(jdbc.queryForObject("SELECT COUNT(*) FROM attempt_event e JOIN attempt a ON a.id = e.attempt_id WHERE a.employee_id = ? "
                + "AND e.kind IN ('solution_open','solution_item_view')", Long.class, employeeId));
        double engage = clamp((engageDays + Math.min(2, solutionOpens / 5)) / 8.0);
        f.add(new Factor("Learning from results", "Opening results, wrong-answer explanations and the development plan (full at 8 days)",
                round1(ENGAGE * engage), ENGAGE, engageDays + " day(s), " + solutionOpens + " explanation(s) opened", engageDays == 0 && solutionOpens == 0));

        // 7. Test behaviour: leaving the test window, flags, long idle spells, copying.
        double penalty = 0;
        for (Map<String, Object> a : attempts) {
            penalty += Math.min(1.0, n(a.get("tab_switches")) * 0.1) + ("FLAGGED".equals(a.get("status")) ? 0.5 : 0);
        }
        if (!attempts.isEmpty()) {
            long idle = n(jdbc.queryForObject("SELECT COUNT(*) FROM attempt_event e JOIN attempt a ON a.id = e.attempt_id WHERE a.employee_id = ? "
                    + "AND a.kind <> 'PRACTICE' AND e.kind IN ('inactivity_alert','copy_attempt','paste_attempt')", Long.class, employeeId));
            penalty += idle * 0.1;
        }
        double behaviour = attempts.isEmpty() ? 0 : clamp(1 - penalty / attempts.size());
        f.add(new Factor("Test behaviour", "Staying in the test window, no flags, no long idle spells", round1(BEHAVIOUR * behaviour), BEHAVIOUR,
                attempts.isEmpty() ? "No official test yet" : String.format(java.util.Locale.ROOT, "%.0f%% clean", behaviour * 100), attempts.isEmpty()));

        // 8. Timing: starting early in the test window, not at the last minute.
        double timingSum = 0;
        int timed = 0;
        for (Map<String, Object> a : attempts) {
            LocalDateTime s = toLdt(a.get("start_at")), e = toLdt(a.get("end_at")), st = toLdt(a.get("started_at"));
            if (s == null || e == null || st == null || !e.isAfter(s)) continue;
            double frac = (double) ChronoUnit.MINUTES.between(s, st) / Math.max(1, ChronoUnit.MINUTES.between(s, e));
            timingSum += frac <= 0.5 ? 1 : frac >= 0.9 ? 0 : (0.9 - frac) / 0.4;
            timed++;
        }
        f.add(new Factor("Timing", "Starting tests early in the window rather than at the last minute", round1(timed == 0 ? 0 : TIMING * timingSum / timed), TIMING,
                timed == 0 ? "No test with a window yet" : timed + " test(s) with a window", timed == 0));

        // 9. Supervisor rating: latest published work score, worth at most 10 of the 100 points.
        List<Integer> work = jdbc.queryForList("SELECT work_score FROM team_rating WHERE employee_id = ? AND status = 'PUBLISHED' AND work_score IS NOT NULL "
                + "ORDER BY published_at DESC, id DESC LIMIT 1", Integer.class, employeeId);
        double ws = work.isEmpty() ? 0 : work.get(0);
        f.add(new Factor("Supervisor rating", "Latest published work score from the supervisor (never more than 10% of the total)",
                round1(SUPERVISOR * clamp(ws / 10.0)), SUPERVISOR, work.isEmpty() ? "Not rated yet" : (int) ws + " / 10", work.isEmpty()));

        double total = round1(f.stream().mapToDouble(Factor::points).sum());
        return new ProfileScore(total, f);
    }

    private static LocalDateTime toLdt(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDateTime l) return l;
        if (o instanceof Timestamp t) return t.toLocalDateTime();
        return null;
    }
}
