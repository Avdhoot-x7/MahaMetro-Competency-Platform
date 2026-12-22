package in.mahametro.competency.development;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.reporting.DashboardSummary;
import in.mahametro.competency.reporting.ReportingService;
import in.mahametro.competency.reporting.ScoreSnapshotService;
import in.mahametro.competency.reporting.StaffFilter;
import in.mahametro.competency.reporting.StaffSummaryRow;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Data for the interactive dashboards (HoD, executive, global executive, supervisor), as one JSON block that
 * insights.js draws: readiness donut, group comparison with a metric switch, "happening now" flow, gaps, trend.
 */
@Service
public class InsightsService {

    /** Status counts need each person's tests; above this many people they are skipped to keep pages fast. */
    static final int STATUS_LIMIT = 800;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    private final ReportingService reporting;
    private final EmployeeRepository employees;
    private final LeaderWorkService leaderWork;
    private ScoreSnapshotService snapshots;

    public InsightsService(ReportingService reporting, EmployeeRepository employees, LeaderWorkService leaderWork) {
        this.reporting = reporting;
        this.employees = employees;
        this.leaderWork = leaderWork;
    }

    @Autowired(required = false)
    public void setSnapshots(ScoreSnapshotService snapshots) {
        this.snapshots = snapshots;
    }

    /** Whole organisation, compared by department (tap a department to open it). */
    @Transactional(readOnly = true)
    public String organisation() {
        List<StaffSummaryRow> rows = new ArrayList<>();
        for (String d : employees.findDistinctAssesseeDepartments()) {
            if (d == null || d.isBlank()) continue;
            rows.addAll(reporting.getDepartmentStaffRows(d, new StaffFilter()));
        }
        Map<String, List<StaffSummaryRow>> byDept = group(rows, r -> safe(r.getDepartment()));
        List<Map<String, Object>> groups = new ArrayList<>();
        byDept.forEach((dept, list) -> groups.add(groupJson(dept, dept, "/dashboards/department?dept=" + url(dept), list)));
        return build("Departments", "department", reporting.getOrgDashboard(), groups, rows,
                snapshots == null ? List.of() : snapshots.trendForOrganisation(12));
    }

    /** One department, compared by supervisor team. */
    @Transactional(readOnly = true)
    public String department(String dept) {
        List<StaffSummaryRow> rows = reporting.getDepartmentStaffRows(dept, new StaffFilter());
        Map<String, List<StaffSummaryRow>> bySup = group(rows, r -> safe(r.getReportingOfficer()));
        Map<String, Employee> sups = new HashMap<>();
        for (String code : bySup.keySet()) {
            if (!code.isEmpty()) employees.findByEmpId(code).ifPresent(e -> sups.put(code, e));
        }
        List<Map<String, Object>> groups = new ArrayList<>();
        bySup.forEach((code, list) -> {
            Employee s = sups.get(code);
            String label = s != null ? s.getNameEn() + "'s team" : (code.isEmpty() ? "No supervisor set" : code + "'s team");
            groups.add(groupJson(code, label, s != null ? "/results/" + s.getId() : null, list));
        });
        return build("Supervisor teams", "team", reporting.getDepartmentDashboard(dept), groups, rows,
                snapshots == null ? List.of() : snapshots.trendForDepartment(dept, 12));
    }

    /** A supervisor's own team, compared person by person. */
    @Transactional(readOnly = true)
    public String team(Employee supervisor) {
        StaffFilter f = new StaffFilter();
        f.setSort("score_asc");
        List<StaffSummaryRow> rows = reporting.getSupervisorStaffRows(supervisor, f);
        List<Map<String, Object>> groups = new ArrayList<>();
        for (StaffSummaryRow r : rows) {
            groups.add(groupJson(r.getEmpId(), r.getNameEn(), "/results/" + r.getId(), List.of(r)));
        }
        return build("People", "person", reporting.getSupervisorDashboard(supervisor), groups, rows,
                snapshots == null ? List.of() : snapshots.trendForReportingOfficer(supervisor.getEmpId(), 12));
    }

    /** One HoD on the global executive's team, with their department's numbers and work waiting. */
    public record HodCard(Employee hod, String department, int people, Double avg, double readyPct, int gates,
                          long teamSize, int pendingApprovals) {}

    /** Every HoD (one or more per department), for the global executive's team list. */
    @Transactional(readOnly = true)
    public List<HodCard> hods() {
        List<HodCard> out = new ArrayList<>();
        if (roles == null) return out;
        Map<String, DashboardSummary> cache = new HashMap<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (in.mahametro.competency.access.EmployeeRole r : roles.findByRoleCode("hod")) {
            if (!seen.add(r.getEmployeeId())) continue;
            Employee h = employees.findById(r.getEmployeeId()).orElse(null);
            if (h == null || !h.isActive()) continue;
            String dept = "DEPARTMENT".equalsIgnoreCase(r.getScopeType()) && r.getScopeValue() != null && !r.getScopeValue().isBlank()
                    ? r.getScopeValue().trim() : safe(h.getDepartment());
            DashboardSummary s = cache.computeIfAbsent(dept, reporting::getDepartmentDashboard);
            int pending = 0;
            try {
                pending = leaderWork.approvals(h, "").stream().mapToInt(g -> g.items().size()).sum();
            } catch (RuntimeException ignored) {
                // a HoD without department scope simply shows 0
            }
            out.add(new HodCard(h, dept, s.getTotalPeople(), s.getAverageIndexPct(),
                    s.getTotalPeople() == 0 ? 0 : Math.round(1000.0 * s.getGreenCount() / s.getTotalPeople()) / 10.0,
                    s.getSafetyGates(), employees.countByReportingOfficerAndActiveTrue(h.getEmpId()), pending));
        }
        out.sort(java.util.Comparator.comparing(HodCard::department, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(c -> c.hod().getNameEn(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private in.mahametro.competency.access.EmployeeRoleRepository roles;

    @Autowired(required = false)
    public void setRoles(in.mahametro.competency.access.EmployeeRoleRepository roles) {
        this.roles = roles;
    }

    // ------------------------------------------------------------------

    private String build(String groupTitle, String groupNoun, DashboardSummary s, List<Map<String, Object>> groups,
                         List<StaffSummaryRow> rows, List<ScoreSnapshotService.MonthPoint> months) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("groupTitle", groupTitle);
        root.put("groupNoun", groupNoun);
        Map<String, Object> readiness = new LinkedHashMap<>();
        readiness.put("Green", s.getGreenCount());
        readiness.put("Amber", s.getAmberCount());
        readiness.put("Red", s.getRedCount());
        readiness.put("Not assessed", s.getNotAssessedCount());
        root.put("readiness", readiness);
        root.put("people", s.getTotalPeople());
        root.put("avg", s.getAverageIndexPct());
        root.put("gates", s.getSafetyGates());
        root.put("groups", groups);

        List<Map<String, Object>> gaps = new ArrayList<>();
        if (s.getTopGaps() != null) {
            for (DashboardSummary.TopGapDTO g : s.getTopGaps()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("label", g.getNameEn());
                m.put("code", g.getCode());
                m.put("value", g.getGapCount());
                gaps.add(m);
            }
        }
        root.put("gaps", gaps);

        List<Map<String, Object>> trend = new ArrayList<>();
        for (ScoreSnapshotService.MonthPoint p : months) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("label", p.month().format(MONTH));
            m.put("value", p.avgIndex());
            m.put("assessed", p.assessed());
            trend.add(m);
        }
        root.put("trend", trend);

        Map<String, Object> status = new LinkedHashMap<>();
        for (String k : List.of("Under IDP", "Under retest", "Result awaited", "Test due", "Passed")) status.put(k, 0);
        if (rows.size() <= STATUS_LIMIT && !rows.isEmpty()) {
            List<Employee> people = employees.findAllById(rows.stream().map(StaffSummaryRow::getId).toList());
            for (LeaderWorkService.MemberWatch w : leaderWork.watch(people)) {
                status.computeIfPresent(w.status(), (k, v) -> (Integer) v + 1);
            }
        }
        root.put("status", status);
        return toJson(root);
    }

    private static Map<String, Object> groupJson(String key, String label, String href, List<StaffSummaryRow> list) {
        int green = 0, amber = 0, red = 0, none = 0, gates = 0, n = 0;
        double sum = 0;
        for (StaffSummaryRow r : list) {
            String rd = r.getReadiness() == null ? "" : r.getReadiness();
            switch (rd) {
                case "Green" -> green++;
                case "Amber" -> amber++;
                case "Red" -> red++;
                default -> none++;
            }
            gates += r.getSafetyGates();
            if (r.getIndexPct() != null) {
                sum += r.getIndexPct();
                n++;
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("href", href);
        m.put("total", list.size());
        m.put("assessed", list.size() - none);
        m.put("green", green);
        m.put("amber", amber);
        m.put("red", red);
        m.put("gates", gates);
        m.put("avg", n == 0 ? null : Math.round(10.0 * sum / n) / 10.0);
        m.put("readyPct", list.isEmpty() ? 0 : Math.round(1000.0 * green / list.size()) / 10.0);
        return m;
    }

    private static <T> Map<String, List<T>> group(List<T> rows, java.util.function.Function<T, String> key) {
        Map<String, List<T>> out = new LinkedHashMap<>();
        for (T r : rows) out.computeIfAbsent(key.apply(r), k -> new ArrayList<>()).add(r);
        return out;
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static String url(String s) {
        return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8);
    }

    // ---- minimal JSON writer (strings, numbers, booleans, null, maps, lists); safe inside a <script> block

    static String toJson(Object o) {
        StringBuilder b = new StringBuilder();
        write(b, o);
        return b.toString();
    }

    @SuppressWarnings("unchecked")
    private static void write(StringBuilder b, Object o) {
        if (o == null) {
            b.append("null");
        } else if (o instanceof Number || o instanceof Boolean) {
            b.append(o);
        } else if (o instanceof Map<?, ?> m) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) b.append(',');
                first = false;
                str(b, String.valueOf(e.getKey()));
                b.append(':');
                write(b, e.getValue());
            }
            b.append('}');
        } else if (o instanceof List<?> l) {
            b.append('[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) b.append(',');
                write(b, l.get(i));
            }
            b.append(']');
        } else {
            str(b, String.valueOf(o));
        }
    }

    private static void str(StringBuilder b, String s) {
        b.append('"');
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                case '<' -> b.append("\\u003c");
                case '>' -> b.append("\\u003e");
                case '&' -> b.append("\\u0026");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        b.append('"');
    }
}
