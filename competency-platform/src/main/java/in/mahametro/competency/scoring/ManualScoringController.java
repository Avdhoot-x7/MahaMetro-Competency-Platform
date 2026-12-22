package in.mahametro.competency.scoring;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.delivery.DeliveryService;
import in.mahametro.competency.development.PrescriptionService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.reporting.ReportingService;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Assessment Cell manual rubric grading for open-response items (scoring.manual)
 * and Supervisor/Evaluator practical observation rating entry (team.rate).
 */
@Controller
public class ManualScoringController {

    public record PendingItemRow(
            AttemptItem item,
            Attempt attempt,
            AssessmentTest test,
            Employee candidate,
            Question question
    ) {}

    private final AttemptItemRepository attemptItemRepository;
    private final AttemptRepository attemptRepository;
    private final AssessmentTestRepository testRepository;
    private final EmployeeRepository employeeRepository;
    private final QuestionRepository questionRepository;
    private final CompetencyRepository competencyRepository;
    private final CompetencyScoreRepository scoreRepository;
    private final DeliveryService deliveryService;
    private final PrescriptionService prescriptionService;
    private final ReportingService reportingService;
    private final ModerationService moderationService;
    private final AccessService accessService;
    private final AuditService audit;
    private final CurrentUser currentUser;

    public ManualScoringController(AttemptItemRepository attemptItemRepository,
                                   AttemptRepository attemptRepository,
                                   AssessmentTestRepository testRepository,
                                   EmployeeRepository employeeRepository,
                                   QuestionRepository questionRepository,
                                   CompetencyRepository competencyRepository,
                                   CompetencyScoreRepository scoreRepository,
                                   DeliveryService deliveryService,
                                   PrescriptionService prescriptionService,
                                   ReportingService reportingService,
                                   ModerationService moderationService,
                                   AccessService accessService,
                                   AuditService audit,
                                   CurrentUser currentUser) {
        this.attemptItemRepository = attemptItemRepository;
        this.attemptRepository = attemptRepository;
        this.testRepository = testRepository;
        this.employeeRepository = employeeRepository;
        this.questionRepository = questionRepository;
        this.competencyRepository = competencyRepository;
        this.scoreRepository = scoreRepository;
        this.deliveryService = deliveryService;
        this.prescriptionService = prescriptionService;
        this.reportingService = reportingService;
        this.moderationService = moderationService;
        this.accessService = accessService;
        this.audit = audit;
        this.currentUser = currentUser;
    }

    @GetMapping("/scoring/manual")
    public String manualGradingQueue(Principal principal, Model model) {
        currentUser.requireAny(principal, "scoring.manual", "test.manage", "access.manage");

        List<AttemptItem> pendingItems = attemptItemRepository.findPendingManualGradingItems();

        List<PendingItemRow> rows = new ArrayList<>();
        for (AttemptItem it : pendingItems) {
            Attempt att = attemptRepository.findById(it.getAttemptId()).orElse(null);
            if (att == null || att.isInProgress() || Attempt.STATUS_VOID.equalsIgnoreCase(att.getStatus())) {
                continue;
            }
            AssessmentTest test = testRepository.findById(att.getTestId()).orElse(null);
            Employee cand = employeeRepository.findById(att.getEmployeeId()).orElse(null);
            Question q = questionRepository.findById(it.getQuestionId()).orElse(null);
            rows.add(new PendingItemRow(it, att, test, cand, q));
        }

        model.addAttribute("pendingRows", rows);
        return "scoring/manual";
    }

    @PostMapping("/scoring/manual/{itemId:\\d+}")
    @Transactional
    public String gradeItem(@PathVariable("itemId") Long itemId,
                            @RequestParam("awardedScore") BigDecimal awardedScore,
                            @RequestParam(value = "note", required = false, defaultValue = "") String note,
                            Principal principal,
                            RedirectAttributes redirect) {
        Employee grader = currentUser.requireAny(principal, "scoring.manual", "test.manage", "access.manage");
        AttemptItem item = attemptItemRepository.findById(itemId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt item not found: " + itemId));

        Attempt att = attemptRepository.findById(item.getAttemptId()).orElse(null);
        if (att == null || att.isInProgress() || Attempt.STATUS_VOID.equalsIgnoreCase(att.getStatus())) {
            redirect.addFlashAttribute("errorMsg", "Cannot grade an item whose attempt is still in progress or voided.");
            return "redirect:/scoring/manual";
        }
        if (awardedScore == null || awardedScore.compareTo(BigDecimal.ZERO) < 0) {
            redirect.addFlashAttribute("errorMsg", "Awarded score must be zero or positive.");
            return "redirect:/scoring/manual";
        }

        BigDecimal maxMarks = item.getMarks() != null ? item.getMarks() : BigDecimal.ONE;
        BigDecimal clamped = awardedScore.max(BigDecimal.ZERO).min(maxMarks).setScale(2, RoundingMode.HALF_UP);
        item.setAwardedScore(clamped);
        item.setIsCorrect(clamped.compareTo(maxMarks.multiply(BigDecimal.valueOf(0.5))) >= 0);
        attemptItemRepository.save(item);

        List<AttemptItem> allItems = attemptItemRepository.findByAttemptIdOrderByPositionAsc(att.getId());
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal maxTotal = BigDecimal.ZERO;
        for (AttemptItem it : allItems) {
            maxTotal = maxTotal.add(it.getMarks() != null ? it.getMarks() : BigDecimal.ONE);
            if (it.getAwardedScore() != null) {
                total = total.add(it.getAwardedScore());
            }
        }
        att.setScore(total);
        att.setMaxScore(maxTotal);
        att.setPercent(maxTotal.compareTo(BigDecimal.ZERO) > 0
                ? total.multiply(BigDecimal.valueOf(100)).divide(maxTotal, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO);
        attemptRepository.save(att);

        if (Attempt.STATUS_SCORED.equalsIgnoreCase(att.getStatus())) {
            AssessmentTest test = testRepository.findById(att.getTestId()).orElse(null);
            Employee cand = employeeRepository.findById(att.getEmployeeId()).orElse(null);
            if (test != null && cand != null && !test.isPractice()) {
                deliveryService.publishAttemptScores(att, test, cand);
            }
        }

        audit.record(grader.getEmpId(), "manual_item_graded", "attempt_item", itemId.toString(),
                "awarded=" + clamped + "/" + maxMarks + (note.isBlank() ? "" : " note=" + note));
        redirect.addFlashAttribute("successMsg", "Graded item #" + itemId + " with " + clamped + " marks.");
        return "redirect:/scoring/manual";
    }

    private in.mahametro.competency.development.LeaderWorkService leaderWork;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLeaderWork(in.mahametro.competency.development.LeaderWorkService leaderWork) {
        this.leaderWork = leaderWork;
    }

    /** Team watch line for one person (test count, last test, rating due), or null. */
    private in.mahametro.competency.development.LeaderWorkService.MemberWatch watchOf(Employee target) {
        if (leaderWork == null) return null;
        List<in.mahametro.competency.development.LeaderWorkService.MemberWatch> w = leaderWork.watch(List.of(target));
        return w.isEmpty() ? null : w.get(0);
    }

    @GetMapping("/team/rate/{empId:\\d+}")
    public String showSupervisorRating(@PathVariable("empId") Long empId, Principal principal, Model model) {
        Employee rater = currentUser.requireAny(principal, "team.rate", "access.manage");
        Employee target = employeeRepository.findById(empId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + empId));

        if (!canRateEmployee(rater, target)) {
            throw new AccessDeniedException("You are not authorized to rate this employee.");
        }

        List<Competency> competencies = competencyRepository.findAllByOrderByCodeAsc().stream()
                .filter(c -> c.getCode() != null && !c.getCode().isBlank())
                .toList();
        Map<String, CompetencyScore> existingLatest = scoreRepository.findByEmployeeId(target.getId()).stream()
                .filter(s -> "practical".equalsIgnoreCase(s.getMethod()) || "rating".equalsIgnoreCase(s.getMethod()))
                .collect(Collectors.toMap(
                        s -> s.getCompetencyCode() + ":" + s.getMethod(),
                        s -> s,
                        (a, b) -> b
                ));

        in.mahametro.competency.development.LeaderWorkService.MemberWatch watch = watchOf(target);
        model.addAttribute("watch", watch);
        model.addAttribute("canRate", watch == null || watch.canRate());
        // The score rule is shown only to supervisors (people who rate their team), as a note on this page.
        model.addAttribute("showScoreNote", accessService.hasAny(rater.getId(), "team.rate"));
        model.addAttribute("outsideRating", target.getExternalPracticalRating());
        model.addAttribute("target", target);
        model.addAttribute("competencies", competencies);
        model.addAttribute("existingLatest", existingLatest);
        model.addAttribute("backUrl", accessService.hasAny(rater.getId(), "team.view") ? "/team" : "/results");
        return "team/rate";
    }

    @PostMapping("/team/rate/{empId:\\d+}")
    @Transactional
    public String saveSupervisorRating(@PathVariable("empId") Long empId,
                                       @RequestParam("competencyCode") String competencyCode,
                                       @RequestParam("method") String method,
                                       @RequestParam(value = "cycle", defaultValue = "T0") String cycle,
                                       @RequestParam(value = "ratingLevel", required = false) Integer ratingLevel,
                                       @RequestParam(value = "score", required = false) Double score,
                                       Principal principal,
                                       RedirectAttributes redirect) {
        Employee rater = currentUser.requireAny(principal, "team.rate", "access.manage");
        Employee target = employeeRepository.findById(empId)
                .orElseThrow(() -> new IllegalArgumentException("Employee not found: " + empId));

        if (!canRateEmployee(rater, target)) {
            throw new AccessDeniedException("You are not authorized to rate this employee.");
        }
        if (!target.isAssessee() || target.isSystemAdmin()) {
            redirect.addFlashAttribute("errorMsg", "Only operational assessees receive competency ratings.");
            return accessService.hasAny(rater.getId(), "team.view") ? "redirect:/team" : "redirect:/results";
        }
        in.mahametro.competency.development.LeaderWorkService.MemberWatch watch = watchOf(target);
        if (watch != null && !watch.canRate()) {
            redirect.addFlashAttribute("errorMsg", target.getNameEn() + " has not taken any test yet, so they cannot be rated.");
            return "redirect:/team/rate/" + empId;
        }
        String safeCode = competencyCode == null ? "" : competencyCode.trim();
        if (safeCode.isEmpty() || !competencyRepository.existsById(safeCode)) {
            redirect.addFlashAttribute("errorMsg", "Invalid competency code selected.");
            return "redirect:/team/rate/" + empId;
        }

        String safeMethod = "practical".equalsIgnoreCase(method) ? "practical" : "rating";
        double boundedScore;
        Integer storedLevel = null;

        if ("rating".equals(safeMethod)) {
            int chosenLevel;
            if (ratingLevel != null) {
                if (ratingLevel < 1 || ratingLevel > 5) {
                    redirect.addFlashAttribute("errorMsg", "Structured supervisor rating level must be between 1 and 5.");
                    return "redirect:/team/rate/" + empId;
                }
                chosenLevel = ratingLevel;
            } else if (score != null && Double.isFinite(score)) {
                chosenLevel = ProfileService.scoreToNearestRatingLevel(Math.max(0.0, Math.min(100.0, score)));
            } else {
                redirect.addFlashAttribute("errorMsg", "Select a structured 1-5 rating level.");
                return "redirect:/team/rate/" + empId;
            }
            storedLevel = chosenLevel;
            boundedScore = ProfileService.ratingLevelToMidpoint(chosenLevel);
        } else {
            if (score == null || !Double.isFinite(score)) {
                redirect.addFlashAttribute("errorMsg", "Please enter a valid practical numeric score between 0 and 100.");
                return "redirect:/team/rate/" + empId;
            }
            boundedScore = Math.max(0.0, Math.min(100.0, score));
        }

        CompetencyScore cs = new CompetencyScore(target.getId(), safeCode, cycle, safeMethod, boundedScore,
                "supervisor_" + rater.getEmpId());
        cs.setRatingLevel(storedLevel);
        cs.setModerationStatus(CompetencyScore.MOD_PENDING);
        scoreRepository.save(cs);

        boolean discrepancy = moderationService.evaluateDiscrepancies(target.getId(), safeCode, cycle);
        prescriptionService.generatePlan(target, cycle);
        reportingService.refreshSummary(target.getId());

        String auditDetail = "rating".equals(safeMethod)
                ? safeCode + " (rating L" + storedLevel + " -> midpoint " + (int) boundedScore + "%, PENDING_MODERATION, discrepancy=" + discrepancy + ")"
                : safeCode + " (practical=" + boundedScore + "%, PENDING_MODERATION)";
        audit.record(rater.getEmpId(), "supervisor_rating_saved", "employee", target.getEmpId(), auditDetail);
        String shown = "rating".equals(safeMethod)
                ? "L" + storedLevel + " (" + (int) boundedScore + "%)"
                : new java.math.BigDecimal(String.valueOf(boundedScore)).stripTrailingZeros().toPlainString() + "%";
        redirect.addFlashAttribute("ratedNotice", "You rated " + shown + " to " + target.getNameEn() + " on " + safeCode + ".");
        redirect.addFlashAttribute("ratedSub", "It is now pending HoD approval and counts in the score once approved.");
        return "redirect:/team/rate/" + empId;
    }

    private boolean canRateEmployee(Employee rater, Employee target) {
        if (rater.getId().equals(target.getId())) {
            return false;
        }
        if (accessService.hasAny(rater.getId(), "access.manage")) {
            return true;
        }
        if (rater.getEmpId().equals(target.getReportingOfficer())) {
            return true;
        }
        return target.getDepartment() != null && !target.getDepartment().isBlank()
                && accessService.can(rater.getId(), "team.rate", "DEPARTMENT", target.getDepartment());
    }
}
