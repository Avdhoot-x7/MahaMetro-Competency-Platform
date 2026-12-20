package in.mahametro.competency.delivery;

import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.Principal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Controller for the dedicated Formative Practice Drills experience.
 * Untimed, low-stakes self-paced learning with immediate pedagogical feedback,
 * submission at any point, and comprehensive solution ledgers.
 */
@Controller
public class PracticeController {

    public record PracticeSection(
            String key,
            String titleEn,
            String titleMr,
            String icon,
            String descriptionEn,
            String coeResourceUrl,
            long availableQuestions
    ) {}

    public static class QuestionView {
        private final Question question;
        private final List<QuestionOption> options;
        private final String stemHtml;
        private final String renderMode;
        private final String mediaUrl;
        private final String mediaKind;

        public QuestionView(Question question, List<QuestionOption> options) {
            this.question = question;
            this.options = options != null ? options : Collections.emptyList();
            in.mahametro.competency.questions.QuestionView base =
                    new in.mahametro.competency.questions.QuestionView(question, this.options);
            this.stemHtml = base.getHtml();
            this.mediaUrl = base.getMediaUrl();
            this.mediaKind = base.getMediaKind();
            String qt = question.getQtype() != null ? question.getQtype().toLowerCase(Locale.ROOT) : "single";
            if (!this.options.isEmpty()) {
                if ("multi".equals(qt)) {
                    this.renderMode = "MULTI";
                } else if ("sequence".equals(qt) && this.options.stream().anyMatch(o -> o.getSeqPosition() != null)) {
                    this.renderMode = "SEQUENCE";
                } else if ("match".equals(qt) && this.options.stream().anyMatch(o -> o.getMatchEn() != null && !o.getMatchEn().isBlank())) {
                    this.renderMode = "MATCH";
                } else {
                    this.renderMode = "RADIO";
                }
            } else if ("numeric".equals(qt)) {
                this.renderMode = "NUMERIC";
            } else {
                this.renderMode = "TEXT";
            }
        }

        public List<String> getMatchTargets() {
            if (!"MATCH".equals(renderMode)) {
                return Collections.emptyList();
            }
            List<String> targets = new ArrayList<>(options.stream()
                    .map(QuestionOption::getMatchEn)
                    .filter(s -> s != null && !s.isBlank())
                    .distinct()
                    .toList());
            Collections.sort(targets);
            return targets;
        }

        public Question getQuestion() { return question; }
        public List<QuestionOption> getOptions() { return options; }
        public String getStemHtml() { return stemHtml; }
        public String getRenderMode() { return renderMode; }
        public String getMediaUrl() { return mediaUrl; }
        public String getMediaKind() { return mediaKind; }
    }

    public static class PracticeResultItem {
        private final Question question;
        private final String stemHtml;
        private final List<QuestionOption> options;
        private final Long selectedOptionId;
        private final Set<Long> selectedOptionIds;
        private final String answeredText;
        private final QuestionOption selectedOption;
        private final QuestionOption correctOption;
        private final boolean correct;
        private final boolean attempted;

        public PracticeResultItem(Question question,
                                  List<QuestionOption> options,
                                  Long selectedOptionId,
                                  Set<Long> selectedOptionIds,
                                  String answeredText,
                                  QuestionOption selectedOption,
                                  QuestionOption correctOption,
                                  boolean correct,
                                  boolean attempted) {
            this.question = question;
            this.stemHtml = in.mahametro.competency.questions.QuestionTextRenderer.toHtml(question.getStemEn());
            this.options = options;
            this.selectedOptionId = selectedOptionId;
            this.selectedOptionIds = selectedOptionIds != null ? selectedOptionIds : Collections.emptySet();
            this.answeredText = answeredText != null ? answeredText : "";
            this.selectedOption = selectedOption;
            this.correctOption = correctOption;
            this.correct = correct;
            this.attempted = attempted;
        }

        public Question getQuestion() { return question; }
        public String getStemHtml() { return stemHtml; }
        public List<QuestionOption> getOptions() { return options; }
        public Long getSelectedOptionId() { return selectedOptionId; }
        public Set<Long> getSelectedOptionIds() { return selectedOptionIds; }
        public String getAnsweredText() { return answeredText; }
        public QuestionOption getSelectedOption() { return selectedOption; }
        public QuestionOption getCorrectOption() { return correctOption; }
        public boolean isCorrect() { return correct; }
        public boolean isAttempted() { return attempted; }
    }

    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository optionRepository;
    private final AttemptRepository attemptRepository;
    private final AttemptEventRepository attemptEventRepository;
    private final AssessmentTestRepository testRepository;
    private final DeliveryService deliveryService;
    private final CurrentUser currentUser;

    public PracticeController(QuestionRepository questionRepository,
                              QuestionOptionRepository optionRepository,
                              AttemptRepository attemptRepository,
                              AttemptEventRepository attemptEventRepository,
                              AssessmentTestRepository testRepository,
                              DeliveryService deliveryService,
                              CurrentUser currentUser) {
        this.questionRepository = questionRepository;
        this.optionRepository = optionRepository;
        this.attemptRepository = attemptRepository;
        this.attemptEventRepository = attemptEventRepository;
        this.testRepository = testRepository;
        this.deliveryService = deliveryService;
        this.currentUser = currentUser;
    }

    private static final String SESSION_ISSUED_IDS = "PRACTICE_ISSUED_IDS";

    private static final String SESSION_SHOWN_OPTIONS = "practiceShownOptions";
    private static final Set<String> VALID_SECTIONS = Set.of(
            "train_ops", "station_control", "signaling_telecom",
            "rolling_stock", "safety_fire", "workplace_ethics");

    public List<PracticeSection> getSections() {
        return List.of(
                new PracticeSection("train_ops",
                        "Train Operations & Cab Safety",
                        "ट्रेन ऑपरेशन्स आणि कॅब सुरक्षा",
                        "",
                        "Cab inspection, ATP/ATO/RM driving modes, emergency braking, speed restriction compliance, and SPAD prevention protocols.",
                        "",
                        questionRepository.countByTopicNoAndStatus("train_ops", "APPROVED")),
                new PracticeSection("station_control",
                        "Station Control & Revenue Operations",
                        "स्टेशन नियंत्रण आणि महसूल कामकाज",
                        "",
                        "Platform crowd surge management, emergency station evacuation, AFC gate troubleshooting, and passenger accessibility.",
                        "",
                        questionRepository.countByTopicNoAndStatus("station_control", "APPROVED")),
                new PracticeSection("signaling_telecom",
                        "Signaling, Interlocking & Telecom",
                        "सिग्नलिंग, इंटरलॉकिंग आणि टेलिकॉम",
                        "",
                        "Electronic Interlocking (EI), axle counter reset sequences, point failure crank-handle operations, and radio communication protocol.",
                        "",
                        questionRepository.countByTopicNoAndStatus("signaling_telecom", "APPROVED")),
                new PracticeSection("rolling_stock",
                        "Rolling Stock & Traction Power",
                        "रोलिंग स्टॉक आणि ट्रॅक्शन वीज",
                        "",
                        "Brake system isolation procedures, pantograph/25 kV OHE faults, auxiliary power, door interlocks, and HVAC controls.",
                        "",
                        questionRepository.countByTopicNoAndStatus("rolling_stock", "APPROVED")),
                new PracticeSection("safety_fire",
                        "Safety Protocols, Fire & Emergency Response",
                        "सुरक्षा कार्यपद्धती, अग्निशामन व आपत्कालीन कृती",
                        "",
                        "Tunnel fire response, passenger detrainment on viaducts, basic life support / CPR / AED, electrical panel fire, and STOP-work authority.",
                        "",
                        questionRepository.countByTopicNoAndStatus("safety_fire", "APPROVED")),
                new PracticeSection("workplace_ethics",
                        "Workplace Ethics, PoSH & Conduct",
                        "कामाच्या ठिकाणची नैतिकता, PoSH आणि आचारसंहिता",
                        "",
                        "Prevention of Sexual Harassment (PoSH), anti-corruption, conflict of interest, inclusion, passenger dignity, and whistleblower protections.",
                        "",
                        questionRepository.countByTopicNoAndStatus("workplace_ethics", "APPROVED"))
        );
    }

    private PracticeCatalogService catalog;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCatalog(PracticeCatalogService catalog) {
        this.catalog = catalog;
    }

    /** Practice drill rows (competency name on the left, its drills to the right) for this person. */
    public List<PracticeCatalogService.Row> drillRows(Employee me) {
        return catalog == null ? List.of() : catalog.rows(me);
    }

    private PracticeSection sectionFor(String topicNo, List<PracticeSection> sections, String fallbackTitle) {
        if (topicNo != null && topicNo.startsWith("comp:") && catalog != null) {
            return new PracticeSection(topicNo, catalog.titleFor(topicNo), "", "", "Competency practice drill", "", 0);
        }
        return sections.stream()
                .filter(s -> s.key().equalsIgnoreCase(topicNo))
                .findFirst()
                .orElse(new PracticeSection(topicNo, fallbackTitle, "मेट्रो सराव", "", "Comprehensive formative questions", "", 0));
    }

    @GetMapping("/practice")
    public String practiceHub(Principal principal, Model model) {
        Employee me = currentUser.get(principal);
        if (!me.isAssessee() || me.isSystemAdmin()) {
            throw new AccessDeniedException("Practice Hub is only available to operational assessee personnel.");
        }
        model.addAttribute("employee", me);
        model.addAttribute("sections", getSections());
        model.addAttribute("drillRows", drillRows(me));
        return "practice/hub";
    }

    @GetMapping("/practice/start")
    public String startPractice(@RequestParam("topic") String topicNo,
                                @RequestParam(value = "limit", defaultValue = "50") int limit,
                                HttpSession session,
                                Principal principal,
                                Model model) {
        Employee me = currentUser.get(principal);
        if (!me.isAssessee() || me.isSystemAdmin()) {
            throw new AccessDeniedException("Practice Hub is only available to operational assessee personnel.");
        }
        model.addAttribute("employee", me);

        List<PracticeSection> sections = getSections();
        PracticeSection currentSection = sectionFor(topicNo, sections, "General Metro Operations Practice");
        model.addAttribute("section", currentSection);

        int safeLimit = Math.max(1, Math.min(100, limit));
        List<Question> drill = catalog == null ? null : catalog.questionsFor(topicNo);
        List<Question> questions = drill != null ? new ArrayList<>(drill) : ("general".equalsIgnoreCase(topicNo) || topicNo == null || topicNo.isBlank()
                ? questionRepository.findByStatus(Question.APPROVED)
                : questionRepository.findByTopicNoAndStatus(topicNo, Question.APPROVED))
                .stream()
                // Practice shows answers and explanations, so it may only ever use the practice pool.
                .filter(in.mahametro.competency.questions.QuestionSeal::isPracticePool)
                .collect(java.util.stream.Collectors.toList());

        if (questions.size() > safeLimit) {
            questions = questions.subList(0, safeLimit);
        }

        List<QuestionView> questionViews = new ArrayList<>();
        Set<Long> issuedIds = new HashSet<>();
        // SRS D1: practice also shows a fresh set of 4 options from the item's pool each time.
        java.util.Map<Long, String> shownOptions = new java.util.HashMap<>();
        java.util.Random draw = new java.util.Random();
        for (Question q : questions) {
            issuedIds.add(q.getId());
            List<QuestionOption> options = optionRepository.findByQuestionIdOrderByOrdAsc(q.getId());
            List<Long> shownIds = OptionDraw.draw(q.getQtype(), options, false, draw, Set.of());
            shownOptions.put(q.getId(), shownIds.stream().map(String::valueOf).collect(Collectors.joining(",")));
            Set<Long> shownSet = new HashSet<>(shownIds);
            questionViews.add(new QuestionView(q, options.stream().filter(o -> shownSet.contains(o.getId())).toList()));
        }
        session.setAttribute(SESSION_ISSUED_IDS, issuedIds);
        session.setAttribute(SESSION_SHOWN_OPTIONS, shownOptions);

        // Spec §7: Emit practice_start event on candidate's most recent attempt if present, and create PRACTICE session log
        if (!questions.isEmpty()) {
            Long firstQId = questions.get(0).getId();
            attemptRepository.findByEmployeeIdOrderByStartedAtDesc(me.getId()).stream()
                    .findFirst()
                    .ifPresent(latest -> attemptEventRepository.save(
                            new AttemptEvent(latest.getId(), firstQId, "practice_start",
                                    topicNo != null ? topicNo : "general", LocalDateTime.now())));
            testRepository.findAll().stream()
                    .filter(AssessmentTest::isPractice)
                    .findFirst()
                    .ifPresent(pracTest -> {
                        Attempt pracAttempt = new Attempt(pracTest.getId(), me.getId(), AssessmentTest.KIND_PRACTICE,
                                System.nanoTime(), LocalDateTime.now().plusMinutes(60));
                        pracAttempt.setStatus(Attempt.STATUS_SUBMITTED);
                        pracAttempt.setSubmittedAt(LocalDateTime.now());
                        pracAttempt = attemptRepository.save(pracAttempt);
                        attemptEventRepository.save(new AttemptEvent(pracAttempt.getId(), firstQId, "practice_start",
                                topicNo != null ? topicNo : "general", LocalDateTime.now()));
                    });
        }

        model.addAttribute("questions", questionViews);
        model.addAttribute("totalCount", questionViews.size());
        return "practice/player";
    }

    @PostMapping("/practice/submit")
    public String submitPractice(HttpServletRequest request,
                                 HttpSession session,
                                 @RequestParam("topicNo") String topicNo,
                                 Principal principal,
                                 Model model) {
        Employee me = currentUser.get(principal);
        if (!me.isAssessee() || me.isSystemAdmin()) {
            throw new AccessDeniedException("Practice Hub is only available to operational assessee personnel.");
        }
        model.addAttribute("employee", me);

        @SuppressWarnings("unchecked")
        Set<Long> sessionIssuedIds = (Set<Long>) session.getAttribute(SESSION_ISSUED_IDS);
        @SuppressWarnings("unchecked")
        java.util.Map<Long, String> sessionShownOptions = (java.util.Map<Long, String>) session.getAttribute(SESSION_SHOWN_OPTIONS);

        List<PracticeSection> sections = getSections();
        PracticeSection currentSection = sectionFor(topicNo, sections, "Metro Operations Practice");
        model.addAttribute("section", currentSection);

        String[] questionIdParams = request.getParameterValues("questionIds");
        List<PracticeResultItem> resultItems = new ArrayList<>();
        Set<Long> seenIds = new HashSet<>();
        int attemptedCount = 0;
        int correctCount = 0;

        if (questionIdParams != null) {
            int maxItems = Math.min(questionIdParams.length, 100);
            for (int idx = 0; idx < maxItems; idx++) {
                String qIdStr = questionIdParams[idx];
                try {
                    Long qId = Long.parseLong(qIdStr.trim());
                    if (!seenIds.add(qId)) continue;
                    Question q = questionRepository.findById(qId).orElse(null);
                    if (q == null || !Question.APPROVED.equalsIgnoreCase(q.getStatus())) continue;
                    if (!in.mahametro.competency.questions.QuestionSeal.isPracticePool(q)) continue;
                    boolean allowed = sessionIssuedIds != null
                            ? sessionIssuedIds.contains(qId)
                            : (q.getTopicNo() != null && VALID_SECTIONS.contains(q.getTopicNo()));
                    if (!allowed) continue;

                    String shownIds = sessionShownOptions != null ? sessionShownOptions.getOrDefault(qId, "") : "";
                    AttemptItem shownInstance = new AttemptItem(0L, q.getId(), 0, q.getCompetencyCode(),
                            q.getTopicNo(), q.getQtype(), BigDecimal.ONE, shownIds);
                    List<QuestionOption> options = DeliveryService.shownOptions(shownInstance,
                            optionRepository.findByQuestionIdOrderByOrdAsc(q.getId()));
                    String qt = q.getQtype() != null ? q.getQtype().toLowerCase(Locale.ROOT) : "single";

                    Long selectedOptionId = null;
                    Set<Long> selectedOptionIds = new HashSet<>();
                    QuestionOption selectedOption = null;
                    String answeredText = "";
                    boolean isAttempted = false;
                    boolean isCorrect = false;

                    QuestionOption correctOption = options.stream()
                            .filter(QuestionOption::isCorrect)
                            .findFirst()
                            .orElse(null);

                    boolean isMatch = "match".equals(qt) && options.stream().anyMatch(o -> o.getMatchEn() != null && !o.getMatchEn().isBlank());
                    boolean isSeq = "sequence".equals(qt) && options.stream().anyMatch(o -> o.getSeqPosition() != null);

                    if (isMatch) {
                        String rawText = request.getParameter("text_answer_" + qId);
                        answeredText = rawText != null ? rawText.trim() : "";
                        isAttempted = !answeredText.isEmpty() && answeredText.contains("=");
                    } else if (isSeq) {
                        String rawSeq = request.getParameter("seq_answer_" + qId);
                        answeredText = rawSeq != null ? rawSeq.trim() : "";
                        isAttempted = !answeredText.isEmpty();
                    } else if (!options.isEmpty()) {
                        String[] rawSelections = request.getParameterValues("answer_" + qId);
                        if (rawSelections != null) {
                            for (String s : rawSelections) {
                                if (s != null && !s.isBlank()) {
                                    try {
                                        selectedOptionIds.add(Long.parseLong(s.trim()));
                                    } catch (NumberFormatException ignored) {}
                                }
                            }
                        }
                        isAttempted = !selectedOptionIds.isEmpty();
                        if (isAttempted) {
                            selectedOptionId = selectedOptionIds.iterator().next();
                            Long firstId = selectedOptionId;
                            selectedOption = options.stream()
                                    .filter(opt -> opt.getId().equals(firstId))
                                    .findFirst()
                                    .orElse(null);
                        }
                    } else {
                        String rawText = request.getParameter("text_answer_" + qId);
                        answeredText = rawText != null ? rawText.trim() : "";
                        isAttempted = !answeredText.isEmpty();
                    }

                    if (isAttempted) {
                        attemptedCount++;
                        AttemptItem evalItem = new AttemptItem(0L, q.getId(), idx + 1, q.getCompetencyCode(),
                                q.getTopicNo(), qt, BigDecimal.ONE, shownIds);
                        if (isSeq) {
                            evalItem.setSelectedOptions(answeredText);
                        } else if (!selectedOptionIds.isEmpty()) {
                            evalItem.setSelectedOptions(selectedOptionIds.stream().map(String::valueOf)
                                    .collect(Collectors.joining(",")));
                        }
                        evalItem.setAnsweredText(answeredText);
                        BigDecimal awarded = deliveryService.calculateItemScore(evalItem, q, options);
                        if ("sjt".equals(qt)) {
                            isCorrect = awarded.compareTo(BigDecimal.valueOf(0.8)) >= 0;
                        } else {
                            isCorrect = Boolean.TRUE.equals(evalItem.getIsCorrect());
                        }
                    }

                    if (isCorrect) {
                        correctCount++;
                    }

                    resultItems.add(new PracticeResultItem(
                            q,
                            options,
                            selectedOptionId,
                            selectedOptionIds,
                            answeredText,
                            selectedOption,
                            correctOption,
                            isCorrect,
                            isAttempted
                    ));
                } catch (NumberFormatException ignored) {}
            }
        }

        if (catalog != null && !resultItems.isEmpty()) {
            Map<String, double[]> byComp = new HashMap<>();
            for (PracticeResultItem ri : resultItems) {
                String code = ri.getQuestion().getCompetencyCode();
                if (code == null) continue;
                double[] ct = byComp.computeIfAbsent(code, k -> new double[2]);
                if (ri.isCorrect()) ct[0]++;
                ct[1]++;
            }
            catalog.recordScores(me.getId(), byComp);
        }

        int totalCount = resultItems.size();
        int incorrectCount = attemptedCount - correctCount;
        int unattemptedCount = totalCount - attemptedCount;
        double scorePct = totalCount > 0 ? (correctCount * 100.0 / totalCount) : 0.0;
        double accuracyPct = attemptedCount > 0 ? (correctCount * 100.0 / attemptedCount) : 0.0;

        String performanceBand;
        String bandColor;
        if (scorePct >= 80.0) {
            performanceBand = "High Proficiency (Mastered)";
            bandColor = "#059669";
        } else if (scorePct >= 60.0) {
            performanceBand = "Developing (Approaching Standard)";
            bandColor = "#d97706";
        } else {
            performanceBand = "Needs Reinforcement (Review Recommended)";
            bandColor = "#dc2626";
        }

        model.addAttribute("resultItems", resultItems);
        model.addAttribute("totalCount", totalCount);
        model.addAttribute("attemptedCount", attemptedCount);
        model.addAttribute("correctCount", correctCount);
        model.addAttribute("incorrectCount", incorrectCount);
        model.addAttribute("unattemptedCount", unattemptedCount);
        model.addAttribute("scorePct", String.format(Locale.US, "%.1f", scorePct));
        model.addAttribute("accuracyPct", String.format(Locale.US, "%.1f", accuracyPct));
        model.addAttribute("performanceBand", performanceBand);
        model.addAttribute("bandColor", bandColor);

        return "practice/result";
    }
}
