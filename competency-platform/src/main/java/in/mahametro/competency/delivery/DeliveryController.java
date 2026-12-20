package in.mahametro.competency.delivery;

import in.mahametro.competency.access.AccessRequest;
import in.mahametro.competency.access.AccessRequestRepository;
import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.proctoring.BehaviorAnalyticsService;
import in.mahametro.competency.proctoring.ProctoringService;
import in.mahametro.competency.proctoring.TimingAnalysisService;
import in.mahametro.competency.questions.Media;
import in.mahametro.competency.questions.MediaService;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.questions.QuestionTextRenderer;
import in.mahametro.competency.questions.QuestionView;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import in.mahametro.competency.tests.TestService;
import java.security.Principal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Controller for candidate test browsing, pre-exam briefing, proctored test player,
 * heartbeat timekeeping, answer autosaving, submission, appeals, and review.
 */
@Controller
@RequestMapping("/delivery")
public class DeliveryController {

    public record ReviewItem(
            AttemptItem item,
            Question question,
            List<QuestionOption> options,
            String html,
            String solutionHtml,
            String mediaUrl,
            String mediaKind
    ) {}

    private final DeliveryService deliveryService;
    private final TestService testService;
    private final AssessmentTestRepository testRepository;
    private final AttemptRepository attemptRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final EmployeeRepository employeeRepository;
    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository optionRepository;
    private final ProctoringService proctoringService;
    private final TimingAnalysisService timingAnalysisService;
    private final BehaviorAnalyticsService behaviorAnalyticsService;
    private final MediaService mediaService;
    private final AccessRequestRepository accessRequestRepository;
    private final AuditService auditService;
    private final AccessService accessService;
    private final CurrentUser currentUser;
    private in.mahametro.competency.proctoring.ProctoringPolicy proctoringPolicy;

    @org.springframework.beans.factory.annotation.Autowired
    public void setProctoringPolicy(in.mahametro.competency.proctoring.ProctoringPolicy proctoringPolicy) {
        this.proctoringPolicy = proctoringPolicy;
    }

    public DeliveryController(DeliveryService deliveryService,
                              TestService testService,
                              AssessmentTestRepository testRepository,
                              AttemptRepository attemptRepository,
                              AttemptItemRepository attemptItemRepository,
                              EmployeeRepository employeeRepository,
                              QuestionRepository questionRepository,
                              QuestionOptionRepository optionRepository,
                              ProctoringService proctoringService,
                              TimingAnalysisService timingAnalysisService,
                              BehaviorAnalyticsService behaviorAnalyticsService,
                              MediaService mediaService,
                              AccessRequestRepository accessRequestRepository,
                              AuditService auditService,
                              AccessService accessService,
                              CurrentUser currentUser) {
        this.deliveryService = deliveryService;
        this.testService = testService;
        this.testRepository = testRepository;
        this.attemptRepository = attemptRepository;
        this.attemptItemRepository = attemptItemRepository;
        this.employeeRepository = employeeRepository;
        this.questionRepository = questionRepository;
        this.optionRepository = optionRepository;
        this.proctoringService = proctoringService;
        this.timingAnalysisService = timingAnalysisService;
        this.behaviorAnalyticsService = behaviorAnalyticsService;
        this.mediaService = mediaService;
        this.accessRequestRepository = accessRequestRepository;
        this.auditService = auditService;
        this.accessService = accessService;
        this.currentUser = currentUser;
    }

    private in.mahametro.competency.tests.CandidateTestsService candidateTests;
    private in.mahametro.competency.development.IdpResourceRepository idpResources;
    private boolean officialAnswersAfterClose = true;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setIdpResources(in.mahametro.competency.development.IdpResourceRepository idpResources) {
        this.idpResources = idpResources;
    }

    @org.springframework.beans.factory.annotation.Value("${app.review.official-answers-after-close:true}")
    public void setOfficialAnswersAfterClose(boolean v) {
        this.officialAnswersAfterClose = v;
    }

    /**
     * Whether the person may page through this attempt's questions with the right answers.
     * Practice: as soon as it is scored. Official test: only once the test has closed for everyone,
     * so nobody still taking it can see the answers. Sealed questions are never shown either way.
     */
    private boolean canSeeAnswers(Attempt attempt, AssessmentTest test) {
        if (test == null || !Attempt.STATUS_SCORED.equalsIgnoreCase(attempt.getStatus())) return false;
        if (test.isPractice()) return true;
        return officialAnswersAfterClose && test.getEndAt() != null && test.getEndAt().isBefore(LocalDateTime.now());
    }

    private List<ReviewItem> buildReviewItems(List<AttemptItem> items) {
        List<ReviewItem> reviewItems = new ArrayList<>();
        for (AttemptItem item : items) {
            Question q = questionRepository.findById(item.getQuestionId()).orElse(null);
            if (q == null || in.mahametro.competency.questions.QuestionSeal.sealed(q)) {
                continue;
            }
            List<QuestionOption> opts = orderOptions(
                    optionRepository.findByQuestionIdOrderByOrdAsc(q.getId()),
                    item.getShuffledOptionIds()
            );
            QuestionView qv = new QuestionView(q, opts);
            reviewItems.add(new ReviewItem(item, q, opts,
                    QuestionTextRenderer.toHtml(q.getStemEn()),
                    QuestionTextRenderer.toHtml(q.getSolutionText()),
                    qv.getMediaUrl(), qv.getMediaKind()));
        }
        return reviewItems;
    }

    /** Per topic in one attempt: name, correct, total and percent, weakest first. */
    public record TopicResult(String code, String name, int correct, int total, int percent) {}

    private List<TopicResult> topicResults(List<AttemptItem> items) {
        Map<String, int[]> byComp = new java.util.LinkedHashMap<>();
        for (AttemptItem it : items) {
            if (it.getCompetencyCode() == null) continue;
            int[] ct = byComp.computeIfAbsent(it.getCompetencyCode(), k -> new int[2]);
            if (Boolean.TRUE.equals(it.getIsCorrect())) ct[0]++;
            ct[1]++;
        }
        Map<String, String> names = new HashMap<>();
        if (competencyRepository != null) {
            competencyRepository.findAllById(byComp.keySet()).forEach(c -> names.put(c.getCode(), c.getNameEn()));
        }
        List<TopicResult> out = new ArrayList<>();
        byComp.forEach((code, ct) -> out.add(new TopicResult(code, names.getOrDefault(code, code), ct[0], ct[1],
                ct[1] == 0 ? 0 : Math.round(ct[0] * 100f / ct[1]))));
        out.sort(java.util.Comparator.comparingInt(TopicResult::percent));
        return out;
    }

    private in.mahametro.competency.framework.CompetencyRepository competencyRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCompetencyRepository(in.mahametro.competency.framework.CompetencyRepository competencyRepository) {
        this.competencyRepository = competencyRepository;
    }

    private Map<String, List<in.mahametro.competency.development.IdpResource>> resourcesFor(List<TopicResult> topics) {
        Map<String, List<in.mahametro.competency.development.IdpResource>> out = new java.util.LinkedHashMap<>();
        if (idpResources == null || topics.isEmpty()) return out;
        List<String> codes = topics.stream().map(TopicResult::code).toList();
        for (in.mahametro.competency.development.IdpResource r
                : idpResources.findByCompetencyCodeInOrCompetencyCodeIsNullOrderByCompetencyCodeDescCreatedAtDesc(codes)) {
            if (r.getCompetencyCode() == null || r.getCompetencyCode().isBlank()) {
                for (String c : codes) out.computeIfAbsent(c, k -> new ArrayList<>()).add(r);
            } else {
                out.computeIfAbsent(r.getCompetencyCode(), k -> new ArrayList<>()).add(r);
            }
        }
        return out;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCandidateTests(in.mahametro.competency.tests.CandidateTestsService candidateTests) {
        this.candidateTests = candidateTests;
    }

    @GetMapping({"", "/tests"})
    public String listAvailableTests(Principal principal, Model model) {
        Employee me = currentUser.get(principal);
        model.addAttribute("employee", me);

        if (!me.isAssessee() || me.isSystemAdmin()) {
            model.addAttribute("tests", Collections.emptyList());
            model.addAttribute("testCards", Collections.emptyList());
            model.addAttribute("latestAttemptMap", Collections.emptyMap());
            model.addAttribute("usedAttemptsMap", Collections.emptyMap());
            model.addAttribute("nonAssesseeNotice", true);
            return "delivery/tests";
        }

        List<AssessmentTest> tests = testService.findAvailableTests(me).stream()
                .filter(t -> !t.isPractice())
                .toList();
        List<Attempt> myAttempts = attemptRepository.findByEmployeeIdOrderByStartedAtDesc(me.getId());
        Map<Long, Attempt> latestAttemptMap = new HashMap<>();
        Map<Long, Long> usedAttemptsMap = new HashMap<>();
        for (Attempt a : myAttempts) {
            latestAttemptMap.putIfAbsent(a.getTestId(), a);
            if (!Attempt.STATUS_VOID.equalsIgnoreCase(a.getStatus())) {
                usedAttemptsMap.merge(a.getTestId(), 1L, Long::sum);
            }
        }

        model.addAttribute("tests", tests);
        model.addAttribute("testCards", candidateTests == null ? List.of() : candidateTests.cards(me));
        model.addAttribute("latestAttemptMap", latestAttemptMap);
        model.addAttribute("usedAttemptsMap", usedAttemptsMap);
        model.addAttribute("nonAssesseeNotice", false);
        return "delivery/tests";
    }

    @GetMapping("/tests/{id:\\d+}/briefing")
    public String briefing(@PathVariable("id") Long testId,
                           Principal principal,
                           Model model,
                           RedirectAttributes redirect) {
        Employee me = currentUser.get(principal);
        AssessmentTest test = testRepository.findById(testId)
                .orElseThrow(() -> new IllegalArgumentException("Test not found: " + testId));

        if (!me.isAssessee() || me.isSystemAdmin()) {
            redirect.addFlashAttribute("errorMsg", "Governance and System Administrator accounts do not sit operational tests.");
            return "redirect:/";
        }

        Optional<Attempt> activeOpt = attemptRepository.findFirstByTestIdAndEmployeeIdAndStatus(
                testId, me.getId(), Attempt.STATUS_IN_PROGRESS);
        if (activeOpt.isPresent() && activeOpt.get().isExpired()) {
            deliveryService.submitAttempt(activeOpt.get().getId(), me);
            activeOpt = Optional.empty();
        }

        boolean eligible = testService.isEligible(test, me);
        if (!eligible && activeOpt.isEmpty()) {
            redirect.addFlashAttribute("errorMsg", "You are not currently eligible or the test window has closed for " + test.getCode());
            return "redirect:/delivery";
        }

        long usedAttempts = attemptRepository.countByTestIdAndEmployeeIdAndStatusNot(
                testId, me.getId(), Attempt.STATUS_VOID);
        List<Attempt> previousAttempts = attemptRepository.findByTestIdAndEmployeeIdOrderByStartedAtDesc(testId, me.getId());
        Attempt latestAttempt = previousAttempts.isEmpty() ? null : previousAttempts.get(0);
        boolean attemptsExhausted = activeOpt.isEmpty()
                && test.getMaxAttempts() > 0
                && usedAttempts >= test.getMaxAttempts();

        int maxTabSwitches = test.getMaxTabSwitches() > 0
                ? test.getMaxTabSwitches()
                : ProctoringService.DEFAULT_MAX_TAB_SWITCHES;

        model.addAttribute("employee", me);
        model.addAttribute("test", test);
        model.addAttribute("activeAttempt", activeOpt.orElse(null));
        model.addAttribute("latestAttempt", latestAttempt);
        model.addAttribute("usedAttempts", usedAttempts);
        model.addAttribute("attemptsExhausted", attemptsExhausted);
        model.addAttribute("maxTabSwitches", maxTabSwitches);
        return "delivery/briefing";
    }

    @PostMapping("/tests/{id:\\d+}/start")
    public String startTest(@PathVariable("id") Long testId,
                            @RequestParam(value = "startPin", required = false, defaultValue = "") String startPin,
                            Principal principal,
                            jakarta.servlet.http.HttpServletRequest request,
                            RedirectAttributes redirect) {
        Employee me = currentUser.get(principal);
        try {
            Attempt attempt = deliveryService.startOrResumeAttempt(testId, me, startPin, request.getRemoteAddr());
            return "redirect:/delivery/attempts/" + attempt.getId();
        } catch (IllegalStateException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
            return "redirect:/delivery/tests/" + testId + "/briefing";
        }
    }

    @GetMapping("/attempts/{id:\\d+}")
    public String player(@PathVariable("id") Long attemptId,
                         @RequestParam(value = "pos", defaultValue = "1") int pos,
                         Principal principal,
                         Model model) {
        Employee me = currentUser.get(principal);
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        if (!attempt.getEmployeeId().equals(me.getId())) {
            throw new AccessDeniedException("Unauthorized attempt access.");
        }

        if (!attempt.isInProgress()) {
            return "redirect:/delivery/attempts/" + attemptId + "/summary";
        }

        if (attempt.isExpired()) {
            deliveryService.submitAttempt(attemptId, me);
            return "redirect:/delivery/attempts/" + attemptId + "/summary?timeout=true";
        }

        AssessmentTest test = testRepository.findById(attempt.getTestId()).orElse(null);
        List<AttemptItem> items = deliveryService.getItems(attemptId);
        if (items.isEmpty()) {
            return "redirect:/delivery";
        }

        int totalItems = items.size();
        int currentPos = deliveryService.resolveNavigation(attempt, pos, totalItems);
        deliveryService.trackItemOpened(attempt, currentPos);
        AttemptItem currentAttemptItem = items.stream()
                .filter(it -> it.getPosition() == currentPos)
                .findFirst()
                .orElse(items.get(currentPos - 1));
        deliveryService.recordAttemptEvent(attemptId, currentAttemptItem.getQuestionId(), "item_enter", String.valueOf(currentAttemptItem.getPosition()));

        Question q = questionRepository.findById(currentAttemptItem.getQuestionId())
                .orElseThrow(() -> new IllegalStateException("Question missing for attempt item."));
        List<QuestionOption> rawOptions = optionRepository.findByQuestionIdOrderByOrdAsc(q.getId());
        List<QuestionOption> orderedOptions = orderOptions(rawOptions, currentAttemptItem.getShuffledOptionIds());

        PlayerItemView currentItem = new PlayerItemView(currentAttemptItem, q, orderedOptions);

        Set<Integer> answeredPositions = new HashSet<>();
        for (AttemptItem it : items) {
            if ((it.getSelectedOptions() != null && !it.getSelectedOptions().isBlank())
                    || (it.getAnsweredText() != null && !it.getAnsweredText().isBlank())
                    || it.getResponseMediaId() != null) {
                answeredPositions.add(it.getPosition());
            }
        }

        List<AttemptItem> passageItems = Collections.emptyList();
        if (q.getPassageId() != null && !q.getPassageId().isBlank()) {
            Set<Long> siblingIds = questionRepository.findByPassageIdOrderByPassageOrderAsc(q.getPassageId())
                    .stream().map(Question::getId).collect(Collectors.toSet());
            passageItems = items.stream().filter(it -> siblingIds.contains(it.getQuestionId())).toList();
        }
        model.addAttribute("passageId", q.getPassageId());
        model.addAttribute("passageItems", passageItems);

        long remainingSeconds = Math.max(0L, ChronoUnit.SECONDS.between(LocalDateTime.now(), attempt.getDeadlineAt()));
        long deadlineEpochMs = attempt.getDeadlineAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        int maxTabSwitches = (test != null && test.getMaxTabSwitches() > 0)
                ? test.getMaxTabSwitches()
                : ProctoringService.DEFAULT_MAX_TAB_SWITCHES;
        boolean isPracticeTest = test != null && test.isPractice();
        boolean requireFullscreen = !isPracticeTest && (test == null || test.isRequireFullscreen());
        // Camera proctoring was removed from the candidate's test screen; tests no longer turn it on.
        boolean requireCamera = false;
        long pausedSeconds = attempt.getPausedUntil() == null ? 0L
                : Math.max(0L, ChronoUnit.SECONDS.between(LocalDateTime.now(), attempt.getPausedUntil()));
        boolean allowBack = deliveryService.isBackAllowed(attempt);

        model.addAttribute("employee", me);
        model.addAttribute("attempt", attempt);
        model.addAttribute("test", test);
        model.addAttribute("items", items);
        model.addAttribute("totalItems", totalItems);
        model.addAttribute("currentPos", currentAttemptItem.getPosition());
        model.addAttribute("currentItem", currentItem);
        model.addAttribute("answeredPositions", answeredPositions);
        model.addAttribute("answeredCount", answeredPositions.size());
        model.addAttribute("remainingSeconds", remainingSeconds);
        model.addAttribute("deadlineEpochMs", deadlineEpochMs);
        model.addAttribute("maxTabSwitches", maxTabSwitches);
        model.addAttribute("requireFullscreen", requireFullscreen);
        model.addAttribute("requireCamera", requireCamera);
        model.addAttribute("needsStartPhoto", requireCamera && attempt.getStartPhotoMediaId() == null);
        model.addAttribute("pausedSeconds", isPracticeTest ? 0L : pausedSeconds);
        model.addAttribute("isPracticeTest", isPracticeTest);
        model.addAttribute("allowBack", allowBack);
        return "delivery/player";
    }

    @PostMapping("/attempts/{id:\\d+}/answer")
    @ResponseBody
    public Map<String, Object> recordAnswer(@PathVariable("id") Long attemptId,
                                            @RequestParam("position") int position,
                                            @RequestParam(value = "selectedOptions", required = false, defaultValue = "") String selectedOptions,
                                            @RequestParam(value = "answeredText", required = false, defaultValue = "") String answeredText,
                                            @RequestParam(value = "timeSpentSeconds", required = false, defaultValue = "0") int timeSpentSeconds,
                                            Principal principal) {
        Employee me = currentUser.get(principal);
        try {
            deliveryService.recordAnswer(attemptId, me, position, selectedOptions, answeredText, timeSpentSeconds);
        } catch (IllegalStateException blocked) {
            if (blocked.getMessage() != null && blocked.getMessage().startsWith("Unauthorized")) {
                throw new AccessDeniedException("Unauthorized attempt access.");
            }
            return Map.of("ok", false, "status", Attempt.STATUS_IN_PROGRESS, "error", String.valueOf(blocked.getMessage()));
        }
        Attempt latest = deliveryService.findById(attemptId);
        if (latest != null && !latest.isInProgress()) {
            return Map.of(
                    "ok", true,
                    "status", latest.getStatus(),
                    "redirectUrl", "/delivery/attempts/" + attemptId + "/summary?timeout=true"
            );
        }
        return Map.of("ok", true, "status", Attempt.STATUS_IN_PROGRESS);
    }

    @PostMapping("/attempts/{id:\\d+}/heartbeat")
    @ResponseBody
    public Map<String, Object> heartbeat(@PathVariable("id") Long attemptId, Principal principal,
                                         jakarta.servlet.http.HttpServletRequest request) {
        Employee me = currentUser.get(principal);
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        if (!attempt.getEmployeeId().equals(me.getId())) {
            throw new AccessDeniedException("Unauthorized attempt access.");
        }

        if (!attempt.isInProgress()) {
            return Map.of(
                    "status", attempt.getStatus(),
                    "remainingSeconds", 0L,
                    "redirectUrl", "/delivery/attempts/" + attemptId + "/summary"
            );
        }

        // Check in first: time lost while the connection was down is given back before the deadline is checked.
        LocalDateTime now = LocalDateTime.now();
        AssessmentTest hbTest = testRepository.findById(attempt.getTestId()).orElse(null);
        proctoringPolicy.onHeartbeat(attempt, hbTest, request.getRemoteAddr(), now);
        attemptRepository.save(attempt);

        if (attempt.isExpired()) {
            Attempt submitted = deliveryService.submitAttempt(attemptId, me);
            return Map.of(
                    "status", submitted.getStatus(),
                    "remainingSeconds", 0L,
                    "redirectUrl", "/delivery/attempts/" + attemptId + "/summary?timeout=true"
            );
        }

        long rem = Math.max(0L, ChronoUnit.SECONDS.between(now, attempt.getDeadlineAt()));
        long deadlineMs = attempt.getDeadlineAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        long paused = attempt.getPausedUntil() == null ? 0L : Math.max(0L, ChronoUnit.SECONDS.between(now, attempt.getPausedUntil()));
        return Map.of(
                "status", Attempt.STATUS_IN_PROGRESS,
                "remainingSeconds", rem,
                "deadlineEpochMs", deadlineMs,
                "tabSwitches", attempt.getTabSwitches(),
                "pausedSeconds", paused
        );
    }

    @PostMapping("/attempts/{id:\\d+}/event")
    @ResponseBody
    public ProctoringService.ProctorEventOutcome recordEvent(@PathVariable("id") Long attemptId,
                                                            @RequestParam("kind") String kind,
                                                            @RequestParam(value = "detail", required = false, defaultValue = "") String detail,
                                                            Principal principal) {
        Employee me = currentUser.get(principal);
        return proctoringService.recordEventAndEvaluate(attemptId, me, kind, detail);
    }

    @PostMapping("/attempts/{id:\\d+}/snapshot")
    @ResponseBody
    public Map<String, Object> snapshot(@PathVariable("id") Long attemptId,
                                        @RequestParam("file") MultipartFile file,
                                        @RequestParam(value = "purpose", required = false, defaultValue = "periodic") String purpose,
                                        Principal principal) throws Exception {
        Employee me = currentUser.get(principal);
        Long mediaId = proctoringService.saveSnapshot(attemptId, me, file, purpose);
        return Map.of("ok", true, "mediaId", mediaId == null ? 0L : mediaId);
    }

    @PostMapping("/attempts/{id:\\d+}/behavior-event")
    @ResponseBody
    public Map<String, Object> recordBehaviorEvent(@PathVariable("id") Long attemptId,
                                                   @RequestParam("kind") String kind,
                                                   @RequestParam(value = "itemId", required = false) Long itemId,
                                                   @RequestParam(value = "value", required = false, defaultValue = "") String value,
                                                   Principal principal) {
        Employee me = currentUser.get(principal);
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));
        if (!attempt.getEmployeeId().equals(me.getId())) {
            throw new AccessDeniedException("Unauthorized attempt access.");
        }
        String safeKind = kind == null ? "" : kind.trim().toLowerCase(java.util.Locale.ROOT);
        Set<String> allowedKinds = Set.of("item_leave", "mark_review", "inactivity_alert", "solution_item_view", "solution_close");
        if (!allowedKinds.contains(safeKind)) {
            return Map.of("ok", false, "error", "Unsupported behavior event kind");
        }
        String safeVal = value == null ? "" : (value.length() > 900 ? value.substring(0, 900) : value);
        Long validQuestionId = (itemId != null && questionRepository.existsById(itemId)) ? itemId : null;
        deliveryService.recordAttemptEvent(attemptId, validQuestionId, safeKind, safeVal);
        return Map.of("ok", true);
    }

    @PostMapping("/attempts/{id:\\d+}/lang")
    @ResponseBody
    public Map<String, Object> setDisplayLanguage(@PathVariable("id") Long attemptId,
                                                  @RequestParam("lang") String lang,
                                                  Principal principal) {
        Employee me = currentUser.get(principal);
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));
        if (!attempt.getEmployeeId().equals(me.getId())) {
            throw new AccessDeniedException("Unauthorized attempt access.");
        }
        String norm = "MR".equalsIgnoreCase(lang) ? "MR" : ("BOTH".equalsIgnoreCase(lang) ? "BOTH" : "EN");
        attempt.setDisplayLang(norm);
        attemptRepository.save(attempt);
        return Map.of("ok", true, "displayLang", norm);
    }

    @PostMapping("/attempts/{id:\\d+}/items/{position:\\d+}/audio")
    @ResponseBody
    public Map<String, Object> uploadAudioResponse(@PathVariable("id") Long attemptId,
                                                   @PathVariable("position") int position,
                                                   @RequestParam("file") MultipartFile file,
                                                   Principal principal) throws Exception {
        Employee me = currentUser.get(principal);
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));
        if (!attempt.getEmployeeId().equals(me.getId())) {
            throw new AccessDeniedException("Unauthorized attempt access.");
        }
        if (!attempt.isInProgress()) {
            throw new IllegalStateException("Attempt is no longer open for responses.");
        }
        Media media = mediaService.store(me, file);
        if (!"audio".equalsIgnoreCase(media.getKind())) {
            throw new IllegalArgumentException("Only audio files (WAV, MP3, WebM, OGG, M4A/AAC) are accepted for audio_response items.");
        }
        AttemptItem item = attemptItemRepository.findByAttemptIdAndPosition(attemptId, position)
                .orElseThrow(() -> new IllegalArgumentException("Attempt item not found at position " + position));
        item.setResponseMediaId(media.getId());
        item.setAnsweredAt(LocalDateTime.now());
        attemptItemRepository.save(item);
        return Map.of("ok", true, "mediaId", media.getId(), "url", "/media/" + media.getId());
    }

    @PostMapping("/attempts/{id:\\d+}/submit")
    public String submitAttempt(@PathVariable("id") Long attemptId,
                                @RequestParam(value = "position", required = false) Integer position,
                                @RequestParam(value = "selectedOptions", required = false) String selectedOptions,
                                @RequestParam(value = "answeredText", required = false) String answeredText,
                                @RequestParam(value = "timeSpentSeconds", required = false, defaultValue = "0") int timeSpentSeconds,
                                Principal principal) {
        Employee me = currentUser.get(principal);
        if (position != null && position > 0 && (selectedOptions != null || answeredText != null)) {
            deliveryService.recordAnswer(attemptId, me, position, selectedOptions, answeredText, timeSpentSeconds);
        }
        deliveryService.submitAttempt(attemptId, me);
        return "redirect:/delivery/attempts/" + attemptId + "/summary";
    }

    @PostMapping("/attempts/{id:\\d+}/submit-async")
    @ResponseBody
    public Map<String, Object> submitAsync(@PathVariable("id") Long attemptId,
                                           @RequestParam(value = "position", required = false) Integer position,
                                           @RequestParam(value = "selectedOptions", required = false) String selectedOptions,
                                           @RequestParam(value = "answeredText", required = false) String answeredText,
                                           @RequestParam(value = "timeSpentSeconds", required = false, defaultValue = "0") int timeSpentSeconds,
                                           Principal principal) {
        Employee me = currentUser.get(principal);
        if (position != null && position > 0 && (selectedOptions != null || answeredText != null)) {
            deliveryService.recordAnswer(attemptId, me, position, selectedOptions, answeredText, timeSpentSeconds);
        }
        Attempt attempt = deliveryService.submitAttempt(attemptId, me);
        return Map.of(
                "ok", true,
                "status", attempt.getStatus(),
                "redirectUrl", "/delivery/attempts/" + attemptId + "/summary"
        );
    }

    @GetMapping("/attempts/{id:\\d+}/summary")
    public String summary(@PathVariable("id") Long attemptId,
                          @RequestParam(value = "locked", required = false) Boolean locked,
                          @RequestParam(value = "timeout", required = false) Boolean timeout,
                          @RequestParam(value = "appealed", required = false) Boolean appealed,
                          Principal principal,
                          Model model) {
        Employee me = currentUser.get(principal);
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        boolean isPrivilegedViewer = me.isSystemAdmin()
                || accessService.hasAny(me.getId(), "test.proctor", "access.manage", "test.manage");
        if (!attempt.getEmployeeId().equals(me.getId()) && !isPrivilegedViewer) {
            throw new AccessDeniedException("Unauthorized summary access.");
        }

        if (attempt.isInProgress() && attempt.getEmployeeId().equals(me.getId())) {
            return "redirect:/delivery/attempts/" + attemptId;
        }

        Employee owner = employeeRepository.findById(attempt.getEmployeeId()).orElse(me);
        AssessmentTest test = testRepository.findById(attempt.getTestId()).orElse(null);
        List<AttemptItem> items = deliveryService.getItems(attemptId);
        TimingAnalysisService.TimingSummary timing = timingAnalysisService.analyse(attempt, items);

        long answeredItems = items.stream()
                .filter(it -> (it.getSelectedOptions() != null && !it.getSelectedOptions().isBlank())
                        || (it.getAnsweredText() != null && !it.getAnsweredText().isBlank())
                        || it.getResponseMediaId() != null)
                .count();
        long correctItems = items.stream()
                .filter(it -> Boolean.TRUE.equals(it.getIsCorrect()))
                .count();
        boolean hasPendingManual = items.stream()
                .anyMatch(it -> it.getIsCorrect() == null
                        && ((it.getAnsweredText() != null && !it.getAnsweredText().isBlank())
                        || it.getResponseMediaId() != null));

        boolean hasOpenAppeal = accessRequestRepository.findByEmpIdOrderByCreatedAtDesc(owner.getEmpId()).stream()
                .anyMatch(r -> AccessRequest.TYPE_EXAM_REOPEN.equals(r.getRequestType())
                        && attemptId.equals(r.getTargetId())
                        && AccessRequest.STATUS_PENDING.equals(r.getStatus()));

        boolean isOwner = attempt.getEmployeeId().equals(me.getId());
        boolean lockedOut = Attempt.STATUS_FLAGGED.equalsIgnoreCase(attempt.getStatus())
                || Attempt.STATUS_VOID.equalsIgnoreCase(attempt.getStatus());
        // Worked solutions exist only for practice papers. Official papers are built from sealed items,
        // so nobody (candidate, proctor or admin) can page through their questions and answers afterwards.
        boolean canReview = !lockedOut
                && test != null
                && test.isPractice()
                && Attempt.STATUS_SCORED.equalsIgnoreCase(attempt.getStatus());

        model.addAttribute("attempt", attempt);
        model.addAttribute("test", test);
        model.addAttribute("employee", owner);
        model.addAttribute("isOwner", isOwner);
        model.addAttribute("isPrivilegedViewer", isPrivilegedViewer);
        model.addAttribute("allowedMinutes", test != null ? test.getDurationMinutes() : null);
        model.addAttribute("timing", timing);
        model.addAttribute("items", items);
        model.addAttribute("totalItems", items.size());
        model.addAttribute("answeredItems", answeredItems);
        model.addAttribute("correctItems", correctItems);
        model.addAttribute("hasPendingManual", hasPendingManual);
        model.addAttribute("lockedBanner", Boolean.TRUE.equals(locked) || Attempt.STATUS_FLAGGED.equalsIgnoreCase(attempt.getStatus()));
        model.addAttribute("timeoutBanner", Boolean.TRUE.equals(timeout));
        model.addAttribute("appealSubmitted", Boolean.TRUE.equals(appealed) || hasOpenAppeal);
        boolean seeAnswers = !lockedOut && canSeeAnswers(attempt, test);
        List<TopicResult> topics = topicResults(items);
        model.addAttribute("canReview", seeAnswers);
        model.addAttribute("reviewItems", seeAnswers ? buildReviewItems(items) : List.of());
        model.addAttribute("topicResults", topics);
        model.addAttribute("answersOpenAt", test != null && !test.isPractice() ? test.getEndAt() : null);
        model.addAttribute("resultPending", Attempt.STATUS_FLAGGED.equalsIgnoreCase(attempt.getStatus()) || hasPendingManual);
        long pendingTests = 0;
        if (candidateTests != null && isOwner) {
            pendingTests = candidateTests.cards(owner).stream().filter(c -> c.isTodo() && c.canStart()).count();
        }
        model.addAttribute("pendingTests", pendingTests);
        model.addAttribute("behaviorReport", behaviorAnalyticsService.generateReport(attempt, isPrivilegedViewer));
        if (deliveryService != null && isOwner && seeAnswers) {
            deliveryService.recordAttemptEvent(attemptId, null, "solution_open", "summary");
        }
        return "delivery/summary";
    }

    @PostMapping("/attempts/{id:\\d+}/appeal")
    public String submitAppeal(@PathVariable("id") Long attemptId,
                               @RequestParam("reason") String reason,
                               Principal principal,
                               RedirectAttributes redirect) {
        Employee me = currentUser.get(principal);
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        if (!attempt.getEmployeeId().equals(me.getId())) {
            throw new AccessDeniedException("Only the candidate can submit an appeal for this attempt.");
        }
        if (!Attempt.STATUS_FLAGGED.equalsIgnoreCase(attempt.getStatus())) {
            redirect.addFlashAttribute("errorMsg", "Appeals can only be submitted for flagged attempts awaiting proctor review.");
            return "redirect:/delivery/attempts/" + attemptId + "/summary";
        }
        boolean alreadyPending = accessRequestRepository.findByEmpIdOrderByCreatedAtDesc(me.getEmpId()).stream()
                .anyMatch(r -> AccessRequest.TYPE_EXAM_REOPEN.equals(r.getRequestType())
                        && attemptId.equals(r.getTargetId())
                        && AccessRequest.STATUS_PENDING.equals(r.getStatus()));
        if (alreadyPending) {
            redirect.addFlashAttribute("errorMsg", "An appeal for this attempt is already pending review.");
            return "redirect:/delivery/attempts/" + attemptId + "/summary?appealed=true";
        }

        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty()) {
            redirect.addFlashAttribute("errorMsg", "Please enter an explanation before submitting your appeal.");
            return "redirect:/delivery/attempts/" + attemptId + "/summary";
        }
        if (trimmed.length() > 1000) {
            trimmed = trimmed.substring(0, 1000);
        }

        AccessRequest req = new AccessRequest(AccessRequest.TYPE_EXAM_REOPEN, me.getEmpId(), me.getNameEn(), trimmed);
        req.setEmail(me.getEmail());
        req.setMobile(me.getMobile());
        req.setDepartment(me.getDepartment());
        req.setDesignation(me.getDesignation());
        req.setTargetId(attemptId);
        accessRequestRepository.save(req);

        auditService.record(me.getEmpId(), "exam_appeal_submitted", "attempt", attemptId.toString(), trimmed);
        redirect.addFlashAttribute("successMsg", "Your explanation has been forwarded to the Proctor & Assessment Cell.");
        return "redirect:/delivery/attempts/" + attemptId + "/summary?appealed=true";
    }

    @GetMapping("/attempts/{id:\\d+}/review")
    public String reviewAttempt(@PathVariable("id") Long attemptId,
                                Principal principal,
                                Model model) {
        Employee me = currentUser.get(principal);
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));

        boolean isPrivilegedViewer = me.isSystemAdmin()
                || accessService.hasAny(me.getId(), "test.proctor", "access.manage", "test.manage");
        if (!attempt.getEmployeeId().equals(me.getId()) && !isPrivilegedViewer) {
            throw new AccessDeniedException("Unauthorized solution review access.");
        }

        if (attempt.isInProgress()) {
            return "redirect:/delivery/attempts/" + attemptId;
        }

        // Answers now sit on the result page itself (All / Wrong / Correct). The old link is refused
        // while answers are closed (flagged, not scored, or the test still open), as before.
        AssessmentTest test = testRepository.findById(attempt.getTestId()).orElse(null);
        if (!isPrivilegedViewer && !canSeeAnswers(attempt, test)) {
            throw new AccessDeniedException("Answers for this attempt are not open.");
        }
        return "redirect:/delivery/attempts/" + attemptId + "/summary#answers";
    }

    /** The development plan for one test: what to study per weak topic first, then only the questions answered wrong. */
    @GetMapping("/attempts/{id:\\d+}/idp")
    public String attemptIdp(@PathVariable("id") Long attemptId, Principal principal, Model model) {
        Employee me = currentUser.get(principal);
        Attempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));
        boolean isPrivilegedViewer = me.isSystemAdmin()
                || accessService.hasAny(me.getId(), "test.proctor", "access.manage", "test.manage");
        if (!attempt.getEmployeeId().equals(me.getId()) && !isPrivilegedViewer) {
            throw new AccessDeniedException("Unauthorized access.");
        }
        if (attempt.isInProgress()) {
            return "redirect:/delivery/attempts/" + attemptId;
        }
        AssessmentTest test = testRepository.findById(attempt.getTestId()).orElse(null);
        boolean lockedOut = Attempt.STATUS_FLAGGED.equalsIgnoreCase(attempt.getStatus())
                || Attempt.STATUS_VOID.equalsIgnoreCase(attempt.getStatus());
        List<AttemptItem> items = deliveryService.getItems(attemptId);
        List<TopicResult> topics = topicResults(items);
        boolean seeAnswers = !lockedOut && canSeeAnswers(attempt, test);
        List<ReviewItem> wrong = seeAnswers
                ? buildReviewItems(items).stream().filter(r -> Boolean.FALSE.equals(r.item().getIsCorrect())).toList()
                : List.of();
        model.addAttribute("attempt", attempt);
        model.addAttribute("test", test);
        model.addAttribute("topicResults", topics);
        model.addAttribute("resourcesByComp", resourcesFor(topics));
        model.addAttribute("wrongItems", wrong);
        model.addAttribute("canReview", seeAnswers);
        model.addAttribute("answersOpenAt", test != null && !test.isPractice() ? test.getEndAt() : null);
        return "delivery/attempt_idp";
    }

    private List<QuestionOption> orderOptions(List<QuestionOption> rawOptions, String shuffledOptionIds) {
        if (shuffledOptionIds == null || shuffledOptionIds.isBlank() || rawOptions.isEmpty()) {
            return rawOptions;
        }
        Map<Long, QuestionOption> byId = rawOptions.stream()
                .collect(Collectors.toMap(QuestionOption::getId, o -> o));
        List<QuestionOption> ordered = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (String part : shuffledOptionIds.split(",")) {
            try {
                Long oid = Long.parseLong(part.trim());
                QuestionOption opt = byId.get(oid);
                if (opt != null && seen.add(oid)) {
                    ordered.add(opt);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        // Option pool (SRS D1): options not drawn for this instance stay hidden. Only an instance with no
        // readable list at all falls back to every option.
        return ordered.isEmpty() ? rawOptions : ordered;
    }
}
