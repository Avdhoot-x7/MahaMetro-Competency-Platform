package in.mahametro.competency.employees;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.access.RoleRepository;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.reporting.ReportingService;
import java.security.Principal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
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
 * Full database administration for personnel records: create, edit HR hierarchy,
 * manage roles, unlock locked accounts, activate/deactivate, and reset temporary passwords.
 */
@Controller
@RequestMapping("/admin/employees")
public class EmployeeAdminController {

    private final EmployeeRepository employees;
    private final EmployeeRoleRepository employeeRoles;
    private final RoleRepository roles;
    private final RoleFamilyRepository roleFamilies;
    private final GradeRepository grades;
    private final PasswordEncoder passwordEncoder;
    private final ReportingService reportingService;
    private final AuditService audit;
    private final AccessService access;
    private final CurrentUser currentUser;
    private in.mahametro.competency.scoring.TeamScoringService teamScoring;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTeamScoring(in.mahametro.competency.scoring.TeamScoringService teamScoring) {
        this.teamScoring = teamScoring;
    }

    public EmployeeAdminController(EmployeeRepository employees,
                                   EmployeeRoleRepository employeeRoles,
                                   RoleRepository roles,
                                   RoleFamilyRepository roleFamilies,
                                   GradeRepository grades,
                                   PasswordEncoder passwordEncoder,
                                   ReportingService reportingService,
                                   AuditService audit,
                                   AccessService access,
                                   CurrentUser currentUser) {
        this.employees = employees;
        this.employeeRoles = employeeRoles;
        this.roles = roles;
        this.roleFamilies = roleFamilies;
        this.grades = grades;
        this.passwordEncoder = passwordEncoder;
        this.reportingService = reportingService;
        this.audit = audit;
        this.access = access;
        this.currentUser = currentUser;
    }

    @GetMapping
    public String list(@RequestParam(value = "q", defaultValue = "") String q,
                       @RequestParam(value = "page", defaultValue = "0") int page,
                       Principal principal,
                       Model model) {
        currentUser.requireAny(principal, "access.manage", "employee.manage");
        PageRequest pageable = PageRequest.of(Math.max(0, page), 25, Sort.by("empId").ascending());
        String trimmed = q.trim();
        Page<Employee> result = trimmed.isEmpty()
                ? employees.findAll(pageable)
                : employees.findByEmpIdContainingIgnoreCaseOrNameEnContainingIgnoreCase(trimmed, trimmed, pageable);

        model.addAttribute("result", result);
        model.addAttribute("q", trimmed);
        model.addAttribute("families", roleFamilies.findAll());
        model.addAttribute("grades", grades.findAll());
        model.addAttribute("roles", roles.findAll());
        model.addAttribute("withoutPasswordCount", employees.countActiveWithoutPassword());
        model.addAttribute("maxSlipsPerBatch", MAX_SLIPS_PER_BATCH);
        return "admin/employees";
    }

    @PostMapping("/create")
    @Transactional
    public String createEmployee(@RequestParam("empId") String empId,
                                 @RequestParam("nameEn") String nameEn,
                                 @RequestParam(value = "nameMr", required = false, defaultValue = "") String nameMr,
                                 @RequestParam(value = "email", required = false, defaultValue = "") String email,
                                 @RequestParam(value = "mobile", required = false, defaultValue = "") String mobile,
                                 @RequestParam(value = "designation", required = false, defaultValue = "") String designation,
                                 @RequestParam(value = "department", required = false, defaultValue = "") String department,
                                 @RequestParam(value = "location", required = false, defaultValue = "Nagpur") String location,
                                 @RequestParam(value = "roleFamilyCode", required = false, defaultValue = "") String roleFamilyCode,
                                 @RequestParam(value = "gradeCode", required = false, defaultValue = "") String gradeCode,
                                 @RequestParam(value = "reportingOfficer", required = false, defaultValue = "") String reportingOfficer,
                                 @RequestParam(value = "accountCategory", required = false, defaultValue = "OPERATIONAL_STAFF") String accountCategory,
                                 @RequestParam(value = "assessee", required = false, defaultValue = "false") boolean assessee,
                                 @RequestParam(value = "extraTimePct", required = false, defaultValue = "0") int extraTimePct,
                                 @RequestParam(value = "initialRole", required = false, defaultValue = "employee") String initialRole,
                                 @RequestParam(value = "tempPassword", required = false, defaultValue = "") String tempPassword,
                                 Principal principal,
                                 RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage", "employee.manage");
        boolean hasAccessManage = access.hasAny(actor.getId(), "access.manage");
        String normalizedId = empId.trim().toUpperCase();
        if (normalizedId.isEmpty() || employees.findByEmpId(normalizedId).isPresent()) {
            redirect.addFlashAttribute("errorMsg", "Staff ID is blank or already exists: " + normalizedId);
            return "redirect:/admin/employees";
        }

        if (Employee.CAT_SYSTEM_ADMIN.equals(accountCategory) && !hasAccessManage) {
            throw new AccessDeniedException("Only System Administrators can create SYSTEM_ADMIN accounts.");
        }
        String safeCategory = Employee.CAT_SYSTEM_ADMIN.equals(accountCategory)
                ? Employee.CAT_SYSTEM_ADMIN
                : (Employee.CAT_GOVERNANCE_STAFF.equals(accountCategory) ? Employee.CAT_GOVERNANCE_STAFF : Employee.CAT_OPERATIONAL_STAFF);
        String cleanRole = initialRole == null ? "" : initialRole.trim();
        if (!cleanRole.isBlank() && !"employee".equalsIgnoreCase(cleanRole) && !hasAccessManage) {
            throw new AccessDeniedException("Only System Administrators can assign elevated portal roles on account creation.");
        }

        Employee emp = new Employee(normalizedId, nameEn.trim());
        emp.setNameMr(nameMr.trim());
        emp.setEmail(email.trim());
        emp.setMobile(mobile.trim());
        emp.setDesignation(designation.trim());
        emp.setDepartment(department.trim());
        emp.setLocation(location.trim());
        emp.setRoleFamilyCode(roleFamilyCode.isBlank() ? null : roleFamilyCode.trim());
        emp.setGradeCode(gradeCode.isBlank() ? null : gradeCode.trim());
        emp.setReportingOfficer(reportingOfficer.trim().toUpperCase());
        emp.setAccountCategory(safeCategory);
        emp.setAssessee(Employee.CAT_OPERATIONAL_STAFF.equals(safeCategory) && assessee);
        emp.setExtraTimePct(Math.max(0, Math.min(100, extraTimePct)));
        emp.setActive(true);
        emp.setSource("admin_ui");
        // Every new account gets its own temporary password and must replace it at first sign-in.
        String issuedPassword = tempPassword == null ? "" : tempPassword.trim();
        if (issuedPassword.isBlank()) {
            issuedPassword = in.mahametro.competency.auth.PasswordPolicy.generateStrongTempPassword();
        } else {
            String pwdError = in.mahametro.competency.auth.PasswordPolicy.validate(issuedPassword);
            if (pwdError != null) {
                redirect.addFlashAttribute("errorMsg", pwdError);
                return "redirect:/admin/employees";
            }
        }
        emp.setPasswordHash(passwordEncoder.encode(issuedPassword));
        emp.setMustChangePassword(true);
        emp = employees.save(emp);

        if (!cleanRole.isBlank() && roles.existsById(cleanRole) && !"employee".equalsIgnoreCase(cleanRole)) {
            String scopeType = EmployeeRole.SCOPE_ALL;
            String scopeVal = "";
            if ("hod".equalsIgnoreCase(cleanRole) && emp.getDepartment() != null && !emp.getDepartment().isBlank()) {
                scopeType = "DEPARTMENT";
                scopeVal = emp.getDepartment().trim();
            }
            employeeRoles.save(new EmployeeRole(emp.getId(), cleanRole, scopeType, scopeVal, actor.getEmpId()));
        }
        reportingService.refreshSummary(emp.getId());
        audit.record(actor.getEmpId(), "employee_created", "employee", emp.getEmpId(), safeCategory);
        redirect.addFlashAttribute("successMsg", "Created account " + emp.getEmpId() + " (" + emp.getNameEn() + ")."
                + " Temporary password (shown once, must be changed at first sign-in): " + issuedPassword);
        return "redirect:/admin/employees/" + emp.getId();
    }

    /** Largest number of slips issued in one go, so one click cannot hand out the whole workforce. */
    static final int MAX_SLIPS_PER_BATCH = 200;

    /**
     * Gives each active account that has no password a personal one-time password and returns the slips
     * as a spreadsheet to print and hand over. The passwords are never stored in plain text or shown again,
     * and every holder must change theirs at first sign-in.
     */
    @PostMapping("/issue-credentials")
    @Transactional
    public org.springframework.http.ResponseEntity<byte[]> issueCredentials(
            @RequestParam(value = "department", required = false, defaultValue = "") String department,
            Principal principal) throws java.io.IOException {
        Employee actor = currentUser.requireAny(principal, "access.manage", "employee.manage");
        String dept = department == null ? "" : department.trim();
        java.util.List<Employee> pending = employees.findActiveWithoutPassword(dept, PageRequest.of(0, MAX_SLIPS_PER_BATCH));
        boolean actorIsSysAdmin = access.hasAny(actor.getId(), "access.manage");
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet("First sign-in slips");
            String[] head = {"Staff ID", "Name", "Department", "Location", "One-time password"};
            org.apache.poi.ss.usermodel.Row hr = sheet.createRow(0);
            for (int i = 0; i < head.length; i++) {
                hr.createCell(i).setCellValue(head[i]);
            }
            int rowNo = 1;
            for (Employee e : pending) {
                if ((e.isSystemAdmin() || access.hasAny(e.getId(), "access.manage")) && !actorIsSysAdmin) {
                    continue;
                }
                String pwd = in.mahametro.competency.auth.PasswordPolicy.generateStrongTempPassword();
                e.setPasswordHash(passwordEncoder.encode(pwd));
                e.setMustChangePassword(true);
                e.setFailedLogins(0);
                e.setLockedUntil(null);
                employees.save(e);
                org.apache.poi.ss.usermodel.Row r = sheet.createRow(rowNo++);
                r.createCell(0).setCellValue(ReportingService.sanitizeSpreadsheetCell(e.getEmpId()));
                r.createCell(1).setCellValue(ReportingService.sanitizeSpreadsheetCell(e.getNameEn()));
                r.createCell(2).setCellValue(ReportingService.sanitizeSpreadsheetCell(e.getDepartment()));
                r.createCell(3).setCellValue(ReportingService.sanitizeSpreadsheetCell(e.getLocation()));
                r.createCell(4).setCellValue(pwd);
            }
            for (int i = 0; i < head.length; i++) {
                sheet.autoSizeColumn(i);
            }
            wb.write(out);
            int issued = rowNo - 1;
            audit.record(actor.getEmpId(), "first_login_slips_issued", "employee", dept.isEmpty() ? "ALL" : dept,
                    "issued=" + issued + " (passwords not stored in plain text)");
            String fileName = "first-signin-slips-" + java.time.LocalDate.now() + ".xlsx";
            return org.springframework.http.ResponseEntity.ok()
                    .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                    .header(org.springframework.http.HttpHeaders.CACHE_CONTROL, "no-store")
                    .contentType(org.springframework.http.MediaType.parseMediaType(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                    .body(out.toByteArray());
        }
    }

    @GetMapping("/{id:\\d+}")
    public String detail(@PathVariable("id") Long id, Principal principal, Model model) {
        currentUser.requireAny(principal, "access.manage", "employee.manage");
        Employee emp = employees.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + id));
        model.addAttribute("employee", emp);
        model.addAttribute("grants", employeeRoles.findByEmployeeId(id));
        model.addAttribute("roles", roles.findAll());
        model.addAttribute("families", roleFamilies.findAll());
        model.addAttribute("grades", grades.findAll());
        return "admin/employee";
    }

    @PostMapping("/{id:\\d+}/update")
    @Transactional
    public String updateEmployee(@PathVariable("id") Long id,
                                 @RequestParam("nameEn") String nameEn,
                                 @RequestParam(value = "nameMr", required = false, defaultValue = "") String nameMr,
                                 @RequestParam(value = "email", required = false, defaultValue = "") String email,
                                 @RequestParam(value = "mobile", required = false, defaultValue = "") String mobile,
                                 @RequestParam(value = "designation", required = false, defaultValue = "") String designation,
                                 @RequestParam(value = "department", required = false, defaultValue = "") String department,
                                 @RequestParam(value = "location", required = false, defaultValue = "") String location,
                                 @RequestParam(value = "sector", required = false, defaultValue = "") String sector,
                                 @RequestParam(value = "roleFamilyCode", required = false, defaultValue = "") String roleFamilyCode,
                                 @RequestParam(value = "gradeCode", required = false, defaultValue = "") String gradeCode,
                                 @RequestParam(value = "reportingOfficer", required = false, defaultValue = "") String reportingOfficer,
                                 @RequestParam(value = "accountCategory", required = false, defaultValue = "OPERATIONAL_STAFF") String accountCategory,
                                 @RequestParam(value = "assessee", required = false, defaultValue = "false") boolean assessee,
                                 @RequestParam(value = "extraTimePct", required = false, defaultValue = "0") int extraTimePct,
                                 @RequestParam(value = "externalPracticalRating", required = false, defaultValue = "") String externalPracticalRating,
                                 Principal principal,
                                 RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage", "employee.manage");
        boolean hasAccessManage = access.hasAny(actor.getId(), "access.manage");
        Employee emp = employees.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + id));

        if ((emp.isSystemAdmin() || access.hasAny(emp.getId(), "access.manage")) && !hasAccessManage) {
            throw new AccessDeniedException("Only System Administrators can edit privileged administrator records.");
        }
        if (Employee.CAT_SYSTEM_ADMIN.equals(accountCategory) && !hasAccessManage) {
            throw new AccessDeniedException("Only System Administrators can promote an account to SYSTEM_ADMIN.");
        }

        emp.setNameEn(nameEn.trim());
        emp.setNameMr(nameMr.trim());
        emp.setEmail(email.trim());
        emp.setMobile(mobile.trim());
        emp.setDesignation(designation.trim());
        emp.setDepartment(department.trim());
        emp.setLocation(location.trim());
        emp.setSector(sector.trim());
        emp.setRoleFamilyCode(roleFamilyCode.isBlank() ? null : roleFamilyCode.trim());
        emp.setGradeCode(gradeCode.isBlank() ? null : gradeCode.trim());
        emp.setReportingOfficer(reportingOfficer.trim().toUpperCase());
        if (!"ADMIN".equalsIgnoreCase(emp.getEmpId())) {
            String safeCat = Employee.CAT_SYSTEM_ADMIN.equals(accountCategory)
                    ? Employee.CAT_SYSTEM_ADMIN
                    : (Employee.CAT_GOVERNANCE_STAFF.equals(accountCategory) ? Employee.CAT_GOVERNANCE_STAFF : Employee.CAT_OPERATIONAL_STAFF);
            emp.setAccountCategory(safeCat);
            emp.setAssessee(Employee.CAT_OPERATIONAL_STAFF.equals(safeCat) && assessee);
        } else {
            emp.setAccountCategory(Employee.CAT_SYSTEM_ADMIN);
            emp.setAssessee(false);
        }
        emp.setExtraTimePct(Math.max(0, Math.min(100, extraTimePct)));
        String outside = externalPracticalRating == null ? "" : externalPracticalRating.trim();
        if (outside.isEmpty()) {
            emp.setExternalPracticalRating(null);   // not received yet
        } else {
            try {
                double v = Double.parseDouble(outside);
                emp.setExternalPracticalRating(java.math.BigDecimal.valueOf(Math.max(0, Math.min(100, v))));
            } catch (NumberFormatException ex) {
                redirect.addFlashAttribute("errorMsg", "Outside practical rating must be a number from 0 to 100.");
                return "redirect:/admin/employees/" + id;
            }
        }
        employees.save(emp);
        if (teamScoring != null) {
            teamScoring.onEmployeeMoved(emp);   // voids an unpublished team score if supervisor/department changed
        }
        reportingService.refreshSummary(emp.getId());

        audit.record(actor.getEmpId(), "employee_updated", "employee", emp.getEmpId(),
                "dept=" + emp.getDepartment() + ", assessee=" + emp.isAssessee());
        redirect.addFlashAttribute("successMsg", "Updated personnel database record for " + emp.getEmpId() + ".");
        return "redirect:/admin/employees/" + id;
    }

    @PostMapping("/{id:\\d+}/unlock")
    @Transactional
    public String unlock(@PathVariable("id") Long id, Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage", "employee.manage");
        Employee emp = employees.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + id));
        if ((emp.isSystemAdmin() || access.hasAny(emp.getId(), "access.manage")) && !access.hasAny(actor.getId(), "access.manage")) {
            throw new AccessDeniedException("Only System Administrators can unlock privileged administrator accounts.");
        }
        emp.setFailedLogins(0);
        emp.setLockedUntil(null);
        emp.setActive(true);
        employees.save(emp);
        audit.record(actor.getEmpId(), "employee_unlocked", "employee", emp.getEmpId(), "Cleared lockout counters");
        redirect.addFlashAttribute("successMsg", "Unlocked account " + emp.getEmpId() + ".");
        return "redirect:/admin/employees/" + id;
    }

    @PostMapping("/{id:\\d+}/toggle-active")
    @Transactional
    public String toggleActive(@PathVariable("id") Long id, Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage", "employee.manage");
        Employee emp = employees.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + id));
        if ((emp.isSystemAdmin() || access.hasAny(emp.getId(), "access.manage")) && !access.hasAny(actor.getId(), "access.manage")) {
            throw new AccessDeniedException("Only System Administrators can change status of privileged administrator accounts.");
        }
        if ("ADMIN".equalsIgnoreCase(emp.getEmpId()) || actor.getId().equals(emp.getId())) {
            redirect.addFlashAttribute("errorMsg", "Cannot deactivate the primary ADMIN or your own active session.");
            return "redirect:/admin/employees/" + id;
        }
        emp.setActive(!emp.isActive());
        employees.save(emp);
        audit.record(actor.getEmpId(), "employee_active_toggled", "employee", emp.getEmpId(), "active=" + emp.isActive());
        redirect.addFlashAttribute("successMsg", "Account " + emp.getEmpId() + " active status set to " + emp.isActive() + ".");
        return "redirect:/admin/employees/" + id;
    }

    @PostMapping("/{id:\\d+}/reset-password")
    @Transactional
    public String resetPassword(@PathVariable("id") Long id,
                                @RequestParam(value = "newPassword", required = false, defaultValue = "") String newPassword,
                                Principal principal,
                                RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage", "employee.manage");
        Employee emp = employees.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + id));
        if ((emp.isSystemAdmin() || access.hasAny(emp.getId(), "access.manage")) && !access.hasAny(actor.getId(), "access.manage")) {
            throw new AccessDeniedException("Only System Administrators can reset privileged administrator passwords.");
        }
        String pwd = newPassword == null ? "" : newPassword.trim();
        if (pwd.isBlank()) {
            pwd = in.mahametro.competency.auth.PasswordPolicy.generateStrongTempPassword();
        } else {
            String err = in.mahametro.competency.auth.PasswordPolicy.validate(pwd);
            if (err != null) {
                redirect.addFlashAttribute("errorMsg", err);
                return "redirect:/admin/employees/" + id;
            }
        }
        emp.setPasswordHash(passwordEncoder.encode(pwd));
        emp.setFailedLogins(0);
        emp.setLockedUntil(null);
        emp.setMustChangePassword(true);
        employees.save(emp);
        audit.record(actor.getEmpId(), "password_reset_admin", "employee", emp.getEmpId(), "Temporary password issued (rotation enforced)");
        redirect.addFlashAttribute("successMsg", "Password reset for " + emp.getEmpId() + " to temporary value (must change at next login): " + pwd);
        return "redirect:/admin/employees/" + id;
    }

    @PostMapping("/{id:\\d+}/roles")
    @Transactional
    public String grantRole(@PathVariable("id") Long id,
                            @RequestParam("roleCode") String roleCode,
                            @RequestParam(value = "scopeType", defaultValue = "ALL") String scopeType,
                            @RequestParam(value = "scopeValue", defaultValue = "") String scopeValue,
                            Principal principal,
                            RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage");
        Employee target = employees.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + id));
        if (!roles.existsById(roleCode)) {
            redirect.addFlashAttribute("errorMsg", "Unknown role code: " + roleCode);
            return "redirect:/admin/employees/" + id;
        }
        if ("superadmin".equalsIgnoreCase(roleCode)) {
            // There is only ever one super admin (the ADMIN account); the role cannot be given to anyone else.
            audit.record(actor.getEmpId(), "superadmin_grant_refused", "employee", target.getEmpId(), "");
            redirect.addFlashAttribute("errorMsg", "There can be only one super admin. This role cannot be given to another account.");
            return "redirect:/admin/employees/" + id;
        }
        String effScopeType = scopeType == null ? EmployeeRole.SCOPE_ALL : scopeType.trim().toUpperCase();
        String effScopeVal = scopeValue == null ? "" : scopeValue.trim();
        if ("hod".equalsIgnoreCase(roleCode) && EmployeeRole.SCOPE_ALL.equals(effScopeType)
                && target.getDepartment() != null && !target.getDepartment().isBlank()) {
            effScopeType = "DEPARTMENT";
            effScopeVal = target.getDepartment().trim();
        }
        if (EmployeeRole.SCOPE_ALL.equals(effScopeType)) {
            effScopeVal = "";
        } else if (effScopeVal.isBlank()) {
            redirect.addFlashAttribute("errorMsg", "Scope value is required when scope type is " + effScopeType + ".");
            return "redirect:/admin/employees/" + id;
        }
        if (!employeeRoles.existsByEmployeeIdAndRoleCodeAndScopeTypeAndScopeValue(id, roleCode, effScopeType, effScopeVal)) {
            employeeRoles.save(new EmployeeRole(id, roleCode, effScopeType, effScopeVal, actor.getEmpId()));
            audit.record(actor.getEmpId(), "role_granted", "employee", target.getEmpId(), roleCode + " [" + effScopeType + ":" + effScopeVal + "]");
        }
        redirect.addFlashAttribute("successMsg", "Granted role " + roleCode + " [" + effScopeType + (effScopeVal.isEmpty() ? "" : ":" + effScopeVal) + "] to " + target.getEmpId() + ".");
        return "redirect:/admin/employees/" + id;
    }

    /** Admin home "spaceship": add a global executive by staff ID. Any number of people may hold the role. */
    @PostMapping("/global-executives/add")
    @Transactional
    public String addGlobalExecutive(@RequestParam("empId") String empId, Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage");
        String code = empId == null ? "" : empId.trim().toUpperCase();
        Employee target = employees.findByEmpId(code).orElse(null);
        if (target == null) {
            redirect.addFlashAttribute("errorMsg", "No staff record with ID " + code + ".");
            return "redirect:/";
        }
        if (!employeeRoles.existsByEmployeeIdAndRoleCodeAndScopeTypeAndScopeValue(target.getId(), "global_executive", EmployeeRole.SCOPE_ALL, "")) {
            employeeRoles.save(new EmployeeRole(target.getId(), "global_executive", EmployeeRole.SCOPE_ALL, "", actor.getEmpId()));
            audit.record(actor.getEmpId(), "role_granted", "employee", target.getEmpId(), "global_executive [ALL]");
        }
        redirect.addFlashAttribute("successMsg", target.getNameEn() + " (" + target.getEmpId() + ") is now a Global Executive.");
        return "redirect:/";
    }

    @PostMapping("/{id:\\d+}/roles/{gid:\\d+}/delete")
    @Transactional
    public String revokeRole(@PathVariable("id") Long id,
                             @PathVariable("gid") Long grantId,
                             Principal principal,
                             RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage");
        Employee target = employees.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + id));
        employeeRoles.findById(grantId).ifPresent(grant -> {
            if (grant.getEmployeeId().equals(id)) {
                if ("superadmin".equalsIgnoreCase(grant.getRoleCode())
                        && ("ADMIN".equalsIgnoreCase(target.getEmpId()) || actor.getId().equals(id))) {
                    redirect.addFlashAttribute("errorMsg", "Cannot revoke superadmin from primary ADMIN or your own active session.");
                    return;
                }
                employeeRoles.delete(grant);
                audit.record(actor.getEmpId(), "role_revoked", "employee", target.getEmpId(), grant.getRoleCode());
                redirect.addFlashAttribute("successMsg", "Role " + grant.getRoleCode() + " removed.");
            }
        });
        return "redirect:/admin/employees/" + id;
    }
}
