package in.mahametro.competency.questions;

import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Item Analysis Engine implementing empirical psychometric analysis according to Section 5 & Section 9 of the Spec:
 * - Binary facility p & point-biserial r_pb; mean item score & Pearson item-rest correlation for SJT/partial-credit items
 * - Empirical difficulty_band recalibration & 2-step level-mismatch flagging once stats_n >= 20
 * - Auto-return of weak items (p < 0.30, p > 0.85, r < 0.20, or r < 0) to SME panel (STATUS_REVIEW)
 * - EN vs MR language-bias detection (|p_EN - p_MR| > 0.15 when each n >= 20)
 * - Batched attempt & option lookups to avoid N+1 database queries
 */
@Service
public class ItemAnalysisService {

    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository optionRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final AttemptRepository attemptRepository;
    private final AssessmentTestRepository testRepository;

    public ItemAnalysisService(QuestionRepository questionRepository,
                               QuestionOptionRepository optionRepository,
                               AttemptItemRepository attemptItemRepository,
                               AttemptRepository attemptRepository,
                               AssessmentTestRepository testRepository) {
        this.questionRepository = questionRepository;
        this.optionRepository = optionRepository;
        this.attemptItemRepository = attemptItemRepository;
        this.attemptRepository = attemptRepository;
        this.testRepository = testRepository;
    }

    public static class DistractorStat {
        private final Long optionId;
        private final String label;
        private final String textEn;
        private final boolean correct;
        private final int chooseCount;
        private final double chooseShare;
        private final double correlation;
        private final String misconception;
        private final String flag;

        public DistractorStat(Long optionId, String label, String textEn, boolean correct,
                              int chooseCount, double chooseShare, double correlation,
                              String misconception, String flag) {
            this.optionId = optionId;
            this.label = label;
            this.textEn = textEn;
            this.correct = correct;
            this.chooseCount = chooseCount;
            this.chooseShare = chooseShare;
            this.correlation = correlation;
            this.misconception = misconception;
            this.flag = flag;
        }

        public Long getOptionId() { return optionId; }
        public String getLabel() { return label; }
        public String getTextEn() { return textEn; }
        public boolean isCorrect() { return correct; }
        public int getChooseCount() { return chooseCount; }
        public double getChooseShare() { return chooseShare; }
        public double getCorrelation() { return correlation; }
        public String getMisconception() { return misconception; }
        public String getFlag() { return flag; }
    }

    public static class ItemAnalysisResult {
        private final Long questionId;
        private final String competencyCode;
        private final String stemEn;
        private final String qtype;
        private final String difficultyBand;
        private final String status;
        private final int n;
        private final Double pValue;
        private final Double pointBiserial;
        private final List<DistractorStat> distractors;
        private final List<String> flags;
        private final String action;
        private final boolean negativeDiscrimination;

        public ItemAnalysisResult(Long questionId, String competencyCode, String stemEn,
                                  String qtype, String difficultyBand, String status, int n,
                                  Double pValue, Double pointBiserial, List<DistractorStat> distractors,
                                  List<String> flags, String action, boolean negativeDiscrimination) {
            this.questionId = questionId;
            this.competencyCode = competencyCode;
            this.stemEn = stemEn;
            this.qtype = qtype;
            this.difficultyBand = difficultyBand;
            this.status = status;
            this.n = n;
            this.pValue = pValue;
            this.pointBiserial = pointBiserial;
            this.distractors = distractors;
            this.flags = flags;
            this.action = action;
            this.negativeDiscrimination = negativeDiscrimination;
        }

        public Long getQuestionId() { return questionId; }
        public String getCompetencyCode() { return competencyCode; }
        public String getStemEn() { return stemEn; }
        public String getQtype() { return qtype; }
        public String getDifficultyBand() { return difficultyBand; }
        public String getStatus() { return status; }
        public int getN() { return n; }
        public Double getPValue() { return pValue; }
        public Double getPointBiserial() { return pointBiserial; }
        public List<DistractorStat> getDistractors() { return distractors; }
        public List<String> getFlags() { return flags; }
        public String getAction() { return action; }
        public boolean isNegativeDiscrimination() { return negativeDiscrimination; }
    }

    @Transactional(readOnly = true)
    public List<ItemAnalysisResult> previewAllItemAnalysis() {
        return analyzeAllBatch(false);
    }

    @Transactional
    public List<ItemAnalysisResult> runAllItemAnalysis() {
        return analyzeAllBatch(true);
    }

    private List<ItemAnalysisResult> analyzeAllBatch(boolean persistStats) {
        List<Question> questions = questionRepository.findAll();
        if (questions.isEmpty()) return List.of();

        List<AttemptItem> allItems = attemptItemRepository.findAll();
        Map<Long, List<AttemptItem>> itemsByQuestion = new HashMap<>();
        Set<Long> attemptIds = new HashSet<>();
        for (AttemptItem ai : allItems) {
            itemsByQuestion.computeIfAbsent(ai.getQuestionId(), k -> new ArrayList<>()).add(ai);
            if (ai.getAttemptId() != null) attemptIds.add(ai.getAttemptId());
        }

        Map<Long, Attempt> attemptsById = new HashMap<>();
        if (!attemptIds.isEmpty()) {
            attemptRepository.findAllById(attemptIds).forEach(a -> attemptsById.put(a.getId(), a));
        }

        Map<Long, List<QuestionOption>> optionsByQuestion = new HashMap<>();
        optionRepository.findAll().forEach(o ->
                optionsByQuestion.computeIfAbsent(o.getQuestionId(), k -> new ArrayList<>()).add(o));
        optionsByQuestion.values().forEach(list -> list.sort(Comparator.comparingInt(QuestionOption::getOrd)));

        List<ItemAnalysisResult> results = new ArrayList<>(questions.size());
        for (Question q : questions) {
            List<AttemptItem> rawItems = itemsByQuestion.getOrDefault(q.getId(), List.of());
            List<QuestionOption> opts = optionsByQuestion.getOrDefault(q.getId(), List.of());
            results.add(analyzeQuestionWithData(q, rawItems, attemptsById, opts, persistStats));
        }
        return results;
    }

    @Transactional
    public ItemAnalysisResult analyzeQuestion(Question question, boolean persistStats) {
        List<AttemptItem> rawItems = attemptItemRepository.findByQuestionId(question.getId());
        Set<Long> attemptIds = rawItems.stream().map(AttemptItem::getAttemptId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Attempt> attemptMap = new HashMap<>();
        if (!attemptIds.isEmpty()) {
            attemptRepository.findAllById(attemptIds).forEach(a -> attemptMap.put(a.getId(), a));
            for (Long aid : attemptIds) {
                if (!attemptMap.containsKey(aid)) {
                    attemptRepository.findById(aid).ifPresent(a -> attemptMap.put(aid, a));
                }
            }
        }
        List<QuestionOption> options = optionRepository.findByQuestionIdOrderByOrdAsc(question.getId());
        return analyzeQuestionWithData(question, rawItems, attemptMap, options, persistStats);
    }

    private ItemAnalysisResult analyzeQuestionWithData(Question question,
                                                       List<AttemptItem> rawItems,
                                                       Map<Long, Attempt> attemptMap,
                                                       List<QuestionOption> options,
                                                       boolean persistStats) {
        List<AttemptItem> validItems = new ArrayList<>();
        for (AttemptItem item : rawItems) {
            Attempt att = attemptMap.get(item.getAttemptId());
            if (att != null && !AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(att.getKind())
                    && (Attempt.STATUS_SCORED.equalsIgnoreCase(att.getStatus())
                    || Attempt.STATUS_SUBMITTED.equalsIgnoreCase(att.getStatus()))) {
                validItems.add(item);
            }
        }

        int n = validItems.size();
        if (n == 0) {
            return new ItemAnalysisResult(question.getId(), question.getCompetencyCode(),
                    QuestionSeal.sealed(question) ? QuestionSeal.SEALED_PLACEHOLDER : question.getStemEn(), question.getQtype(), question.getDifficultyBand(),
                    question.getStatus(), 0, null, null, Collections.emptyList(),
                    List.of("No test attempts yet"), "Collect minimum 20 attempts for calibrated psychometrics", false);
        }

        String qtype = question.getQtype() != null ? question.getQtype().toLowerCase(Locale.ROOT) : "single";
        boolean gradedItem = "sjt".equals(qtype) || "sequence".equals(qtype) || "match".equals(qtype)
                || ("multi".equals(qtype) && question.isPartialCredit());

        double sumNormalizedScore = 0.0;
        int correctCount = 0;
        List<Double> itemScores = new ArrayList<>(n);
        List<Double> restScores = new ArrayList<>(n);
        List<Boolean> isCorrectList = new ArrayList<>(n);

        double sumEn = 0.0, sumMr = 0.0;
        int nEn = 0, nMr = 0;

        for (AttemptItem item : validItems) {
            Attempt att = attemptMap.get(item.getAttemptId());
            double maxMarks = item.getMarks() != null && item.getMarks().doubleValue() > 0
                    ? item.getMarks().doubleValue()
                    : (question.getMarks() != null && question.getMarks().doubleValue() > 0 ? question.getMarks().doubleValue() : 1.0);
            double iScore = item.getAwardedScore() != null ? item.getAwardedScore().doubleValue()
                    : (Boolean.TRUE.equals(item.getIsCorrect()) ? maxMarks : 0.0);
            double ratio = Math.max(0.0, Math.min(1.0, iScore / maxMarks));
            boolean binaryCorrect = Boolean.TRUE.equals(item.getIsCorrect()) || ratio >= 0.99;

            if (binaryCorrect) correctCount++;
            sumNormalizedScore += ratio;
            itemScores.add(gradedItem ? ratio : (binaryCorrect ? 1.0 : 0.0));
            isCorrectList.add(binaryCorrect);

            String lang = att != null ? att.getDisplayLang() : "EN";
            if ("MR".equalsIgnoreCase(lang)) {
                sumMr += ratio;
                nMr++;
            } else {
                sumEn += ratio;
                nEn++;
            }

            double totalScore = att != null && att.getScore() != null ? att.getScore().doubleValue() : iScore;
            restScores.add(Math.max(0.0, totalScore - iScore));
        }

        // Spec §9: SJT & partial-credit items use mean item score for p and Pearson item-rest correlation for r
        double p = gradedItem ? (sumNormalizedScore / n) : ((double) correctCount / n);
        p = Math.max(0.0, Math.min(1.0, p));

        Double rPb = 0.0;
        if (n >= 2) {
            if (gradedItem) {
                rPb = pearsonCorrelation(itemScores, restScores);
            } else {
                double meanRest = restScores.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
                double sumSqDiff = 0.0;
                for (double x : restScores) sumSqDiff += (x - meanRest) * (x - meanRest);
                double sX = Math.sqrt(sumSqDiff / (n - 1));

                double sumRest1 = 0.0, sumRest0 = 0.0;
                int n1 = 0, n0 = 0;
                for (int i = 0; i < n; i++) {
                    if (isCorrectList.get(i)) {
                        sumRest1 += restScores.get(i);
                        n1++;
                    } else {
                        sumRest0 += restScores.get(i);
                        n0++;
                    }
                }
                if (sX > 0.0001 && n1 > 0 && n0 > 0 && p > 0 && p < 1.0) {
                    rPb = (((sumRest1 / n1) - (sumRest0 / n0)) / sX) * Math.sqrt(p * (1.0 - p));
                    rPb = Math.max(-1.0, Math.min(1.0, rPb));
                }
            }
        }

        // Distractor analysis
        List<DistractorStat> distractorStats = new ArrayList<>();
        char optLabel = 'A';
        for (QuestionOption opt : options) {
            String optIdStr = String.valueOf(opt.getId());
            int chosen = 0;
            double sumRestChosen = 0.0, sumRestNotChosen = 0.0;
            int nChosen = 0, nNotChosen = 0;

            for (int i = 0; i < n; i++) {
                AttemptItem it = validItems.get(i);
                boolean selected = it.getSelectedOptions() != null && Arrays.stream(it.getSelectedOptions().split(","))
                        .map(String::trim)
                        .anyMatch(optIdStr::equals);
                if (selected) {
                    chosen++;
                    sumRestChosen += restScores.get(i);
                    nChosen++;
                } else {
                    sumRestNotChosen += restScores.get(i);
                    nNotChosen++;
                }
            }

            double share = (double) chosen / n;
            double optCorr = 0.0;
            if (n >= 2 && nChosen > 0 && nNotChosen > 0) {
                double meanRest = restScores.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
                double sumSq = 0.0;
                for (double x : restScores) sumSq += (x - meanRest) * (x - meanRest);
                double s = Math.sqrt(sumSq / (n - 1));
                if (s > 0.0001) {
                    optCorr = (((sumRestChosen / nChosen) - (sumRestNotChosen / nNotChosen)) / s)
                            * Math.sqrt(share * (1.0 - share));
                }
            }

            String dFlag = "";
            if (!opt.isCorrect()) {
                if (n >= 20 && share < 0.05) {
                    dFlag = "Not working (< 5% chosen)";
                } else if (n >= 20 && optCorr > 0.10) {
                    dFlag = "Strong candidates choose it (+corr)";
                }
            }
            distractorStats.add(new DistractorStat(opt.getId(), String.valueOf(optLabel++),
                    opt.getTextEn(), opt.isCorrect(), chosen, share, optCorr, opt.getMisconception(), dFlag));
        }

        List<String> flags = new ArrayList<>();
        String action = "Retain in exam pool (Psychometrics healthy)";
        boolean negDiscrim = false;
        boolean returnToPanel = false;

        if (n < 20) {
            flags.add(String.format("Preliminary sample (N = %d < 20 benchmark)", n));
        }

        if (p < 0.30) {
            flags.add("Too hard (p < 0.30)");
            action = "Back to panel; first check the key is right";
            returnToPanel = true;
        } else if (p > 0.85) {
            flags.add("Too easy (p > 0.85)");
            action = "Back to panel for revision";
            returnToPanel = true;
        }

        if (rPb < 0.0) {
            flags.add("Negative discrimination (r < 0)");
            action = "Remove from exams at once; likely wrong key";
            negDiscrim = true;
            returnToPanel = true;
        } else if (rPb < 0.20 && n >= 20) {
            flags.add("Weak discrimination (r < 0.20)");
            action = "Back to panel for review";
            returnToPanel = true;
        }

        String updatedBand = question.getDifficultyBand();
        if (n >= 20) {
            String empiricalBand = empiricalBandForP(p);
            if (isTwoStepBandMismatch(question.getDifficultyBand(), empiricalBand)) {
                flags.add("Level mismatch (" + question.getDifficultyBand() + " -> " + empiricalBand + ") — review target_level");
            }
            updatedBand = empiricalBand;

            if (nEn >= 20 && nMr >= 20) {
                double pEn = sumEn / nEn;
                double pMr = sumMr / nMr;
                if (Math.abs(pEn - pMr) > 0.15) {
                    flags.add(String.format(Locale.ROOT,
                            "Language bias EN (%.2f) vs MR (%.2f) > 0.15 — review Marathi wording (R10)", pEn, pMr));
                }
            }
        }

        for (DistractorStat ds : distractorStats) {
            if (!ds.isCorrect() && ds.getFlag() != null && !ds.getFlag().isBlank()) {
                flags.add(String.format("Option %s: %s", ds.getLabel(), ds.getFlag()));
            }
        }

        if (persistStats) {
            question.setPValue(Math.round(p * 1000.0) / 1000.0);
            question.setPointBiserial(Math.round(rPb * 1000.0) / 1000.0);
            question.setStatsN(n);
            if (n >= 20) {
                question.setDifficultyBand(updatedBand);
                if (returnToPanel) {
                    // A sealed exam item is never reopened for reading; it is retired and replaced instead.
                    boolean sealedItem = QuestionSeal.sealed(question);
                    question.setStatus(sealedItem ? Question.STATUS_RETIRED : Question.STATUS_REVIEW);
                    String warning = "PSYCHOMETRIC ALERT: " + String.join("; ", flags)
                            + (sealedItem ? ". Sealed item retired automatically; write a replacement."
                                          : ". Automatically returned to SME review pool.");
                    if (question.getQcWarnings() == null || question.getQcWarnings().isBlank()) {
                        question.setQcWarnings(warning.length() > 1000 ? warning.substring(0, 1000) : warning);
                    } else if (!question.getQcWarnings().contains("PSYCHOMETRIC ALERT")) {
                        String merged = question.getQcWarnings() + " | " + warning;
                        question.setQcWarnings(merged.length() > 1000 ? merged.substring(0, 1000) : merged);
                    }
                }
            }
            questionRepository.save(question);
        }

        return new ItemAnalysisResult(question.getId(), question.getCompetencyCode(),
                QuestionSeal.sealed(question) ? QuestionSeal.SEALED_PLACEHOLDER : question.getStemEn(), question.getQtype(), updatedBand,
                question.getStatus(), n, p, rPb, distractorStats, flags, action, negDiscrim);
    }

    private String empiricalBandForP(double p) {
        if (p > 0.85) return "too easy";
        if (p >= 0.70) return "easy";
        if (p >= 0.50) return "medium";
        if (p >= 0.30) return "hard";
        return "too hard";
    }

    private boolean isTwoStepBandMismatch(String originalBand, String empiricalBand) {
        int o = bandRank(originalBand);
        int e = bandRank(empiricalBand);
        return o >= 0 && e >= 0 && Math.abs(o - e) >= 2;
    }

    private int bandRank(String band) {
        if (band == null) return -1;
        String b = band.trim().toLowerCase(Locale.ROOT);
        if (b.contains("too easy")) return 0;
        if ("easy".equals(b)) return 1;
        if ("medium".equals(b)) return 2;
        if ("hard".equals(b)) return 3;
        if (b.contains("too hard")) return 4;
        return -1;
    }

    private double pearsonCorrelation(List<Double> xs, List<Double> ys) {
        int n = Math.min(xs.size(), ys.size());
        if (n < 2) return 0.0;
        double mx = xs.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double my = ys.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double num = 0.0, sx = 0.0, sy = 0.0;
        for (int i = 0; i < n; i++) {
            double dx = xs.get(i) - mx;
            double dy = ys.get(i) - my;
            num += dx * dy;
            sx += dx * dx;
            sy += dy * dy;
        }
        double denom = Math.sqrt(sx * sy);
        if (denom <= 0.0001) return 0.0;
        return Math.max(-1.0, Math.min(1.0, num / denom));
    }
}
