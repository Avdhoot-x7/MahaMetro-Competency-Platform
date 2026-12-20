package in.mahametro.competency.employees;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.reporting.ProfileSummary;
import in.mahametro.competency.reporting.ProfileSummaryRepository;
import java.security.Principal;
import java.util.List;
import java.util.Optional;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Controller displaying rich employee profile details and personal metadata.
 * Enforces strict access checks on viewing other staff profiles and restricts
 * self-edits to contact/language preferences so HR hierarchy cannot be escalated.
 */
@Controller
public class ProfileController {

    private final EmployeeRepository employees;
    private final CurrentUser currentUser;
    private final AccessService access;
    private final EmployeeRoleRepository employeeRoles;
    private final RoleFamilyRepository roleFamilies;
    private final ProfileSummaryRepository profileSummaries;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;

    public ProfileController(EmployeeRepository employees, CurrentUser currentUser,
            AccessService access,
            EmployeeRoleRepository employeeRoles, RoleFamilyRepository roleFamilies,
            ProfileSummaryRepository profileSummaries, PasswordEncoder passwordEncoder, AuditService audit) {
        this.employees = employees;
        this.currentUser = currentUser;
        this.access = access;
        this.employeeRoles = employeeRoles;
        this.roleFamilies = roleFamilies;
        this.profileSummaries = profileSummaries;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    private DepartmentDirectory departmentDirectory;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setDepartmentDirectory(DepartmentDirectory departmentDirectory) {
        this.departmentDirectory = departmentDirectory;
    }

    @GetMapping("/profile")
    public String myProfile(@RequestParam(name = "forcePasswordChange", required = false) Boolean forcePasswordChange,
                            Principal principal, Model model) {
        Employee me = currentUser.get(principal);
        populateModel(me, true, model);
        model.addAttribute("forcePasswordChange", Boolean.TRUE.equals(forcePasswordChange) || me.isMustChangePassword());
        return "employees/profile";
    }

    @GetMapping("/profile/{id:\\d+}")
    public String viewProfile(@PathVariable("id") Long id, Principal principal, Model model) {
        Employee me = currentUser.get(principal);
        Employee target = employees.findById(id).orElseThrow(() -> new IllegalArgumentException("Employee not found: " + id));
        boolean own = me.getId().equals(target.getId());
        if (!own && !canViewOtherProfile(me, target)) {
            throw new AccessDeniedException("You do not have permission to view this personnel profile.");
        }
        populateModel(target, own, model);
        return "employees/profile";
    }

    private boolean canViewOtherProfile(Employee viewer, Employee target) {
        if (access.hasAny(viewer.getId(), "org.view", "employee.manage", "access.manage")) {
            return true;
        }
        if (access.hasAny(viewer.getId(), "team.view") && viewer.getEmpId().equals(target.getReportingOfficer())) {
            return true;
        }
        return target.getDepartment() != null && !target.getDepartment().isBlank()
                && access.can(viewer.getId(), "department.view", "DEPARTMENT", target.getDepartment());
    }

    @PostMapping("/profile/update")
    @Transactional
    public String updateMetadata(
            @RequestParam(name = "nameMr", required = false) String nameMr,
            @RequestParam(name = "age", required = false) Integer age,
            @RequestParam(name = "sector", required = false) String sector,
            @RequestParam(name = "mobile", required = false) String mobile,
            @RequestParam(name = "email", required = false) String email,
            @RequestParam(name = "location", required = false) String location,
            @RequestParam(name = "preferredLang", required = false, defaultValue = "en") String preferredLang,
            Principal principal,
            RedirectAttributes redirect) {
        Employee me = currentUser.get(principal);
        if (age != null && (age < 18 || age > 75)) {
            redirect.addFlashAttribute("errorMsg", "Age must be between 18 and 75.");
            return "redirect:/profile";
        }
        if (email != null && !email.isBlank() && !email.trim().contains("@")) {
            redirect.addFlashAttribute("errorMsg", "Please enter a valid email address.");
            return "redirect:/profile";
        }
        // Marathi name, age and email are set once by the person; after that only the administrator changes them.
        if (nameMr != null && isBlank(me.getNameMr())) {
            me.setNameMr(truncate(nameMr.trim(), 200));
        }
        if (age != null && me.getAge() == null) {
            me.setAge(age);
        }
        if (sector != null) {
            me.setSector(truncate(sector.trim(), 80));
        }
        if (mobile != null) {
            me.setMobile(truncate(mobile.trim(), 20));
        }
        if (email != null && !email.isBlank() && isBlank(me.getEmail())) {
            me.setEmail(truncate(email.trim(), 160));
        }
        if (location != null) {
            me.setLocation(truncate(location.trim(), 120));
        }
        me.setPreferredLang("mr".equalsIgnoreCase(preferredLang) ? "mr" : "en");
        employees.save(me);
        audit.record(me.getEmpId(), "profile_updated", "employee", me.getEmpId(), "Updated contact, language, sector metadata");
        redirect.addFlashAttribute("successMsg", "Personal contact and language preferences updated cleanly.");
        return "redirect:/profile?updated=true";
    }

    @PostMapping("/profile/change-password")
    @Transactional
    public String changePassword(@RequestParam("currentPassword") String currentPassword,
                                 @RequestParam("newPassword") String newPassword,
                                 @RequestParam("confirmPassword") String confirmPassword,
                                 Principal principal,
                                 RedirectAttributes redirect) {
        Employee me = currentUser.get(principal);
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, me.getPasswordHash())) {
            redirect.addFlashAttribute("errorMsg", "Current password is incorrect.");
            return "redirect:/profile";
        }
        String np = newPassword == null ? "" : newPassword.trim();
        String cp = confirmPassword == null ? "" : confirmPassword.trim();
        String policyError = in.mahametro.competency.auth.PasswordPolicy.validate(np);
        if (policyError != null) {
            redirect.addFlashAttribute("errorMsg", policyError);
            return "redirect:/profile";
        }
        if (!np.equals(cp)) {
            redirect.addFlashAttribute("errorMsg", "New password and confirmation do not match.");
            return "redirect:/profile";
        }
        me.setPasswordHash(passwordEncoder.encode(np));
        me.setMustChangePassword(false);
        employees.save(me);
        audit.record(me.getEmpId(), "password_changed", "employee", me.getEmpId(), "Self-service password change");
        redirect.addFlashAttribute("successMsg", "Your password has been changed successfully.");
        return "redirect:/profile?pwdChanged=1";
    }

    private static boolean isBlank(String v) {
        return v == null || v.isBlank();
    }

    private String truncate(String val, int max) {
        if (val == null) return "";
        return val.length() <= max ? val : val.substring(0, max);
    }

    private void populateModel(Employee emp, boolean own, Model model) {
        model.addAttribute("employee", emp);
        model.addAttribute("own", own);

        Optional<Employee> supervisor = (emp.getReportingOfficer() != null && !emp.getReportingOfficer().isBlank())
                ? employees.findByEmpId(emp.getReportingOfficer())
                : Optional.empty();
        model.addAttribute("supervisor", supervisor.orElse(null));

        Optional<RoleFamily> family = (emp.getRoleFamilyCode() != null && !emp.getRoleFamilyCode().isBlank())
                ? roleFamilies.findById(emp.getRoleFamilyCode())
                : Optional.empty();
        model.addAttribute("roleFamily", family.orElse(null));

        Optional<ProfileSummary> summary = profileSummaries.findById(emp.getId());
        model.addAttribute("summary", summary.orElse(null));

        List<EmployeeRole> grants = employeeRoles.findByEmployeeId(emp.getId());
        model.addAttribute("grants", grants);
        model.addAttribute("departments", departmentDirectory == null ? List.of() : departmentDirectory.names());
        model.addAttribute("nameMrLocked", !isBlank(emp.getNameMr()));
        model.addAttribute("ageLocked", emp.getAge() != null);
        model.addAttribute("emailLocked", !isBlank(emp.getEmail()));
    }
}
