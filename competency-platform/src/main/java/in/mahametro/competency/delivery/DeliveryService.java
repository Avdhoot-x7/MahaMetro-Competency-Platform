package in.mahametro.competency.delivery;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.scoring.CompetencyScore;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import in.mahametro.competency.scoring.ModerationService;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import in.mahametro.competency.tests.TestService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handles test taking, server-side timer management, answer autosaving,
 * timeout auto-submission, and automatic scoring (Goal 3 & Goal 5).
 */
@Service
public class DeliveryService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DeliveryService.class);

    private final AssessmentTestRepository testRepository;
    private final TestService testService;
    private final AttemptRepository attemptRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final QuestionOptionRepository optionRepository;
    private final QuestionRepository questionRepository;
    private final AttemptEventRepository attemptEventRepository;
    private final CompetencyScoreRepository competencyScoreRepository;
    private final PaperAssemblyService paperAssemblyService;
    private final in.mahametro.competency.proctoring.TimingAnalysisService timingAnalysisService;
    private final in.mahametro.competency.development.PrescriptionService prescriptionService;
    private final in.mahametro.competency.reporting.ReportingService reportingService;
    private final AutosaveBufferService autosaveBufferService;
    private final AuditService audit;
    private ModerationService moderationService;
    private in.mahametro.competency.employees.EmployeeRepository employeeRepository;
    private static final java.security.SecureRandom SEED_SOURCE = new java.security.SecureRandom();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProctoringPolicy(in.mahametro.competency.proctoring.ProctoringPolicy proctoringPolicy) {
        this.proctoringPolicy = proctoringPolicy;
    }

    private in.mahametro.competency.proctoring.ProctoringPolicy proctoringPolicy;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEmployeeRepository(in.mahametro.competency.employees.EmployeeRepository employeeRepository) {
        this.employeeRepository = employeeRepository;
    }


    private in.mahametro.competency.development.LeaderWorkService retestGate;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRetestGate(@org.springframework.context.annotation.Lazy in.mahametro.competency.development.LeaderWorkService retestGate) {
        this.retestGate = retestGate;
    }

    public DeliveryService(AssessmentTestRepository testRepository, TestService testService,
            AttemptRepository attemptRepository, AttemptItemRepository attemptItemRepository,
            QuestionOptionRepository optionRepository, QuestionRepository questionRepository,
            AttemptEventRepository attemptEventRepository,
            CompetencyScoreRepository competencyScoreRepository,
            PaperAssemblyService paperAssemblyService,
            in.mahametro.competency.proctoring.TimingAnalysisService timingAnalysisService,
            in.mahametro.competency.development.PrescriptionService prescriptionService,
            in.mahametro.competency.reporting.ReportingService reportingService,
            AutosaveBufferService autosaveBufferService,
            AuditService audit) {
        this.testRepository = testRepository;
        this.testService = testService;
        this.attemptRepository = attemptRepository;
        this.attemptItemRepository = attemptItemRepository;
        this.optionRepository = optionRepository;
        this.questionRepository = questionRepository;
        this.attemptEventRepository = attemptEventRepository;
        this.competencyScoreRepository = competencyScoreRepository;
        this.paperAssemblyService = paperAssemblyService;
        this.timingAnalysisService = timingAnalysisService;
        this.prescriptionService = prescriptionService;
        this.reportingService = reportingService;
        this.autosaveBufferService = autosaveBufferService;
        this.audit = audit;
    }

    private QuestionSetNumbers questionSetNumbers;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setQuestionSetNumbers(QuestionSetNumbers questionSetNumbers) {
        this.questionSetNumbers = questionSetNumbers;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setModerationService(ModerationService moderationService) {
        this.moderationService = moderationService;
    }


    /**
     * Starts a new test attempt or resumes an active one.
     */
    @Transactional
    public Attempt startOrResumeAttempt(Long testId, Employee candidate) {
        return startOrResumeAttempt(testId, candidate, null, null);
    }

    /**
     * Starts a new attempt or resumes the open one. Official tests may also demand the invigilator's
     * start PIN (for a new start) and an approved office network (for starting and resuming).
     */
    @Transactional
    public Attempt startOrResumeAttempt(Long testId, Employee candidate, String startPin, String clientIp) {
        AssessmentTest test = testRepository.findById(testId)
                .orElseThrow(() -> new IllegalArgumentException("Test not found: " + testId));

        if (!testService.isEligible(test, candidate)) {
            throw new IllegalStateException("You are not eligible to take this test.");
        }
        if (retestGate != null && attemptRepository.findFirstByTestIdAndEmployeeIdAndStatus(
                testId, candidate.getId(), Attempt.STATUS_IN_PROGRESS).isEmpty()) {
            String lock = retestGate.retestLock(candidate, test);
            if (lock != null) {
                throw new IllegalStateException(lock);
            }
        }

        if (!test.isPractice() && !in.mahametro.competency.core.NetworkRanges.allows(test.getAllowedNetworks(), clientIp)) {
            audit.record(candidate.getEmpId(), "attempt_start_blocked_network", "test", test.getId().toString(),
                    "ip=" + clientIp);
            throw new IllegalStateException("This test can only be taken from an approved office computer or exam centre.");
        }

        // Serialise starts for this candidate: two quick clicks or two browser tabs must not create two
        // attempts and slip past the attempt limit.
        if (employeeRepository != null && candidate.getId() != null) {
            employeeRepository.lockById(candidate.getId());
        }

        // Check for an existing in-progress attempt to resume
        Optional<Attempt> existing = attemptRepository.findFirstByTestIdAndEmployeeIdAndStatus(
                test.getId(), candidate.getId(), Attempt.STATUS_IN_PROGRESS);
        if (existing.isPresent()) {
            Attempt attempt = existing.get();
            if (attempt.isExpired()) {
                submitAttempt(attempt.getId(), candidate);
            } else {
                return attempt; // resume active attempt
            }
        }

        if (!test.isPractice() && test.getStartPin() != null && !test.getStartPin().isBlank()) {
            String given = startPin == null ? "" : startPin.trim();
            boolean ok = java.security.MessageDigest.isEqual(
                    given.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    test.getStartPin().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (!ok) {
                audit.record(candidate.getEmpId(), "attempt_start_blocked_pin", "test", test.getId().toString(),
                        given.isEmpty() ? "no pin" : "wrong pin");
                throw new IllegalStateException(given.isEmpty()
                        ? "Enter the start PIN that your invigilator reads out."
                        : "That start PIN is not correct. Ask your invigilator.");
            }
        }

        // Check attempt limits
        if (test.getMaxAttempts() > 0) {
            long used = attemptRepository.countByTestIdAndEmployeeIdAndStatusNot(
                    test.getId(), candidate.getId(), Attempt.STATUS_VOID);
            if (used >= test.getMaxAttempts()) {
                throw new IllegalStateException("Maximum test attempts (" + test.getMaxAttempts() + ") reached.");
            }
        }

        LocalDateTime now = LocalDateTime.now();
        long baseMin = Math.max(1L, test.getDurationMinutes());
        long effectiveMin = Math.round(baseMin * (1.0 + Math.max(0, candidate.getExtraTimePct()) / 100.0));
        LocalDateTime deadline = now.plusMinutes(effectiveMin);
        if (test.getEndAt() != null && test.getEndAt().isBefore(deadline)) {
            deadline = test.getEndAt();
        }

        // Cryptographically random seed: nobody can work out in advance which variants a candidate will get.
        // It is stored on the attempt, so the exact paper can still be rebuilt later for an audit.
        long seed = SEED_SOURCE.nextLong();
        Attempt attempt = new Attempt(test.getId(), candidate.getId(), test.getKind(), seed, deadline);
        attempt.setClientIp(clientIp);
        attempt.setLastHeartbeatAt(now);
        if (questionSetNumbers != null) {
            attempt.setQuestionSetNo(questionSetNumbers.nextQuestionSetNo(test, candidate, now));
        }
        attempt = attemptRepository.save(attempt);

        List<AttemptItem> items = paperAssemblyService.assemble(test, candidate, attempt.getId(), seed);
        if (items.isEmpty()) {
            throw new IllegalStateException("No questions available in the bank for this test.");
        }
        // A fixed paper must be complete: if a question was retired after publishing, the test does not start.
        if (test.isPaperFrozen() && items.size() < test.getMaxItems()) {
            throw new IllegalStateException("This test cannot start: it needs " + test.getMaxItems()
                    + " questions but only " + items.size() + " are available. Please tell the Assessment Cell.");
        }
        items = attemptItemRepository.saveAll(items);
        // QB-13: each served item is an instance with its own ID (needs the row id, so set after the first save).
        Map<Long, Question> itemQuestions = new HashMap<>();
        questionRepository.findAllById(items.stream().map(AttemptItem::getQuestionId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet())).forEach(q -> itemQuestions.put(q.getId(), q));
        for (AttemptItem item : items) {
            Question q = itemQuestions.get(item.getQuestionId());
            item.setInstanceCode(QuestionSetNumbers.instanceCode(q, item));
            // GEN-04: a formula template gets its own values for this instance.
            if (q != null && q.isTemplate()) {
                try {
                    var tpl = in.mahametro.competency.questions.FormulaTemplate.parse(q.getTemplateSpec());
                    item.setGeneratedValues(in.mahametro.competency.questions.FormulaTemplate.toJson(
                            tpl.generate(new java.util.Random(seed * 31 + item.getId()))));
                } catch (IllegalArgumentException | IllegalStateException ex) {
                    log.warn("Formula template of {} could not be used: {}", q.getCode(), ex.getMessage());
                }
            }
        }
        attemptItemRepository.saveAll(items);

        if (!test.isPractice()) {
            Set<Long> usedQuestionIds = new HashSet<>();
            for (AttemptItem item : items) {
                if (item.getQuestionId() != null) {
                    usedQuestionIds.add(item.getQuestionId());
                }
            }
            if (!usedQuestionIds.isEmpty()) {
                List<Question> usedQuestions = questionRepository.findAllById(usedQuestionIds);
                for (Question q : usedQuestions) {
                    q.setExposureCount(q.getExposureCount() + 1);
                }
                questionRepository.saveAll(usedQuestions);
            }
        }

        audit.record(candidate.getEmpId(), "attempt_started", "attempt", attempt.getId().toString(), test.getCode());
        return attempt;
    }

    /**
     * Autosaves a candidate's answer for a question.
     */
    @Transactional(noRollbackFor = IllegalStateException.class)
    public void recordAnswer(Long attemptId, Employee candidate, int position, String selectedOptions,
            String answeredText, int timeSpentSeconds) {
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found"));

        if (!attempt.getEmployeeId().equals(candidate.getId())) {
            throw new IllegalStateException("Unauthorized attempt access.");
        }

        if (!attempt.isInProgress()) {
            return;
        }

        if (attempt.isExpired()) {
            submitAttempt(attemptId, candidate);
            return;
        }

        AssessmentTest gateTest = testRepository.findById(attempt.getTestId()).orElse(null);
        if (gateTest != null && !gateTest.isPractice()) {
            if (attempt.isPausedAt(LocalDateTime.now())) {
                recordAttemptEvent(attemptId, null, "answer_blocked_paused", "pos=" + position);
                throw new IllegalStateException("Your paper is locked for a short time after too many alerts.");
            }
            if (gateTest.isCameraMandatory() && attempt.getStartPhotoMediaId() == null) {
                recordAttemptEvent(attemptId, null, "answer_blocked_no_camera", "pos=" + position);
                throw new IllegalStateException("Your camera must be on before you can answer.");
            }
        }

        if (!isBackAllowed(attempt) && position < attempt.getFurthestPos()) {
            // The test forbids going back: answers to earlier questions are frozen once the candidate moves on.
            recordAttemptEvent(attemptId, null, "back_answer_blocked", "pos=" + position + " furthest=" + attempt.getFurthestPos());
            return;
        }

        String safeSel = selectedOptions == null ? "" : (selectedOptions.length() > 2000 ? selectedOptions.substring(0, 2000) : selectedOptions);
        String safeTxt = answeredText == null ? "" : (answeredText.length() > 2000 ? answeredText.substring(0, 2000) : answeredText);

        Optional<AttemptItem> optItem = attemptItemRepository.findByAttemptIdAndPosition(attemptId, position);
        Long qId = optItem.map(AttemptItem::getQuestionId).orElse(null);
        boolean hasPriorAnswer = optItem.isPresent()
                && ((optItem.get().getSelectedOptions() != null && !optItem.get().getSelectedOptions().isBlank())
                || (optItem.get().getAnsweredText() != null && !optItem.get().getAnsweredText().isBlank()));
        String kind = hasPriorAnswer ? "answer_change" : "answer_set";
        String evValue = !safeSel.isBlank() ? safeSel : safeTxt;
        if (hasPriorAnswer && qId != null && !safeSel.isBlank()) {
            String transition = classifyAnswerTransition(optItem.get().getSelectedOptions(), safeSel, qId);
            if (!transition.isEmpty()) {
                evValue = safeSel + "|" + transition;
            }
        }
        attemptEventRepository.save(new AttemptEvent(attemptId, qId, kind, evValue, LocalDateTime.now()));

        autosaveBufferService.bufferAnswer(attemptId, position, safeSel, safeTxt, timeSpentSeconds);
    }

    private String classifyAnswerTransition(String oldSel, String newSel, Long questionId) {
        if (oldSel == null || oldSel.isBlank() || oldSel.trim().equals(newSel.trim())) {
            return "";
        }
        List<QuestionOption> opts = optionRepository.findByQuestionIdOrderByOrdAsc(questionId);
        if (opts.isEmpty()) return "";
        Set<Long> correctIds = opts.stream().filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
        if (correctIds.isEmpty()) return "";
        boolean wasRight = correctIds.equals(parseIds(oldSel));
        boolean isRight = correctIds.equals(parseIds(newSel));
        if (!wasRight && isRight) return "wrong->right";
        if (wasRight && !isRight) return "right->wrong";
        return wasRight ? "right->right" : "wrong->wrong";
    }

    /** True when the candidate may revisit earlier questions (practice, or a test that allows it). */
    public boolean isBackAllowed(Attempt attempt) {
        AssessmentTest test = testRepository.findById(attempt.getTestId()).orElse(null);
        return test == null || test.isPractice() || test.isAllowBack();
    }

    /**
     * Moves the candidate to the requested question, enforcing "no going back" on the server.
     * Returns the position actually allowed.
     */
    @Transactional
    public int resolveNavigation(Attempt attempt, int requestedPos, int totalItems) {
        int pos = Math.max(1, Math.min(requestedPos, totalItems));
        if (!isBackAllowed(attempt) && pos < attempt.getFurthestPos()) {
            recordAttemptEvent(attempt.getId(), null, "back_navigation_blocked",
                    "requested=" + requestedPos + " furthest=" + attempt.getFurthestPos());
            pos = Math.min(attempt.getFurthestPos(), totalItems);
        }
        if (pos > attempt.getFurthestPos()) {
            attempt.setFurthestPos(pos);
            attemptRepository.save(attempt);
        }
        return pos;
    }

    /**
     * Notes that the candidate has opened question {@code pos}, and adds the time spent on the
     * previously open question to that question's server-measured time.
     */
    @Transactional
    public void trackItemOpened(Attempt attempt, int pos) {
        LocalDateTime now = LocalDateTime.now();
        closeOpenItem(attempt, now);
        attempt.setCurrentPos(pos);
        attempt.setCurrentPosEnteredAt(now);
        attemptRepository.save(attempt);
    }

    private void closeOpenItem(Attempt attempt, LocalDateTime now) {
        if (attempt.getCurrentPos() == null || attempt.getCurrentPosEnteredAt() == null) return;
        long secs = java.time.Duration.between(attempt.getCurrentPosEnteredAt(), now).getSeconds();
        if (attempt.getDeadlineAt() != null && now.isAfter(attempt.getDeadlineAt())) {
            secs = Math.max(0, java.time.Duration.between(attempt.getCurrentPosEnteredAt(), attempt.getDeadlineAt()).getSeconds());
        }
        int add = (int) Math.max(0, Math.min(secs, 3 * 3600));
        if (add > 0) {
            attemptItemRepository.findByAttemptIdAndPosition(attempt.getId(), attempt.getCurrentPos())
                    .ifPresent(it -> {
                        it.setServerSeconds(it.getServerSeconds() + add);
                        attemptItemRepository.save(it);
                    });
        }
        attempt.setCurrentPosEnteredAt(now);
    }

    /**
     * Submits an attempt and auto-marks it (Goal 3 + Goal 5).
     */
    private in.mahametro.competency.questions.TimeAdjustmentService timeAdjustments;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTimeAdjustments(in.mahametro.competency.questions.TimeAdjustmentService timeAdjustments) {
        this.timeAdjustments = timeAdjustments;
    }

    @Transactional
    public Attempt submitAttempt(Long attemptId, Employee candidate) {
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        if (!attempt.getEmployeeId().equals(candidate.getId())) {
            throw new IllegalStateException("Unauthorized attempt access.");
        }

        if (!attempt.isInProgress()) {
            return attempt;
        }

        // Ensure any buffered autosaves are flushed to the database prior to scoring
        autosaveBufferService.flushAttempt(attemptId);
        closeOpenItem(attempt, LocalDateTime.now());

        AssessmentTest test = testRepository.findById(attempt.getTestId()).orElse(null);
        List<AttemptItem> items = attemptItemRepository.findByAttemptIdOrderByPositionAsc(attemptId);

        BigDecimal totalScore = BigDecimal.ZERO;
        BigDecimal totalMaxScore = BigDecimal.ZERO;

        Map<String, List<BigDecimal>> compScores = new HashMap<>();

        for (AttemptItem item : items) {
            BigDecimal maxMarks = item.getMarks() != null ? item.getMarks() : BigDecimal.ONE;
            totalMaxScore = totalMaxScore.add(maxMarks);

            Question q = questionRepository.findById(item.getQuestionId()).orElse(null);
            List<QuestionOption> options = optionRepository.findByQuestionIdOrderByOrdAsc(item.getQuestionId());
            BigDecimal awarded = calculateItemScore(item, q, options);
            item.setAwardedScore(awarded);
            totalScore = totalScore.add(awarded);

            // Record per-(competency, method) ratio for measured competency scores
            BigDecimal ratio = maxMarks.compareTo(BigDecimal.ZERO) > 0
                    ? awarded.divide(maxMarks, 4, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            String method = (q != null && "sjt".equalsIgnoreCase(q.getQtype())) ? "sjt" : "knowledge";
            compScores.computeIfAbsent(item.getCompetencyCode() + "|" + method, k -> new ArrayList<>()).add(ratio);
        }
        // Time per question comes from the server's own clock wherever it has one; the page's figure can be faked.
        for (AttemptItem item : items) {
            if (item.getServerSeconds() > 0) {
                item.setTimeSpentSeconds(item.getServerSeconds());
            }
        }
        attemptItemRepository.saveAll(items);

        attempt.setSubmittedAt(LocalDateTime.now());
        attempt.setScore(totalScore);
        attempt.setMaxScore(totalMaxScore);

        BigDecimal percent = BigDecimal.ZERO;
        if (totalMaxScore.compareTo(BigDecimal.ZERO) > 0) {
            percent = totalScore.multiply(BigDecimal.valueOf(100)).divide(totalMaxScore, 2, RoundingMode.HALF_UP);
        }
        attempt.setPercent(percent);

        // Goal 4: Proctoring & timing integrity checks
        List<String> flags = new ArrayList<>();
        int maxTabs = test != null && test.getMaxTabSwitches() > 0 ? test.getMaxTabSwitches() : 3;
        if (test != null && !test.isPractice() && attempt.getTabSwitches() > maxTabs) {
            flags.add("Exceeded tab switch limit (" + attempt.getTabSwitches() + " / max " + maxTabs + ")");
        }
        in.mahametro.competency.proctoring.TimingAnalysisService.TimingSummary timing = timingAnalysisService.analyse(attempt, items);
        if (test != null && !test.isPractice() && timing.isLowEffort()) {
            flags.add("Rapid guessing detected (Effort RTE " + timing.getRte() + "%, "
                    + timing.getRapidCount() + " rapid answers of " + timing.getAnsweredCount() + ")");
        }
        if (proctoringPolicy != null) {
            flags.addAll(proctoringPolicy.serverFlags(attempt, test, LocalDateTime.now()));
        }

        if (!flags.isEmpty()) {
            attempt.setStatus(Attempt.STATUS_FLAGGED);
            attempt.setFlagReason(String.join(" | ", flags));
        } else {
            attempt.setStatus(Attempt.STATUS_SCORED);
            if (test != null && !test.isPractice()) {
                publishScoresFromMap(compScores, candidate, test, attempt.getId());
            }
        }
        attempt = attemptRepository.save(attempt);
        if (timeAdjustments != null) {
            try {
                timeAdjustments.reviewAttempt(attempt.getId());   // more time for questions nobody answers
            } catch (RuntimeException ex) {
                log.warn("Question time review failed for attempt {}: {}", attempt.getId(), ex.getMessage());
            }
        }

        audit.record(candidate.getEmpId(), "attempt_submitted", "attempt", attempt.getId().toString(),
                "status=" + attempt.getStatus() + " score=" + totalScore + "/" + totalMaxScore);
        return attempt;
    }

    private void publishScoresFromMap(Map<String, List<BigDecimal>> compScores, Employee candidate,
                                      AssessmentTest test, Long attemptId) {
        scoreRepositoryDeleteOldIfPresent(attemptId);
        for (Map.Entry<String, List<BigDecimal>> entry : compScores.entrySet()) {
            String key = entry.getKey();
            int sep = key.indexOf('|');
            String compCode = sep > 0 ? key.substring(0, sep) : key;
            String method = sep > 0 ? key.substring(sep + 1) : "knowledge";
            List<BigDecimal> ratios = entry.getValue();
            double avgRatio = ratios.stream().mapToDouble(BigDecimal::doubleValue).average().orElse(0.0);
            double measuredScore = Math.min(100.0, Math.max(0.0, avgRatio * 100.0));
            CompetencyScore cs = new CompetencyScore(
                    candidate.getId(),
                    compCode,
                    test.getKind(),
                    method,
                    measuredScore,
                    "auto_test_" + attemptId
            );
            // Results stay hidden from dashboards until the test window closes for everyone; a test with no
            // closing date (or one already closed) shows at once. ResultReleaseSweeper releases them later.
            boolean windowOpen = test.getEndAt() != null && java.time.LocalDateTime.now().isBefore(test.getEndAt());
            cs.setModerationStatus(windowOpen ? CompetencyScore.MOD_PENDING : CompetencyScore.MOD_RELEASED);
            competencyScoreRepository.save(cs);
            if (moderationService != null) {
                moderationService.evaluateDiscrepancies(candidate.getId(), compCode, test.getKind());
            }
        }

        // Goal 6: Automatically generate or update Individual Development Plan (IDP)
        prescriptionService.generatePlan(candidate, test.getKind());

        // Goal 8: Refresh pre-aggregated profile summary
        reportingService.refreshSummary(candidate.getId());
    }

    private void scoreRepositoryDeleteOldIfPresent(Long attemptId) {
        competencyScoreRepository.deleteByRecordedBy("auto_test_" + attemptId);
    }

    @Transactional
    public void publishAttemptScores(Attempt attempt, AssessmentTest test, Employee candidate) {
        List<AttemptItem> items = attemptItemRepository.findByAttemptIdOrderByPositionAsc(attempt.getId());
        Map<String, List<BigDecimal>> compScores = new java.util.HashMap<>();
        for (AttemptItem item : items) {
            BigDecimal maxMarks = item.getMarks() != null ? item.getMarks() : BigDecimal.ONE;
            BigDecimal awarded = item.getAwardedScore() != null ? item.getAwardedScore() : BigDecimal.ZERO;
            BigDecimal ratio = maxMarks.compareTo(BigDecimal.ZERO) > 0
                    ? awarded.divide(maxMarks, 4, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            String method = "sjt".equalsIgnoreCase(item.getQtype()) ? "sjt" : "knowledge";
            compScores.computeIfAbsent(item.getCompetencyCode() + "|" + method, k -> new ArrayList<>()).add(ratio);
        }
        publishScoresFromMap(compScores, candidate, test, attempt.getId());
    }

    public Attempt findById(Long id) {
        return attemptRepository.findById(id).orElse(null);
    }

    public List<AttemptItem> getItems(Long attemptId) {
        return attemptItemRepository.findByAttemptIdOrderByPositionAsc(attemptId);
    }

    @Transactional
    /** The options of the instance, as stored in shuffled_option_ids; the whole list when nothing is stored. */
    /** The ids the candidate chose, ignoring any id of an option this instance did not show. */
    static Set<Long> selectedShown(AttemptItem item, List<QuestionOption> shownOptions) {
        Set<Long> shownIds = shownOptions.stream().map(QuestionOption::getId).collect(Collectors.toSet());
        Set<Long> selected = new java.util.HashSet<>(parseIds(item.getSelectedOptions()));
        selected.retainAll(shownIds);
        return selected;
    }

    static List<QuestionOption> shownOptions(AttemptItem item, List<QuestionOption> allOptions) {
        if (allOptions == null) {
            return List.of();
        }
        Set<Long> shown = parseIds(item.getShuffledOptionIds());
        if (shown.isEmpty()) {
            return allOptions;
        }
        List<QuestionOption> filtered = allOptions.stream().filter(o -> shown.contains(o.getId())).toList();
        return filtered.isEmpty() ? allOptions : filtered;
    }

    public void recordAttemptEvent(Long attemptId, Long itemId, String kind, String value) {
        attemptEventRepository.save(new AttemptEvent(attemptId, itemId, kind, value, LocalDateTime.now()));
    }

    public BigDecimal calculateItemScore(AttemptItem item, Question question, List<QuestionOption> allOptions) {
        // Option pool (SRS D1): mark against the options this candidate was shown, not the whole pool, so a
        // multiple-correct instance showing 2 of the 4 correct options needs exactly those 2.
        List<QuestionOption> options = shownOptions(item, allOptions);
        String qtype = item.getQtype() != null ? item.getQtype().toLowerCase(Locale.ROOT) : "single";
        BigDecimal maxMarks = item.getMarks() != null ? item.getMarks()
                : (question != null && question.getMarks() != null ? question.getMarks() : BigDecimal.ONE);

        switch (qtype) {
            case "single":
            case "passage":
            case "truefalse": {
                Set<Long> correctIds = options.stream().filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
                Set<Long> selected = selectedShown(item, options);
                boolean correct = !correctIds.isEmpty() && correctIds.equals(selected);
                item.setIsCorrect(correct);
                return correct ? maxMarks : BigDecimal.ZERO;
            }
            case "multi": {
                Set<Long> correctIds = options.stream().filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
                Set<Long> selected = selectedShown(item, options);
                if (correctIds.isEmpty()) {
                    item.setIsCorrect(false);
                    return BigDecimal.ZERO;
                }
                boolean usePartialCredit = question != null && question.isPartialCredit();
                if (!usePartialCredit) {
                    boolean exact = correctIds.equals(selected);
                    item.setIsCorrect(exact);
                    return exact ? maxMarks : BigDecimal.ZERO;
                }
                long correctTicked = selected.stream().filter(correctIds::contains).count();
                long wrongTicked = selected.stream().filter(id -> !correctIds.contains(id)).count();
                double frac = Math.max(0.0, (double)(correctTicked - wrongTicked) / correctIds.size());
                item.setIsCorrect(frac >= 0.99);
                return maxMarks.multiply(BigDecimal.valueOf(frac)).setScale(2, RoundingMode.HALF_UP);
            }
            case "sjt": {
                Set<Long> selected = selectedShown(item, options);
                if (selected.isEmpty()) {
                    item.setIsCorrect(false);
                    return BigDecimal.ZERO;
                }
                Long chosenId = selected.iterator().next();
                double weight = options.stream()
                        .filter(o -> o.getId().equals(chosenId))
                        .map(o -> o.getWeight() != null ? o.getWeight() : (o.isCorrect() ? 1.0 : 0.0))
                        .findFirst()
                        .orElse(0.0);
                item.setIsCorrect(weight >= 0.99);
                return maxMarks.multiply(BigDecimal.valueOf(weight)).setScale(2, RoundingMode.HALF_UP);
            }
            case "sequence": {
                boolean hasSeqPositions = options.stream().anyMatch(o -> o.getSeqPosition() != null);
                if (!hasSeqPositions) {
                    // V18-style 4-option sequence MCQs
                    Set<Long> correctIds = options.stream().filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
                    Set<Long> selected = parseIds(item.getSelectedOptions());
                    boolean correct = !correctIds.isEmpty() && correctIds.equals(selected);
                    item.setIsCorrect(correct);
                    return correct ? maxMarks : BigDecimal.ZERO;
                }
                List<Long> candSeq = parseIdList(item.getSelectedOptions());
                List<QuestionOption> sortedCorrect = options.stream()
                        .sorted(Comparator.comparingInt(o -> o.getSeqPosition() != null ? o.getSeqPosition() : o.getOrd()))
                        .toList();
                if (sortedCorrect.isEmpty() || candSeq.isEmpty()) {
                    item.setIsCorrect(false);
                    return BigDecimal.ZERO;
                }
                int matches = 0;
                for (int i = 0; i < Math.min(sortedCorrect.size(), candSeq.size()); i++) {
                    if (sortedCorrect.get(i).getId().equals(candSeq.get(i))) {
                        matches++;
                    }
                }
                double share = (double) matches / sortedCorrect.size();
                item.setIsCorrect(share >= 0.99);
                return maxMarks.multiply(BigDecimal.valueOf(share)).setScale(2, RoundingMode.HALF_UP);
            }
            case "match": {
                boolean hasMatchPairs = options.stream().anyMatch(o -> o.getMatchEn() != null && !o.getMatchEn().isBlank());
                if (!hasMatchPairs) {
                    Set<Long> correctIds = options.stream().filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
                    Set<Long> selected = parseIds(item.getSelectedOptions());
                    boolean correct = !correctIds.isEmpty() && correctIds.equals(selected);
                    item.setIsCorrect(correct);
                    return correct ? maxMarks : BigDecimal.ZERO;
                }
                // Format in answeredText: "optId1=chosenTarget||optId2=chosenTarget"
                String raw = item.getAnsweredText() != null ? item.getAnsweredText() : "";
                if (raw.isBlank()) {
                    item.setIsCorrect(false);
                    return BigDecimal.ZERO;
                }
                Map<Long, String> expected = new HashMap<>();
                for (QuestionOption opt : options) {
                    if (opt.getMatchEn() != null && !opt.getMatchEn().isBlank()) {
                        expected.put(opt.getId(), opt.getMatchEn().trim());
                    }
                }
                int matches = 0;
                for (String pair : raw.split("\\|\\|")) {
                    String[] kv = pair.split("=", 2);
                    if (kv.length == 2) {
                        try {
                            Long oId = Long.parseLong(kv[0].trim());
                            String val = kv[1].trim();
                            if (val.equalsIgnoreCase(expected.get(oId))) {
                                matches++;
                            }
                        } catch (NumberFormatException ignored) {}
                    }
                }
                double share = expected.isEmpty() ? 0.0 : (double) matches / expected.size();
                item.setIsCorrect(share >= 0.99);
                return maxMarks.multiply(BigDecimal.valueOf(share)).setScale(2, RoundingMode.HALF_UP);
            }
            case "numeric": {
                Set<Long> selected = parseIds(item.getSelectedOptions());
                if ((item.getAnsweredText() == null || item.getAnsweredText().isBlank()) && !options.isEmpty() && !selected.isEmpty()) {
                    Set<Long> correctIds = options.stream().filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
                    boolean correct = !correctIds.isEmpty() && correctIds.equals(selected);
                    item.setIsCorrect(correct);
                    return correct ? maxMarks : BigDecimal.ZERO;
                }
                if (item.getAnsweredText() == null || item.getAnsweredText().isBlank() || question == null) {
                    item.setIsCorrect(false);
                    return BigDecimal.ZERO;
                }
                try {
                    double val = Double.parseDouble(item.getAnsweredText().trim().replaceAll("[,₹%a-zA-Z\\s]", ""));
                    Double target = question.getAnswerNumeric();
                    Double tol = question.getNumericTolerance() != null ? question.getNumericTolerance() : 0.0;
                    // GEN-04: an instance of a formula template is marked against the value computed for it.
                    Double instanceAnswer = in.mahametro.competency.questions.FormulaTemplate
                            .fromJson(item.getGeneratedValues()).get(in.mahametro.competency.questions.FormulaTemplate.ANSWER);
                    if (instanceAnswer != null) {
                        target = instanceAnswer;
                        try {
                            tol = in.mahametro.competency.questions.FormulaTemplate.parse(question.getTemplateSpec()).tolerance();
                        } catch (IllegalArgumentException ex) {
                            // keep the question's own tolerance
                        }
                    }
                    if (target != null && Math.abs(val - target) <= tol) {
                        item.setIsCorrect(true);
                        return maxMarks;
                    }
                } catch (NumberFormatException ignored) {}
                item.setIsCorrect(false);
                return BigDecimal.ZERO;
            }
            case "fill_blank": {
                if (question == null) {
                    item.setIsCorrect(false);
                    return BigDecimal.ZERO;
                }
                Set<Long> selected = parseIds(item.getSelectedOptions());
                if ((item.getAnsweredText() == null || item.getAnsweredText().isBlank()) && !options.isEmpty() && !selected.isEmpty()) {
                    Set<Long> correctIds = options.stream().filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
                    boolean correct = !correctIds.isEmpty() && correctIds.equals(selected);
                    item.setIsCorrect(correct);
                    return correct ? maxMarks : BigDecimal.ZERO;
                }
                String ans = item.getAnsweredText() != null ? item.getAnsweredText().trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ") : "";
                String accepted = question.getAcceptedAnswers() != null ? question.getAcceptedAnswers() : "";
                boolean matched = false;
                for (String cand : accepted.split("[,;]")) {
                    if (!cand.trim().isEmpty() && cand.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").equals(ans)) {
                        matched = true;
                        break;
                    }
                }
                item.setIsCorrect(matched);
                return matched ? maxMarks : BigDecimal.ZERO;
            }
            case "short_text":
            case "audio_response": {
                Set<Long> selected = parseIds(item.getSelectedOptions());
                if ((item.getAnsweredText() == null || item.getAnsweredText().isBlank()) && item.getResponseMediaId() == null
                        && !options.isEmpty() && !selected.isEmpty()) {
                    Set<Long> correctIds = options.stream().filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
                    boolean correct = !correctIds.isEmpty() && correctIds.equals(selected);
                    item.setIsCorrect(correct);
                    return correct ? maxMarks : BigDecimal.ZERO;
                }
                // Spec §4/§6: short_text & audio_response MUST always be manually graded by Assessment Cell against rubric
                if ((item.getAnsweredText() != null && !item.getAnsweredText().isBlank()) || item.getResponseMediaId() != null) {
                    item.setIsCorrect(null);
                } else {
                    item.setIsCorrect(false);
                }
                return BigDecimal.ZERO;
            }
            default: {
                Set<Long> correctIds = options.stream().filter(QuestionOption::isCorrect).map(QuestionOption::getId).collect(Collectors.toSet());
                Set<Long> selected = parseIds(item.getSelectedOptions());
                boolean correct = !correctIds.isEmpty() && correctIds.equals(selected);
                item.setIsCorrect(correct);
                return correct ? maxMarks : BigDecimal.ZERO;
            }
        }
    }

    private static Set<Long> parseIds(String raw) {
        Set<Long> ids = new HashSet<>();
        if (raw == null || raw.isBlank()) return ids;
        for (String s : raw.split(",")) {
            try {
                ids.add(Long.parseLong(s.trim()));
            } catch (NumberFormatException ignored) {}
        }
        return ids;
    }

    private List<Long> parseIdList(String raw) {
        List<Long> ids = new ArrayList<>();
        if (raw == null || raw.isBlank()) return ids;
        for (String s : raw.split(",")) {
            try {
                ids.add(Long.parseLong(s.trim()));
            } catch (NumberFormatException ignored) {}
        }
        return ids;
    }
}
