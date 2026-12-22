package in.mahametro.competency.core;

import in.mahametro.competency.access.AccessRequest;
import in.mahametro.competency.access.AccessRequestRepository;
import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.security.Principal;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Exposes uniform, role-scoped navigation flags to all HTML views so every
 * role sees strictly appropriate navigation links and pending admin counters.
 */
@ControllerAdvice
public class GlobalNavModelAdvice {

    private final EmployeeRepository employees;
    private final AccessService accessService;
    private final AccessRequestRepository accessRequestRepository;
    private in.mahametro.competency.employees.RoleFamilyRepository roleFamilies;
    private in.mahametro.competency.framework.CompetencyRepository competencies;
    private volatile java.util.Map<String, String> familyNames;
    private volatile java.util.Map<String, String> competencyNames;
    private volatile long namesLoadedAt;

    public GlobalNavModelAdvice(EmployeeRepository employees,
                                AccessService accessService,
                                AccessRequestRepository accessRequestRepository) {
        this.employees = employees;
        this.accessService = accessService;
        this.accessRequestRepository = accessRequestRepository;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setNameSources(in.mahametro.competency.employees.RoleFamilyRepository roleFamilies,
                               in.mahametro.competency.framework.CompetencyRepository competencies) {
        this.roleFamilies = roleFamilies;
        this.competencies = competencies;
    }

    private in.mahametro.competency.reporting.ProfileSummaryRepository profileSummaries;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProfileSummaries(in.mahametro.competency.reporting.ProfileSummaryRepository profileSummaries) {
        this.profileSummaries = profileSummaries;
    }

    /** Full names for role-family and competency codes, so screens show names instead of codes. Cached 5 minutes. */
    private void loadNames() {
        if (familyNames != null && System.currentTimeMillis() - namesLoadedAt < 300_000) return;
        java.util.Map<String, String> f = new java.util.HashMap<>();
        java.util.Map<String, String> c = new java.util.HashMap<>();
        if (roleFamilies != null) roleFamilies.findAll().forEach(r -> f.put(r.getCode(), r.getNameEn()));
        if (competencies != null) competencies.findAll().forEach(x -> c.put(x.getCode(), x.getNameEn()));
        familyNames = f;
        competencyNames = c;
        namesLoadedAt = System.currentTimeMillis();
    }

    @ModelAttribute
    public void populateNavigation(Principal principal, Model model) {
        model.addAttribute("navIsAssessee", false);
        model.addAttribute("navIsSysAdmin", false);
        model.addAttribute("navIsCell", false);
        model.addAttribute("navIsOrgExec", false);
        model.addAttribute("navIsHod", false);
        model.addAttribute("navIsSupervisor", false);
        model.addAttribute("navIsProctor", false);
        model.addAttribute("navIsSme", false);
        model.addAttribute("navIsProgrammer", false);
        model.addAttribute("navIsAuditViewer", false);
        model.addAttribute("navCanManageStaff", false);
        model.addAttribute("navCanModerate", false);
        model.addAttribute("navCanApproveProfiles", false);
        model.addAttribute("navSafetyAlert", false);

        if (principal == null) {
            return;
        }
        try {
            loadNames();
            model.addAttribute("roleFamilyNames", familyNames);
            model.addAttribute("competencyNames", competencyNames);
        } catch (RuntimeException ignored) {
            model.addAttribute("roleFamilyNames", java.util.Map.of());
            model.addAttribute("competencyNames", java.util.Map.of());
        }
        Employee me = employees.findByEmpId(principal.getName()).orElse(null);
        if (me == null) {
            return;
        }

        boolean isSysAdmin = accessService.hasAny(me.getId(), "access.manage");
        boolean isCell = accessService.hasAny(me.getId(), "test.manage", "framework.manage");
        boolean isOrgExec = accessService.hasAny(me.getId(), "org.view");
        boolean isHod = accessService.hasAny(me.getId(), "department.view");
        boolean isSupervisor = accessService.hasAny(me.getId(), "team.view");
        boolean isProctor = accessService.hasAny(me.getId(), "test.proctor");
        boolean isSme = accessService.hasAny(me.getId(), "question.approve");
        boolean isProgrammer = accessService.hasAny(me.getId(), "question.write");
        boolean isAuditViewer = accessService.hasAny(me.getId(), "audit.view");
        boolean canManageStaff = isSysAdmin || accessService.hasAny(me.getId(), "employee.manage");
        // Approving ratings is the HoD's job; org-wide viewers (executive, global executive) only watch.
        boolean canModerate = (isHod && !isOrgExec) || isCell || isSysAdmin;
        boolean canApproveProfiles = isSysAdmin || accessService.hasAny(me.getId(), "role_profile.approve");

        model.addAttribute("navUser", me);
        model.addAttribute("navIsAssessee", me.isAssessee() && !me.isSystemAdmin());
        model.addAttribute("navIsSysAdmin", isSysAdmin);
        model.addAttribute("navIsCell", isCell);
        model.addAttribute("navIsOrgExec", isOrgExec);
        model.addAttribute("navIsHod", isHod);
        model.addAttribute("navIsSupervisor", isSupervisor);
        model.addAttribute("navIsProctor", isProctor);
        model.addAttribute("navIsSme", isSme);
        model.addAttribute("navIsProgrammer", isProgrammer);
        model.addAttribute("navIsAuditViewer", isAuditViewer);
        model.addAttribute("navCanManageStaff", canManageStaff);
        model.addAttribute("navCanModerate", canModerate);
        model.addAttribute("navCanApproveProfiles", canApproveProfiles);

        if (me.isAssessee() && !me.isSystemAdmin() && profileSummaries != null) {
            try {
                profileSummaries.findById(me.getId())
                        .ifPresent(s -> model.addAttribute("navSafetyAlert", s.isSafetyDutyBlocked()));
            } catch (Exception ignored) {
                // the header alert is optional
            }
        }

        if (canManageStaff) {
            try {
                model.addAttribute("navPendingRequests", accessRequestRepository.countByStatus(AccessRequest.STATUS_PENDING));
            } catch (Exception ignored) {
                model.addAttribute("navPendingRequests", 0L);
            }
        }
    }
}
