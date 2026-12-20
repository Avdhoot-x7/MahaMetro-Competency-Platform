package in.mahametro.competency.proctoring;

import in.mahametro.competency.access.AccessRequest;
import in.mahametro.competency.access.AccessRequestRepository;
import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.security.Principal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Controller for proctoring dashboard and reviewing flagged attempts.
 * Requires permission "test.proctor".
 */
@Controller
@RequestMapping("/proctor")
public class ProctorController {

    private final ProctoringService proctoringService;
    private final TimingAnalysisService timingService;
    private final AttemptRepository attemptRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final AssessmentTestRepository testRepository;
    private final EmployeeRepository employeeRepository;
    private final CurrentUser currentUser;
    private final AccessService accessService;
    private final AccessRequestRepository accessRequestRepository;
    private final BehaviorAnalyticsService behaviorAnalyticsService;

    public ProctorController(ProctoringService proctoringService,
                             TimingAnalysisService timingService,
                             AttemptRepository attemptRepository,
                             AttemptItemRepository attemptItemRepository,
                             AssessmentTestRepository testRepository,
                             EmployeeRepository employeeRepository,
                             CurrentUser currentUser,
                             AccessService accessService,
                             AccessRequestRepository accessRequestRepository,
                             BehaviorAnalyticsService behaviorAnalyticsService) {
        this.proctoringService = proctoringService;
        this.timingService = timingService;
        this.attemptRepository = attemptRepository;
        this.attemptItemRepository = attemptItemRepository;
        this.testRepository = testRepository;
        this.employeeRepository = employeeRepository;
        this.currentUser = currentUser;
        this.accessService = accessService;
        this.accessRequestRepository = accessRequestRepository;
        this.behaviorAnalyticsService = behaviorAnalyticsService;
    }

    @GetMapping("/flags")
    public String flaggedAttempts(Principal principal, Model model) {
        Employee proctor = currentUser.requireAny(principal, "test.proctor");

        List<Attempt> allRecentRaw = proctoringService.getAllRecentSubmissions();
        Map<Long, Employee> candidateMap = new HashMap<>();
        for (Attempt a : allRecentRaw) {
            if (!candidateMap.containsKey(a.getEmployeeId())) {
                employeeRepository.findById(a.getEmployeeId()).ifPresent(e -> candidateMap.put(e.getId(), e));
            }
        }

        List<Attempt> allRecent = allRecentRaw.stream()
                .filter(a -> canProctorCandidate(proctor, candidateMap.get(a.getEmployeeId())))
                .toList();
        List<Attempt> flagged = proctoringService.getFlaggedAttempts().stream()
                .filter(a -> canProctorCandidate(proctor, candidateMap.computeIfAbsent(
                        a.getEmployeeId(), id -> employeeRepository.findById(id).orElse(null))))
                .toList();

        Map<Long, AssessmentTest> testMap = new HashMap<>();
        for (Attempt a : allRecent) {
            if (!testMap.containsKey(a.getTestId())) {
                testRepository.findById(a.getTestId()).ifPresent(t -> testMap.put(t.getId(), t));
            }
        }

        model.addAttribute("flagged", flagged);
        model.addAttribute("allRecent", allRecent);
        model.addAttribute("candidates", candidateMap);
        model.addAttribute("tests", testMap);
        return "proctor/flags";
    }

    /** One row of the live console: a candidate who is sitting a test right now. */
    public record LiveRow(Attempt attempt, Employee candidate, AssessmentTest test, long secondsLeft,
                          long heartbeatAgeSeconds, long photoAgeSeconds, boolean cameraNeeded,
                          boolean paused, String state, String stateColour) {}

    /**
     * Live console: everyone sitting a test now, with when the server last heard from their page,
     * when their last photo arrived, their alert count, and whether they are locked.
     * The page refreshes itself every 15 seconds.
     */
    @GetMapping("/live")
    public String liveConsole(Principal principal, Model model) {
        Employee proctor = currentUser.requireAny(principal, "test.proctor");
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        List<LiveRow> rows = new java.util.ArrayList<>();
        Map<Long, AssessmentTest> tests = new HashMap<>();
        for (Attempt a : attemptRepository.findByStatusOrderByStartedAtDesc(Attempt.STATUS_IN_PROGRESS)) {
            Employee c = employeeRepository.findById(a.getEmployeeId()).orElse(null);
            if (!canProctorCandidate(proctor, c)) continue;
            AssessmentTest t = tests.computeIfAbsent(a.getTestId(), id -> testRepository.findById(id).orElse(null));
            if (t == null || t.isPractice()) continue;
            long left = a.getDeadlineAt() == null ? 0 : Math.max(0, java.time.Duration.between(now, a.getDeadlineAt()).getSeconds());
            java.time.LocalDateTime hb = a.getLastHeartbeatAt() != null ? a.getLastHeartbeatAt() : a.getStartedAt();
            long hbAge = hb == null ? -1 : java.time.Duration.between(hb, now).getSeconds();
            long photoAge = a.getLastSnapshotAt() == null ? -1 : java.time.Duration.between(a.getLastSnapshotAt(), now).getSeconds();
            boolean camNeeded = t.isCameraMandatory();
            boolean paused = a.isPausedAt(now);
            String state;
            String colour;
            if (left == 0) {
                state = "Time up, being submitted"; colour = "";
            } else if (hbAge > ProctoringPolicy.HEARTBEAT_GAP_SECONDS) {
                state = "Not connected"; colour = "red";
            } else if (paused) {
                state = "Locked after alerts"; colour = "red";
            } else if (camNeeded && (photoAge < 0 || photoAge > ProctoringPolicy.SNAPSHOT_STALE_SECONDS)) {
                state = "Camera not sending"; colour = "red";
            } else if (a.getTabSwitches() > 0) {
                state = a.getTabSwitches() + " alert(s)"; colour = "amber";
            } else {
                state = "OK"; colour = "green";
            }
            rows.add(new LiveRow(a, c, t, left, hbAge, photoAge, camNeeded, paused, state, colour));
        }
        rows.sort(java.util.Comparator.comparingInt((LiveRow r) -> switch (r.stateColour()) {
            case "red" -> 0; case "amber" -> 1; default -> 2; }));
        model.addAttribute("rows", rows);
        model.addAttribute("pinTests", testRepository.findAll().stream()
                .filter(t -> AssessmentTest.STATUS_PUBLISHED.equalsIgnoreCase(t.getStatus()))
                .filter(t -> t.getStartPin() != null && !t.getStartPin().isBlank())
                .toList());
        model.addAttribute("problemCount", rows.stream().filter(r -> "red".equals(r.stateColour())).count());
        model.addAttribute("now", now);
        return "proctor/live";
    }

    @GetMapping("/attempts/{id:\\d+}")
    public String reviewAttempt(@PathVariable("id") Long id, Principal principal, Model model) {
        Employee proctor = currentUser.requireAny(principal, "test.proctor");

        Attempt attempt = attemptRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attempt not found: " + id));
        Employee candidate = employeeRepository.findById(attempt.getEmployeeId()).orElse(null);
        if (!canProctorCandidate(proctor, candidate)) {
            throw new AccessDeniedException("You are only authorized to proctor attempts within your assigned location scope.");
        }
        AssessmentTest test = testRepository.findById(attempt.getTestId()).orElse(null);
        List<AttemptItem> items = attemptItemRepository.findByAttemptIdOrderByPositionAsc(id);
        List<ProctorEvent> events = proctoringService.getEventsForAttempt(id);
        TimingAnalysisService.TimingSummary timing = timingService.analyse(attempt, items);
        BehaviorAnalyticsService.BehaviorReport behaviorReport = behaviorAnalyticsService.generateReport(attempt, true);
        List<AccessRequest> appeals = candidate == null ? List.of()
                : accessRequestRepository.findByEmpIdOrderByCreatedAtDesc(candidate.getEmpId()).stream()
                        .filter(r -> AccessRequest.TYPE_EXAM_REOPEN.equals(r.getRequestType()) && id.equals(r.getTargetId()))
                        .toList();

        model.addAttribute("attempt", attempt);
        model.addAttribute("candidate", candidate);
        model.addAttribute("test", test);
        model.addAttribute("items", items);
        model.addAttribute("events", events);
        model.addAttribute("timing", timing);
        model.addAttribute("behaviorReport", behaviorReport);
        model.addAttribute("appeals", appeals);
        return "proctor/attempt";
    }

    @PostMapping("/attempts/{id:\\d+}/decision")
    public String decide(
            @PathVariable("id") Long id,
            @RequestParam("decision") String decision,
            @RequestParam(name = "note", defaultValue = "") String note,
            Principal principal,
            RedirectAttributes redirect) {
        Employee proctor = currentUser.requireAny(principal, "test.proctor");
        Attempt attempt = attemptRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attempt not found: " + id));
        Employee candidate = employeeRepository.findById(attempt.getEmployeeId()).orElse(null);
        if (!canProctorCandidate(proctor, candidate)) {
            throw new AccessDeniedException("You are only authorized to decide attempts within your assigned location scope.");
        }

        try {
            if ("accept".equalsIgnoreCase(decision)) {
                proctoringService.acceptAttempt(id, proctor, note);
                redirect.addFlashAttribute("message", "Attempt #" + id + " has been accepted and scores published.");
            } else if ("void".equalsIgnoreCase(decision)) {
                proctoringService.voidAttempt(id, proctor, note);
                redirect.addFlashAttribute("message", "Attempt #" + id + " has been declared VOID.");
            } else {
                redirect.addFlashAttribute("error", "Unknown decision: " + decision);
            }
        } catch (IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
            return "redirect:/proctor/attempts/" + id;
        }

        return "redirect:/proctor/flags";
    }

    private boolean canProctorCandidate(Employee proctor, Employee candidate) {
        if (proctor.isSystemAdmin()
                || accessService.hasAny(proctor.getId(), "access.manage", "test.manage")
                || accessService.can(proctor.getId(), "test.proctor", "ALL", "*")) {
            return true;
        }
        return candidate != null
                && candidate.getLocation() != null && !candidate.getLocation().isBlank()
                && accessService.can(proctor.getId(), "test.proctor", "LOCATION", candidate.getLocation());
    }
}
