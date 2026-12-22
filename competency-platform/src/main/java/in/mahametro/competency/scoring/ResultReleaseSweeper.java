package in.mahametro.competency.scoring;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.reporting.ReportingService;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Score reflection rule: a test's results reach profiles and dashboards only after the test window has
 * closed for everyone. Until then they are held (pending). This sweeper releases them once the window ends,
 * then refreshes the people concerned. Practical ratings are not touched: they wait for HoD approval.
 */
@Component
public class ResultReleaseSweeper {

    private static final Logger log = LoggerFactory.getLogger(ResultReleaseSweeper.class);
    static final String TEST_SOURCE = "auto_test_";

    private final CompetencyScoreRepository scores;
    private final AttemptRepository attempts;
    private final AssessmentTestRepository tests;
    private final ReportingService reporting;
    private final AuditService audit;

    public ResultReleaseSweeper(CompetencyScoreRepository scores, AttemptRepository attempts,
                                AssessmentTestRepository tests, ReportingService reporting, AuditService audit) {
        this.scores = scores;
        this.attempts = attempts;
        this.tests = tests;
        this.reporting = reporting;
        this.audit = audit;
    }

    @Scheduled(fixedDelayString = "${app.results.release-sweep-ms:300000}",
            initialDelayString = "${app.results.release-sweep-initial-ms:20000}")
    public void scheduled() {
        try {
            release(LocalDateTime.now());
        } catch (RuntimeException ex) {
            log.warn("Result release sweep failed: {}", ex.getMessage());
        }
    }

    /** Releases held test results whose test window has ended (or that have no window). Returns how many. */
    @Transactional
    public int release(LocalDateTime now) {
        Map<Long, AssessmentTest> testCache = new HashMap<>();
        Map<Long, Attempt> attemptCache = new HashMap<>();
        List<CompetencyScore> toRelease = new ArrayList<>();
        Set<Long> people = new LinkedHashSet<>();
        for (CompetencyScore cs : scores.findByModerationStatusOrderByRecordedAtDesc(CompetencyScore.MOD_PENDING)) {
            String src = cs.getRecordedBy() == null ? "" : cs.getRecordedBy();
            if (!src.startsWith(TEST_SOURCE)) continue;
            Long attemptId;
            try {
                attemptId = Long.parseLong(src.substring(TEST_SOURCE.length()));
            } catch (NumberFormatException ex) {
                continue;
            }
            Attempt a = attemptCache.computeIfAbsent(attemptId, id -> attempts.findById(id).orElse(null));
            AssessmentTest t = a == null ? null : testCache.computeIfAbsent(a.getTestId(), id -> tests.findById(id).orElse(null));
            boolean closed = t == null || t.getEndAt() == null || !now.isBefore(t.getEndAt());
            if (!closed) continue;
            cs.setModerationStatus(CompetencyScore.MOD_RELEASED);
            cs.setModeratedBy("system");
            cs.setModeratedAt(now);
            cs.setModerationNote("Test window closed: result shown");
            toRelease.add(cs);
            people.add(cs.getEmployeeId());
        }
        if (toRelease.isEmpty()) return 0;
        scores.saveAll(toRelease);
        for (Long id : people) {
            try {
                reporting.refreshSummary(id);
            } catch (RuntimeException ex) {
                log.warn("Summary refresh failed for employee {}: {}", id, ex.getMessage());
            }
        }
        audit.record("system", "test_results_released", "competency_score", String.valueOf(toRelease.size()),
                "Test window closed for " + people.size() + " person(s)");
        return toRelease.size();
    }
}
