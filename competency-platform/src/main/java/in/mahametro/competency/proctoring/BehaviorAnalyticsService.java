package in.mahametro.competency.proctoring;

import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptEvent;
import in.mahametro.competency.delivery.AttemptEventRepository;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import in.mahametro.competency.tests.TestService;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Computes the 20 Behaviour Measures (A1-E4) across 6 reporting headings from attempt logs
 * and attempt_events according to Spec §7.
 *
 * NON-NEGOTIABLE RULE: Behaviour measures support development conversations;
 * they NEVER change any competency score, attempt score, or readiness status.
 * Flags A5 (random guessing) and E1 (rule compliance) are confidential to Cell/Proctor.
 */
@Service
public class BehaviorAnalyticsService {

    private final AttemptRepository attemptRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final AttemptEventRepository attemptEventRepository;
    private final AssessmentTestRepository testRepository;
    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository optionRepository;
    private final CompetencyRepository competencyRepository;
    private ProctorEventRepository proctorEventRepository;
    private EmployeeRepository employeeRepository;

    public BehaviorAnalyticsService(AttemptRepository attemptRepository,
                                    AttemptItemRepository attemptItemRepository,
                                    AttemptEventRepository attemptEventRepository,
                                    AssessmentTestRepository testRepository,
                                    QuestionRepository questionRepository,
                                    QuestionOptionRepository optionRepository,
                                    CompetencyRepository competencyRepository) {
        this.attemptRepository = attemptRepository;
        this.attemptItemRepository = attemptItemRepository;
        this.attemptEventRepository = attemptEventRepository;
        this.testRepository = testRepository;
        this.questionRepository = questionRepository;
        this.optionRepository = optionRepository;
        this.competencyRepository = competencyRepository;
    }

    @Autowired(required = false)
    public void setOptionalRepositories(ProctorEventRepository proctorEventRepository,
                                        EmployeeRepository employeeRepository) {
        this.proctorEventRepository = proctorEventRepository;
        this.employeeRepository = employeeRepository;
    }

    public static class BehaviorMeasure {
        private final String code;
        private final String name;
        private final String category;
        private String value;
        private final String benchmark;
        private boolean flagged;
        private String flagReason;
        private final boolean positiveSignal;
        private final boolean confidential;

        public BehaviorMeasure(String code, String name, String category, String value,
                               String benchmark, boolean flagged, String flagReason,
                               boolean positiveSignal, boolean confidential) {
            this.code = code;
            this.name = name;
            this.category = category;
            this.value = value;
            this.benchmark = benchmark;
            this.flagged = flagged;
            this.flagReason = flagReason;
            this.positiveSignal = positiveSignal;
            this.confidential = confidential;
        }

        public String getCode() { return code; }
        public String getName() { return name; }
        public String getCategory() { return category; }
        public String getValue() { return value; }
        public String getBenchmark() { return benchmark; }
        public boolean isFlagged() { return flagged; }
        public String getFlagReason() { return flagReason; }
        public boolean isPositiveSignal() { return positiveSignal; }
        public boolean isConfidential() { return confidential; }
    }

    public static class BehaviorHeading {
        private final String heading;
        private final String purpose;
        private final String status; // "Strong", "Typical", "Needs attention"
        private final String badgeColor;
        private final List<BehaviorMeasure> measures;

        public BehaviorHeading(String heading, String purpose, String status, String badgeColor, List<BehaviorMeasure> measures) {
            this.heading = heading;
            this.purpose = purpose;
            this.status = status;
            this.badgeColor = badgeColor;
            this.measures = measures;
        }

        public String getHeading() { return heading; }
        public String getPurpose() { return purpose; }
        public String getStatus() { return status; }
        public String getBadgeColor() { return badgeColor; }
        public List<BehaviorMeasure> getMeasures() { return measures; }
    }

    public static class BehaviorReport {
        private final Long attemptId;
        private final Long employeeId;
        private final List<BehaviorHeading> headings;
        private final Map<String, BehaviorMeasure> measuresByCode;
        private final int totalFlags;
        private final boolean hasConfidentialFlags;
        private final String disclaimer = "Behavior measures support development conversations; they never alter a competency score and are never used alone for a decision about a person.";

        public BehaviorReport(Long attemptId, Long employeeId, List<BehaviorHeading> headings,
                              Map<String, BehaviorMeasure> measuresByCode, int totalFlags, boolean hasConfidentialFlags) {
            this.attemptId = attemptId;
            this.employeeId = employeeId;
            this.headings = headings;
            this.measuresByCode = measuresByCode;
            this.totalFlags = totalFlags;
            this.hasConfidentialFlags = hasConfidentialFlags;
        }

        public Long getAttemptId() { return attemptId; }
        public Long getEmployeeId() { return employeeId; }
        public List<BehaviorHeading> getHeadings() { return headings; }
        public Map<String, BehaviorMeasure> getMeasuresByCode() { return measuresByCode; }
        public int getTotalFlags() { return totalFlags; }
        public boolean isHasConfidentialFlags() { return hasConfidentialFlags; }
        public String getDisclaimer() { return disclaimer; }
    }

    /**
     * Generates the complete 20 behaviour measures report for a test attempt.
     * Strictly read-only: never modifies any attempt, competency score, or readiness status.
     */
    public BehaviorReport generateReport(Attempt attempt, boolean isPrivilegedViewer) {
        if (attempt == null) return null;

        List<AttemptItem> items = attemptItemRepository.findByAttemptIdOrderByPositionAsc(attempt.getId());
        List<AttemptEvent> events = attemptEventRepository.findByAttemptIdOrderByAtAsc(attempt.getId());
        AssessmentTest test = attempt.getTestId() != null ? testRepository.findById(attempt.getTestId()).orElse(null) : null;
        List<Attempt> empHistory = attemptRepository.findByEmployeeIdOrderByStartedAtDesc(attempt.getEmployeeId());
        List<ProctorEvent> proctorEvents = proctorEventRepository != null
                ? proctorEventRepository.findByAttemptIdOrderByCreatedAtAsc(attempt.getId()) : List.of();
        PeerStats peerStats = computeRoleFamilyPeerStats(attempt);

        Map<String, BehaviorMeasure> measures = new LinkedHashMap<>();

        // Group 1: Test-taking behaviour (A1, A2, E1)
        computeMeasureA1(attempt, test, items, measures);
        computeMeasureA2(items, measures);
        computeMeasureE1(attempt, test, events, proctorEvents, measures);

        // Group 2: Answering behaviour (A4, A5, B3)
        computeMeasureA4(events, measures);
        computeMeasureA5(items, measures);
        computeMeasureB3(events, attempt, measures);

        // Group 3: Time management (A3, B1)
        computeMeasureA3(items, measures);
        computeMeasureB1(attempt, items, peerStats, measures);

        // Group 4: Solution engagement (C1, C2, C3, C4)
        computeMeasureC1(attempt, events, measures);
        computeMeasureC2(events, measures);
        computeMeasureC3(items, events, measures);
        computeMeasureC4(items, events, measures);

        // Group 5: Learning behaviour (D1, D2, D3, D4, E3)
        computeMeasureD1(attempt, items, empHistory, measures);
        computeMeasureD2(attempt, items, empHistory, measures);
        computeMeasureD3(attempt, events, measures);
        computeMeasureD4(attempt, items, events, empHistory, measures);
        computeMeasureE3(attempt, empHistory, events, measures);

        // Group 6: Consistency (B2, E2, E4)
        computeMeasureB2(attempt, empHistory, measures);
        computeMeasureE2(attempt, empHistory, measures);
        computeMeasureE4(empHistory, measures);

        List<BehaviorHeading> headings = new ArrayList<>();
        headings.add(buildHeading("Test-taking behaviour", "Discipline and approach to the exam",
                Arrays.asList(measures.get("A1"), measures.get("A2"), measures.get("E1")),
                isPrivilegedViewer, attempt, peerStats));
        headings.add(buildHeading("Answering behaviour", "Decision-making and confidence",
                Arrays.asList(measures.get("A4"), measures.get("A5"), measures.get("B3")),
                isPrivilegedViewer, attempt, peerStats));
        headings.add(buildHeading("Time management", "Speed and efficiency",
                Arrays.asList(measures.get("A3"), measures.get("B1")),
                isPrivilegedViewer, attempt, peerStats));
        headings.add(buildHeading("Solution engagement", "Interest in learning from the test",
                Arrays.asList(measures.get("C1"), measures.get("C2"), measures.get("C3"), measures.get("C4")),
                isPrivilegedViewer, attempt, peerStats));
        headings.add(buildHeading("Learning behaviour", "Improvement and adaptability",
                Arrays.asList(measures.get("D1"), measures.get("D2"), measures.get("D3"), measures.get("D4"), measures.get("E3")),
                isPrivilegedViewer, attempt, peerStats));
        headings.add(buildHeading("Consistency", "Regularity and sustained effort",
                Arrays.asList(measures.get("B2"), measures.get("E2"), measures.get("E4")),
                isPrivilegedViewer, attempt, peerStats));

        if (!isPrivilegedViewer) {
            maskConfidential(measures.get("A5"));
            maskConfidential(measures.get("E1"));
        }

        int totalFlags = 0;
        boolean hasConfidential = measures.get("A5").isFlagged() || measures.get("E1").isFlagged();
        for (BehaviorMeasure m : measures.values()) {
            if (m.isFlagged() && (!m.isConfidential() || isPrivilegedViewer)) {
                totalFlags++;
            }
        }

        return new BehaviorReport(attempt.getId(), attempt.getEmployeeId(), headings, measures, totalFlags, hasConfidential);
    }

    private void maskConfidential(BehaviorMeasure m) {
        if (m != null) {
            m.value = "Confidential Proctor Metric — Reviewed by Assessment Cell";
            m.flagReason = "";
            m.flagged = false;
        }
    }

    private BehaviorHeading buildHeading(String title, String purpose, List<BehaviorMeasure> list,
                                         boolean isPrivileged, Attempt attempt, PeerStats peerStats) {
        int flags = 0;
        int positive = 0;
        for (BehaviorMeasure m : list) {
            if (m != null) {
                if (m.isFlagged() && (!m.isConfidential() || isPrivileged)) flags++;
                if (m.isPositiveSignal()) positive++;
            }
        }
        double acc = attempt.getPercent() != null ? attempt.getPercent().doubleValue() : 0.0;
        boolean beatsPeerMedian = peerStats.peerCount > 0 && acc >= (peerStats.avgAccuracyPct + 5.0);

        String status;
        String badgeColor;
        if (flags > 0) {
            status = "Needs attention";
            badgeColor = "#e65100";
        } else if (positive > 0 || ("Time management".equals(title) && beatsPeerMedian)) {
            status = "Strong";
            badgeColor = "#2e7d32";
        } else {
            status = "Typical";
            badgeColor = "#0288d1";
        }
        return new BehaviorHeading(title, purpose, status, badgeColor, list);
    }

    private void computeMeasureA1(Attempt attempt, AssessmentTest test, List<AttemptItem> items, Map<String, BehaviorMeasure> out) {
        int allowedSeconds = (test != null && test.getDurationMinutes() > 0) ? test.getDurationMinutes() * 60 : 5400;
        long usedSeconds = (attempt.getStartedAt() != null && attempt.getSubmittedAt() != null)
                ? Math.max(0, Duration.between(attempt.getStartedAt(), attempt.getSubmittedAt()).toSeconds())
                : items.stream().mapToInt(AttemptItem::getTimeSpentSeconds).sum();
        double ratio = allowedSeconds > 0 ? (double) usedSeconds / allowedSeconds : 1.0;
        boolean autoSubmitted = attempt.getSubmittedAt() != null && attempt.getDeadlineAt() != null
                && !attempt.getSubmittedAt().isBefore(attempt.getDeadlineAt());

        boolean flagged = autoSubmitted || ratio < 0.25;
        String reason = autoSubmitted ? "Auto-submitted upon timer expiry" : (ratio < 0.25 ? "Completed in < 25% of allowed time" : "");
        String val = String.format(Locale.ROOT, "%.0f%% of time used (%d min / %d min allowed, %s)",
                ratio * 100, usedSeconds / 60, allowedSeconds / 60, autoSubmitted ? "Auto-submitted" : "Submitted on time");
        out.put("A1", new BehaviorMeasure("A1", "Test completion", "Test-taking behaviour",
                val, "65-85% time used", flagged, reason, false, false));
    }

    private void computeMeasureA2(List<AttemptItem> items, Map<String, BehaviorMeasure> out) {
        int total = items.size();
        if (total == 0) {
            out.put("A2", new BehaviorMeasure("A2", "Question attempts", "Test-taking behaviour",
                    "0 items", "> 85% attempted", false, "", false, false));
            return;
        }
        long attempted = items.stream().filter(i ->
                (i.getSelectedOptions() != null && !i.getSelectedOptions().isBlank())
                        || (i.getAnsweredText() != null && !i.getAnsweredText().isBlank())
                        || i.getResponseMediaId() != null).count();
        long unanswered = total - attempted;
        double unansShare = (double) unanswered / total;
        boolean flagged = unansShare > 0.15;
        String reason = flagged ? String.format(Locale.ROOT, "%.0f%% questions left unanswered (> 15%% threshold)", unansShare * 100) : "";
        String val = String.format(Locale.ROOT, "%d attempted, %d skipped/unanswered (%.0f%% unanswered)",
                attempted, unanswered, unansShare * 100);
        out.put("A2", new BehaviorMeasure("A2", "Question attempts", "Test-taking behaviour",
                val, "< 15% unanswered", flagged, reason, false, false));
    }

    private void computeMeasureA3(List<AttemptItem> items, Map<String, BehaviorMeasure> out) {
        double perItemAllowed = items.isEmpty() ? 60.0
                : items.stream().mapToInt(i -> TestService.timingSecondsForType(i.getQtype())).average().orElse(60.0);
        List<Integer> times = items.stream().map(AttemptItem::getTimeSpentSeconds).sorted().toList();
        double median = 0.0;
        if (!times.isEmpty()) {
            int mid = times.size() / 2;
            median = (times.size() % 2 == 1) ? times.get(mid) : (times.get(mid - 1) + times.get(mid)) / 2.0;
        }
        boolean flagged = median < (0.30 * perItemAllowed);
        String reason = flagged ? String.format(Locale.ROOT, "Median response time (%.0fs) is < 30%% of Spec §6 timing (%.0fs)", median, perItemAllowed) : "";
        String val = String.format(Locale.ROOT, "%.0fs median per item (Spec §6 benchmark: %.0fs)", median, perItemAllowed);
        out.put("A3", new BehaviorMeasure("A3", "Response time", "Time management",
                val, String.format(Locale.ROOT, "~%.0fs per item", perItemAllowed), flagged, reason, false, false));
    }

    private void computeMeasureA4(List<AttemptEvent> events, Map<String, BehaviorMeasure> out) {
        long changes = events.stream().filter(e -> "answer_change".equalsIgnoreCase(e.getKind())).count();
        int wrongToRight = 0;
        int rightToWrong = 0;
        for (AttemptEvent ev : events) {
            if ("answer_change".equalsIgnoreCase(ev.getKind())) {
                String val = ev.getValue() != null ? ev.getValue().toLowerCase(Locale.ROOT) : "";
                if (val.contains("wrong->right")) {
                    wrongToRight++;
                } else if (val.contains("right->wrong")) {
                    rightToWrong++;
                }
            }
        }
        boolean flagged = rightToWrong > wrongToRight;
        String reason = flagged ? "Detrimental answer revisions: right->wrong exceeds wrong->right" : "";
        String val = (wrongToRight > 0 || rightToWrong > 0)
                ? String.format(Locale.ROOT, "%d revision(s) [wrong->right: %d, right->wrong: %d]", changes, wrongToRight, rightToWrong)
                : String.format(Locale.ROOT, "%d answer revision(s) logged", changes);
        out.put("A4", new BehaviorMeasure("A4", "Answer changes", "Answering behaviour",
                val, "wrong->right >= right->wrong", flagged, reason, wrongToRight > rightToWrong, false));
    }

    // A5: >= 5 rapid items (< 25% of Spec §6 timing) WITH accuracy near chance (<= 35%)
    private void computeMeasureA5(List<AttemptItem> items, Map<String, BehaviorMeasure> out) {
        int rapidCount = 0;
        int rapidCorrect = 0;
        for (AttemptItem item : items) {
            double rapidCutoff = 0.25 * TestService.timingSecondsForType(item.getQtype());
            if (item.getTimeSpentSeconds() > 0 && item.getTimeSpentSeconds() < rapidCutoff) {
                rapidCount++;
                if (Boolean.TRUE.equals(item.getIsCorrect())) rapidCorrect++;
            }
        }
        double rapidAccuracy = rapidCount > 0 ? (double) rapidCorrect / rapidCount : 1.0;
        boolean flagged = rapidCount >= 5 && rapidAccuracy <= 0.35;
        String reason = flagged ? String.format(Locale.ROOT,
                "%d items answered in < 25%% Spec §6 time with near-chance accuracy (%.0f%%)", rapidCount, rapidAccuracy * 100) : "";
        String val = String.format(Locale.ROOT, "%d rapid item(s) (<25%% time, %d correct / %.0f%% accuracy)",
                rapidCount, rapidCorrect, rapidCount > 0 ? rapidAccuracy * 100 : 0.0);
        out.put("A5", new BehaviorMeasure("A5", "Random guessing", "Answering behaviour",
                val, "< 5 rapid chance-accuracy responses", flagged, reason, false, true));
    }

    private void computeMeasureB1(Attempt attempt, List<AttemptItem> items, PeerStats peerStats, Map<String, BehaviorMeasure> out) {
        double acc = attempt.getPercent() != null ? attempt.getPercent().doubleValue() : 0.0;
        double perItemAllowed = items.isEmpty() ? 60.0
                : items.stream().mapToInt(i -> TestService.timingSecondsForType(i.getQtype())).average().orElse(60.0);
        List<Integer> times = items.stream().map(AttemptItem::getTimeSpentSeconds).sorted().toList();
        double median = times.isEmpty() ? 0.0 : times.get(times.size() / 2);

        boolean fast = median < (0.50 * perItemAllowed);
        boolean flagged = fast && acc < 40.0;
        String reason = flagged ? String.format(Locale.ROOT, "Fast pace (%.0fs) with low accuracy (%.0f%%)", median, acc) : "";
        String val = String.format(Locale.ROOT, "%.0f%% accuracy at %.0fs/item speed", acc, median);
        String benchmark = peerStats.peerCount > 0
                ? String.format(Locale.ROOT, "Role-family peer avg (N=%d): %.0f%% accuracy, %.0fs/item",
                        peerStats.peerCount, peerStats.avgAccuracyPct, peerStats.avgItemSec)
                : "Role-family peers: balanced speed >= 40% accuracy";
        out.put("B1", new BehaviorMeasure("B1", "Accuracy vs speed", "Time management",
                val, benchmark, flagged, reason, acc >= peerStats.avgAccuracyPct && acc >= 60.0, false));
    }

    private void computeMeasureB2(Attempt attempt, List<Attempt> history, Map<String, BehaviorMeasure> out) {
        Attempt prev = null;
        for (Attempt h : history) {
            if (!Objects.equals(h.getId(), attempt.getId()) && Attempt.STATUS_SCORED.equalsIgnoreCase(h.getStatus())
                    && !AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(h.getKind())
                    && h.getStartedAt() != null && attempt.getStartedAt() != null
                    && h.getStartedAt().isBefore(attempt.getStartedAt())) {
                prev = h;
                break;
            }
        }
        if (prev != null && prev.getPercent() != null && attempt.getPercent() != null) {
            double delta = attempt.getPercent().doubleValue() - prev.getPercent().doubleValue();
            boolean flagged = delta <= -15.0;
            String reason = flagged ? String.format(Locale.ROOT, "Performance drop of %.1f points vs previous cycle", Math.abs(delta)) : "";
            String val = String.format(Locale.ROOT, "%+.1f points vs %s (%.0f%% -> %.0f%%)",
                    delta, prev.getKind() != null ? prev.getKind() : "T", prev.getPercent().doubleValue(), attempt.getPercent().doubleValue());
            out.put("B2", new BehaviorMeasure("B2", "Consistency across cycles", "Consistency",
                    val, "Drop < 15 points", flagged, reason, delta >= 5.0, false));
        } else {
            out.put("B2", new BehaviorMeasure("B2", "Consistency across cycles", "Consistency",
                    "Baseline cycle established", "Stable across cycles", false, "", false, false));
        }
    }

    private void computeMeasureB3(List<AttemptEvent> events, Attempt attempt, Map<String, BehaviorMeasure> out) {
        List<AttemptEvent> enters = events.stream().filter(e -> "item_enter".equalsIgnoreCase(e.getKind())).toList();
        int moves = 0, jumps = 0, lastPos = -1;
        for (AttemptEvent ev : enters) {
            try {
                int pos = Integer.parseInt(ev.getValue().trim());
                if (lastPos != -1) {
                    moves++;
                    if (pos != lastPos + 1) jumps++;
                }
                lastPos = pos;
            } catch (Exception ignored) {}
        }
        double jumpShare = moves > 0 ? (double) jumps / moves : 0.0;
        double acc = attempt.getPercent() != null ? attempt.getPercent().doubleValue() : 0.0;
        boolean flagged = jumpShare > 0.50 && acc < 50.0;
        String reason = flagged ? String.format(Locale.ROOT, "%.0f%% non-sequential jumps with < 50%% accuracy", jumpShare * 100) : "";
        String val = String.format(Locale.ROOT, "%.0f%% jumps (%d/%d transitions)", jumpShare * 100, jumps, moves);
        out.put("B3", new BehaviorMeasure("B3", "Navigation pattern", "Answering behaviour",
                val, "< 50% jumps", flagged, reason, false, false));
    }

    private void computeMeasureC1(Attempt attempt, List<AttemptEvent> events, Map<String, BehaviorMeasure> out) {
        boolean opened = events.stream().anyMatch(e -> "solution_open".equalsIgnoreCase(e.getKind()));
        boolean overdue = !opened && attempt.getSubmittedAt() != null
                && Duration.between(attempt.getSubmittedAt(), LocalDateTime.now()).toDays() > 7;
        String reason = overdue ? "Review screen not opened within 7 days of completion" : "";
        String val = opened ? "Solutions reviewed after test" : (overdue ? "Not opened (> 7 days elapsed)" : "Pending review (within 7-day window)");
        out.put("C1", new BehaviorMeasure("C1", "Solution viewing", "Solution engagement",
                val, "Opened within 7 days", overdue, reason, opened, false));
    }

    private void computeMeasureC2(List<AttemptEvent> events, Map<String, BehaviorMeasure> out) {
        List<AttemptEvent> views = events.stream().filter(e -> "solution_item_view".equalsIgnoreCase(e.getKind())).toList();
        double totalSec = 0;
        int count = 0;
        for (AttemptEvent ev : views) {
            try {
                totalSec += Double.parseDouble(ev.getValue().trim());
                count++;
            } catch (Exception ignored) {}
        }
        double avg = count > 0 ? totalSec / count : 0.0;
        boolean flagged = count > 0 && avg < 5.0;
        String reason = flagged ? String.format(Locale.ROOT, "Average solution viewing time (%.1fs) is < 5s threshold", avg) : "";
        String val = count > 0 ? String.format(Locale.ROOT, "%.1fs average per solution (%d viewed)", avg, count) : "Not recorded yet";
        out.put("C2", new BehaviorMeasure("C2", "Solution reading time", "Solution engagement",
                val, "> 5s dwell per solution", flagged, reason, count > 0 && avg >= 15.0, false));
    }

    private void computeMeasureC3(List<AttemptItem> items, List<AttemptEvent> events, Map<String, BehaviorMeasure> out) {
        Set<Long> viewedQIds = events.stream()
                .filter(e -> "solution_item_view".equalsIgnoreCase(e.getKind()) && e.getItemId() != null)
                .map(AttemptEvent::getItemId)
                .collect(Collectors.toSet());
        long wrongCount = items.stream().filter(i -> Boolean.FALSE.equals(i.getIsCorrect())).count();
        long viewedCount = viewedQIds.isEmpty()
                ? events.stream().filter(e -> "solution_item_view".equalsIgnoreCase(e.getKind())).count()
                : viewedQIds.size();
        double allShare = items.isEmpty() ? 1.0 : (double) Math.min(viewedCount, items.size()) / items.size();
        String val = String.format(Locale.ROOT, "%.0f%% coverage (%d distinct items reviewed, %d wrong items)",
                allShare * 100, Math.min(viewedCount, items.size()), wrongCount);
        out.put("C3", new BehaviorMeasure("C3", "Solution coverage", "Solution engagement",
                val, "Descriptive", false, "", allShare > 0.70, false));
    }

    // C4: Share of SPECIFIC wrong items whose solutions were viewed
    private void computeMeasureC4(List<AttemptItem> items, List<AttemptEvent> events, Map<String, BehaviorMeasure> out) {
        Set<Long> wrongQuestionIds = items.stream()
                .filter(i -> Boolean.FALSE.equals(i.getIsCorrect()) && i.getQuestionId() != null)
                .map(AttemptItem::getQuestionId)
                .collect(Collectors.toSet());
        if (wrongQuestionIds.isEmpty()) {
            out.put("C4", new BehaviorMeasure("C4", "Answer vs solution review", "Solution engagement",
                    "100% correct — no wrong items to review", ">= 50% wrong items viewed", false, "", true, false));
            return;
        }
        Set<Long> viewedQuestionIds = events.stream()
                .filter(e -> "solution_item_view".equalsIgnoreCase(e.getKind()) && e.getItemId() != null)
                .map(AttemptEvent::getItemId)
                .collect(Collectors.toSet());
        long wrongViewed = wrongQuestionIds.stream().filter(viewedQuestionIds::contains).count();
        double wrongShare = (double) wrongViewed / wrongQuestionIds.size();
        boolean solutionOpened = events.stream().anyMatch(e -> "solution_open".equalsIgnoreCase(e.getKind()));
        boolean flagged = wrongShare < 0.50 && solutionOpened;
        String reason = flagged ? String.format(Locale.ROOT, "Only %.0f%% of wrong items reviewed (< 50%% threshold)", wrongShare * 100) : "";
        String val = String.format(Locale.ROOT, "%.0f%% of incorrect items reviewed (%d/%d)", wrongShare * 100, wrongViewed, wrongQuestionIds.size());
        out.put("C4", new BehaviorMeasure("C4", "Answer vs solution review", "Solution engagement",
                val, ">= 50% wrong items viewed", flagged, reason, wrongShare >= 0.80, false));
    }

    // D1: Same-competency score delta in next assessment
    private void computeMeasureD1(Attempt attempt, List<AttemptItem> items, List<Attempt> history, Map<String, BehaviorMeasure> out) {
        Attempt next = history.stream()
                .filter(h -> !Objects.equals(h.getId(), attempt.getId())
                        && !AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(h.getKind())
                        && Attempt.STATUS_SCORED.equalsIgnoreCase(h.getStatus())
                        && h.getStartedAt() != null && attempt.getSubmittedAt() != null
                        && h.getStartedAt().isAfter(attempt.getSubmittedAt()))
                .min(Comparator.comparing(Attempt::getStartedAt))
                .orElse(null);

        if (next != null) {
            List<AttemptItem> nextItems = attemptItemRepository.findByAttemptIdOrderByPositionAsc(next.getId());
            Map<String, Double> curCompAcc = compAccuracyMap(items);
            Map<String, Double> nextCompAcc = compAccuracyMap(nextItems);
            List<Double> deltas = new ArrayList<>();
            for (String comp : curCompAcc.keySet()) {
                if (nextCompAcc.containsKey(comp)) {
                    deltas.add((nextCompAcc.get(comp) - curCompAcc.get(comp)) * 100.0);
                }
            }
            if (!deltas.isEmpty()) {
                double avgDelta = deltas.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
                String val = String.format(Locale.ROOT, "%+.1f pts average change across %d shared competencies", avgDelta, deltas.size());
                out.put("D1", new BehaviorMeasure("D1", "Post-solution improvement", "Learning behaviour",
                        val, "Descriptive (same-competency gain)", false, "", avgDelta > 0, false));
                return;
            }
        }
        out.put("D1", new BehaviorMeasure("D1", "Post-solution improvement", "Learning behaviour",
                "Awaiting subsequent same-competency assessment", "Descriptive (+ gain)", false, "", false, false));
    }

    // D2: Same misconception chosen again on a safety-critical competency across attempts
    private void computeMeasureD2(Attempt attempt, List<AttemptItem> items, List<Attempt> history, Map<String, BehaviorMeasure> out) {
        Set<String> safetyCompetencies = competencyRepository.findAll().stream()
                .filter(Competency::isSafetyCritical)
                .map(Competency::getCode)
                .collect(Collectors.toSet());

        Map<String, Set<String>> priorMisconceptions = new HashMap<>();
        for (Attempt h : history) {
            if (Objects.equals(h.getId(), attempt.getId()) || AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(h.getKind())) continue;
            if (h.getStartedAt() != null && attempt.getStartedAt() != null && !h.getStartedAt().isBefore(attempt.getStartedAt())) continue;
            for (AttemptItem pastItem : attemptItemRepository.findByAttemptIdOrderByPositionAsc(h.getId())) {
                if (Boolean.FALSE.equals(pastItem.getIsCorrect()) && pastItem.getSelectedOptions() != null) {
                    extractChosenMisconceptions(pastItem).forEach(m ->
                            priorMisconceptions.computeIfAbsent(pastItem.getCompetencyCode(), k -> new HashSet<>()).add(m));
                }
            }
        }

        boolean safetyRepeat = false;
        String repeatedLabel = "";
        for (AttemptItem item : items) {
            if (Boolean.FALSE.equals(item.getIsCorrect()) && safetyCompetencies.contains(item.getCompetencyCode())) {
                Set<String> pastForComp = priorMisconceptions.getOrDefault(item.getCompetencyCode(), Set.of());
                for (String misc : extractChosenMisconceptions(item)) {
                    if (pastForComp.contains(misc)) {
                        safetyRepeat = true;
                        repeatedLabel = item.getCompetencyCode() + ": " + misc;
                        break;
                    }
                }
            }
            if (safetyRepeat) break;
        }

        String reason = safetyRepeat ? "Repeated safety misconception (" + repeatedLabel + ")" : "";
        String val = safetyRepeat ? "Repeated misconception in safety competency (" + repeatedLabel + ")"
                : "No repeated safety-critical misconceptions";
        out.put("D2", new BehaviorMeasure("D2", "Repeated mistakes", "Learning behaviour",
                val, "0 repeats on safety competencies", safetyRepeat, reason, !safetyRepeat, false));
    }

    private void computeMeasureD3(Attempt attempt, List<AttemptEvent> events, Map<String, BehaviorMeasure> out) {
        boolean highScorer = attempt.getPercent() != null && attempt.getPercent().doubleValue() >= 70.0;
        boolean viewedSolutions = events.stream().anyMatch(e -> "solution_open".equalsIgnoreCase(e.getKind()));
        boolean positive = highScorer && viewedSolutions;
        String val = positive ? "Active interest: reviewed rationale despite scoring >= 70%" : "Constructive review pattern";
        out.put("D3", new BehaviorMeasure("D3", "Learning interest", "Learning behaviour",
                val, "Positive developmental signal", false, "", positive, false));
    }

    // D4: Accuracy on NEW unseen items of same competency & level in subsequent attempts after review
    private void computeMeasureD4(Attempt attempt, List<AttemptItem> items, List<AttemptEvent> events,
                                  List<Attempt> history, Map<String, BehaviorMeasure> out) {
        Set<Long> currentQIds = items.stream().map(AttemptItem::getQuestionId).collect(Collectors.toSet());
        Set<String> currentComps = items.stream().map(AttemptItem::getCompetencyCode).collect(Collectors.toSet());
        Attempt next = history.stream()
                .filter(h -> !Objects.equals(h.getId(), attempt.getId())
                        && !AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(h.getKind())
                        && Attempt.STATUS_SCORED.equalsIgnoreCase(h.getStatus())
                        && h.getStartedAt() != null && attempt.getSubmittedAt() != null
                        && h.getStartedAt().isAfter(attempt.getSubmittedAt()))
                .min(Comparator.comparing(Attempt::getStartedAt))
                .orElse(null);

        if (next != null) {
            List<AttemptItem> nextItems = attemptItemRepository.findByAttemptIdOrderByPositionAsc(next.getId());
            int newTotal = 0, newCorrect = 0;
            for (AttemptItem ni : nextItems) {
                if (currentComps.contains(ni.getCompetencyCode()) && !currentQIds.contains(ni.getQuestionId())) {
                    newTotal++;
                    if (Boolean.TRUE.equals(ni.getIsCorrect())) newCorrect++;
                }
            }
            if (newTotal > 0) {
                double acc = (100.0 * newCorrect) / newTotal;
                String val = String.format(Locale.ROOT, "%.0f%% accuracy on %d unseen same-competency items post-review", acc, newTotal);
                out.put("D4", new BehaviorMeasure("D4", "Conceptual learning", "Learning behaviour",
                        val, "Descriptive (new-item transfer)", false, "", acc >= 70.0, false));
                return;
            }
        }
        out.put("D4", new BehaviorMeasure("D4", "Conceptual learning", "Learning behaviour",
                "Awaiting new unseen items after review", "Descriptive (new-item transfer)", false, "", false, false));
    }

    // E1: Tab switches + inactivity_alert + ProctorEvent (fullscreen_exit, copy, paste)
    private void computeMeasureE1(Attempt attempt, AssessmentTest test, List<AttemptEvent> events,
                                  List<ProctorEvent> proctorEvents, Map<String, BehaviorMeasure> out) {
        int switches = attempt.getTabSwitches();
        int maxAllowed = (test != null && test.getMaxTabSwitches() > 0) ? test.getMaxTabSwitches() : 3;
        long longInactivity = events.stream().filter(e -> "inactivity_alert".equalsIgnoreCase(e.getKind())).count();
        long fsExits = proctorEvents.stream().filter(e -> ProctorEvent.KIND_FULLSCREEN_EXIT.equalsIgnoreCase(e.getKind())).count();
        long copyPaste = proctorEvents.stream().filter(e ->
                ProctorEvent.KIND_COPY.equalsIgnoreCase(e.getKind()) || ProctorEvent.KIND_PASTE.equalsIgnoreCase(e.getKind())).count();

        boolean flagged = switches > maxAllowed || longInactivity > 0 || fsExits > maxAllowed || copyPaste > 0;
        String reason = flagged ? String.format(Locale.ROOT,
                "%d tab switch(es) exceeds limit %d (fsExits=%d, copyPaste=%d, inactivity=%d)", switches, maxAllowed, fsExits, copyPaste, longInactivity) : "";
        String val = String.format(Locale.ROOT, "%d tab switch(es) (limit %d), %d fullscreen exits, %d copy/paste, %d inactivity >3m",
                switches, maxAllowed, fsExits, copyPaste, longInactivity);
        out.put("E1", new BehaviorMeasure("E1", "Rule compliance", "Test-taking behaviour",
                val, "<= " + maxAllowed + " switches; 0 copy/paste/inactivity", flagged, reason, false, true));
    }

    private void computeMeasureE2(Attempt attempt, List<Attempt> history, Map<String, BehaviorMeasure> out) {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(90);
        long recentPractice = history.stream()
                .filter(h -> AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(h.getKind())
                        && h.getStartedAt() != null && h.getStartedAt().isAfter(cutoff))
                .count();
        double perMonth = Math.round((recentPractice / 3.0) * 10.0) / 10.0;
        long assignedTotal = history.stream().filter(h -> !AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(h.getKind())).count();
        long onTime = history.stream()
                .filter(h -> !AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(h.getKind())
                        && h.getSubmittedAt() != null && h.getDeadlineAt() != null
                        && !h.getSubmittedAt().isAfter(h.getDeadlineAt()))
                .count();
        boolean flagged = recentPractice == 0 && history.size() > 1;
        String reason = flagged ? "No practice tests taken in last 90 days" : "";
        String val = String.format(Locale.ROOT, "%.1f practice/month (%d in 90d); %d/%d assigned on time",
                perMonth, recentPractice, onTime, assignedTotal);
        out.put("E2", new BehaviorMeasure("E2", "Regularity of practice", "Consistency",
                val, ">= 1 practice test per quarter", flagged, reason, recentPractice >= 2, false));
    }

    private void computeMeasureE3(Attempt attempt, List<Attempt> history, List<AttemptEvent> events, Map<String, BehaviorMeasure> out) {
        boolean practiceWithin7Days = events.stream().anyMatch(e -> "practice_start".equalsIgnoreCase(e.getKind()));
        if (!practiceWithin7Days && attempt.getSubmittedAt() != null) {
            LocalDateTime window = attempt.getSubmittedAt().plusDays(7);
            practiceWithin7Days = history.stream().anyMatch(h -> AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(h.getKind())
                    && h.getStartedAt() != null && h.getStartedAt().isAfter(attempt.getSubmittedAt())
                    && h.getStartedAt().isBefore(window));
        }
        String val = practiceWithin7Days ? "Proactive self-learning: practiced within 7 days of review" : "Standard practice schedule";
        out.put("E3", new BehaviorMeasure("E3", "Self-learning initiative", "Learning behaviour",
                val, "Positive developmental signal", false, "", practiceWithin7Days, false));
    }

    private void computeMeasureE4(List<Attempt> history, Map<String, BehaviorMeasure> out) {
        List<Attempt> scored = history.stream()
                .filter(h -> Attempt.STATUS_SCORED.equalsIgnoreCase(h.getStatus())
                        && !AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(h.getKind())
                        && h.getPercent() != null && h.getStartedAt() != null)
                .sorted(Comparator.comparing(Attempt::getStartedAt))
                .toList();
        boolean declining = false;
        if (scored.size() >= 3) {
            int n = scored.size();
            double p1 = scored.get(n - 3).getPercent().doubleValue();
            double p2 = scored.get(n - 2).getPercent().doubleValue();
            double p3 = scored.get(n - 1).getPercent().doubleValue();
            if (p3 < p2 && p2 < p1) declining = true;
        }
        String reason = declining ? "Declining score slope across last 3 assessment cycles" : "";
        String val = declining ? "Negative slope over 3 cycles (downward trend)" : "Stable or positive improvement trajectory";
        out.put("E4", new BehaviorMeasure("E4", "Improvement trend", "Consistency",
                val, "Non-negative score trajectory", declining, reason, !declining && scored.size() >= 2, false));
    }

    private Set<String> extractChosenMisconceptions(AttemptItem item) {
        Set<String> out = new HashSet<>();
        if (item.getSelectedOptions() == null || item.getSelectedOptions().isBlank()) return out;
        for (String tok : item.getSelectedOptions().split(",")) {
            try {
                Long optId = Long.parseLong(tok.trim());
                QuestionOption opt = optionRepository.findById(optId).orElse(null);
                if (opt != null && !opt.isCorrect() && opt.getMisconception() != null && !opt.getMisconception().isBlank()) {
                    out.add(opt.getMisconception().trim().toLowerCase(Locale.ROOT));
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    private Map<String, Double> compAccuracyMap(List<AttemptItem> items) {
        Map<String, List<Double>> grouped = new HashMap<>();
        for (AttemptItem it : items) {
            if (it.getCompetencyCode() == null) continue;
            double score = Boolean.TRUE.equals(it.getIsCorrect()) ? 1.0
                    : (it.getAwardedScore() != null && it.getMarks() != null && it.getMarks().doubleValue() > 0
                        ? it.getAwardedScore().doubleValue() / it.getMarks().doubleValue() : 0.0);
            grouped.computeIfAbsent(it.getCompetencyCode(), k -> new ArrayList<>()).add(score);
        }
        Map<String, Double> res = new HashMap<>();
        grouped.forEach((k, v) -> res.put(k, v.stream().mapToDouble(Double::doubleValue).average().orElse(0.0)));
        return res;
    }

    private PeerStats computeRoleFamilyPeerStats(Attempt attempt) {
        if (employeeRepository == null || attempt.getEmployeeId() == null) {
            return new PeerStats(0, 65.0, 50.0);
        }
        Employee emp = employeeRepository.findById(attempt.getEmployeeId()).orElse(null);
        if (emp == null || emp.getRoleFamilyCode() == null || emp.getRoleFamilyCode().isBlank()) {
            return new PeerStats(0, 65.0, 50.0);
        }
        Set<Long> peerEmpIds = employeeRepository.findByActiveTrueAndAssesseeTrue().stream()
                .filter(e -> emp.getRoleFamilyCode().equalsIgnoreCase(e.getRoleFamilyCode())
                        && !Objects.equals(e.getId(), emp.getId()))
                .map(Employee::getId)
                .collect(Collectors.toSet());
        if (peerEmpIds.isEmpty()) {
            return new PeerStats(0, 65.0, 50.0);
        }
        List<Attempt> peerAttempts = attemptRepository.findAll().stream()
                .filter(a -> peerEmpIds.contains(a.getEmployeeId())
                        && Attempt.STATUS_SCORED.equalsIgnoreCase(a.getStatus())
                        && !AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(a.getKind())
                        && a.getPercent() != null)
                .toList();
        if (peerAttempts.isEmpty()) {
            return new PeerStats(0, 65.0, 50.0);
        }
        double avgAcc = peerAttempts.stream().mapToDouble(a -> a.getPercent().doubleValue()).average().orElse(65.0);
        double avgSec = peerAttempts.stream()
                .flatMap(a -> attemptItemRepository.findByAttemptIdOrderByPositionAsc(a.getId()).stream())
                .mapToInt(AttemptItem::getTimeSpentSeconds)
                .filter(s -> s > 0)
                .average().orElse(50.0);
        return new PeerStats(peerAttempts.size(), avgAcc, avgSec);
    }

    private record PeerStats(int peerCount, double avgAccuracyPct, double avgItemSec) {}
}
