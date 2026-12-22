package in.mahametro.competency.development;

import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.reporting.ProfileSummary;
import in.mahametro.competency.reporting.ProfileSummaryRepository;
import in.mahametro.competency.scoring.CompetencyScore;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import in.mahametro.competency.scoring.ModerationService;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import in.mahametro.competency.tests.TestOutcomeService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The work leaders do, with deadlines.
 * <ul>
 *   <li>Team watch: each team member's score, safety gates, tests given out of tests available, every test result,
 *       IDP training progress and status (Passed, Under IDP, Under retest, ...).</li>
 *   <li>Rate practical: a person can be rated only after taking a test. The rating is due {@value #WORK_DAYS} days
 *       after their latest test; after that it shows as overdue.</li>
 *   <li>HoD approval: a practical rating is due for approval {@value #WORK_DAYS} days after it was saved.</li>
 *   <li>Retest lock: a retest can be started only when the person's IDP training is at 100%.</li>
 * </ul>
 */
@Service
public class LeaderWorkService {

    /** Every piece of leader work that feeds scores or dashboards is due within this many days. */
    public static final int WORK_DAYS = 7;

    public record TestLine(String title, boolean retest, LocalDateTime when, BigDecimal percent, int passPercent,
                           String state) {
        public String label() {
            return switch (state) {
                case "PASSED" -> "Passed";
                case "PASSED_RETEST" -> "Passed on retest";
                case "FAILED" -> "Failed";
                case "MISSED" -> "Missed";
                case "AWAITING" -> "Result after the test closes";
                default -> "Not taken yet";
            };
        }
        public String tone() {
            return switch (state) {
                case "PASSED", "PASSED_RETEST" -> "green";
                case "FAILED", "MISSED" -> "red";
                case "AWAITING" -> "blue";
                default -> "amber";
            };
        }
    }

    public record MemberWatch(Employee employee, Double score, int safetyGates, String readiness,
                              int testsGiven, int testsAvailable, List<TestLine> tests,
                              int trainingPct, int topicsDone, int topicsTotal, String status,
                              boolean behindGoal, LocalDateTime lastTestAt, LocalDateTime lastRatedAt,
                              LocalDateTime retestOpensAt) {
        public boolean canRate() { return lastTestAt != null; }
        public boolean needsRating() { return lastTestAt != null && (lastRatedAt == null || lastRatedAt.isBefore(lastTestAt)); }
        public LocalDateTime rateDue() { return lastTestAt == null ? null : lastTestAt.plusDays(WORK_DAYS); }
        public String rateDueLabel() { return needsRating() ? dueLabel(rateDue()) : (canRate() ? "Rated" : "No test yet"); }
        public boolean rateOverdue() { return needsRating() && LocalDateTime.now().isAfter(rateDue()); }
        public String statusTone() {
            return switch (status) {
                case "Passed" -> "green";
                case "Under IDP", "Under retest", "Failed" -> "red";
                case "Result awaited" -> "blue";
                default -> "amber";
            };
        }
    }

    public record PendingApproval(CompetencyScore score, Employee employee, String ratedBy, String ratedByName,
                                  LocalDateTime due) {
        public String dueLabel() { return LeaderWorkService.dueLabel(due); }
        public boolean overdue() { return LocalDateTime.now().isAfter(due); }
    }

    public record RaterGroup(String raterEmpId, String raterName, List<PendingApproval> items) {
        public long overdue() { return items.stream().filter(PendingApproval::overdue).count(); }
    }

    /** One line for the helper bot. due = null means no deadline (sorted last). */
    public record BotTask(String mood, String title, String line, String href, LocalDateTime due) {
        public String dueLabel() { return due == null ? "" : LeaderWorkService.dueLabel(due); }
    }

    private final EmployeeRepository employees;
    private final ProfileSummaryRepository summaries;
    private final TestOutcomeService outcomes;
    private final AttemptRepository attempts;
    private final AssessmentTestRepository tests;
    private final CompetencyScoreRepository scores;
    private final PrescriptionService plans;
    private final IdpResourceRepository resources;
    private final ModerationService scope;
    private TrainingProgressService training;

    public LeaderWorkService(EmployeeRepository employees, ProfileSummaryRepository summaries,
                             TestOutcomeService outcomes, AttemptRepository attempts, AssessmentTestRepository tests,
                             CompetencyScoreRepository scores, PrescriptionService plans,
                             IdpResourceRepository resources, ModerationService scope) {
        this.employees = employees;
        this.summaries = summaries;
        this.outcomes = outcomes;
        this.attempts = attempts;
        this.tests = tests;
        this.scores = scores;
        this.plans = plans;
        this.resources = resources;
        this.scope = scope;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTraining(TrainingProgressService training) {
        this.training = training;
    }

    /** "3 days left", "Due today", "Overdue by 2 days". */
    public static String dueLabel(LocalDateTime due) {
        if (due == null) return "";
        LocalDateTime now = LocalDateTime.now();
        if (now.isAfter(due)) {
            long d = Math.max(1, Duration.between(due, now).toDays());
            return d == 1 ? "Overdue by 1 day" : "Overdue by " + d + " days";
        }
        long hours = Duration.between(now, due).toHours();
        if (hours < 24) return "Due today";
        long d = (hours + 23) / 24;
        return d == 1 ? "1 day left" : d + " days left";
    }

    // ------------------------------------------------------------------ team watch

    @Transactional(readOnly = true)
    public List<MemberWatch> team(Employee leader) {
        if (leader == null) return List.of();
        List<Employee> members = employees.findByReportingOfficerAndActiveTrueAndAssesseeTrue(leader.getEmpId()).stream()
                .filter(e -> !e.isSystemAdmin() && !e.getId().equals(leader.getId()))
                .toList();
        return watch(members);
    }

    @Transactional(readOnly = true)
    public List<MemberWatch> watch(List<Employee> members) {
        if (members.isEmpty()) return List.of();
        List<Long> ids = members.stream().map(Employee::getId).toList();
        Map<Long, LocalDateTime> lastRated = new HashMap<>();
        Map<Long, LocalDateTime> lastTestScore = new HashMap<>();
        for (CompetencyScore s : scores.findByEmployeeIdInOrderByIdAsc(ids)) {
            if (s.getRecordedAt() == null) continue;
            boolean rating = "practical".equalsIgnoreCase(s.getMethod()) || "rating".equalsIgnoreCase(s.getMethod());
            (rating ? lastRated : lastTestScore).merge(s.getEmployeeId(), s.getRecordedAt(), (a, b) -> b.isAfter(a) ? b : a);
        }
        Map<Long, List<AssessmentTest>> retestsOf = new HashMap<>();
        for (AssessmentTest t : tests.findAll()) {
            if (t.getRetestOfTestId() != null) retestsOf.computeIfAbsent(t.getRetestOfTestId(), k -> new ArrayList<>()).add(t);
        }
        List<MemberWatch> out = new ArrayList<>();
        for (Employee e : members) {
            out.add(member(e, lastRated.get(e.getId()), lastTestScore.get(e.getId()), retestsOf));
        }
        out.sort(Comparator.comparing(MemberWatch::behindGoal).reversed()
                .thenComparing(m -> m.score() == null ? -1.0 : m.score())
                .thenComparing(m -> m.employee().getNameEn(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private MemberWatch member(Employee e, LocalDateTime lastRatedAt, LocalDateTime lastTestScoreAt,
                               Map<Long, List<AssessmentTest>> retestsOf) {
        ProfileSummary s = summaries.findById(e.getId()).orElse(null);
        TestOutcomeService.Outcome o;
        try {
            o = outcomes.outcome(e);
        } catch (RuntimeException ex) {
            o = new TestOutcomeService.Outcome(null, List.of());
        }
        Map<Long, Attempt> byId = attempts.findByEmployeeIdOrderByStartedAtDesc(e.getId()).stream()
                .collect(Collectors.toMap(Attempt::getId, a -> a, (a, b) -> a));
        List<TestLine> lines = new ArrayList<>();
        int given = 0;
        LocalDateTime lastTest = null;
        boolean failed = false, awaiting = false, due = false, anyPassed = false;
        LocalDateTime retestOpens = null;
        boolean retestOpen = false;
        LocalDateTime now = LocalDateTime.now();
        for (TestOutcomeService.TestResult r : o.tests()) {
            Attempt a = r.attemptId() == null ? null : byId.get(r.attemptId());
            LocalDateTime when = a == null ? null : (a.getSubmittedAt() != null ? a.getSubmittedAt() : a.getStartedAt());
            if (a != null) {
                given++;
                if (when != null && (lastTest == null || when.isAfter(lastTest))) lastTest = when;
            }
            lines.add(new TestLine(r.test().getDisplayTitleEn(), r.test().getRetestOfTestId() != null, when,
                    r.percent(), r.test().getPassPercent(), r.state()));
            switch (r.state()) {
                case "FAILED", "MISSED" -> {
                    failed = true;
                    for (AssessmentTest rt : retestsOf.getOrDefault(r.test().getId(), List.of())) {
                        if (rt.getStartAt() != null && (retestOpens == null || rt.getStartAt().isBefore(retestOpens))) {
                            retestOpens = rt.getStartAt();
                        }
                        if (rt.getStartAt() == null || !now.isBefore(rt.getStartAt())) retestOpen = true;
                    }
                }
                case "AWAITING" -> awaiting = true;
                case "DUE" -> due = true;
                case "PASSED", "PASSED_RETEST" -> anyPassed = true;
                default -> { }
            }
        }
        lines.sort(Comparator.comparing((TestLine l) -> l.when() == null ? LocalDateTime.MIN : l.when()).reversed());
        // A test result recorded without an attempt here (imported, or from an older test) also counts as tested.
        if (lastTest == null && lastTestScoreAt != null) lastTest = lastTestScoreAt;
        int[] tr = training(e);
        String status;
        if (failed) status = retestOpen ? "Under retest" : "Under IDP";
        else if (awaiting) status = "Result awaited";
        else if (due) status = given == 0 ? "Not tested yet" : "Test due";
        else if (anyPassed) status = "Passed";
        else status = "No test yet";
        String readiness = s == null ? "Not assessed" : s.getReadiness();
        int gates = s == null ? 0 : s.getSafetyGates();
        boolean behind = failed || gates > 0 || !"Green".equalsIgnoreCase(readiness) || (due && given == 0);
        if ("Passed".equals(status) && gates == 0 && "Green".equalsIgnoreCase(readiness)) behind = false;
        return new MemberWatch(e, s == null ? null : s.getIndexPct(), gates, readiness, given, o.tests().size(), lines,
                tr[0], tr[1], tr[2], status, behind, lastTest, lastRatedAt, retestOpens);
    }

    /** {average training score or -1, topics done, topics with training} for the person's latest IDP. */
    @Transactional(readOnly = true)
    public int[] training(Employee e) {
        if (training == null || e == null) return new int[]{-1, 0, 0};
        try {
            DevelopmentPlan plan = plans.getLatestPlan(e.getId()).orElse(null);
            if (plan == null) return new int[]{-1, 0, 0};
            List<String> codes = plans.getItems(plan.getId()).stream()
                    .filter(it -> !"strength".equalsIgnoreCase(it.getGapType()))
                    .map(DevelopmentPlanItem::getCompetencyCode).filter(Objects::nonNull).distinct().toList();
            if (codes.isEmpty()) return new int[]{-1, 0, 0};
            Map<String, TrainingProgressService.Progress> prog = training.progress(e, codes, resourcesFor(codes));
            int sum = 0, n = 0, done = 0;
            for (TrainingProgressService.Progress p : prog.values()) {
                if (p == null || p.score() == null) continue;
                sum += p.score();
                n++;
                if (p.done()) done++;
            }
            return new int[]{n == 0 ? -1 : Math.round(sum / (float) n), done, n};
        } catch (RuntimeException ex) {
            return new int[]{-1, 0, 0};
        }
    }

    private Map<String, List<IdpResource>> resourcesFor(List<String> codes) {
        List<IdpResource> all = resources.findByCompetencyCodeInOrCompetencyCodeIsNullOrderByCompetencyCodeDescCreatedAtDesc(codes);
        List<IdpResource> globals = all.stream().filter(r -> r.getCompetencyCode() == null || r.getCompetencyCode().isBlank()).toList();
        Map<String, List<IdpResource>> out = new LinkedHashMap<>();
        for (String c : codes) {
            List<IdpResource> list = new ArrayList<>(all.stream().filter(r -> c.equals(r.getCompetencyCode())).toList());
            list.addAll(globals);
            out.put(c, list);
        }
        return out;
    }

    // ------------------------------------------------------------------ retest lock

    /** Null when the person may start this test; otherwise why not (retest before IDP training is complete). */
    @Transactional(readOnly = true)
    public String retestLock(Employee e, AssessmentTest t) {
        if (t == null || e == null || t.getRetestOfTestId() == null) return null;
        int[] tr = training(e);
        if (tr[2] == 0 || tr[1] >= tr[2]) return null;
        return "Finish your IDP training first (" + Math.max(0, tr[0]) + "% done, " + tr[1] + " of " + tr[2]
                + " topics). The retest unlocks at 100%.";
    }

    // ------------------------------------------------------------------ HoD approvals

    /** Practical ratings waiting for this HoD's approval, grouped by who rated them, most urgent first. */
    @Transactional(readOnly = true)
    public List<RaterGroup> approvals(Employee hod, String deptFilter) {
        Set<String> allowed = scope.resolveAllowedDepartments(hod);
        Map<Long, Employee> empCache = new HashMap<>();
        Map<String, List<PendingApproval>> byRater = new LinkedHashMap<>();
        Map<String, String> raterNames = new HashMap<>();
        for (CompetencyScore s : scores.findByModerationStatusOrderByRecordedAtDesc(CompetencyScore.MOD_PENDING)) {
            if (!"practical".equalsIgnoreCase(s.getMethod()) && !"rating".equalsIgnoreCase(s.getMethod())) continue;
            Employee e = empCache.computeIfAbsent(s.getEmployeeId(), id -> employees.findById(id).orElse(null));
            if (e == null || e.getId().equals(hod.getId())) continue;
            String d = e.getDepartment() == null ? "" : e.getDepartment().trim();
            if (allowed != null && allowed.stream().noneMatch(x -> x.equalsIgnoreCase(d))) continue;
            if (deptFilter != null && !deptFilter.isBlank() && !deptFilter.equalsIgnoreCase(d)) continue;
            String rb = s.getRecordedBy() == null ? "" : s.getRecordedBy().replaceFirst("^supervisor_", "");
            String name = raterNames.computeIfAbsent(rb, k -> employees.findByEmpId(k).map(Employee::getNameEn).orElse(k.isBlank() ? "Unknown" : k));
            LocalDateTime at = s.getRecordedAt() == null ? LocalDateTime.now() : s.getRecordedAt();
            byRater.computeIfAbsent(rb, k -> new ArrayList<>()).add(new PendingApproval(s, e, rb, name, at.plusDays(WORK_DAYS)));
        }
        List<RaterGroup> out = new ArrayList<>();
        byRater.forEach((rb, list) -> {
            list.sort(Comparator.comparing(PendingApproval::due));
            out.add(new RaterGroup(rb, raterNames.get(rb), list));
        });
        out.sort(Comparator.comparing((RaterGroup g) -> g.items().get(0).due()));
        return out;
    }

    // ------------------------------------------------------------------ helper bot

    /**
     * The bot's lines for a leader, most urgent first. testsWaiting / testsDue come from the person's own tests.
     * hodApprovals is null for someone who does not approve ratings.
     */
    public List<BotTask> botTasks(boolean assessee, int testsWaiting, LocalDateTime testsDue,
                                  List<MemberWatch> team, List<RaterGroup> hodApprovals, int[] myTraining) {
        List<BotTask> tasks = new ArrayList<>();
        if (assessee && testsWaiting > 0) {
            tasks.add(new BotTask("angry", testsWaiting == 1 ? "1 test is waiting for you!" : testsWaiting + " tests are waiting for you!",
                    "Take your test now →", "/delivery", testsDue));
        }
        if (team != null) {
            List<MemberWatch> toRate = team.stream().filter(MemberWatch::needsRating).toList();
            if (!toRate.isEmpty()) {
                LocalDateTime due = toRate.stream().map(MemberWatch::rateDue).min(Comparator.naturalOrder()).orElse(null);
                long late = toRate.stream().filter(MemberWatch::rateOverdue).count();
                tasks.add(new BotTask("angry",
                        toRate.size() == 1 ? "Rate 1 practical" : "Rate " + toRate.size() + " practicals",
                        (late > 0 ? late + " overdue. " : "") + "Open Rate practical →", "/team#ratePractical", due));
            }
        }
        if (hodApprovals != null) {
            List<PendingApproval> all = hodApprovals.stream().flatMap(g -> g.items().stream()).toList();
            if (!all.isEmpty()) {
                LocalDateTime due = all.stream().map(PendingApproval::due).min(Comparator.naturalOrder()).orElse(null);
                long late = all.stream().filter(PendingApproval::overdue).count();
                tasks.add(new BotTask("angry",
                        all.size() == 1 ? "1 rating needs your approval" : all.size() + " ratings need your approval",
                        (late > 0 ? late + " overdue. " : "") + "Approve them now →", "/results-release", due));
            }
        }
        tasks.sort(Comparator.comparing((BotTask t) -> t.due() == null ? LocalDateTime.MAX : t.due()));
        if (tasks.isEmpty()) {
            if (assessee && myTraining != null && myTraining[2] > 0 && myTraining[1] < myTraining[2]) {
                tasks.add(new BotTask("happy", "All work done. Well done!", "Let us finish your IDP training →",
                        "/plans?view=mine", null));
            } else if (assessee) {
                tasks.add(new BotTask("happy", "All work done. Well done!", "Keep practising →", "/practice", null));
            } else {
                tasks.add(new BotTask("happy", "All work done. Well done!", "See your team →", "/team", null));
            }
        } else if (assessee) {
            tasks.add(new BotTask("happy", "Got a minute?", "Sharpen up in Practice →", "/practice", null));
        }
        return tasks;
    }
}
