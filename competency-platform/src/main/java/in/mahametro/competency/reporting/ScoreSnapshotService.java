package in.mahametro.competency.reporting;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps a monthly history of each person's competency index and readiness (table score_snapshot),
 * and answers trend questions for a team, a department or the whole organisation with one
 * GROUP BY query, so the charts stay fast even with 25,000 staff.
 */
@Service
public class ScoreSnapshotService {

    private static final Logger log = LoggerFactory.getLogger(ScoreSnapshotService.class);

    /** One month on a trend chart. avgIndex is null when nobody was assessed that month. */
    public record MonthPoint(LocalDate month, Double avgIndex, int red, int amber, int green, int assessed) {}

    private final JdbcTemplate jdbc;

    public ScoreSnapshotService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static LocalDate monthOf(LocalDate day) {
        return day.withDayOfMonth(1);
    }

    /** Re-records this month's row for every person who has a profile summary. Returns rows written. */
    @Transactional
    public int captureMonth(LocalDate anyDayInMonth) {
        Date month = Date.valueOf(monthOf(anyDayInMonth));
        jdbc.update("DELETE FROM score_snapshot WHERE snapshot_month = ?", month);
        return jdbc.update(
                "INSERT INTO score_snapshot (employee_id, snapshot_month, index_pct, readiness, department, reporting_officer, captured_at) "
                        + "SELECT ps.employee_id, ?, ps.index_pct, ps.readiness, e.department, e.reporting_officer, ? "
                        + "FROM profile_summary ps JOIN employee e ON e.id = ps.employee_id WHERE e.active = TRUE",
                month, Timestamp.valueOf(LocalDateTime.now()));
    }

    /** Re-records this month's row for one person (called when their results change). */
    @Transactional
    public void captureEmployee(Long employeeId) {
        if (employeeId == null) return;
        Date month = Date.valueOf(monthOf(LocalDate.now()));
        jdbc.update("DELETE FROM score_snapshot WHERE employee_id = ? AND snapshot_month = ?", employeeId, month);
        jdbc.update(
                "INSERT INTO score_snapshot (employee_id, snapshot_month, index_pct, readiness, department, reporting_officer, captured_at) "
                        + "SELECT ps.employee_id, ?, ps.index_pct, ps.readiness, e.department, e.reporting_officer, ? "
                        + "FROM profile_summary ps JOIN employee e ON e.id = ps.employee_id WHERE ps.employee_id = ?",
                month, Timestamp.valueOf(LocalDateTime.now()), employeeId);
    }

    /** Nightly at 01:30: refresh this month's history so the trend is never more than a day old. */
    @Scheduled(cron = "${app.reporting.snapshot-cron:0 30 1 * * *}")
    public void nightly() {
        try {
            int n = captureMonth(LocalDate.now());
            log.info("Score history: recorded {} people for {}", n, monthOf(LocalDate.now()));
        } catch (RuntimeException e) {
            log.warn("Score history capture failed: {}", e.getMessage());
        }
    }

    /** Monthly trend for a supervisor's direct reports (by the reporting officer recorded that month). */
    public List<MonthPoint> trendForReportingOfficer(String officerEmpId, int months) {
        return trend("reporting_officer = ?", officerEmpId, months);
    }

    /** Monthly trend for a department. */
    public List<MonthPoint> trendForDepartment(String department, int months) {
        return trend("department = ?", department, months);
    }

    /** Monthly trend for the whole organisation. */
    public List<MonthPoint> trendForOrganisation(int months) {
        return trend(null, null, months);
    }

    private List<MonthPoint> trend(String condition, String value, int months) {
        LocalDate from = monthOf(LocalDate.now()).minusMonths(Math.max(1, months) - 1L);
        String sql = "SELECT snapshot_month, AVG(index_pct) AS avg_idx, "
                + "SUM(CASE WHEN readiness = 'Red' THEN 1 ELSE 0 END) AS red_n, "
                + "SUM(CASE WHEN readiness = 'Amber' THEN 1 ELSE 0 END) AS amber_n, "
                + "SUM(CASE WHEN readiness = 'Green' THEN 1 ELSE 0 END) AS green_n, "
                + "SUM(CASE WHEN index_pct IS NOT NULL THEN 1 ELSE 0 END) AS assessed_n "
                + "FROM score_snapshot WHERE snapshot_month >= ?"
                + (condition == null ? "" : " AND " + condition)
                + " GROUP BY snapshot_month ORDER BY snapshot_month";
        Object[] args = condition == null ? new Object[] {Date.valueOf(from)} : new Object[] {Date.valueOf(from), value};
        List<MonthPoint> out = new ArrayList<>();
        jdbc.query(sql, rs -> {
            double avg = rs.getDouble("avg_idx");
            Double avgIdx = rs.wasNull() ? null : Math.round(avg * 10.0) / 10.0;
            out.add(new MonthPoint(rs.getDate("snapshot_month").toLocalDate(), avgIdx,
                    rs.getInt("red_n"), rs.getInt("amber_n"), rs.getInt("green_n"), rs.getInt("assessed_n")));
        }, args);
        // Fill months with no records so the time axis stays even (a gap shows as a missing dot, not a squeeze).
        if (out.isEmpty()) return out;
        List<MonthPoint> filled = new ArrayList<>();
        LocalDate m = out.get(0).month();
        LocalDate end = monthOf(LocalDate.now());
        int i = 0;
        while (!m.isAfter(end)) {
            if (i < out.size() && out.get(i).month().equals(m)) {
                filled.add(out.get(i++));
            } else {
                filled.add(new MonthPoint(m, null, 0, 0, 0, 0));
            }
            m = m.plusMonths(1);
        }
        return filled;
    }
}
