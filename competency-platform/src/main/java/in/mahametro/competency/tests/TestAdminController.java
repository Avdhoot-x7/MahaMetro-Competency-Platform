package in.mahametro.competency.tests;

import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.delivery.DeliveryService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.employees.GradeRepository;
import in.mahametro.competency.employees.RoleFamilyRepository;
import in.mahametro.competency.proctoring.ProctoringService;
import java.security.Principal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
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
 * Full test lifecycle administration: create, edit, configure proctoring,
 * publish/close, clone, delete unused drafts, and manage live candidate attempts.
 */
@Controller
@RequestMapping("/admin/tests")
public class TestAdminController {

    private final TestService testService;
    private final AssessmentTestRepository testRepository;
    private final BlueprintRepository blueprintRepository;
    private final RoleFamilyRepository roleFamilyRepository;
    private final GradeRepository gradeRepository;
    private final AttemptRepository attemptRepository;
    private final EmployeeRepository employeeRepository;
    private final DeliveryService deliveryService;
    private final ProctoringService proctoringService;
    private final AuditService audit;
    private final CurrentUser currentUser;

    public TestAdminController(TestService testService,
                               AssessmentTestRepository testRepository,
                               BlueprintRepository blueprintRepository,
                               RoleFamilyRepository roleFamilyRepository,
                               GradeRepository gradeRepository,
                               AttemptRepository attemptRepository,
                               EmployeeRepository employeeRepository,
                               DeliveryService deliveryService,
                               ProctoringService proctoringService,
                               AuditService audit,
                               CurrentUser currentUser) {
        this.testService = testService;
        this.testRepository = testRepository;
        this.blueprintRepository = blueprintRepository;
        this.roleFamilyRepository = roleFamilyRepository;
        this.gradeRepository = gradeRepository;
        this.attemptRepository = attemptRepository;
        this.employeeRepository = employeeRepository;
        this.deliveryService = deliveryService;
        this.proctoringService = proctoringService;
        this.audit = audit;
        this.currentUser = currentUser;
    }

    @GetMapping
    public String listTests(Principal principal, Model model) {
        currentUser.requireAny(principal, "test.manage", "access.manage");
        List<AssessmentTest> tests = testRepository.findAll(Sort.by(Sort.Direction.DESC, "id"));
        Map<Long, Long> attemptCounts = new HashMap<>();
        for (AssessmentTest t : tests) {
            attemptCounts.put(t.getId(), attemptRepository.countByTestId(t.getId()));
        }
        model.addAttribute("tests", tests);
        model.addAttribute("attemptCounts", attemptCounts);
        return "admin/tests/list";
    }

    @GetMapping("/new")
    public String newTestForm(Principal principal, Model model) {
        currentUser.requireAny(principal, "test.manage", "access.manage");
        model.addAttribute("families", roleFamilyRepository.findAll());
        model.addAttribute("grades", gradeRepository.findAll());
        model.addAttribute("blueprints", blueprintRepository.findAll());
        return "admin/tests/new";
    }

    @PostMapping
    public String createTest(@RequestParam("code") String code,
                             @RequestParam("titleEn") String titleEn,
                             @RequestParam(value = "titleMr", required = false, defaultValue = "") String titleMr,
                             @RequestParam(value = "kind", defaultValue = "T0") String kind,
                             @RequestParam(value = "blueprintId", required = false) Long blueprintId,
                             @RequestParam(value = "itemsPerCompetency", defaultValue = "3") int itemsPerCompetency,
                             @RequestParam(value = "maxItems", defaultValue = "40") int maxItems,
                             @RequestParam(value = "durationMinutes", required = false, defaultValue = "0") int durationMinutes,
                             @RequestParam(value = "passPercent", required = false, defaultValue = "60") int passPercent,
                             @RequestParam(value = "autoDuration", defaultValue = "false") boolean autoDuration,
                             @RequestParam(value = "maxAttempts", defaultValue = "1") int maxAttempts,
                             @RequestParam(value = "targetType", defaultValue = "ALL") String targetType,
                             @RequestParam(value = "targetValue", required = false, defaultValue = "") String targetValue,
                             @RequestParam(value = "instructionsEn", required = false, defaultValue = "") String instructionsEn,
                             @RequestParam(value = "instructionsMr", required = false, defaultValue = "") String instructionsMr,
                             @RequestParam(value = "maxTabSwitches", defaultValue = "3") int maxTabSwitches,
                             @RequestParam(value = "requireFullscreen", defaultValue = "false") boolean requireFullscreen,
                             @RequestParam(value = "requireCamera", defaultValue = "false") boolean requireCamera,
                             @RequestParam(value = "startPin", required = false, defaultValue = "") String startPin,
                             @RequestParam(value = "allowedNetworks", required = false, defaultValue = "") String allowedNetworks,
                             @RequestParam(value = "shuffleQuestions", defaultValue = "false") boolean shuffleQuestions,
                             @RequestParam(value = "shuffleOptions", defaultValue = "false") boolean shuffleOptions,
                             @RequestParam(value = "showFeedback", defaultValue = "false") boolean showFeedback,
                             @RequestParam(value = "allowBack", defaultValue = "false") boolean allowBack,
                             @RequestParam(value = "startAt", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startAt,
                             @RequestParam(value = "endAt", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endAt,
                             Principal principal,
                             RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "test.manage", "access.manage");
        try {
            if (titleEn == null || titleEn.trim().isEmpty()) {
                throw new IllegalArgumentException("Assessment title (English) is required.");
            }
            if (startAt != null && endAt != null && !startAt.isBefore(endAt)) {
                throw new IllegalArgumentException("Closing timestamp must be strictly after the opening timestamp.");
            }
            AssessmentTest test = new AssessmentTest(code, titleEn.trim(), kind, 60);
            test.setTitleMr(titleMr.trim());
            test.setBlueprintId(blueprintId);
            test.setItemsPerCompetency(Math.max(1, itemsPerCompetency));
            test.setMaxItems(Math.max(1, maxItems));
            int effectiveDuration = (autoDuration || durationMinutes <= 0)
                    ? testService.computeRecommendedDurationMinutes(test)
                    : Math.max(5, Math.min(360, durationMinutes));
            test.setDurationMinutes(effectiveDuration);
            test.setPassPercent(passPercent);
            test.setMaxAttempts(Math.max(1, maxAttempts));
            test.setTargetType(targetType);
            test.setTargetValue(targetValue.trim());
            test.setInstructionsEn(instructionsEn.trim());
            test.setInstructionsMr(instructionsMr.trim());
            test.setMaxTabSwitches(Math.max(1, maxTabSwitches));
            test.setRequireFullscreen(requireFullscreen);
            test.setRequireCamera(requireCamera);
            applyAccessLocks(test, startPin, allowedNetworks);
            test.setShuffleQuestions(shuffleQuestions);
            test.setShuffleOptions(shuffleOptions);
            test.setShowFeedback(showFeedback);
            test.setAllowBack(allowBack);
            test.setStartAt(startAt);
            test.setEndAt(endAt);

            AssessmentTest saved = testService.createTest(test, actor);
            redirect.addFlashAttribute("successMsg", "Created draft assessment " + saved.getCode() + ".");
            return "redirect:/admin/tests/" + saved.getId();
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
            return "redirect:/admin/tests/new";
        }
    }

    @GetMapping("/{id:\\d+}")
    public String viewTest(@PathVariable("id") Long id, Principal principal, Model model) {
        currentUser.requireAny(principal, "test.manage", "access.manage");
        AssessmentTest test = testRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Test not found: " + id));
        List<Attempt> attempts = attemptRepository.findByTestIdOrderByStartedAtDesc(id);
        Map<Long, Employee> attemptEmployees = new HashMap<>();
        for (Attempt a : attempts) {
            attemptEmployees.computeIfAbsent(a.getEmployeeId(), k -> employeeRepository.findById(k).orElse(null));
        }

        model.addAttribute("test", test);
        model.addAttribute("attempts", attempts);
        model.addAttribute("attemptEmployees", attemptEmployees);
        return "admin/tests/view";
    }

    @GetMapping("/{id:\\d+}/edit")
    public String editForm(@PathVariable("id") Long id, Principal principal, Model model) {
        currentUser.requireAny(principal, "test.manage", "access.manage");
        AssessmentTest test = testRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Test not found: " + id));
        model.addAttribute("test", test);
        model.addAttribute("families", roleFamilyRepository.findAll());
        model.addAttribute("grades", gradeRepository.findAll());
        model.addAttribute("blueprints", blueprintRepository.findAll());
        return "admin/tests/edit";
    }

    @PostMapping("/{id:\\d+}/edit")
    @Transactional
    public String updateTest(@PathVariable("id") Long id,
                             @RequestParam("titleEn") String titleEn,
                             @RequestParam(value = "titleMr", required = false, defaultValue = "") String titleMr,
                             @RequestParam(value = "kind", defaultValue = "T0") String kind,
                             @RequestParam(value = "blueprintId", required = false) Long blueprintId,
                             @RequestParam(value = "itemsPerCompetency", defaultValue = "3") int itemsPerCompetency,
                             @RequestParam(value = "maxItems", defaultValue = "40") int maxItems,
                             @RequestParam(value = "durationMinutes", required = false, defaultValue = "0") int durationMinutes,
                             @RequestParam(value = "passPercent", required = false, defaultValue = "60") int passPercent,
                             @RequestParam(value = "autoDuration", defaultValue = "false") boolean autoDuration,
                             @RequestParam(value = "maxAttempts", defaultValue = "1") int maxAttempts,
                             @RequestParam(value = "targetType", defaultValue = "ALL") String targetType,
                             @RequestParam(value = "targetValue", required = false, defaultValue = "") String targetValue,
                             @RequestParam(value = "instructionsEn", required = false, defaultValue = "") String instructionsEn,
                             @RequestParam(value = "instructionsMr", required = false, defaultValue = "") String instructionsMr,
                             @RequestParam(value = "maxTabSwitches", defaultValue = "3") int maxTabSwitches,
                             @RequestParam(value = "requireFullscreen", defaultValue = "false") boolean requireFullscreen,
                             @RequestParam(value = "requireCamera", defaultValue = "false") boolean requireCamera,
                             @RequestParam(value = "startPin", required = false, defaultValue = "") String startPin,
                             @RequestParam(value = "allowedNetworks", required = false, defaultValue = "") String allowedNetworks,
                             @RequestParam(value = "shuffleQuestions", defaultValue = "false") boolean shuffleQuestions,
                             @RequestParam(value = "shuffleOptions", defaultValue = "false") boolean shuffleOptions,
                             @RequestParam(value = "showFeedback", defaultValue = "false") boolean showFeedback,
                             @RequestParam(value = "allowBack", defaultValue = "false") boolean allowBack,
                             @RequestParam(value = "startAt", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startAt,
                             @RequestParam(value = "endAt", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endAt,
                             Principal principal,
                             RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "test.manage", "access.manage");
        AssessmentTest test = testRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Test not found: " + id));
        if (titleEn == null || titleEn.trim().isEmpty()) {
            redirect.addFlashAttribute("errorMsg", "Assessment title (English) is required.");
            return "redirect:/admin/tests/" + id + "/edit";
        }
        if (startAt != null && endAt != null && !startAt.isBefore(endAt)) {
            redirect.addFlashAttribute("errorMsg", "Closing timestamp must be strictly after the opening timestamp.");
            return "redirect:/admin/tests/" + id + "/edit";
        }
        test.setTitleEn(titleEn.trim());
        test.setTitleMr(titleMr.trim());
        test.setKind(kind);
        test.setBlueprintId(blueprintId);
        test.setItemsPerCompetency(Math.max(1, itemsPerCompetency));
        test.setMaxItems(Math.max(1, maxItems));
        int effectiveDuration = (autoDuration || durationMinutes <= 0)
                ? testService.computeRecommendedDurationMinutes(test)
                : Math.max(5, Math.min(360, durationMinutes));
        test.setDurationMinutes(effectiveDuration);
        test.setPassPercent(passPercent);
        test.setMaxAttempts(Math.max(1, maxAttempts));
        test.setTargetType(targetType);
        test.setTargetValue(targetValue.trim());
        test.setInstructionsEn(instructionsEn.trim());
        test.setInstructionsMr(instructionsMr.trim());
        test.setMaxTabSwitches(Math.max(1, maxTabSwitches));
        test.setRequireFullscreen(requireFullscreen);
        test.setRequireCamera(requireCamera);
        try {
            applyAccessLocks(test, startPin, allowedNetworks);
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
            return "redirect:/admin/tests/" + id + "/edit";
        }
        test.setShuffleQuestions(shuffleQuestions);
        test.setShuffleOptions(shuffleOptions);
        test.setShowFeedback(showFeedback);
        test.setAllowBack(allowBack);
        test.setStartAt(startAt);
        test.setEndAt(endAt);
        testRepository.save(test);

        audit.record(actor.getEmpId(), "test_updated", "test", test.getId().toString(), test.getCode());
        redirect.addFlashAttribute("successMsg", "Updated test configuration for " + test.getCode() + ".");
        return "redirect:/admin/tests/" + id;
    }

    /** Checks and applies the optional invigilator start PIN and office-network lock. */
    static void applyAccessLocks(AssessmentTest test, String startPin, String allowedNetworks) {
        String pin = startPin == null ? "" : startPin.trim();
        if (!pin.isEmpty() && !pin.matches("\\d{4,12}")) {
            throw new IllegalArgumentException("The start PIN must be 4 to 12 digits, or left blank for no PIN.");
        }
        String nets = allowedNetworks == null ? "" : allowedNetworks.trim();
        String problem = in.mahametro.competency.core.NetworkRanges.validate(nets);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
        test.setStartPin(pin);
        test.setAllowedNetworks(nets);
    }

    @PostMapping("/{id:\\d+}/publish")
    public String publishTest(@PathVariable("id") Long id, Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "test.manage", "access.manage");
        try {
            testService.publishTest(id, actor);
        } catch (IllegalStateException e) {
            redirect.addFlashAttribute("errorMsg", e.getMessage());
            return "redirect:/admin/tests/" + id;
        }
        redirect.addFlashAttribute("successMsg", "Assessment published cleanly.");
        return "redirect:/admin/tests/" + id;
    }

    @PostMapping("/{id:\\d+}/close")
    public String closeTest(@PathVariable("id") Long id, Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "test.manage", "access.manage");
        testService.closeTest(id, actor);
        redirect.addFlashAttribute("successMsg", "Assessment closed cleanly.");
        return "redirect:/admin/tests/" + id;
    }

    @PostMapping("/{id:\\d+}/clone")
    @Transactional
    public String cloneTest(@PathVariable("id") Long id, Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "test.manage", "access.manage");
        AssessmentTest src = testRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Test not found: " + id));
        String prefix = src.getCode().length() > 19 ? src.getCode().substring(0, 19) : src.getCode();
        String copyCode = (prefix + "-COPY-" + (System.currentTimeMillis() % 10000)).toUpperCase(Locale.ROOT);
        AssessmentTest copy = new AssessmentTest(copyCode, src.getTitleEn() + " (Copy)", src.getKind(), src.getDurationMinutes());
        copy.setTitleMr(src.getTitleMr());
        copy.setBlueprintId(src.getBlueprintId());
        copy.setItemsPerCompetency(src.getItemsPerCompetency());
        copy.setMaxItems(src.getMaxItems());
        copy.setMaxAttempts(src.getMaxAttempts());
        copy.setTargetType(src.getTargetType());
        copy.setTargetValue(src.getTargetValue());
        copy.setInstructionsEn(src.getInstructionsEn());
        copy.setMaxTabSwitches(src.getMaxTabSwitches());
        copy.setRequireFullscreen(src.isRequireFullscreen());
        copy.setRequireCamera(src.isRequireCamera());
        copy.setAllowedNetworks(src.getAllowedNetworks());
        copy.setShuffleQuestions(src.isShuffleQuestions());
        copy.setShuffleOptions(src.isShuffleOptions());
        copy.setShowFeedback(src.isShowFeedback());
        copy.setAllowBack(src.isAllowBack());
        AssessmentTest saved = testService.createTest(copy, actor);
        redirect.addFlashAttribute("successMsg", "Cloned to draft " + saved.getCode() + ".");
        return "redirect:/admin/tests/" + saved.getId() + "/edit";
    }

    @PostMapping("/{id:\\d+}/delete")
    @Transactional
    public String deleteDraft(@PathVariable("id") Long id, Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "test.manage", "access.manage");
        AssessmentTest test = testRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Test not found: " + id));
        if (attemptRepository.countByTestId(id) > 0) {
            redirect.addFlashAttribute("errorMsg", "Cannot delete a test that already has candidate attempts. Close it instead.");
            return "redirect:/admin/tests/" + id;
        }
        String code = test.getCode();
        testRepository.delete(test);
        audit.record(actor.getEmpId(), "test_deleted", "test", id.toString(), code);
        redirect.addFlashAttribute("successMsg", "Deleted unused test " + code + ".");
        return "redirect:/admin/tests";
    }

    @PostMapping("/{id:\\d+}/attempts/{aid:\\d+}/force-submit")
    @Transactional
    public String forceSubmitAttempt(@PathVariable("id") Long id,
                                     @PathVariable("aid") Long aid,
                                     Principal principal,
                                     RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "test.manage", "test.proctor", "access.manage");
        Attempt att = attemptRepository.findById(aid)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + aid));
        if (!id.equals(att.getTestId())) {
            redirect.addFlashAttribute("errorMsg", "Attempt #" + aid + " does not belong to this assessment.");
            return "redirect:/admin/tests/" + id;
        }
        Employee owner = employeeRepository.findById(att.getEmployeeId()).orElse(null);
        if (owner != null && att.isInProgress()) {
            deliveryService.submitAttempt(aid, owner);
            audit.record(actor.getEmpId(), "attempt_force_submitted", "attempt", aid.toString(), "For " + owner.getEmpId());
            redirect.addFlashAttribute("successMsg", "Force-submitted attempt #" + aid + ".");
        }
        return "redirect:/admin/tests/" + id;
    }

    @PostMapping("/{id:\\d+}/attempts/{aid:\\d+}/extend")
    @Transactional
    public String extendAttemptDeadline(@PathVariable("id") Long id,
                                        @PathVariable("aid") Long aid,
                                        Principal principal,
                                        RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "test.manage", "test.proctor", "access.manage");
        Attempt att = attemptRepository.findById(aid)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + aid));
        if (!id.equals(att.getTestId())) {
            redirect.addFlashAttribute("errorMsg", "Attempt #" + aid + " does not belong to this assessment.");
            return "redirect:/admin/tests/" + id;
        }
        if (att.isInProgress() && att.getDeadlineAt() != null) {
            LocalDateTime base = att.getDeadlineAt().isAfter(LocalDateTime.now()) ? att.getDeadlineAt() : LocalDateTime.now();
            att.setDeadlineAt(base.plusMinutes(15));
            attemptRepository.save(att);
            audit.record(actor.getEmpId(), "attempt_extended_15m", "attempt", aid.toString(), "Extended by 15 min");
            redirect.addFlashAttribute("successMsg", "Extended attempt #" + aid + " deadline by +15 minutes.");
        }
        return "redirect:/admin/tests/" + id;
    }

    @PostMapping("/{id:\\d+}/attempts/{aid:\\d+}/void")
    @Transactional
    public String voidAttempt(@PathVariable("id") Long id,
                              @PathVariable("aid") Long aid,
                              Principal principal,
                              RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "test.manage", "test.proctor", "access.manage");
        Attempt att = attemptRepository.findById(aid)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + aid));
        if (!id.equals(att.getTestId())) {
            redirect.addFlashAttribute("errorMsg", "Attempt #" + aid + " does not belong to this assessment.");
            return "redirect:/admin/tests/" + id;
        }
        proctoringService.voidAttempt(aid, actor, "VOIDED for re-attempt by " + actor.getEmpId());
        redirect.addFlashAttribute("successMsg", "Voided attempt #" + aid + "; candidate can take a fresh attempt.");
        return "redirect:/admin/tests/" + id;
    }
}
