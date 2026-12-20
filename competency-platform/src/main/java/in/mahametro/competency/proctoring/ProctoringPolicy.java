package in.mahametro.competency.proctoring;

import in.mahametro.competency.core.NetworkRanges;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.tests.AssessmentTest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Proctoring rules that the server checks on its own, without trusting the exam page.
 *
 * <ul>
 *   <li>The exam page must check in every 15 seconds. Silence of more than 45 seconds is logged
 *       as lost contact, and more than {@link #OFFLINE_FLAG_SECONDS} in total sends the attempt to a proctor.</li>
 *   <li>On a test that needs a camera, a photo must arrive at least every minute; long gaps are logged,
 *       and the attempt goes to a proctor when the camera was missing for more than {@link #CAMERA_FLAG_SECONDS}.</li>
 *   <li>A test locked to office networks must be taken from those networks for the whole sitting.</li>
 * </ul>
 */
@Component
public class ProctoringPolicy {

    public static final int HEARTBEAT_EXPECTED_SECONDS = 15;
    public static final int HEARTBEAT_GAP_SECONDS = 45;
    public static final int SNAPSHOT_STALE_SECONDS = 60;
    public static final int OFFLINE_FLAG_SECONDS = 120;
    public static final int CAMERA_FLAG_SECONDS = 120;
    public static final int CAMERA_BLOCKED_FLAG_COUNT = 3;
    /** How long the paper is locked when the candidate reaches the alert limit. */
    public static final int PAUSE_SECONDS = 60;

    /** Events the exam page is allowed to report. Anything else is ignored. */
    public static final Set<String> CLIENT_EVENT_KINDS = Set.of(
            ProctorEvent.KIND_TAB_HIDDEN, ProctorEvent.KIND_TAB_VISIBLE, ProctorEvent.KIND_FULLSCREEN_EXIT,
            ProctorEvent.KIND_COPY, ProctorEvent.KIND_PASTE, ProctorEvent.KIND_CONTEXT_MENU, ProctorEvent.KIND_BLUR,
            ProctorEvent.KIND_CAMERA_OFF, ProctorEvent.KIND_CAMERA_BLOCKED);

    /** Events that count towards the candidate's alert limit. */
    public static final Set<String> VIOLATION_KINDS = Set.of(
            ProctorEvent.KIND_TAB_HIDDEN, ProctorEvent.KIND_BLUR, ProctorEvent.KIND_FULLSCREEN_EXIT,
            ProctorEvent.KIND_CAMERA_OFF);

    private final ProctorEventRepository eventRepository;

    public ProctoringPolicy(ProctorEventRepository eventRepository) {
        this.eventRepository = eventRepository;
    }

    /**
     * Called each time the exam page checks in. Updates the lost-contact and missing-camera totals
     * and logs anything unusual. The caller saves the attempt.
     */
    /** Most time given back for lost connection in one attempt (20 minutes). */
    static final int OFFLINE_CREDIT_CAP_SECONDS = 1200;

    public void onHeartbeat(Attempt attempt, AssessmentTest test, String clientIp, LocalDateTime now) {
        if (test == null || test.isPractice()) {
            attempt.setLastHeartbeatAt(now);
            return;
        }
        LocalDateTime previous = attempt.getLastHeartbeatAt() != null ? attempt.getLastHeartbeatAt() : attempt.getStartedAt();
        long gap = previous == null ? 0 : Math.max(0, Duration.between(previous, now).getSeconds());
        if (gap > HEARTBEAT_GAP_SECONDS) {
            int lost = (int) Math.min(Integer.MAX_VALUE, gap - HEARTBEAT_EXPECTED_SECONDS);
            // Time lost while the connection was down is given back, so the candidate resumes with the time they had
            // left. At most OFFLINE_CREDIT_CAP_SECONDS in total per attempt, and never past the test's closing time.
            int credit = (int) Math.max(0, Math.min(lost, OFFLINE_CREDIT_CAP_SECONDS - attempt.getOfflineSeconds()));
            attempt.setOfflineSeconds(attempt.getOfflineSeconds() + lost);
            if (credit > 0 && attempt.getDeadlineAt() != null && previous != null && attempt.getDeadlineAt().isAfter(previous)) {
                LocalDateTime extended = attempt.getDeadlineAt().plusSeconds(credit);
                if (test.getEndAt() != null && extended.isAfter(test.getEndAt())) extended = test.getEndAt();
                if (extended.isAfter(attempt.getDeadlineAt())) attempt.setDeadlineAt(extended);
            }
            eventRepository.save(new ProctorEvent(attempt.getId(), ProctorEvent.KIND_HEARTBEAT_GAP,
                    "No contact from the exam page for " + gap + " seconds" + (credit > 0 ? "; " + credit + " s given back" : ""), null));
        }
        if (test.isCameraMandatory()) {
            LocalDateTime lastPhoto = attempt.getLastSnapshotAt() != null ? attempt.getLastSnapshotAt() : attempt.getStartedAt();
            long photoAge = lastPhoto == null ? 0 : Duration.between(lastPhoto, now).getSeconds();
            if (photoAge > SNAPSHOT_STALE_SECONDS) {
                long step = Math.max(gap, HEARTBEAT_EXPECTED_SECONDS);
                int missing = (int) Math.min(step, photoAge - SNAPSHOT_STALE_SECONDS);
                attempt.setCameraMissingSeconds(attempt.getCameraMissingSeconds() + missing);
                if (photoAge - step <= SNAPSHOT_STALE_SECONDS) { // log once when the camera first goes quiet
                    eventRepository.save(new ProctorEvent(attempt.getId(), ProctorEvent.KIND_CAMERA_MISSING,
                            "No camera photo for over " + SNAPSHOT_STALE_SECONDS + " seconds", null));
                }
            }
        }
        if (clientIp != null && !NetworkRanges.allows(test.getAllowedNetworks(), clientIp)
                && eventRepository.countByAttemptIdAndKind(attempt.getId(), ProctorEvent.KIND_NETWORK_OUTSIDE) < 5) {
            eventRepository.save(new ProctorEvent(attempt.getId(), ProctorEvent.KIND_NETWORK_OUTSIDE,
                    "Checked in from " + clientIp + ", outside the approved office networks", null));
        }
        attempt.setLastHeartbeatAt(now);
    }

    /**
     * Reasons, in plain English, why this attempt must be looked at by a proctor before its score counts.
     * Empty when nothing the server observed is wrong. Practice papers are never flagged.
     */
    public List<String> serverFlags(Attempt attempt, AssessmentTest test, LocalDateTime now) {
        List<String> flags = new ArrayList<>();
        if (test == null || test.isPractice()) return flags;

        // Silence at the very end (page closed and the clock ran out) also counts as lost contact.
        int offline = attempt.getOfflineSeconds();
        LocalDateTime end = attempt.getDeadlineAt() != null && attempt.getDeadlineAt().isBefore(now) ? attempt.getDeadlineAt() : now;
        if (attempt.getLastHeartbeatAt() != null) {
            long tail = Duration.between(attempt.getLastHeartbeatAt(), end).getSeconds();
            if (tail > HEARTBEAT_GAP_SECONDS) offline += (int) (tail - HEARTBEAT_EXPECTED_SECONDS);
        }
        if (offline > OFFLINE_FLAG_SECONDS) {
            flags.add("Exam page was out of contact with the server for " + minutes(offline));
        }

        if (test.isCameraMandatory()) {
            if (attempt.getStartPhotoMediaId() == null) {
                flags.add("No opening camera photo was taken");
            }
            if (attempt.getCameraMissingSeconds() > CAMERA_FLAG_SECONDS) {
                flags.add("Camera sent no picture for " + minutes(attempt.getCameraMissingSeconds()));
            }
            long blocked = eventRepository.countByAttemptIdAndKind(attempt.getId(), ProctorEvent.KIND_CAMERA_BLOCKED);
            if (blocked >= CAMERA_BLOCKED_FLAG_COUNT) {
                flags.add("Camera picture was dark or covered " + blocked + " times");
            }
        }

        if (eventRepository.countByAttemptIdAndKind(attempt.getId(), ProctorEvent.KIND_NETWORK_OUTSIDE) > 0) {
            flags.add("Part of the test was taken from outside the approved office networks");
        }
        return flags;
    }

    private static String minutes(int seconds) {
        if (seconds < 90) return seconds + " seconds";
        return Math.round(seconds / 60.0) + " minutes";
    }
}
