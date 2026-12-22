package in.mahametro.competency.reporting;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.io.IOException;
import java.security.Principal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Controller serving Supervisor Team dashboard, HoD Department dashboard,
 * Executive Organisation scorecard, and Excel exports.
 */
@Controller
public class DashboardController {

    private final ReportingService reportingService;
    private final EmployeeRepository employees;
    private final CurrentUser currentUser;
    private final AccessService access;
    private final EmployeeRoleRepository employeeRoles;

    public DashboardController(ReportingService reportingService, EmployeeRepository employees,
            CurrentUser currentUser, AccessService access, EmployeeRoleRepository employeeRoles) {
        this.reportingService = reportingService;
        this.employees = employees;
        this.currentUser = currentUser;
        this.access = access;
        this.employeeRoles = employeeRoles;
    }

    private in.mahametro.competency.development.LeaderWorkService leaderWork;
    private in.mahametro.competency.development.InsightsService insights;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setInsights(in.mahametro.competency.development.InsightsService insights) {
        this.insights = insights;
    }

    private String insightJson(java.util.function.Supplier<String> s) {
        if (insights == null) return null;
        try {
            return s.get();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLeaderWork(in.mahametro.competency.development.LeaderWorkService leaderWork) {
        this.leaderWork = leaderWork;
    }

    @GetMapping("/team")
    public String supervisorTeam(@ModelAttribute StaffFilter filter,
                                 Principal principal, Model model) {
        Employee user = currentUser.requireAny(principal, "team.view", "org.view");
        if (filter == null) {
            filter = new StaffFilter();
        }
        if (filter.getSort().isEmpty()) {
            filter.setSort("score_desc");
        }

        DashboardSummary summary = reportingService.getSupervisorDashboard(user);
        List<StaffSummaryRow> staffRows = reportingService.getSupervisorStaffRows(user, filter);

        model.addAttribute("user", user);
        model.addAttribute("summary", summary);
        model.addAttribute("staffRows", staffRows);
        model.addAttribute("filter", filter);
        List<in.mahametro.competency.development.LeaderWorkService.MemberWatch> watch =
                leaderWork == null ? List.of() : leaderWork.team(user);
        java.util.Map<Long, in.mahametro.competency.development.LeaderWorkService.MemberWatch> watchById = new java.util.HashMap<>();
        watch.forEach(w -> watchById.put(w.employee().getId(), w));
        // Rate practical list: due soonest first, then rated, then people with no test (cannot be rated yet).
        List<in.mahametro.competency.development.LeaderWorkService.MemberWatch> rateList = new java.util.ArrayList<>(watch);
        rateList.sort(java.util.Comparator
                .comparingInt((in.mahametro.competency.development.LeaderWorkService.MemberWatch w) ->
                        w.needsRating() ? 0 : (w.canRate() ? 1 : 2))
                .thenComparing(w -> w.rateDue() == null ? java.time.LocalDateTime.MAX : w.rateDue())
                .thenComparing(w -> w.employee().getNameEn(), String.CASE_INSENSITIVE_ORDER));
        model.addAttribute("rateList", rateList);
        model.addAttribute("watchById", watchById);
        model.addAttribute("canRateTeam", access.hasAny(user.getId(), "team.rate", "access.manage"));
        return "reporting/team";
    }

    @GetMapping("/dashboards/department")
    public String departmentDashboard(@RequestParam(name = "dept", defaultValue = "") String dept,
                                      @ModelAttribute StaffFilter filter,
                                      Principal principal, Model model) {
        Employee user = currentUser.requireAny(principal, "department.view", "org.view");
        if (filter == null) {
            filter = new StaffFilter();
        }
        if (filter.getSort().isEmpty()) {
            filter.setSort("score_desc");
        }

        boolean canViewAllDepts = access.hasAny(user.getId(), "org.view", "test.manage", "access.manage");
        List<String> depts;
        if (canViewAllDepts) {
            depts = employees.findDistinctAssesseeDepartments();
        } else {
            Set<String> allowedDepts = new LinkedHashSet<>();
            if (user.getDepartment() != null && !user.getDepartment().isBlank()) {
                allowedDepts.add(user.getDepartment());
            }
            for (EmployeeRole grant : employeeRoles.findByEmployeeId(user.getId())) {
                if ("DEPARTMENT".equalsIgnoreCase(grant.getScopeType())
                        && grant.getScopeValue() != null && !grant.getScopeValue().isBlank()
                        && access.can(user.getId(), "department.view", "DEPARTMENT", grant.getScopeValue())) {
                    allowedDepts.add(grant.getScopeValue().trim());
                }
            }
            depts = List.copyOf(allowedDepts);
        }

        String selectedDept = dept.trim();
        if (selectedDept.isEmpty()) {
            selectedDept = (filter.getDepartment() != null && !filter.getDepartment().isBlank())
                    ? filter.getDepartment()
                    : (!depts.isEmpty() ? depts.get(0) : "");
        }
        if (!canViewAllDepts && !selectedDept.isEmpty()
                && !selectedDept.equalsIgnoreCase(user.getDepartment())
                && !access.can(user.getId(), "department.view", "DEPARTMENT", selectedDept)) {
            throw new AccessDeniedException("You may only inspect your own department scorecard.");
        }
        filter.setDepartment(selectedDept);

        DashboardSummary summary = reportingService.getDepartmentDashboard(selectedDept);
        List<StaffSummaryRow> deptStaffRows = reportingService.getDepartmentStaffRows(selectedDept, filter);

        model.addAttribute("user", user);
        model.addAttribute("dept", selectedDept);
        model.addAttribute("depts", depts);
        model.addAttribute("summary", summary);
        model.addAttribute("staffRows", deptStaffRows);
        model.addAttribute("filter", filter);
        // What is happening in the department now: Under IDP (failed, retest not open yet), Under retest, ...
        java.util.Map<Long, in.mahametro.competency.development.LeaderWorkService.MemberWatch> watchById = new java.util.HashMap<>();
        java.util.Map<String, Integer> statusCounts = new java.util.LinkedHashMap<>();
        for (String k : List.of("Under IDP", "Under retest", "Result awaited", "Test due", "Passed")) statusCounts.put(k, 0);
        if (leaderWork != null && deptStaffRows.size() <= 400) {
            List<Employee> people = employees.findAllById(deptStaffRows.stream().map(StaffSummaryRow::getId).toList());
            for (var w : leaderWork.watch(people)) {
                watchById.put(w.employee().getId(), w);
                if (statusCounts.containsKey(w.status())) statusCounts.merge(w.status(), 1, Integer::sum);
            }
        }
        model.addAttribute("watchById", watchById);
        model.addAttribute("statusCounts", statusCounts);
        final String insightDept = selectedDept;
        model.addAttribute("insightJson", selectedDept.isEmpty() ? null : insightJson(() -> insights.department(insightDept)));
        return "reporting/department";
    }

    @GetMapping("/dashboards/org")
    public String orgDashboard(Principal principal, Model model) {
        Employee user = currentUser.requireAny(principal, "org.view");
        DashboardSummary summary = reportingService.getOrgDashboard();

        model.addAttribute("user", user);
        model.addAttribute("summary", summary);
        model.addAttribute("insightJson", insightJson(() -> insights.organisation()));
        return "reporting/org";
    }

    @GetMapping("/results/export")
    public ResponseEntity<byte[]> exportResults(@ModelAttribute StaffFilter filter, Principal principal) throws IOException {
        Employee user = currentUser.requireAny(principal, "team.view", "department.view", "org.view", "test.manage");
        byte[] bytes = reportingService.exportStaffResults(user, filter);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"staff_competency_results.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }
}
