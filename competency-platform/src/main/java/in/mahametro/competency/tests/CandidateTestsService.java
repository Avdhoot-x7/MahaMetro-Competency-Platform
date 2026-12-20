package in.mahametro.competency.tests;

import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The official tests one employee has to take, for the home page and the Assessments page.
 * Only tests aimed at them and still open are listed; finished ones go in a separate "completed" list.
 */
@Service
public class CandidateTestsService {

    /** A test as the employee sees it. deadlineMillis drives the live countdown (null = no closing date). */
    public record TestCard(AssessmentTest test, String state, long attemptsUsed, Long attemptId,
                           BigDecimal percent, Long deadlineMillis, boolean isNew) {
        public boolean isTodo() { return "TODO".equals(state) || "IN_PROGRESS".equals(state); }
        public boolean canStart() { return isTodo() && (test.getMaxAttempts() <= 0 || attemptsUsed < test.getMaxAttempts() || "IN_PROGRESS".equals(state)); }
    }

    private static final int NEW_DAYS = 7;

    private final TestService testService;
    private final AttemptRepository attempts;

    public CandidateTestsService(TestService testService, AttemptRepository attempts) {
        this.testService = testService;
        this.attempts = attempts;
    }

    @Transactional(readOnly = true)
    public List<TestCard> cards(Employee me) {
        if (me == null || !me.isAssessee() || me.isSystemAdmin()) return List.of();
        List<AssessmentTest> tests = testService.findAvailableTests(me).stream().filter(t -> !t.isPractice()).toList();
        Map<Long, List<Attempt>> byTest = attempts.findByEmployeeIdOrderByStartedAtDesc(me.getId()).stream()
                .collect(Collectors.groupingBy(Attempt::getTestId));
        LocalDateTime now = LocalDateTime.now();
        List<TestCard> out = new ArrayList<>();
        for (AssessmentTest t : tests) {
            List<Attempt> list = byTest.getOrDefault(t.getId(), List.of());
            long used = list.stream().filter(a -> !Attempt.STATUS_VOID.equalsIgnoreCase(a.getStatus())).count();
            Attempt latest = list.isEmpty() ? null : list.get(0);
            String state = "TODO";
            if (latest != null && latest.isInProgress()) {
                state = "IN_PROGRESS";
            } else if (latest != null && (Attempt.STATUS_SCORED.equalsIgnoreCase(latest.getStatus())
                    || Attempt.STATUS_SUBMITTED.equalsIgnoreCase(latest.getStatus())
                    || Attempt.STATUS_FLAGGED.equalsIgnoreCase(latest.getStatus()))) {
                state = "DONE";
            }
            LocalDateTime released = t.getStartAt() != null ? t.getStartAt() : t.getCreatedAt();
            boolean isNew = !"DONE".equals(state) && released != null && released.isAfter(now.minusDays(NEW_DAYS));
            Long deadline = t.getEndAt() == null ? null
                    : t.getEndAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            out.add(new TestCard(t, state, used, latest != null ? latest.getId() : null,
                    latest != null ? latest.getPercent() : null, deadline, isNew));
        }
        out.sort(Comparator.comparing((TestCard c) -> c.deadlineMillis() == null ? Long.MAX_VALUE : c.deadlineMillis())
                .thenComparing(c -> c.test().getDisplayTitleEn(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }
}
