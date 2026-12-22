package in.mahametro.competency.tests;

import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.scoring.CompetencyScore;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pass / fail on the profile, from the official tests a person is required to take.
 * <ul>
 *   <li>PASSED: taken, result published, score at or above the test's pass mark.</li>
 *   <li>FAILED: taken, result published, below the pass mark.</li>
 *   <li>MISSED: the test window has closed and it was not taken.</li>
 *   <li>AWAITING: taken, but the result is not shown yet (it is shown once the test window has closed).</li>
 *   <li>PASSED_RETEST: failed or missed, then the automatic retest was passed.</li>
 *   <li>DUE: not taken yet and the window is still open.</li>
 * </ul>
 * Overall: any MISSED or FAILED makes the profile Red ("Fail"); every required test PASSED makes it Green
 * ("Pass"); anything else is Amber ("In progress"). No required tests at all gives null (nothing to show).
 */
@Service
public class TestOutcomeService {

    public static final String PASS = "PASS";
    public static final String FAIL = "FAIL";
    public static final String IN_PROGRESS = "IN_PROGRESS";

    public record TestResult(AssessmentTest test, String state, BigDecimal percent, Long attemptId) {}

    public record Outcome(String overall, List<TestResult> tests) {
        public String colour() {
            return overall == null ? null : switch (overall) {
                case PASS -> "Green";
                case FAIL -> "Red";
                default -> "Amber";
            };
        }
        public String label() {
            return overall == null ? "No required tests" : switch (overall) {
                case PASS -> "Pass";
                case FAIL -> "Fail";
                default -> "In progress";
            };
        }
    }

    private final AssessmentTestRepository tests;
    private final TestService testService;
    private final AttemptRepository attempts;
    private final CompetencyScoreRepository scores;

    public TestOutcomeService(AssessmentTestRepository tests, TestService testService,
                              AttemptRepository attempts, CompetencyScoreRepository scores) {
        this.tests = tests;
        this.testService = testService;
        this.attempts = attempts;
        this.scores = scores;
    }

    /** Official (non-practice) tests this person must take: published or closed, aimed at them, already opened. */
    @Transactional(readOnly = true)
    public List<AssessmentTest> requiredTests(Employee e) {
        LocalDateTime now = LocalDateTime.now();
        List<AssessmentTest> out = new ArrayList<>();
        for (AssessmentTest t : tests.findAll()) {
            if (t.isPractice()) continue;
            String st = t.getStatus() == null ? "" : t.getStatus();
            boolean live = AssessmentTest.STATUS_PUBLISHED.equalsIgnoreCase(st);
            boolean closedWithWindow = "CLOSED".equalsIgnoreCase(st) && t.getEndAt() != null;
            if (!live && !closedWithWindow) continue;
            if (t.getStartAt() != null && now.isBefore(t.getStartAt())) continue;
            if (!testService.isTargeted(t, e)) continue;
            out.add(t);
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Outcome outcome(Employee e) {
        if (e == null || !e.isAssessee() || e.isSystemAdmin()) return new Outcome(null, List.of());
        List<AssessmentTest> required = requiredTests(e);
        if (required.isEmpty()) return new Outcome(null, List.of());

        Map<Long, List<Attempt>> byTest = attempts.findByEmployeeIdOrderByStartedAtDesc(e.getId()).stream()
                .collect(Collectors.groupingBy(Attempt::getTestId));
        Set<String> pendingSources = scores.findByEmployeeId(e.getId()).stream()
                .filter(s -> CompetencyScore.MOD_PENDING.equalsIgnoreCase(s.getModerationStatus()))
                .map(CompetencyScore::getRecordedBy)
                .collect(Collectors.toSet());
        LocalDateTime now = LocalDateTime.now();

        List<TestResult> raw = new ArrayList<>();
        for (AssessmentTest t : required) {
            Attempt done = byTest.getOrDefault(t.getId(), List.of()).stream()
                    .filter(a -> Attempt.STATUS_SCORED.equalsIgnoreCase(a.getStatus())
                            || Attempt.STATUS_SUBMITTED.equalsIgnoreCase(a.getStatus()))
                    .findFirst().orElse(null);
            String state;
            if (done == null) {
                boolean closed = t.getEndAt() != null && now.isAfter(t.getEndAt());
                state = closed ? "MISSED" : "DUE";
            } else if (pendingSources.contains("auto_test_" + done.getId()) || done.getPercent() == null) {
                state = "AWAITING";
            } else {
                state = done.getPercent().doubleValue() >= t.getPassPercent() ? "PASSED" : "FAILED";
            }
            raw.add(new TestResult(t, state, done != null ? done.getPercent() : null, done != null ? done.getId() : null));
        }
        // A passed retest clears the failure of the test it repeats.
        Set<Long> clearedByRetest = raw.stream()
                .filter(r -> r.test().getRetestOfTestId() != null && "PASSED".equals(r.state()))
                .map(r -> r.test().getRetestOfTestId())
                .collect(Collectors.toSet());
        List<TestResult> results = new ArrayList<>();
        boolean anyBad = false;
        boolean allPassed = true;
        for (TestResult r : raw) {
            String state = r.state();
            if (("FAILED".equals(state) || "MISSED".equals(state)) && clearedByRetest.contains(r.test().getId())) {
                state = "PASSED_RETEST";
            }
            if ("MISSED".equals(state) || "FAILED".equals(state)) anyBad = true;
            if (!"PASSED".equals(state) && !"PASSED_RETEST".equals(state)) allPassed = false;
            results.add(new TestResult(r.test(), state, r.percent(), r.attemptId()));
        }
        String overall = anyBad ? FAIL : (allPassed ? PASS : IN_PROGRESS);
        return new Outcome(overall, results);
    }
}
