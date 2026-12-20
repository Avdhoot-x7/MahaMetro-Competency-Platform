package in.mahametro.competency.delivery;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Submits attempts whose time ran out while the candidate was away (closed browser, lost network),
 * so every started paper ends up scored or flagged instead of staying open forever.
 */
@Component
public class ExpiredAttemptSweeper {

    private static final Logger log = LoggerFactory.getLogger(ExpiredAttemptSweeper.class);

    /** Grace period after the deadline, so a candidate's own last-second submit wins. */
    static final long GRACE_SECONDS = 60;

    private final AttemptRepository attempts;
    private final EmployeeRepository employees;
    private final DeliveryService deliveryService;
    private final AuditService audit;

    public ExpiredAttemptSweeper(AttemptRepository attempts, EmployeeRepository employees,
                                 DeliveryService deliveryService, AuditService audit) {
        this.attempts = attempts;
        this.employees = employees;
        this.deliveryService = deliveryService;
        this.audit = audit;
    }

    @Scheduled(fixedDelayString = "${app.delivery.expiry-sweep-ms:60000}",
            initialDelayString = "${app.delivery.expiry-sweep-initial-ms:60000}")
    public void scheduledSweep() {
        sweep(LocalDateTime.now());
    }

    /** Submits every in-progress attempt whose deadline is more than the grace period before {@code now}. */
    public int sweep(LocalDateTime now) {
        int submitted = 0;
        LocalDateTime cutoff = now.minusSeconds(GRACE_SECONDS);
        for (Attempt a : attempts.findTop200ByStatusAndDeadlineAtBeforeOrderByDeadlineAtAsc(Attempt.STATUS_IN_PROGRESS, cutoff)) {
            try {
                Employee owner = employees.findById(a.getEmployeeId()).orElse(null);
                if (owner == null) {
                    continue;
                }
                deliveryService.submitAttempt(a.getId(), owner);
                audit.record("system", "attempt_auto_submitted", "attempt", a.getId().toString(),
                        "Deadline passed without the candidate submitting");
                submitted++;
            } catch (RuntimeException ex) {
                log.warn("Could not auto-submit expired attempt {}: {}", a.getId(), ex.getMessage());
            }
        }
        return submitted;
    }
}
