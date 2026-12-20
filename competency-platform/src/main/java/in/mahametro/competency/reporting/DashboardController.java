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
        return "reporting/department";
    }

    @GetMapping("/dashboards/org")
    public String orgDashboard(Principal principal, Model model) {
        Employee user = currentUser.requireAny(principal, "org.view");
        DashboardSummary summary = reportingService.getOrgDashboard();

        model.addAttribute("user", user);
        model.addAttribute("summary", summary);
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
