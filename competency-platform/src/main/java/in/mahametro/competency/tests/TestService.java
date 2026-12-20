package in.mahametro.competency.tests;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Business logic for tests, scheduling, eligibility, and state transitions. */
@Service
public class TestService {

    private final AssessmentTestRepository testRepository;
    private final AuditService audit;
    private BlueprintRuleRepository blueprintRuleRepository;
    private QuestionRepository questionRepository;
    private int minVariantsPerTopic = 3;
    private boolean enforceVariantDepth = true;

    private TestPaperService paperService;
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired(required = false)
    public void setPaperSupport(TestPaperService paperService, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.paperService = paperService;
        this.jdbc = jdbc;
    }

    public TestService(AssessmentTestRepository testRepository, AuditService audit) {
        this.testRepository = testRepository;
        this.audit = audit;
    }

    @Autowired(required = false)
    public void setDurationDependencies(BlueprintRuleRepository blueprintRuleRepository,
                                        QuestionRepository questionRepository) {
        this.blueprintRuleRepository = blueprintRuleRepository;
        this.questionRepository = questionRepository;
    }

    @Autowired(required = false)
    public void setVariantDepthRules(
            @org.springframework.beans.factory.annotation.Value("${app.paper.min-variants-per-topic:3}") int minVariantsPerTopic,
            @org.springframework.beans.factory.annotation.Value("${app.paper.enforce-variant-depth:true}") boolean enforceVariantDepth) {
        this.minVariantsPerTopic = Math.max(1, minVariantsPerTopic);
        this.enforceVariantDepth = enforceVariantDepth;
    }

    /**
     * Lists the competencies that do not yet have enough different wordings for an official test.
     * Each question a candidate sees comes from a "topic family" (questions with the same topic number).
     * A family only counts when it has at least {@code minVariantsPerTopic} approved exam versions, so
     * two candidates sitting side by side are unlikely to get the same wording.
     * Returns an empty list when the test is ready (or is a practice test, which has no such rule).
     */
    public List<String> variantDepthShortfalls(AssessmentTest test) {
        List<String> problems = new ArrayList<>();
        if (test == null || test.isPractice() || questionRepository == null) return problems;

        java.util.Map<String, Integer> needed = new java.util.LinkedHashMap<>();
        if (test.getBlueprintId() != null && blueprintRuleRepository != null) {
            for (BlueprintRule r : blueprintRuleRepository.findByBlueprintId(test.getBlueprintId())) {
                needed.merge(r.getCompetencyCode(), Math.max(1, r.getItemCount()), Integer::sum);
            }
        }
        List<Question> approved = questionRepository.findByStatus(Question.APPROVED).stream()
                .filter(in.mahametro.competency.questions.QuestionSeal::isExamPool)
                .toList();
        if (needed.isEmpty()) {
            for (Question q : approved) {
                needed.putIfAbsent(q.getCompetencyCode(), Math.max(1, test.getItemsPerCompetency()));
            }
        }
        for (java.util.Map.Entry<String, Integer> e : needed.entrySet()) {
            java.util.Map<String, Integer> variantsPerTopic = new java.util.HashMap<>();
            for (Question q : approved) {
                if (!e.getKey().equals(q.getCompetencyCode())) continue;
                if (q.getTopicNo() == null || q.getTopicNo().isBlank()) continue; // a lone item has no variants
                variantsPerTopic.merge(q.getTopicNo().trim(), 1, Integer::sum);
            }
            long deepFamilies = variantsPerTopic.values().stream().filter(n -> n >= minVariantsPerTopic).count();
            if (deepFamilies < e.getValue()) {
                problems.add(e.getKey() + ": needs " + e.getValue() + " topic(s) with at least " + minVariantsPerTopic
                        + " approved exam versions each, has " + deepFamilies);
            }
        }
        if (needed.isEmpty()) {
            problems.add("There are no approved exam questions yet.");
        }
        return problems;
    }

    /**
     * Spec §6 per-item duration calculation: sum(item seconds) * 1.2 rounded up to nearest 5 minutes.
     */
    public int computeRecommendedDurationMinutes(AssessmentTest test) {
        if (test == null) return 60;
        if (test.isPractice()) return 30;

        int totalSeconds = 0;
        if (blueprintRuleRepository != null && questionRepository != null && test.getBlueprintId() != null) {
            List<BlueprintRule> rules = blueprintRuleRepository.findByBlueprintId(test.getBlueprintId());
            Set<String> countedPassages = new HashSet<>();
            for (BlueprintRule r : rules) {
                List<Question> pool = questionRepository.findByCompetencyCodeAndStatus(r.getCompetencyCode(), Question.APPROVED);
                int count = Math.max(1, r.getItemCount());
                for (int i = 0; i < count; i++) {
                    String qtype = pool.isEmpty() ? "single" : pool.get(i % pool.size()).getQtype();
                    if (!pool.isEmpty()) {
                        Question q = pool.get(i % pool.size());
                        if (q.getPassageId() != null && !q.getPassageId().isBlank() && countedPassages.add(q.getPassageId())) {
                            totalSeconds += 60; // 60s reading bonus per distinct passage
                        }
                    }
                    int own = pool.isEmpty() ? 0 : pool.get(i % pool.size()).getTimeSeconds();
                    totalSeconds += own > 0 ? own : timingSecondsForType(qtype);   // the question's own time (grows if unanswered)
                }
            }
        }
        if (totalSeconds == 0) {
            int approxItems = Math.max(1, Math.min(test.getMaxItems(), test.getItemsPerCompetency() * 8));
            totalSeconds = approxItems * 60;
        }
        int minutes = (int) Math.ceil((totalSeconds * 1.2) / 60.0);
        int ceil5 = ((minutes + 4) / 5) * 5;
        return Math.max(5, Math.min(360, ceil5));
    }

    public static int timingSecondsForType(String qtype) {
        if (qtype == null) return 60;
        return switch (qtype.trim().toLowerCase(Locale.ROOT)) {
            case "truefalse", "fill_blank" -> 45;
            case "single", "multi", "match" -> 60;
            case "sjt", "sequence" -> 90;
            case "numeric" -> 120;
            case "short_text", "audio_response" -> 180;
            default -> 60;
        };
    }

    @Transactional
    public AssessmentTest createTest(AssessmentTest test, Employee creator) {
        if (test.getCode() == null || test.getCode().isBlank()) {
            throw new IllegalArgumentException("Test code is required.");
        }
        if (testRepository.existsByCode(test.getCode().trim().toUpperCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Test code " + test.getCode() + " already exists.");
        }
        test.setCode(test.getCode().trim().toUpperCase(Locale.ROOT));
        test.setTitleEn(test.getTitleEn().trim());
        test.setStatus(AssessmentTest.STATUS_DRAFT);
        test.setCreatedBy(creator.getEmpId());
        AssessmentTest saved = testRepository.save(test);
        audit.record(creator.getEmpId(), "test_created", "test", saved.getId().toString(), saved.getCode());
        return saved;
    }

    @Transactional
    public AssessmentTest publishTest(Long testId, Employee actor) {
        AssessmentTest test = testRepository.findById(testId)
                .orElseThrow(() -> new IllegalArgumentException("Test not found: " + testId));
        if (paperService != null && paperService.hasPaper(test.getId())) {
            List<String> problems = paperService.paperProblems(test.getId());
            if (!problems.isEmpty()) {
                throw new IllegalStateException("This test cannot be published yet. " + String.join(" ", problems));
            }
            test.setStatus(AssessmentTest.STATUS_PUBLISHED);
            AssessmentTest saved = testRepository.save(test);
            audit.record(actor.getEmpId(), "test_published", "test", saved.getId().toString(), saved.getCode() + " (fixed paper)");
            return saved;
        }
        List<String> shortfalls = variantDepthShortfalls(test);
        if (!shortfalls.isEmpty()) {
            audit.record(actor.getEmpId(), enforceVariantDepth ? "test_publish_blocked_variant_depth" : "test_published_with_thin_bank",
                    "test", test.getId().toString(), String.join("; ", shortfalls.subList(0, Math.min(5, shortfalls.size()))));
            if (enforceVariantDepth) {
                throw new IllegalStateException("This test cannot be published yet because the question bank is too thin. "
                        + String.join("; ", shortfalls.subList(0, Math.min(5, shortfalls.size())))
                        + (shortfalls.size() > 5 ? "; and " + (shortfalls.size() - 5) + " more." : "."));
            }
        }
        test.setStatus(AssessmentTest.STATUS_PUBLISHED);
        AssessmentTest saved = testRepository.save(test);
        audit.record(actor.getEmpId(), "test_published", "test", saved.getId().toString(), saved.getCode());
        return saved;
    }

    @Transactional
    public AssessmentTest closeTest(Long testId, Employee actor) {
        AssessmentTest test = testRepository.findById(testId)
                .orElseThrow(() -> new IllegalArgumentException("Test not found: " + testId));
        test.setStatus(AssessmentTest.STATUS_CLOSED);
        AssessmentTest saved = testRepository.save(test);
        audit.record(actor.getEmpId(), "test_closed", "test", saved.getId().toString(), saved.getCode());
        return saved;
    }

    /** Determines whether a candidate is eligible to take a test right now. */
    public boolean isEligible(AssessmentTest test, Employee employee) {
        if (test == null || employee == null || !employee.isActive() || !employee.isAssessee() || employee.isSystemAdmin()) {
            return false;
        }
        if (!AssessmentTest.STATUS_PUBLISHED.equalsIgnoreCase(test.getStatus())) {
            return false;
        }

        LocalDateTime now = LocalDateTime.now();
        if (test.getStartAt() != null && now.isBefore(test.getStartAt())) {
            return false;
        }
        if (test.getEndAt() != null && now.isAfter(test.getEndAt())) {
            return false;
        }
        return isTargeted(test, employee);
    }

    /** True if the test is aimed at this person (by everyone, role family, grade, department or ID), ignoring dates. */
    public boolean isTargeted(AssessmentTest test, Employee employee) {
        String targetType = test.getTargetType() == null ? AssessmentTest.TARGET_ALL : test.getTargetType();
        String targetValue = test.getTargetValue() == null ? "" : test.getTargetValue().trim();

        if (test.getRetestOfTestId() != null && !failedEarlierTest(test.getRetestOfTestId(), employee)) {
            return false;   // a retest is only for people who sat the earlier test and did not pass it
        }
        if (AssessmentTest.TARGET_ORG.equalsIgnoreCase(targetType)) {
            List<String> depts = TestPaperService.split(test.getTargetDepartments());
            List<String> levels = TestPaperService.split(test.getTargetLevels());
            if (!depts.isEmpty() && (employee.getDepartment() == null
                    || depts.stream().noneMatch(d -> d.equalsIgnoreCase(employee.getDepartment().trim())))) {
                return false;
            }
            if (!levels.isEmpty() && paperService != null && employee.getId() != null) {
                return levels.contains(paperService.levelOf(employee.getId(), employee.getEmpId()));
            }
            return true;
        }
        if (AssessmentTest.TARGET_ALL.equalsIgnoreCase(targetType)) {
            return true;
        }

        List<String> values = Arrays.stream(targetValue.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toUpperCase(Locale.ROOT))
                .toList();

        if (values.isEmpty()) {
            return true;
        }

        return switch (targetType.toUpperCase(Locale.ROOT)) {
            case AssessmentTest.TARGET_ROLE_FAMILY ->
                    employee.getRoleFamilyCode() != null && values.contains(employee.getRoleFamilyCode().toUpperCase(Locale.ROOT));
            case AssessmentTest.TARGET_GRADE ->
                    employee.getGradeCode() != null && values.contains(employee.getGradeCode().toUpperCase(Locale.ROOT));
            case AssessmentTest.TARGET_DEPARTMENT ->
                    employee.getDepartment() != null && values.contains(employee.getDepartment().toUpperCase(Locale.ROOT));
            case AssessmentTest.TARGET_EMPLOYEE ->
                    employee.getEmpId() != null && values.contains(employee.getEmpId().toUpperCase(Locale.ROOT));
            default -> false;
        };
    }

    /** True if the person's best submitted attempt at the earlier test is below its pass mark. */
    private boolean failedEarlierTest(Long earlierTestId, Employee employee) {
        if (jdbc == null || employee == null || employee.getId() == null) return false;
        AssessmentTest earlier = testRepository.findById(earlierTestId).orElse(null);
        if (earlier == null) return false;
        java.math.BigDecimal best = jdbc.queryForObject("SELECT MAX(percent) FROM attempt WHERE test_id = ? AND employee_id = ? "
                + "AND status IN ('SUBMITTED','SCORED','FLAGGED')", java.math.BigDecimal.class, earlierTestId, employee.getId());
        return best != null && best.doubleValue() < earlier.getPassPercent();
    }

    public List<AssessmentTest> findAvailableTests(Employee employee) {
        List<AssessmentTest> published = testRepository.findByStatusOrderByCreatedAtDesc(AssessmentTest.STATUS_PUBLISHED);
        List<AssessmentTest> eligible = new ArrayList<>();
        for (AssessmentTest t : published) {
            if (isEligible(t, employee)) {
                eligible.add(t);
            }
        }
        return eligible;
    }
}
