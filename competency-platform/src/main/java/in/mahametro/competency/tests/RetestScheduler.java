package in.mahametro.competency.tests;

import in.mahametro.competency.core.AuditService;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Automatic retests. Flow: the employee takes a test; pass = done; fail = the system gives an IDP that must
 * reach 100%; the retest then opens on a fixed date for everyone: the original test's end date + 14 days.
 * <ul>
 *   <li>Made once per original test, only when its window has ended and at least one person failed.</li>
 *   <li>Same name (with "Retest"), areas, question count, filters, timing, pass mark, attempts, targeting and
 *       exam settings. Different questions where the bank has enough.</li>
 *   <li>Its window is as long as the original one (start to end), starting on day 14 after the original end.</li>
 *   <li>Only people who failed the original can see it (see {@link TestService#isTargeted}).</li>
 * </ul>
 */
@Component
public class RetestScheduler {

    private static final Logger log = LoggerFactory.getLogger(RetestScheduler.class);
    public static final int RETEST_GAP_DAYS = 14;
    /** Used when the original test had no start date to measure its window from. */
    static final Duration DEFAULT_WINDOW = Duration.ofDays(7);

    private final AssessmentTestRepository tests;
    private final TestPaperService papers;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public RetestScheduler(AssessmentTestRepository tests, TestPaperService papers, JdbcTemplate jdbc, AuditService audit) {
        this.tests = tests;
        this.papers = papers;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Scheduled(fixedDelayString = "${app.retest.sweep-ms:600000}",
            initialDelayString = "${app.retest.sweep-initial-ms:30000}")
    public void scheduled() {
        try {
            run(LocalDateTime.now());
        } catch (RuntimeException ex) {
            log.warn("Retest sweep failed: {}", ex.getMessage());
        }
    }

    /** Creates any retests that are due. Returns how many were made. */
    public int run(LocalDateTime now) {
        int made = 0;
        for (AssessmentTest t : tests.findAll()) {
            if (!needsRetest(t, now)) continue;
            try {
                createRetest(t);
                made++;
            } catch (RuntimeException ex) {
                log.warn("Could not create retest for test {}: {}", t.getId(), ex.getMessage());
            }
        }
        return made;
    }

    boolean needsRetest(AssessmentTest t, LocalDateTime now) {
        if (t.isPractice() || t.getRetestOfTestId() != null || t.getEndAt() == null || now.isBefore(t.getEndAt())) {
            return false;
        }
        String st = t.getStatus() == null ? "" : t.getStatus();
        if (!AssessmentTest.STATUS_PUBLISHED.equalsIgnoreCase(st) && !AssessmentTest.STATUS_CLOSED.equalsIgnoreCase(st)) {
            return false;
        }
        if (!tests.findByRetestOfTestId(t.getId()).isEmpty()) {
            return false;
        }
        Integer failed = jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT employee_id, MAX(percent) AS best FROM attempt "
                        + "WHERE test_id = ? AND status IN ('SUBMITTED','SCORED','FLAGGED') GROUP BY employee_id) x WHERE x.best < ?",
                Integer.class, t.getId(), t.getPassPercent());
        return failed != null && failed > 0;
    }

    /** The retest of one test, built from its settings. */
    @Transactional
    public AssessmentTest createRetest(AssessmentTest o) {
        LocalDateTime start = o.getEndAt().plusDays(RETEST_GAP_DAYS);
        Duration window = o.getStartAt() != null && o.getStartAt().isBefore(o.getEndAt())
                ? Duration.between(o.getStartAt(), o.getEndAt()) : DEFAULT_WINDOW;

        AssessmentTest r = new AssessmentTest(retestCode(o.getCode()), retestTitle(o.getTitleEn()), AssessmentTest.KIND_T1,
                o.getDurationMinutes());
        r.setTitleMr(o.getTitleMr() == null || o.getTitleMr().isBlank() ? "" : o.getTitleMr() + " (पुनर्परीक्षा)");
        r.setInstructionsEn(o.getInstructionsEn());
        r.setInstructionsMr(o.getInstructionsMr());
        r.setBlueprintId(o.getBlueprintId());
        r.setItemsPerCompetency(o.getItemsPerCompetency());
        r.setMaxItems(o.getMaxItems());
        r.setPassPercent(o.getPassPercent());
        r.setStartAt(start);
        r.setEndAt(start.plus(window));
        r.setMaxAttempts(o.getMaxAttempts());
        r.setShuffleQuestions(o.isShuffleQuestions());
        r.setShuffleOptions(o.isShuffleOptions());
        r.setShowFeedback(o.isShowFeedback());
        r.setAllowBack(o.isAllowBack());
        r.setTargetType(o.getTargetType());
        r.setTargetValue(o.getTargetValue());
        r.setTargetDepartments(o.getTargetDepartments());
        r.setTargetLevels(o.getTargetLevels());
        r.setMaxTabSwitches(o.getMaxTabSwitches());
        r.setRequireFullscreen(o.isRequireFullscreen());
        r.setRequireCamera(o.isRequireCamera());
        r.setStartPin(o.getStartPin());
        r.setAllowedNetworks(o.getAllowedNetworks());
        r.setScopeTokens(o.getScopeTokens());
        r.setQtypes(o.getQtypes());
        r.setDodFilter(o.getDodFilter());
        r.setTimeMin(o.getTimeMin());
        r.setTimeMax(o.getTimeMax());
        r.setRetestOfTestId(o.getId());
        r.setCreatedBy("system");
        r.setStatus(AssessmentTest.STATUS_PUBLISHED);
        AssessmentTest saved = tests.save(r);

        if (papers.hasPaper(o.getId())) {
            List<Long> firstPaper = papers.paperQuestionIds(o.getId());
            Set<Long> avoid = new HashSet<>(firstPaper);
            int count = firstPaper.isEmpty() ? o.getMaxItems() : firstPaper.size();
            try {
                papers.buildPaper(saved, count, ThreadLocalRandom.current().nextLong(), avoid);
            } catch (IllegalArgumentException ex) {
                log.warn("Retest {} has no fixed paper ({}); questions are drawn at start instead", saved.getId(), ex.getMessage());
            }
        }
        audit.record("system", "retest_created", "test", saved.getId().toString(),
                "Retest of " + o.getCode() + " opens " + start.toLocalDate() + " (original end + " + RETEST_GAP_DAYS + " days)");
        return saved;
    }

    static String retestTitle(String title) {
        String t = title == null ? "Test" : title.trim();
        String out = t + " - Retest";
        return out.length() > 200 ? out.substring(0, 200) : out;
    }

    private String retestCode(String code) {
        String base = code == null || code.isBlank() ? "TEST" : code.trim();
        if (base.length() > 34) base = base.substring(0, 34);
        String c = base + "-RT";
        int i = 2;
        while (tests.existsByCode(c)) c = base + "-RT" + i++;
        return c;
    }
}
