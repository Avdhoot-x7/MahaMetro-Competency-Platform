package in.mahametro.competency.questions;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Weekly production report and SME capacity (SRS GEN-01; QB spec section 11, step 10): what was drafted, reviewed,
 * approved, returned and rejected in the week, what waits at each review stage, how far each sub-competency's
 * Active pool is from its target, and whether the SMEs can clear the queue at about 100 items each per week.
 */
@Service
public class ProductionReportService {

    private final JdbcTemplate jdbc;
    private final int smeWeeklyCapacity;
    private final int targetPerSub;

    public ProductionReportService(JdbcTemplate jdbc,
                                   @Value("${app.production.sme-weekly-capacity:100}") int smeWeeklyCapacity,
                                   @Value("${app.production.target-per-sub:30}") int targetPerSub) {
        this.jdbc = jdbc;
        this.smeWeeklyCapacity = Math.max(1, smeWeeklyCapacity);
        this.targetPerSub = Math.max(1, targetPerSub);
    }

    /** One competency's week. */
    public record CompetencyRow(String code, String name, int drafted, int submitted, int approved, int returned,
                                int rejected, int pending, int active, int smes, int capacity, double weeksToClear) {
        public boolean overCapacity() { return pending > capacity; }
    }

    /** One sub-competency's pool against its target. Drafting 1.5x the gap allows for rejections (QB 11, step 5). */
    public record SubRow(String code, String name, String competencyCode, int active, int inReview, int target,
                         int toDraft) {
        public int coveragePercent() { return Math.min(100, (int) Math.round(100.0 * active / target)); }
    }

    public record Report(LocalDate weekStart, LocalDate weekEnd, List<CompetencyRow> competencies, List<SubRow> subs,
                         Map<String, Integer> reasons, Map<String, Integer> pendingByStage, int smeWeeklyCapacity,
                         int targetPerSub, CompetencyRow totals) {
    }

    public static LocalDate weekStart(LocalDate any) {
        return any.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    public Report build(LocalDate anyDayInWeek, ReviewRoutes routes, QuestionRepository questions, boolean multiStage) {
        LocalDate start = weekStart(anyDayInWeek == null ? LocalDate.now() : anyDayInWeek);
        Timestamp from = Timestamp.valueOf(start.atStartOfDay());
        Timestamp to = Timestamp.valueOf(start.plusDays(7).atStartOfDay());

        Map<String, String> names = new LinkedHashMap<>();
        jdbc.query("SELECT code, name_en FROM competency ORDER BY code", rs -> {
            names.put(rs.getString(1), rs.getString(2));
        });
        Map<String, Integer> drafted = countBy("SELECT competency_code, COUNT(*) FROM question "
                + "WHERE created_at >= ? AND created_at < ? GROUP BY competency_code", from, to);
        Map<String, Integer> pending = countBy("SELECT competency_code, COUNT(*) FROM question "
                + "WHERE status = 'SUBMITTED' GROUP BY competency_code");
        Map<String, Integer> active = countBy("SELECT competency_code, COUNT(*) FROM question "
                + "WHERE status = 'APPROVED' GROUP BY competency_code");
        Map<String, Integer> submitted = moves("SUBMITTED", from, to);
        Map<String, Integer> approved = moves("APPROVED", from, to);
        Map<String, Integer> returned = moves("CHANGES_REQUESTED", from, to);
        Map<String, Integer> rejected = moves("REJECTED", from, to);
        Map<String, Integer> smes = countBy("SELECT er.scope_value, COUNT(DISTINCT er.employee_id) FROM employee_role er "
                + "JOIN role_permission rp ON rp.role_code = er.role_code "
                + "WHERE rp.permission_code = 'question.approve' AND er.scope_type = 'COMPETENCY' GROUP BY er.scope_value");

        List<CompetencyRow> rows = new ArrayList<>();
        int[] t = new int[9];
        for (Map.Entry<String, String> c : names.entrySet()) {
            String code = c.getKey();
            int p = pending.getOrDefault(code, 0);
            int s = smes.getOrDefault(code, 0);
            int cap = s * smeWeeklyCapacity;
            CompetencyRow row = new CompetencyRow(code, c.getValue(), drafted.getOrDefault(code, 0),
                    submitted.getOrDefault(code, 0), approved.getOrDefault(code, 0), returned.getOrDefault(code, 0),
                    rejected.getOrDefault(code, 0), p, active.getOrDefault(code, 0), s, cap,
                    p == 0 ? 0 : (cap == 0 ? Double.POSITIVE_INFINITY : Math.round(10.0 * p / cap) / 10.0));
            if (row.drafted() + row.submitted() + row.approved() + row.returned() + row.rejected() + p + row.active() == 0) {
                continue; // nothing in the bank for this competency yet
            }
            rows.add(row);
            int[] v = {row.drafted(), row.submitted(), row.approved(), row.returned(), row.rejected(), p, row.active(), s, cap};
            for (int i = 0; i < v.length; i++) t[i] += v[i];
        }
        CompetencyRow totals = new CompetencyRow("ALL", "All competencies", t[0], t[1], t[2], t[3], t[4], t[5], t[6],
                t[7], t[8], t[5] == 0 ? 0 : (t[8] == 0 ? Double.POSITIVE_INFINITY : Math.round(10.0 * t[5] / t[8]) / 10.0));

        Map<String, Integer> subActive = countBy("SELECT sub_competency_code, COUNT(*) FROM question "
                + "WHERE status = 'APPROVED' AND sub_competency_code IS NOT NULL GROUP BY sub_competency_code");
        Map<String, Integer> subReview = countBy("SELECT sub_competency_code, COUNT(*) FROM question "
                + "WHERE status IN ('DRAFT', 'SUBMITTED', 'CHANGES_REQUESTED') AND sub_competency_code IS NOT NULL "
                + "GROUP BY sub_competency_code");
        List<SubRow> subs = new ArrayList<>();
        jdbc.query("SELECT code, name_en, competency_code FROM sub_competency ORDER BY competency_code, seq", rs -> {
            String code = rs.getString(1);
            int a = subActive.getOrDefault(code, 0);
            int r = subReview.getOrDefault(code, 0);
            int gap = Math.max(0, targetPerSub - a - r);
            subs.add(new SubRow(code, rs.getString(2), rs.getString(3), a, r, targetPerSub, (int) Math.ceil(gap * 1.5)));
        });

        Map<String, Integer> reasons = new LinkedHashMap<>();
        jdbc.query("SELECT COALESCE(reason_code, 'OTHER'), COUNT(*) FROM question_review_note "
                + "WHERE decision IN ('REJECT', 'SEND_BACK') AND created_at >= ? AND created_at < ? "
                + "GROUP BY COALESCE(reason_code, 'OTHER') ORDER BY COUNT(*) DESC", rs -> {
            reasons.put(ReviewFeedbackService.REASONS.getOrDefault(rs.getString(1), rs.getString(1)), rs.getInt(2));
        }, from, to);

        Map<String, Integer> byStage = new LinkedHashMap<>();
        for (Question q : questions.findByStatus(Question.SUBMITTED)) {
            String label = multiStage && routes != null ? routes.stageLabel(q) : "SME review";
            byStage.merge(label, 1, Integer::sum);
        }
        return new Report(start, start.plusDays(6), rows, subs, reasons, byStage, smeWeeklyCapacity, targetPerSub, totals);
    }

    /** Items moved into a status in the window, per competency, from the question history. */
    private Map<String, Integer> moves(String toStatus, Timestamp from, Timestamp to) {
        return countBy("SELECT q.competency_code, COUNT(DISTINCT h.question_id) FROM question_history h "
                + "JOIN question q ON q.id = h.question_id "
                + "WHERE h.to_status = ? AND h.from_status <> h.to_status AND h.at >= ? AND h.at < ? "
                + "GROUP BY q.competency_code", toStatus, from, to);
    }

    private Map<String, Integer> countBy(String sql, Object... args) {
        Map<String, Integer> out = new HashMap<>();
        jdbc.query(sql, rs -> {
            if (rs.getString(1) != null) out.put(rs.getString(1), rs.getInt(2));
        }, args);
        return out;
    }
}
