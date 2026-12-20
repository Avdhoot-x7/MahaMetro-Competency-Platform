package in.mahametro.competency.access;

import in.mahametro.competency.auth.PasswordPolicy;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.core.RateLimiterService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.employees.GradeRepository;
import in.mahametro.competency.employees.RoleFamilyRepository;
import in.mahametro.competency.proctoring.ProctoringService;
import in.mahametro.competency.reporting.ReportingService;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
 * Handles public login/unlock/reset requests as well as authenticated staff
 * profile/role requests, and provides the Administrator Accept / Deny console.
 */
@Controller
public class AccessRequestController {

    private static final Set<String> RESTRICTED_SELF_REQUEST_ROLES = Set.of("superadmin", "system_admin", "cell", "management");
    private static final Set<String> ALLOWED_SELF_REQUEST_ROLES = Set.of(
            "employee", "supervisor", "hod", "subject_expert", "programmer", "proctor");
    /** Roles a signed-in person may ask for from My Profile (an administrator still decides). Never the admin roles. */
    private static final Set<String> PROFILE_REQUEST_ROLES = Set.of(
            "employee", "supervisor", "proctor", "programmer", "subject_expert", "hod", "cell", "management");
    private static final int PUBLIC_RATE_LIMIT_MAX = 15;
    private static final long PUBLIC_RATE_WINDOW_SEC = 900L;

    private final AccessRequestRepository requests;
    private final EmployeeRepository employees;
    private final EmployeeRoleRepository employeeRoles;
    private final RoleRepository roles;
    private final RoleFamilyRepository roleFamilies;
    private final GradeRepository grades;
    private final ProctoringService proctoringService;
    private final AccessService accessService;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;
    private final CurrentUser currentUser;
    private final ReportingService reportingService;
    private final RateLimiterService rateLimiter;

    public AccessRequestController(AccessRequestRepository requests,
                                   EmployeeRepository employees,
                                   EmployeeRoleRepository employeeRoles,
                                   RoleRepository roles,
                                   RoleFamilyRepository roleFamilies,
                                   GradeRepository grades,
                                   ProctoringService proctoringService,
                                   AccessService accessService,
                                   PasswordEncoder passwordEncoder,
                                   AuditService audit,
                                   CurrentUser currentUser,
                                   ReportingService reportingService,
                                   RateLimiterService rateLimiter) {
        this.requests = requests;
        this.employees = employees;
        this.employeeRoles = employeeRoles;
        this.roles = roles;
        this.roleFamilies = roleFamilies;
        this.grades = grades;
        this.proctoringService = proctoringService;
        this.accessService = accessService;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.currentUser = currentUser;
        this.reportingService = reportingService;
        this.rateLimiter = rateLimiter;
    }

    private OtpService otp;
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setVerification(OtpService otp, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.otp = otp;
        this.jdbc = jdbc;
    }

    /** Sends a one-time code to the email address or mobile number typed on the registration form. */
    @PostMapping("/access-requests/otp/send")
    @org.springframework.web.bind.annotation.ResponseBody
    public java.util.Map<String, Object> sendCode(@RequestParam("channel") String channel,
                                                  @RequestParam("target") String target,
                                                  HttpServletRequest httpRequest) {
        if (otp == null) return java.util.Map.of("ok", false, "message", "Verification is not available.");
        String key = httpRequest != null && httpRequest.getRemoteAddr() != null ? httpRequest.getRemoteAddr() : "unknown";
        OtpService.SendResult r = otp.send(channel, target, key);
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("ok", r.ok());
        out.put("message", r.message());
        if (r.devCode() != null) out.put("devCode", r.devCode());
        return out;
    }

    /** Checks the code the person typed. */
    @PostMapping("/access-requests/otp/verify")
    @org.springframework.web.bind.annotation.ResponseBody
    public java.util.Map<String, Object> verifyCode(@RequestParam("channel") String channel,
                                                    @RequestParam("target") String target,
                                                    @RequestParam("code") String code,
                                                    HttpServletRequest httpRequest) {
        if (otp == null) return java.util.Map.of("ok", false, "message", "Verification is not available.");
        String key = httpRequest != null && httpRequest.getRemoteAddr() != null ? httpRequest.getRemoteAddr() : "unknown";
        if (!rateLimiter.allow("otp-verify:" + key, 30, 900)) {
            return java.util.Map.of("ok", false, "message", "Too many tries. Please wait 15 minutes.");
        }
        String err = otp.verify(channel, target, code);
        return err == null ? java.util.Map.of("ok", true, "message", "Verified.") : java.util.Map.of("ok", false, "message", err);
    }

    /** Next free employee ID in the EMP-### series, for a new joiner who does not have one yet. */
    private String nextEmployeeId() {
        int max = 0;
        if (jdbc != null) {
            for (String id : jdbc.queryForList("SELECT emp_id FROM employee WHERE emp_id LIKE 'EMP-%'", String.class)) {
                String rest = id.substring(4);
                if (rest.matches("\\d{1,9}")) max = Math.max(max, Integer.parseInt(rest));
            }
        }
        String next;
        do {
            max++;
            next = "EMP-" + String.format("%03d", max);
        } while (employees.findByEmpId(next).isPresent());
        return next;
    }

    @PostMapping("/access-requests/submit")
    public String submitPublicRequest(@RequestParam("requestType") String requestType,
                                      @RequestParam(value = "empId", required = false, defaultValue = "") String empId,
                                      @RequestParam(value = "requesterName", required = false, defaultValue = "") String requesterName,
                                      @RequestParam(value = "email", required = false, defaultValue = "") String email,
                                      @RequestParam(value = "mobile", required = false, defaultValue = "") String mobile,
                                      @RequestParam(value = "department", required = false, defaultValue = "") String department,
                                      @RequestParam(value = "designation", required = false, defaultValue = "") String designation,
                                      @RequestParam(value = "requestedRole", required = false, defaultValue = "employee") String requestedRole,
                                      @RequestParam("reason") String reason,
                                      HttpServletRequest httpRequest,
                                      RedirectAttributes redirect) {
        if (!allowPublicRequest(httpRequest)) {
            redirect.addFlashAttribute("reqError", "Too many access requests submitted recently. Please wait 15 minutes or contact IT Admin.");
            return "redirect:/login";
        }
        String normalizedType = requestType == null ? "" : requestType.trim().toUpperCase(Locale.ROOT);
        if (!List.of(AccessRequest.TYPE_NEW_ACCOUNT, AccessRequest.TYPE_UNLOCK_ACCOUNT, AccessRequest.TYPE_PASSWORD_RESET)
                .contains(normalizedType)) {
            redirect.addFlashAttribute("reqError", "Invalid request type.");
            return "redirect:/login";
        }
        String normEmpId = empId == null ? "" : empId.trim().toUpperCase(Locale.ROOT);
        String normName = requesterName == null ? "" : requesterName.trim();
        String normReason = reason == null ? "" : reason.trim();
        boolean isNew = AccessRequest.TYPE_NEW_ACCOUNT.equals(normalizedType);
        boolean emailOk = false;
        boolean mobileOk = false;
        if (isNew) {
            if (normReason.isBlank()) normReason = "New staff registration";
            if (normName.isBlank()) {
                redirect.addFlashAttribute("reqError", "Please enter your full name.");
                return "redirect:/login?register=1";
            }
            if (!normEmpId.isBlank() && !normEmpId.matches("[A-Z0-9][A-Z0-9._-]{1,29}")) {
                redirect.addFlashAttribute("reqError", "Employee ID can only have letters, numbers, dot, dash or underscore.");
                return "redirect:/login?register=1";
            }
            if (otp != null) {
                emailOk = otp.isVerified(OtpService.EMAIL, email);
                mobileOk = otp.isVerified(OtpService.MOBILE, mobile);
                if (otp.emailReady() && !emailOk) {
                    redirect.addFlashAttribute("reqError", "Please confirm your email address with the code we send you.");
                    return "redirect:/login?register=1";
                }
                if (otp.smsReady() && !mobileOk) {
                    redirect.addFlashAttribute("reqError", "Please confirm your mobile number with the code we send you.");
                    return "redirect:/login?register=1";
                }
            }
        }
        if (normEmpId.isBlank() && normName.isBlank()) {
            redirect.addFlashAttribute("reqError", "Please provide your Staff ID or Full Name.");
            return "redirect:/login";
        }
        if (normReason.isBlank()) {
            redirect.addFlashAttribute("reqError", "Please provide a brief reason for your request.");
            return "redirect:/login";
        }
        if (normEmpId.length() > 30 || normName.length() > 160 || normReason.length() > 1000) {
            redirect.addFlashAttribute("reqError", "Submitted request fields exceed maximum allowed lengths.");
            return "redirect:/login";
        }

        String safeReqRole = requestedRole == null ? "employee" : requestedRole.trim().toLowerCase(Locale.ROOT);
        if (RESTRICTED_SELF_REQUEST_ROLES.contains(safeReqRole) || !ALLOWED_SELF_REQUEST_ROLES.contains(safeReqRole)) {
            safeReqRole = "employee";
        }

        AccessRequest req = new AccessRequest(normalizedType, normEmpId, normName, normReason);
        req.setEmail(truncate(email.trim(), 160));
        req.setMobile(truncate(mobile.trim(), 20));
        req.setDepartment(truncate(department.trim(), 120));
        req.setDesignation(truncate(designation.trim(), 160));
        req.setRequestedRole(truncate(safeReqRole, 40));
        req.setEmailVerified(emailOk);
        req.setMobileVerified(mobileOk);
        if (isNew && emailOk && otp != null) req.setEmail(truncate(OtpService.normalise(OtpService.EMAIL, email), 160));
        if (isNew && mobileOk && otp != null) req.setMobile(truncate(OtpService.normalise(OtpService.MOBILE, mobile), 20));
        requests.save(req);
        if (isNew && otp != null) {
            otp.consume(OtpService.EMAIL, email);
            otp.consume(OtpService.MOBILE, mobile);
        }

        audit.record(req.getEmpId().isEmpty() ? "ANONYMOUS" : req.getEmpId(),
                "access_request_submitted", "access_request", req.getId(), normalizedType);
        return isNew ? "redirect:/login?registered=true" : "redirect:/login?reqSubmitted=true";
    }

    @PostMapping("/requests/submit")
    public String submitAuthenticatedRequest(@RequestParam("requestType") String requestType,
                                             @RequestParam(value = "department", required = false, defaultValue = "") String department,
                                             @RequestParam(value = "designation", required = false, defaultValue = "") String designation,
                                             @RequestParam(value = "requestedRole", required = false, defaultValue = "") String requestedRole,
                                             @RequestParam("reason") String reason,
                                             Principal principal,
                                             RedirectAttributes redirect) {
        Employee me = currentUser.get(principal);
        String normalizedType = requestType == null ? "" : requestType.trim().toUpperCase(Locale.ROOT);
        if (!List.of(AccessRequest.TYPE_PROFILE_CHANGE, AccessRequest.TYPE_ROLE_REQUEST).contains(normalizedType)) {
            redirect.addFlashAttribute("errorMsg", "Invalid staff request type.");
            return "redirect:/profile";
        }
        String normReason = reason == null ? "" : reason.trim();
        if (normReason.isBlank()) {
            redirect.addFlashAttribute("errorMsg", "Please provide an HR order reference or justification.");
            return "redirect:/profile";
        }
        String safeReqRole = requestedRole == null ? "" : requestedRole.trim().toLowerCase(Locale.ROOT);
        if (!safeReqRole.isBlank() && !PROFILE_REQUEST_ROLES.contains(safeReqRole)) {
            redirect.addFlashAttribute("errorMsg", "Privileged or unknown roles cannot be requested via self-service.");
            return "redirect:/profile";
        }

        AccessRequest req = new AccessRequest(normalizedType, me.getEmpId(), me.getNameEn(), truncate(normReason, 1000));
        req.setEmail(me.getEmail());
        req.setMobile(me.getMobile());
        req.setDepartment(truncate(department.isBlank() ? me.getDepartment() : department.trim(), 120));
        req.setDesignation(truncate(designation.isBlank() ? me.getDesignation() : designation.trim(), 160));
        req.setRequestedRole(truncate(safeReqRole, 40));
        requests.save(req);

        audit.record(me.getEmpId(), "staff_request_submitted", "access_request", req.getId(), normalizedType);
        redirect.addFlashAttribute("reqSubmittedMsg", "Your request has been queued for System Administrator review.");
        return "redirect:/profile";
    }

    @GetMapping("/admin/requests")
    public String listRequests(@RequestParam(value = "status", defaultValue = "PENDING") String status,
                               Principal principal,
                               Model model) {
        currentUser.requireAny(principal, "access.manage", "employee.manage");

        List<AccessRequest> list;
        if ("ALL".equalsIgnoreCase(status)) {
            list = requests.findAllByOrderByCreatedAtDesc();
        } else {
            list = requests.findByStatusOrderByCreatedAtDesc(status.toUpperCase(Locale.ROOT));
        }

        model.addAttribute("requests", list);
        model.addAttribute("statusFilter", status.toUpperCase(Locale.ROOT));
        model.addAttribute("pendingCount", requests.countByStatus(AccessRequest.STATUS_PENDING));
        model.addAttribute("approvedCount", requests.countByStatus(AccessRequest.STATUS_APPROVED));
        model.addAttribute("deniedCount", requests.countByStatus(AccessRequest.STATUS_DENIED));
        model.addAttribute("roles", roles.findAll());
        model.addAttribute("families", roleFamilies.findAll());
        model.addAttribute("grades", grades.findAll());
        return "admin/requests";
    }

    @PostMapping("/admin/requests/{id:\\d+}/accept")
    @Transactional
    public String acceptRequest(@PathVariable("id") Long id,
                                @RequestParam(value = "reviewNote", required = false, defaultValue = "") String reviewNote,
                                @RequestParam(value = "tempPassword", required = false, defaultValue = "") String tempPassword,
                                @RequestParam(value = "roleCode", required = false, defaultValue = "") String roleCode,
                                @RequestParam(value = "roleFamilyCode", required = false, defaultValue = "") String roleFamilyCode,
                                @RequestParam(value = "gradeCode", required = false, defaultValue = "") String gradeCode,
                                @RequestParam(value = "accountCategory", required = false, defaultValue = "OPERATIONAL_STAFF") String accountCategory,
                                @RequestParam(value = "assessee", required = false, defaultValue = "false") boolean assessee,
                                Principal principal,
                                RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage", "employee.manage");
        boolean hasAccessManage = accessService.hasAny(actor.getId(), "access.manage");
        AccessRequest req = requests.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Request not found: " + id));

        if (!AccessRequest.STATUS_PENDING.equals(req.getStatus())) {
            redirect.addFlashAttribute("errorMsg", "Request #" + id + " was already processed.");
            return "redirect:/admin/requests";
        }

                String effectivePwd = tempPassword.isBlank() ? generateStrongTempPassword() : tempPassword.trim();
                String pwdErr = PasswordPolicy.validate(effectivePwd);
                if (!tempPassword.isBlank() && pwdErr != null) {
                    redirect.addFlashAttribute("errorMsg", pwdErr);
                    return "redirect:/admin/requests";
                }
        StringBuilder outcomeDetail = new StringBuilder();
        String adminFlashCredentialNote = "";

        switch (req.getRequestType()) {
            case AccessRequest.TYPE_NEW_ACCOUNT -> {
                if (req.getEmpId().isBlank()) {
                    // New joiner without an ID yet: give the next EMP-### number and tell the administrator.
                    req.setEmpId(nextEmployeeId());
                }
                if (employees.findByEmpId(req.getEmpId()).isPresent()) {
                    redirect.addFlashAttribute("errorMsg",
                            "Staff ID '" + req.getEmpId() + "' already exists. Reject this request or process as Unlock/Password Reset instead.");
                    return "redirect:/admin/requests";
                }
                String safeCategory = Employee.CAT_SYSTEM_ADMIN.equals(accountCategory)
                        ? (hasAccessManage ? Employee.CAT_SYSTEM_ADMIN : Employee.CAT_GOVERNANCE_STAFF)
                        : (Employee.CAT_GOVERNANCE_STAFF.equals(accountCategory) ? Employee.CAT_GOVERNANCE_STAFF : Employee.CAT_OPERATIONAL_STAFF);
                String grantedRole = !roleCode.isBlank() ? roleCode.trim()
                        : (!req.getRequestedRole().isBlank() ? req.getRequestedRole().trim() : "employee");
                if (!"employee".equalsIgnoreCase(grantedRole) && !hasAccessManage) {
                    throw new AccessDeniedException("Only System Administrators may provision elevated portal roles on new accounts.");
                }

                Employee emp = new Employee(req.getEmpId(),
                        req.getRequesterName().isBlank() ? req.getEmpId() : req.getRequesterName());
                emp.setEmail(req.getEmail());
                emp.setMobile(req.getMobile());
                emp.setDepartment(req.getDepartment());
                emp.setDesignation(req.getDesignation());
                emp.setAccountCategory(safeCategory);
                emp.setAssessee(Employee.CAT_OPERATIONAL_STAFF.equals(safeCategory) && assessee);
                if (!roleFamilyCode.isBlank() && roleFamilies.existsById(roleFamilyCode.trim())) emp.setRoleFamilyCode(roleFamilyCode.trim());
                if (!gradeCode.isBlank() && grades.existsById(gradeCode.trim())) emp.setGradeCode(gradeCode.trim());
                emp.setActive(true);
                emp.setFailedLogins(0);
                emp.setLockedUntil(null);
                emp.setMustChangePassword(true);
                emp.setPasswordHash(passwordEncoder.encode(effectivePwd));
                emp = employees.save(emp);

                grantScopedRoleIfAbsent(emp, grantedRole, actor.getEmpId());
                reportingService.refreshSummary(emp.getId());
                outcomeDetail.append("Account provisioned for ").append(emp.getEmpId()).append(".");
                adminFlashCredentialNote = " Temporary password (shown once): " + effectivePwd;
            }
            case AccessRequest.TYPE_UNLOCK_ACCOUNT -> {
                Employee emp = employees.findByEmpId(req.getEmpId()).orElse(null);
                if (emp == null) {
                    redirect.addFlashAttribute("errorMsg", "Staff ID '" + req.getEmpId() + "' was not found. Please deny this request.");
                    return "redirect:/admin/requests";
                }
                if ((emp.isSystemAdmin() || accessService.hasAny(emp.getId(), "access.manage")) && !hasAccessManage) {
                    throw new AccessDeniedException("Only System Administrators may unlock privileged administrator accounts.");
                }
                emp.setFailedLogins(0);
                emp.setLockedUntil(null);
                emp.setActive(true);
                employees.save(emp);
                outcomeDetail.append("Account ").append(emp.getEmpId()).append(" unlocked and activated.");
            }
            case AccessRequest.TYPE_PASSWORD_RESET -> {
                Employee emp = employees.findByEmpId(req.getEmpId()).orElse(null);
                if (emp == null) {
                    redirect.addFlashAttribute("errorMsg", "Staff ID '" + req.getEmpId() + "' was not found. Please deny this request.");
                    return "redirect:/admin/requests";
                }
                if ((emp.isSystemAdmin() || accessService.hasAny(emp.getId(), "access.manage")) && !hasAccessManage) {
                    throw new AccessDeniedException("Only System Administrators may reset privileged administrator passwords.");
                }
                emp.setPasswordHash(passwordEncoder.encode(effectivePwd));
                emp.setFailedLogins(0);
                emp.setLockedUntil(null);
                emp.setMustChangePassword(true);
                employees.save(emp);
                outcomeDetail.append("Password reset for ").append(emp.getEmpId()).append(".");
                adminFlashCredentialNote = " Temporary password (shown once): " + effectivePwd;
            }
            case AccessRequest.TYPE_PROFILE_CHANGE -> {
                Employee emp = employees.findByEmpId(req.getEmpId()).orElse(null);
                if (emp == null) {
                    redirect.addFlashAttribute("errorMsg", "Staff ID '" + req.getEmpId() + "' was not found. Please deny this request.");
                    return "redirect:/admin/requests";
                }
                if ((emp.isSystemAdmin() || accessService.hasAny(emp.getId(), "access.manage")) && !hasAccessManage) {
                    throw new AccessDeniedException("Only System Administrators may modify privileged administrator profiles.");
                }
                if (!req.getDepartment().isBlank()) emp.setDepartment(req.getDepartment());
                if (!req.getDesignation().isBlank()) emp.setDesignation(req.getDesignation());
                employees.save(emp);
                reportingService.refreshSummary(emp.getId());
                outcomeDetail.append("HR metadata updated for ").append(emp.getEmpId()).append(".");
            }
            case AccessRequest.TYPE_ROLE_REQUEST -> {
                if (!hasAccessManage) {
                    throw new AccessDeniedException("Only System Administrators may approve role escalation requests.");
                }
                Employee emp = employees.findByEmpId(req.getEmpId()).orElse(null);
                if (emp == null) {
                    redirect.addFlashAttribute("errorMsg", "Staff ID '" + req.getEmpId() + "' was not found. Please deny this request.");
                    return "redirect:/admin/requests";
                }
                String grantedRole = !roleCode.isBlank() ? roleCode.trim() : req.getRequestedRole().trim();
                grantScopedRoleIfAbsent(emp, grantedRole, actor.getEmpId());
                outcomeDetail.append("Role ").append(grantedRole).append(" granted to ").append(emp.getEmpId()).append(".");
            }
            case AccessRequest.TYPE_EXAM_REOPEN -> {
                if (req.getTargetId() != null) {
                    proctoringService.voidAttempt(req.getTargetId(), actor, "Reopen appeal #" + id + " approved");
                    outcomeDetail.append("Attempt #").append(req.getTargetId()).append(" voided; candidate may retake assessment.");
                }
            }
            default -> outcomeDetail.append("Request approved.");
        }

        req.setStatus(AccessRequest.STATUS_APPROVED);
        req.setReviewedBy(actor.getEmpId());
        req.setReviewedAt(LocalDateTime.now());
        req.setReviewNote(truncate(reviewNote.isBlank() ? outcomeDetail.toString() : reviewNote.trim(), 500));
        requests.save(req);

        audit.record(actor.getEmpId(), "access_request_accepted", "access_request", req.getId(), req.getRequestType() + " for " + req.getEmpId());
        redirect.addFlashAttribute("successMsg", "Approved Request #" + id + ": " + outcomeDetail + adminFlashCredentialNote);
        return "redirect:/admin/requests";
    }

    private void grantScopedRoleIfAbsent(Employee emp, String grantedRole, String grantedBy) {
        if (grantedRole == null || grantedRole.isBlank() || !roles.existsById(grantedRole)) {
            return;
        }
        String scopeType = EmployeeRole.SCOPE_ALL;
        String scopeValue = "";
        if ("hod".equalsIgnoreCase(grantedRole) && emp.getDepartment() != null && !emp.getDepartment().isBlank()) {
            scopeType = "DEPARTMENT";
            scopeValue = emp.getDepartment().trim();
        }
        if (!employeeRoles.existsByEmployeeIdAndRoleCodeAndScopeTypeAndScopeValue(emp.getId(), grantedRole, scopeType, scopeValue)) {
            employeeRoles.save(new EmployeeRole(emp.getId(), grantedRole, scopeType, scopeValue, grantedBy));
        }
    }

    private String generateStrongTempPassword() {
        return PasswordPolicy.generateStrongTempPassword();
    }

    private boolean allowPublicRequest(HttpServletRequest request) {
        String key = request != null && request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
        return rateLimiter.allow("access-req:" + key, PUBLIC_RATE_LIMIT_MAX, PUBLIC_RATE_WINDOW_SEC);
    }

    private String truncate(String val, int max) {
        if (val == null) return "";
        return val.length() <= max ? val : val.substring(0, max);
    }

    @PostMapping("/admin/requests/{id:\\d+}/deny")
    @Transactional
    public String denyRequest(@PathVariable("id") Long id,
                              @RequestParam(value = "reviewNote", required = false, defaultValue = "Request declined by Administrator") String reviewNote,
                              Principal principal,
                              RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "access.manage", "employee.manage");
        AccessRequest req = requests.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Request not found: " + id));

        if (!AccessRequest.STATUS_PENDING.equals(req.getStatus())) {
            redirect.addFlashAttribute("errorMsg", "Request #" + id + " was already processed (" + req.getStatus() + ").");
            return "redirect:/admin/requests";
        }

        req.setStatus(AccessRequest.STATUS_DENIED);
        req.setReviewedBy(actor.getEmpId());
        req.setReviewedAt(LocalDateTime.now());
        req.setReviewNote(truncate(reviewNote.isBlank() ? "Declined" : reviewNote.trim(), 500));
        requests.save(req);

        audit.record(actor.getEmpId(), "access_request_denied", "access_request", req.getId(), req.getRequestType() + " - " + req.getReviewNote());
        redirect.addFlashAttribute("successMsg", "Denied Request #" + id + ".");
        return "redirect:/admin/requests";
    }
}
