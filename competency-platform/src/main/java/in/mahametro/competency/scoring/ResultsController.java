package in.mahametro.competency.scoring;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.development.DevelopmentPlan;
import in.mahametro.competency.development.DevelopmentPlanItem;
import in.mahametro.competency.development.Intervention;
import in.mahametro.competency.development.InterventionRepository;
import in.mahametro.competency.development.PrescriptionService;
import in.mahametro.competency.reporting.ProfileSummary;
import in.mahametro.competency.reporting.ProfileSummaryRepository;
import java.security.Principal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Result pages: my own profile, and the staff a supervisor, HoD, management or the Cell may see. */
@Controller
public class ResultsController {

    private final EmployeeRepository employees;
    private final ProfileService profiles;
    private final CurrentUser currentUser;
    private final AccessService access;
    private final PrescriptionService prescriptionService;
    private final InterventionRepository interventionRepository;
    private final in.mahametro.competency.reporting.ReportingService reportingService;
    private final in.mahametro.competency.employees.RoleFamilyRepository roleFamilies;
    private final ProfileSummaryRepository summaryRepository;
    private final AuditService audit;

    public ResultsController(EmployeeRepository employees,
                             ProfileService profiles,
                             CurrentUser currentUser,
                             AccessService access,
                             PrescriptionService prescriptionService,
                             InterventionRepository interventionRepository,
                             in.mahametro.competency.reporting.ReportingService reportingService,
                             in.mahametro.competency.employees.RoleFamilyRepository roleFamilies,
                             ProfileSummaryRepository summaryRepository,
                             AuditService audit) {
        this.employees = employees;
        this.profiles = profiles;
        this.currentUser = currentUser;
        this.access = access;
        this.prescriptionService = prescriptionService;
        this.interventionRepository = interventionRepository;
        this.reportingService = reportingService;
        this.roleFamilies = roleFamilies;
        this.summaryRepository = summaryRepository;
        this.audit = audit;
    }

    @GetMapping("/me")
    public String mine(Principal principal, Model model) {
        Employee me = currentUser.get(principal);
        if (!me.isAssessee()) {
            // People who don't take tests (executives, admins) have no results of their own: an empty page helps no one.
            return "redirect:/";
        }
        Profile prof = profiles.build(me);
        ProfileSummary summary = summaryRepository.findById(me.getId()).orElse(null);
        model.addAttribute("employee", me);
        model.addAttribute("profile", prof);
        model.addAttribute("profileSummary", summary);
        model.addAttribute("safetyDutyBlocked", (summary != null && summary.isSafetyDutyBlocked()) || prof.getSafetyGates() > 0);
        model.addAttribute("canCloseSafetyGate", false);
        model.addAttribute("own", true);
        attachPlan(me, me, model);
        return "results/profile";
    }

    @GetMapping("/results")
    public String list(@org.springframework.web.bind.annotation.ModelAttribute in.mahametro.competency.reporting.StaffFilter filter,
                       @org.springframework.web.bind.annotation.RequestParam(name = "page", defaultValue = "0") int page,
                       @org.springframework.web.bind.annotation.RequestParam(name = "size", defaultValue = "50") int size,
                       Principal principal, Model model) {
        Employee me = currentUser.get(principal);
        if (!access.hasAny(me.getId(), "team.view", "department.view", "org.view", "test.manage")) {
            return "redirect:/me";
        }
        org.springframework.data.domain.Pageable pageable = PageRequest.of(Math.max(page, 0), Math.max(1, size));
        org.springframework.data.domain.Page<in.mahametro.competency.reporting.StaffSummaryRow> result =
                reportingService.getPagedStaffResults(me, filter, pageable);
        Map<String, Integer> counts = reportingService.getHeadlineCounts(me, filter);

        boolean canFilterAllDepts = access.hasAny(me.getId(), "org.view", "test.manage", "access.manage");
        model.addAttribute("pageResult", result);
        model.addAttribute("staffRows", result.getContent());
        model.addAttribute("filter", filter);
        model.addAttribute("red", counts.get("red"));
        model.addAttribute("amber", counts.get("amber"));
        model.addAttribute("green", counts.get("green"));
        model.addAttribute("notAssessed", counts.get("notAssessed"));
        model.addAttribute("total", counts.get("total"));
        model.addAttribute("canFilterAllDepts", canFilterAllDepts);
        model.addAttribute("departments", canFilterAllDepts
                ? employees.findDistinctAssesseeDepartments()
                : (me.getDepartment() != null && !me.getDepartment().isBlank() ? List.of(me.getDepartment()) : List.of()));
        model.addAttribute("families", roleFamilies.findAll(Sort.by("code")));
        return "results/list";
    }

    @GetMapping("/results/{id:\\d+}")
    public String one(@PathVariable("id") Long id, Principal principal, Model model) {
        Employee me = currentUser.get(principal);
        Employee target = employees.findById(id).orElseThrow(() -> new AccessDeniedException("No such employee"));
        if (!canView(me, target)) {
            throw new AccessDeniedException("You may not see this person's results");
        }
        Profile prof = profiles.build(target);
        ProfileSummary summary = summaryRepository.findById(target.getId()).orElse(null);
        model.addAttribute("employee", target);
        model.addAttribute("profile", prof);
        model.addAttribute("profileSummary", summary);
        model.addAttribute("safetyDutyBlocked", (summary != null && summary.isSafetyDutyBlocked()) || prof.getSafetyGates() > 0);
        model.addAttribute("canCloseSafetyGate", canCloseGate(me, target) && summary != null && summary.isSafetyDutyBlocked());
        model.addAttribute("own", false);
        attachPlan(me, target, model);
        return "results/profile";
    }

    @PostMapping("/results/{id:\\d+}/close-safety-gate")
    @Transactional
    public String closeSafetyGate(@PathVariable("id") Long id,
                                  @RequestParam(value = "closureNotes", required = false, defaultValue = "") String closureNotes,
                                  Principal principal,
                                  RedirectAttributes redirect) {
        Employee actor = currentUser.get(principal);
        Employee target = employees.findById(id).orElseThrow(() -> new AccessDeniedException("No such employee"));
        if (!canCloseGate(actor, target)) {
            throw new AccessDeniedException("Only department HoD, Assessment Cell, or Superadmin may close a Safety Duty Block.");
        }
        Profile prof = profiles.build(target);
        if (prof.getSafetyGates() > 0) {
            redirect.addFlashAttribute("errorMsg",
                    "Cannot lift Safety Duty Block: employee still has " + prof.getSafetyGates()
                            + " open safety-critical competency gap(s). Complete EVENT re-test or certified practical verification first.");
            return "redirect:/results/" + id;
        }
        ProfileSummary summary = reportingService.refreshSummary(target.getId());
        if (summary != null) {
            summary.setSafetyDutyBlocked(false);
            summary.setSafetyGateClosedAt(LocalDateTime.now());
            summary.setSafetyGateClosedBy(actor.getEmpId());
            summary.setClosureNotes(closureNotes != null ? closureNotes.trim() : "");
            summaryRepository.save(summary);
        }
        audit.record(actor.getEmpId(), "safety_gate_closed", "employee", target.getEmpId(),
                "Safety duty block formally lifted. Notes: " + (closureNotes == null ? "" : closureNotes.trim()));
        redirect.addFlashAttribute("successMsg",
                "Safety Duty Block formally closed for " + target.getNameEn() + " (" + target.getEmpId() + ").");
        return "redirect:/results/" + id;
    }

    private boolean canCloseGate(Employee actor, Employee target) {
        if (access.hasAny(actor.getId(), "test.manage", "access.manage")) {
            return true;
        }
        return target.getDepartment() != null && !target.getDepartment().isBlank()
                && access.can(actor.getId(), "department.view", "DEPARTMENT", target.getDepartment());
    }

    /** One finished official test on the results page: title, when, score, pass mark and status. */
    public record TestResultRow(Long attemptId, String title, java.time.LocalDateTime when, java.math.BigDecimal percent,
                                int passPercent, String status, int questions) {
        public boolean passed() { return percent != null && percent.doubleValue() >= passPercent; }
        public String label() {
            if ("FLAGGED".equalsIgnoreCase(status)) return "Result pending";
            if (percent == null) return "Submitted";
            return passed() ? "Passed" : "Below pass mark";
        }
    }

    private in.mahametro.competency.delivery.AttemptRepository attemptRepo;
    private in.mahametro.competency.tests.AssessmentTestRepository testRepo;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTestSources(in.mahametro.competency.delivery.AttemptRepository attemptRepo,
                               in.mahametro.competency.tests.AssessmentTestRepository testRepo) {
        this.attemptRepo = attemptRepo;
        this.testRepo = testRepo;
    }

    private List<TestResultRow> testRows(Employee target) {
        if (attemptRepo == null || testRepo == null) return List.of();
        List<in.mahametro.competency.delivery.Attempt> done = attemptRepo.findByEmployeeIdOrderByStartedAtDesc(target.getId()).stream()
                .filter(a -> "SCORED".equalsIgnoreCase(a.getStatus()) || "SUBMITTED".equalsIgnoreCase(a.getStatus())
                        || "FLAGGED".equalsIgnoreCase(a.getStatus()))
                .toList();
        Map<Long, in.mahametro.competency.tests.AssessmentTest> tests = testRepo.findAllById(
                done.stream().map(in.mahametro.competency.delivery.Attempt::getTestId).distinct().toList()).stream()
                .collect(Collectors.toMap(in.mahametro.competency.tests.AssessmentTest::getId, t -> t));
        List<TestResultRow> out = new java.util.ArrayList<>();
        for (in.mahametro.competency.delivery.Attempt a : done) {
            in.mahametro.competency.tests.AssessmentTest t = tests.get(a.getTestId());
            if (t == null || t.isPractice()) continue;
            out.add(new TestResultRow(a.getId(), t.getDisplayTitleEn(), a.getSubmittedAt() != null ? a.getSubmittedAt() : a.getStartedAt(),
                    a.getPercent(), t.getPassPercent(), a.getStatus(), t.getMaxItems()));
        }
        out.sort(java.util.Comparator.comparing(TestResultRow::when,
                java.util.Comparator.nullsLast(java.util.Comparator.<java.time.LocalDateTime>reverseOrder())));
        return out;
    }

    private void attachPlan(Employee viewer, Employee target, Model model) {
        model.addAttribute("testRows", testRows(target));
        Object p = model.getAttribute("profile");
        Map<String, List<ProfileRow>> groups = new java.util.LinkedHashMap<>();
        if (p instanceof Profile prof) {
            for (ProfileRow r : prof.getRows()) {
                String cat = r.getCategory() == null || r.getCategory().isBlank() ? "Other" : r.getCategory();
                groups.computeIfAbsent(cat, k -> new java.util.ArrayList<>()).add(r);
            }
        }
        model.addAttribute("topicGroups", groups);
        prescriptionService.getLatestPlan(target.getId()).ifPresent(plan -> {
            model.addAttribute("plan", plan);
            List<DevelopmentPlanItem> items = prescriptionService.getItems(plan.getId());
            model.addAttribute("planItems", items);
            List<Long> ivIds = items.stream()
                    .map(DevelopmentPlanItem::getInterventionId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            Map<Long, Intervention> ivMap = interventionRepository.findAllById(ivIds).stream()
                    .collect(Collectors.toMap(Intervention::getId, i -> i));
            model.addAttribute("interventions", ivMap);
            boolean canConfirm = DevelopmentPlan.STATUS_PROPOSED.equalsIgnoreCase(plan.getStatus()) &&
                    (viewer.getEmpId().equals(target.getReportingOfficer()) ||
                     access.hasAny(viewer.getId(), "test.manage", "access.manage") ||
                     (target.getDepartment() != null && !target.getDepartment().isBlank()
                             && access.can(viewer.getId(), "department.view", "DEPARTMENT", target.getDepartment())));
            model.addAttribute("canConfirmPlan", canConfirm);
        });
    }

    /** The person themself, their reporting officer, the HoD of their department, management and the Cell. */
    private boolean canView(Employee viewer, Employee target) {
        if (viewer.getId().equals(target.getId()) || access.hasAny(viewer.getId(), "org.view", "test.manage", "access.manage")) {
            return true;
        }
        if (access.hasAny(viewer.getId(), "team.view") && viewer.getEmpId().equals(target.getReportingOfficer())) {
            return true;
        }
        return target.getDepartment() != null && !target.getDepartment().isBlank()
                && access.can(viewer.getId(), "department.view", "DEPARTMENT", target.getDepartment());
    }
}
