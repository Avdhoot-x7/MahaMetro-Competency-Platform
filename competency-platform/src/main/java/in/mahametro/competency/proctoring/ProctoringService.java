package in.mahametro.competency.proctoring;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.delivery.DeliveryService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.Media;
import in.mahametro.competency.questions.MediaService;
import in.mahametro.competency.reporting.ReportingService;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Service managing proctoring event logs, candidate integrity checks, and proctor decisions.
 */
@Service
public class ProctoringService {

    public static final int DEFAULT_MAX_TAB_SWITCHES = 3;

    private final ProctorEventRepository eventRepository;
    private final AttemptRepository attemptRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final AssessmentTestRepository testRepository;
    private final EmployeeRepository employeeRepository;
    private final CompetencyScoreRepository scoreRepository;
    private final TimingAnalysisService timingService;
    private final MediaService mediaService;
    private final DeliveryService deliveryService;
    private final ReportingService reportingService;
    private final AuditService audit;

    public ProctoringService(ProctorEventRepository eventRepository,
                             AttemptRepository attemptRepository,
                             AttemptItemRepository attemptItemRepository,
                             AssessmentTestRepository testRepository,
                             EmployeeRepository employeeRepository,
                             CompetencyScoreRepository scoreRepository,
                             TimingAnalysisService timingService,
                             MediaService mediaService,
                             DeliveryService deliveryService,
                             ReportingService reportingService,
                             AuditService audit) {
        this.eventRepository = eventRepository;
        this.attemptRepository = attemptRepository;
        this.attemptItemRepository = attemptItemRepository;
        this.testRepository = testRepository;
        this.employeeRepository = employeeRepository;
        this.scoreRepository = scoreRepository;
        this.timingService = timingService;
        this.mediaService = mediaService;
        this.deliveryService = deliveryService;
        this.reportingService = reportingService;
        this.audit = audit;
    }

    public record ProctorEventOutcome(int tabSwitches, int maxAllowed, String action, String message, String redirectUrl) {}

    /**
     * Records a client-side proctoring event and evaluates whether the candidate
     * receives an in-page warning or must be auto-submitted for exceeding violation rules.
     */
    @Transactional
    public ProctorEventOutcome recordEventAndEvaluate(Long attemptId, Employee candidate, String kind, String detail) {
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        if (!attempt.getEmployeeId().equals(candidate.getId())) {
            throw new IllegalStateException("Unauthorized attempt access.");
        }

        AssessmentTest test = testRepository.findById(attempt.getTestId()).orElse(null);
        int maxAllowed = (test != null && test.isPractice()) ? 999
                : (test != null && test.getMaxTabSwitches() > 0 ? test.getMaxTabSwitches() : DEFAULT_MAX_TAB_SWITCHES);

        if (!attempt.isInProgress()) {
            return new ProctorEventOutcome(
                    attempt.getTabSwitches(),
                    maxAllowed,
                    "AUTO_SUBMITTED",
                    "This assessment session has already concluded.",
                    "/delivery/attempts/" + attemptId + "/summary"
            );
        }

        String safeKind = kind == null ? "" : kind.trim().toLowerCase(java.util.Locale.ROOT);
        if (!ProctoringPolicy.CLIENT_EVENT_KINDS.contains(safeKind)) {
            // Unknown event names are ignored so a tampered page cannot fill the log with junk.
            return new ProctorEventOutcome(attempt.getTabSwitches(), maxAllowed, "OK", "", "");
        }
        String safeDetail = detail == null ? "" : (detail.length() > 400 ? detail.substring(0, 400) : detail);
        int switches = recordEvent(attemptId, candidate, safeKind, safeDetail, null);

        boolean isViolationEvent = ProctoringPolicy.VIOLATION_KINDS.contains(safeKind);

        if (test != null && !test.isPractice() && switches > maxAllowed) {
            deliveryService.submitAttempt(attemptId, candidate);
            audit.record(candidate.getEmpId(), "attempt_proctor_auto_submit", "attempt",
                    attemptId.toString(), "switches=" + switches + "/" + maxAllowed + " trigger=" + kind);
            return new ProctorEventOutcome(
                    switches,
                    maxAllowed,
                    "AUTO_SUBMITTED",
                    "Permitted focus/tab departures (" + maxAllowed + ") exceeded. Exam has been auto-submitted for Proctor review.",
                    "/delivery/attempts/" + attemptId + "/summary?locked=true"
            );
        }

        if (isViolationEvent && (test == null || !test.isPractice())) {
            if (switches == maxAllowed) {
                // Second step of warn -> pause -> submit: the paper is locked for a minute, enforced by the server.
                LocalDateTime until = LocalDateTime.now().plusSeconds(ProctoringPolicy.PAUSE_SECONDS);
                attempt = attemptRepository.findById(attemptId).orElse(attempt);
                attempt.setPausedUntil(until);
                attemptRepository.save(attempt);
                eventRepository.save(new ProctorEvent(attemptId, ProctorEvent.KIND_PAUSED,
                        "Paper locked for " + ProctoringPolicy.PAUSE_SECONDS + " seconds after alert " + switches + " of " + maxAllowed, null));
                audit.record(candidate.getEmpId(), "attempt_proctor_paused", "attempt", attemptId.toString(),
                        "alerts=" + switches + "/" + maxAllowed);
                return new ProctorEventOutcome(switches, maxAllowed, "PAUSE",
                        "Alert " + switches + " of " + maxAllowed + ". Your paper is locked for " + ProctoringPolicy.PAUSE_SECONDS
                                + " seconds. The clock keeps running. One more alert will submit your paper automatically.", "");
            }
            String msg = "Warning (" + switches + " of " + maxAllowed + "): stay on the exam screen. "
                    + "At " + maxAllowed + " alerts your paper is locked for a minute, and after that it is submitted automatically.";
            return new ProctorEventOutcome(switches, maxAllowed, "WARN", msg, "");
        }

        return new ProctorEventOutcome(switches, maxAllowed, "OK", "", "");
    }

    /**
     * Records a client-side proctoring event during a test.
     */
    @Transactional
    public int recordEvent(Long attemptId, Employee candidate, String kind, String detail, Long mediaId) {
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        if (!attempt.getEmployeeId().equals(candidate.getId())) {
            throw new IllegalStateException("Unauthorized attempt access.");
        }

        if (!attempt.isInProgress()) {
            return attempt.getTabSwitches();
        }

        ProctorEvent event = new ProctorEvent(attemptId, kind, detail, mediaId);
        eventRepository.save(event);

        if (kind != null && ProctoringPolicy.VIOLATION_KINDS.contains(kind.toLowerCase(java.util.Locale.ROOT))) {
            attempt.setTabSwitches(attempt.getTabSwitches() + 1);
            attemptRepository.save(attempt);
        }

        return attempt.getTabSwitches();
    }

    /** Largest webcam photo accepted (photos are taken at 320x240, so this is generous). */
    public static final long MAX_SNAPSHOT_BYTES = 2L * 1024 * 1024;

    /**
     * Saves a webcam photo taken during the test. The first photo becomes the opening photo that
     * unlocks the paper on tests that need a camera. Photos closer than 3 seconds apart are dropped.
     */
    @Transactional
    public Long saveSnapshot(Long attemptId, Employee candidate, MultipartFile file) throws IOException {
        return saveSnapshot(attemptId, candidate, file, "periodic");
    }

    @Transactional
    public Long saveSnapshot(Long attemptId, Employee candidate, MultipartFile file, String purpose) throws IOException {
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        if (!attempt.getEmployeeId().equals(candidate.getId())) {
            throw new IllegalStateException("Unauthorized attempt access.");
        }
        if (!attempt.isInProgress()) {
            return null;
        }
        String mime = file.getContentType() == null ? "" : file.getContentType().toLowerCase(java.util.Locale.ROOT);
        if (file.isEmpty() || file.getSize() > MAX_SNAPSHOT_BYTES || !(mime.startsWith("image/jpeg") || mime.startsWith("image/png"))) {
            throw new IllegalArgumentException("Camera photo must be a JPEG or PNG under 2 MB.");
        }
        LocalDateTime now = LocalDateTime.now();
        if (attempt.getLastSnapshotAt() != null && attempt.getLastSnapshotAt().plusSeconds(3).isAfter(now)
                && attempt.getStartPhotoMediaId() != null) {
            return null;
        }

        Media media = mediaService.store(candidate, file);
        String why = switch (purpose == null ? "" : purpose) {
            case "start" -> "Opening photo before the first question";
            case "violation" -> "Photo taken at an alert";
            default -> "Webcam periodic snapshot";
        };
        recordEvent(attemptId, candidate, ProctorEvent.KIND_SNAPSHOT, why, media.getId());
        attempt = attemptRepository.findById(attemptId).orElse(attempt);
        attempt.setLastSnapshotAt(now);
        if (attempt.getStartPhotoMediaId() == null) {
            attempt.setStartPhotoMediaId(media.getId());
        }
        attemptRepository.save(attempt);
        return media.getId();
    }

    /**
     * Evaluates integrity of an attempt (tab switch limit and rapid guessing).
     * Returns true if clean, or false if flagged.
     */
    public boolean checkIntegrity(Attempt attempt, List<AttemptItem> items, AssessmentTest test) {
        List<String> violations = new ArrayList<>();

        // 1. Tab switches check
        // Use the limit configured on the test (the same one the candidate was warned about during the exam).
        int maxTabs = (test != null && test.getMaxTabSwitches() > 0) ? test.getMaxTabSwitches() : DEFAULT_MAX_TAB_SWITCHES;
        if (test != null && test.isPractice()) {
            maxTabs = 999; // relaxed for practice
        }
        if (attempt.getTabSwitches() > maxTabs) {
            violations.add("Exceeded tab switch limit (" + attempt.getTabSwitches() + " / max " + maxTabs + ")");
        }

        // 2. Rapid guessing check
        TimingAnalysisService.TimingSummary timing = timingService.analyse(attempt, items);
        if (timing.isLowEffort()) {
            violations.add("Rapid guessing detected (Effort RTE " + timing.getRte() + "%, "
                    + timing.getRapidCount() + " rapid answers of " + timing.getAnsweredCount() + ")");
        }

        if (!violations.isEmpty()) {
            attempt.setStatus(Attempt.STATUS_FLAGGED);
            attempt.setFlagReason(String.join(" | ", violations));
            return false;
        }

        return true;
    }

    public List<ProctorEvent> getEventsForAttempt(Long attemptId) {
        return eventRepository.findByAttemptIdOrderByCreatedAtAsc(attemptId);
    }

    public List<Attempt> getFlaggedAttempts() {
        return attemptRepository.findByStatusOrderBySubmittedAtDesc(Attempt.STATUS_FLAGGED);
    }

    public List<Attempt> getAllRecentSubmissions() {
        return attemptRepository.findByStatusNotOrderBySubmittedAtDesc(Attempt.STATUS_IN_PROGRESS);
    }

    /**
     * Proctor accepts a flagged attempt: marks as SCORED and publishes scores.
     */
    @Transactional
    public void acceptAttempt(Long attemptId, Employee proctor, String note) {
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        if (Attempt.STATUS_IN_PROGRESS.equalsIgnoreCase(attempt.getStatus())
                || Attempt.STATUS_SCORED.equalsIgnoreCase(attempt.getStatus())
                || Attempt.STATUS_VOID.equalsIgnoreCase(attempt.getStatus())) {
            throw new IllegalStateException("Only submitted/flagged attempts may be accepted (current status: " + attempt.getStatus() + ").");
        }

        attempt.setStatus(Attempt.STATUS_SCORED);
        attempt.setReviewedBy(proctor.getEmpId());
        attempt.setReviewedAt(LocalDateTime.now());
        String reason = attempt.getFlagReason() == null ? "" : attempt.getFlagReason();
        String combined = (reason + " [ACCEPTED by " + proctor.getEmpId() + ": " + (note == null ? "" : note.trim()) + "]").trim();
        attempt.setFlagReason(combined.length() > 1000 ? combined.substring(0, 1000) : combined);
        attemptRepository.save(attempt);

        AssessmentTest test = testRepository.findById(attempt.getTestId()).orElse(null);
        Employee candidate = employeeRepository.findById(attempt.getEmployeeId()).orElse(null);
        if (test != null && candidate != null && !test.isPractice()) {
            deliveryService.publishAttemptScores(attempt, test, candidate);
        }

        audit.record(proctor.getEmpId(), "attempt_accepted", "attempt", attempt.getId().toString(), note);
    }

    /**
     * Proctor voids an attempt: marks as VOID and cleans up any score records.
     */
    @Transactional
    public void voidAttempt(Long attemptId, Employee proctor, String note) {
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        attempt.setStatus(Attempt.STATUS_VOID);
        attempt.setReviewedBy(proctor.getEmpId());
        attempt.setReviewedAt(LocalDateTime.now());
        String reason = attempt.getFlagReason() == null ? "" : attempt.getFlagReason();
        String combined = (reason + " [VOIDED by " + proctor.getEmpId() + ": " + (note == null ? "" : note.trim()) + "]").trim();
        attempt.setFlagReason(combined.length() > 1000 ? combined.substring(0, 1000) : combined);
        attemptRepository.save(attempt);

        // Delete any scores attributed to this attempt
        scoreRepository.deleteByRecordedBy("auto_test_" + attempt.getId());
        if (attempt.getEmployeeId() != null) {
            reportingService.refreshSummary(attempt.getEmployeeId());
        }

        audit.record(proctor.getEmpId(), "attempt_voided", "attempt", attempt.getId().toString(), note);
    }
}
