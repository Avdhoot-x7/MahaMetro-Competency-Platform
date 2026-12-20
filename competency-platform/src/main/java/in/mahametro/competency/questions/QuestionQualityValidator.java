package in.mahametro.competency.questions;

import in.mahametro.competency.framework.CompetencyRepository;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Validates question items against the 10 quality control rules from
 * CoE Question-Writing Guide v1.3 and Question Bank Spec (Nov 18, 2026).
 */
@Component
public class QuestionQualityValidator {

    public static final String SEVERITY_BLOCK = "block";
    public static final String SEVERITY_WARN = "warn";

    private static final List<Pattern> BANNED_PATTERNS = Arrays.asList(
            Pattern.compile("all\\s+of\\s+the\\s+above", Pattern.CASE_INSENSITIVE),
            Pattern.compile("none\\s+of\\s+the\\s+above", Pattern.CASE_INSENSITIVE),
            Pattern.compile("both\\s+[ab]\\s+and\\s+[ab]", Pattern.CASE_INSENSITIVE),
            Pattern.compile("वरील\\s*सर्व", Pattern.CASE_INSENSITIVE),
            Pattern.compile("वरीलपैकी\\s*काहीही\\s*नाही", Pattern.CASE_INSENSITIVE)
    );

    private static final Set<String> ABSOLUTE_WORDS = Set.of("always", "never", "only", "all");
    private static final Set<String> HEDGE_WORDS = Set.of("may", "usually", "generally", "often");
    private static final Set<String> ECHO_STOPWORDS = Set.of(
            "which", "where", "while", "after", "before", "under", "above", "below",
            "should", "could", "would", "between", "during", "about", "against",
            "following", "required", "immediate", "action", "first", "metro",
            "station", "operator", "employee", "system", "procedure", "status"
    );
    private static final Pattern EN_ACRONYM_PATTERN = Pattern.compile("\\b[A-Z]{2,6}(?:-[A-Z0-9]{1,4})?\\b");
    private static final Set<String> IGNORED_ACRONYMS = Set.of("EN", "MR", "OK", "OR", "AND", "NOT", "SOP", "NO", "YES", "ID", "KM");

    private static final Set<String> SAFETY_CRITICAL_COMPETENCIES = new HashSet<>(Arrays.asList(
            "C01", "D01", "D02", "D03", "D04", "D05", "D07", "D08", "D10", "D11", "D12", "D13", "D17", "D18"
    ));

    private final CompetencyRepository competencyRepository;

    public QuestionQualityValidator() {
        this.competencyRepository = null;
    }

    @Autowired
    public QuestionQualityValidator(CompetencyRepository competencyRepository) {
        this.competencyRepository = competencyRepository;
    }

    /**
     * Near-duplicate check (QB checklist: stems more than 0.90 alike are flagged before review). It warns rather
     * than blocks: word overlap is a rough stand-in for the text embeddings of the Phase 3 generation pipeline,
     * which is where duplicates are dropped automatically.
     */
    public static final double DUPLICATE_WARN = 0.90;

    private QuestionRepository questionRepository;

    @Autowired(required = false)
    public void setQuestionRepository(QuestionRepository questionRepository) {
        this.questionRepository = questionRepository;
    }

    public static class RuleViolation {
        private final String ruleId;
        private final String severity; // "block" or "warn"
        private final String message;

        public RuleViolation(String ruleId, String severity, String message) {
            this.ruleId = ruleId;
            this.severity = severity;
            this.message = message;
        }

        public String getRuleId() { return ruleId; }
        public String getSeverity() { return severity; }
        public String getMessage() { return message; }
        public boolean isBlock() { return SEVERITY_BLOCK.equalsIgnoreCase(severity); }
        public boolean isWarn() { return SEVERITY_WARN.equalsIgnoreCase(severity); }

        @Override
        public String toString() {
            return ruleId + " [" + severity + "]: " + message;
        }
    }

    public List<RuleViolation> validate(Question item, List<QuestionOption> options) {
        return validate(item, options, null);
    }

    public List<RuleViolation> validate(Question item, List<QuestionOption> options, Collection<String> allowedSourceRefs) {
        List<RuleViolation> violations = new ArrayList<>();
        if (item == null) {
            violations.add(new RuleViolation("R2", SEVERITY_BLOCK, "Question entity is null."));
            return violations;
        }

        List<QuestionOption> opts = options != null ? options : List.of();
        String compCode = item.getCompetencyCode() != null ? item.getCompetencyCode().trim() : "";

        // Derive safety-critical SME validation flag
        boolean isSafety = false;
        if (!compCode.isEmpty()) {
            if (competencyRepository != null) {
                isSafety = competencyRepository.findById(compCode)
                        .map(c -> c.isSafetyCritical())
                        .orElse(SAFETY_CRITICAL_COMPETENCIES.contains(compCode));
            } else {
                isSafety = SAFETY_CRITICAL_COMPETENCIES.contains(compCode);
            }
        }
        if (isSafety) {
            item.setNeedsSmeValidation(true);
        }

        String stemEn = item.getStemEn() != null ? item.getStemEn().trim() : "";
        String stemMr = item.getStemMr() != null ? item.getStemMr().trim() : "";
        String qtype = item.getQtype() != null ? item.getQtype().trim().toLowerCase(Locale.ROOT) : "single";
        String note = item.getNote() != null ? item.getNote().trim() : "";

        // R1: Start from real job situation (stem >= 25 words for single/sjt/passage, no definitional phrasing)
        int stemWords = stemEn.isEmpty() ? 0 : stemEn.split("\\s+").length;
        if (("single".equals(qtype) || "sjt".equals(qtype) || "passage".equals(qtype)) && stemWords < 25) {
            violations.add(new RuleViolation("R1", SEVERITY_WARN,
                    "Stem has fewer than 25 words (" + stemWords + "). Stems should describe who, where, and what happened."));
        }
        String stemLower = stemEn.toLowerCase(Locale.ROOT);
        if (stemLower.startsWith("what is") || stemLower.startsWith("define")
                || stemLower.startsWith("which of the following is the definition")) {
            violations.add(new RuleViolation("R1", SEVERITY_WARN,
                    "Stem begins with definitional phrasing. Ground the scenario in an operational job situation."));
        }

        // R2: One point per question (valid single competencyCode, at most one question mark in EN & MR stems)
        if (compCode.isEmpty() || compCode.contains(",") || compCode.contains(" ")) {
            violations.add(new RuleViolation("R2", SEVERITY_BLOCK,
                    "Question must map to exactly one valid competency_code."));
        } else if (competencyRepository != null && !competencyRepository.existsById(compCode)) {
            violations.add(new RuleViolation("R2", SEVERITY_BLOCK,
                    "Unknown competency_code '" + compCode + "'. Must belong to the approved framework."));
        }
        if (stemEn.isEmpty()) {
            violations.add(new RuleViolation("R2", SEVERITY_BLOCK, "Missing English question stem (stem_en)."));
        }
        long qmarkEn = stemEn.chars().filter(ch -> ch == '?').count();
        if (qmarkEn > 1) {
            violations.add(new RuleViolation("R2", SEVERITY_BLOCK,
                    "English stem contains multiple question marks (" + qmarkEn + "). Test only one learning point."));
        }
        long qmarkMr = stemMr.chars().filter(ch -> ch == '?').count();
        if (qmarkMr > 1) {
            violations.add(new RuleViolation("R2", SEVERITY_BLOCK,
                    "Marathi stem contains multiple question marks (" + qmarkMr + "). Test only one learning point."));
        }

        // R4: Format, option counts, keys, weights, positions, and type-specific answer fields
        validateFormatRulesR4(item, qtype, note, opts, violations);

        // R3: Wrong options must state real misconceptions (single, multi, sjt, passage)
        if ("single".equals(qtype) || "multi".equals(qtype) || "sjt".equals(qtype) || "passage".equals(qtype)) {
            for (QuestionOption opt : opts) {
                boolean isKeyOption = "sjt".equals(qtype)
                        ? (opt.getWeight() != null && opt.getWeight() >= 0.999) || opt.isCorrect()
                        : opt.isCorrect();
                if (!isKeyOption) {
                    String mis = opt.getMisconception() != null ? opt.getMisconception().trim() : "";
                    if (mis.isEmpty()) {
                        violations.add(new RuleViolation("R3", SEVERITY_BLOCK,
                                "Option " + opt.getOrd() + " is incorrect/non-optimal but lacks a documented misconception."));
                    }
                }
            }
        }

        // R5: Similar option length & style (EN & MR length ratios <= 1.5; key not unique longest)
        if (opts.size() >= 2 && ("single".equals(qtype) || "multi".equals(qtype) || "sjt".equals(qtype) || "passage".equals(qtype))) {
            checkLengthRatioR5(opts, true, violations);
            checkLengthRatioR5(opts, false, violations);
            if ("single".equals(qtype) || "sjt".equals(qtype) || "passage".equals(qtype)) {
                int maxLenEn = opts.stream()
                        .mapToInt(o -> o.getTextEn() != null ? o.getTextEn().trim().length() : 0)
                        .max().orElse(0);
                long maxCount = opts.stream()
                        .filter(o -> (o.getTextEn() != null ? o.getTextEn().trim().length() : 0) == maxLenEn)
                        .count();
                boolean keyIsLongest = opts.stream()
                        .filter(QuestionOption::isCorrect)
                        .anyMatch(o -> (o.getTextEn() != null ? o.getTextEn().trim().length() : 0) == maxLenEn);
                if (maxLenEn > 0 && maxCount == 1 && keyIsLongest) {
                    violations.add(new RuleViolation("R5", SEVERITY_WARN,
                            "The correct option is the unique longest option. Avoid giving away the answer by length."));
                }
            }
        }

        // R6: No all / none of the above
        StringBuilder fullText = new StringBuilder(stemEn).append(" ").append(stemMr);
        for (QuestionOption opt : opts) {
            if (opt.getTextEn() != null) fullText.append(" ").append(opt.getTextEn());
            if (opt.getTextMr() != null) fullText.append(" ").append(opt.getTextMr());
        }
        String combined = fullText.toString();
        for (Pattern p : BANNED_PATTERNS) {
            if (p.matcher(combined).find()) {
                violations.add(new RuleViolation("R6", SEVERITY_BLOCK,
                        "Contains banned phrase matching '" + p.pattern() + "'. Never use all/none of the above."));
            }
        }

        // R7: No giveaway words (absolutes in distractors, hedge words ONLY in key, stem-word echo only in key)
        if (!opts.isEmpty()) {
            validateGiveawaysR7(stemEn, opts, violations);
        }

        // R8: Avoid negative stems (lowercase not / except or multiple NOT)
        long notCount = Pattern.compile("\\bNOT\\b").matcher(stemEn).results().count();
        if (Pattern.compile("\\b(not|except)\\b").matcher(stemEn).find()) {
            violations.add(new RuleViolation("R8", SEVERITY_WARN,
                    "Stem contains lowercase 'not' or 'except'. Prefer positive stems; if unavoidable, write 'NOT' in capitals."));
        }
        if (notCount > 1) {
            violations.add(new RuleViolation("R8", SEVERITY_WARN,
                    "Stem contains multiple negative 'NOT' occurrences. Use a single positive question."));
        }

        // R9: Source reference & bilingual rationales
        String src = item.getSourceRef() != null ? item.getSourceRef().trim() : "";
        String ratEn = item.getRationaleEn() != null ? item.getRationaleEn().trim() : "";
        String ratMr = item.getRationaleMr() != null ? item.getRationaleMr().trim() : "";
        if (src.isEmpty()) {
            violations.add(new RuleViolation("R9", SEVERITY_BLOCK,
                    "Missing source reference (SOP, rule-book clause, or manual section)."));
        } else if (allowedSourceRefs != null && !allowedSourceRefs.isEmpty()) {
            String srcLower = src.toLowerCase(Locale.ROOT);
            boolean matched = allowedSourceRefs.stream()
                    .filter(r -> r != null && !r.isBlank())
                    .map(r -> r.trim().toLowerCase(Locale.ROOT))
                    .anyMatch(r -> srcLower.equals(r) || srcLower.contains(r) || r.contains(srcLower));
            if (!matched) {
                violations.add(new RuleViolation("R9", SEVERITY_BLOCK,
                        "source_ref '" + src + "' does not match the selected/supplied reference document list."));
            }
        }
        if (ratEn.isEmpty()) {
            violations.add(new RuleViolation("R9", SEVERITY_BLOCK,
                    "Missing English rationale explaining why the correct answer is right."));
        }
        if (ratMr.isEmpty()) {
            violations.add(new RuleViolation("R9", SEVERITY_WARN,
                    "Missing Marathi rationale (rationale_mr) for post-test candidate review."));
        }

        // R10: Bilingual (Marathi stem & option texts filled; technical acronyms preserved; pedagogy rules respected)
        if (stemMr.isEmpty()) {
            violations.add(new RuleViolation("R10", SEVERITY_BLOCK,
                    "Missing Marathi question stem (stem_mr). Items must be bilingual."));
        } else {
            checkTechnicalAcronymsR10(stemEn, stemMr, "stem", violations);
            checkMarathiPedagogyR10(stemMr, "stem_mr", violations);
        }
        if (!ratMr.isEmpty()) {
            checkMarathiPedagogyR10(ratMr, "rationale_mr", violations);
        }
        for (QuestionOption opt : opts) {
            String tm = opt.getTextMr() != null ? opt.getTextMr().trim() : "";
            String te = opt.getTextEn() != null ? opt.getTextEn().trim() : "";
            if (tm.isEmpty()) {
                violations.add(new RuleViolation("R10", SEVERITY_BLOCK,
                        "Missing Marathi translation for option " + opt.getOrd() + "."));
            } else {
                checkTechnicalAcronymsR10(te, tm, "option " + opt.getOrd(), violations);
                checkMarathiPedagogyR10(tm, "option " + opt.getOrd() + " Marathi text", violations);
            }
            if ("match".equals(qtype) && (opt.getMatchMr() == null || opt.getMatchMr().isBlank())) {
                violations.add(new RuleViolation("R10", SEVERITY_BLOCK,
                        "Missing Marathi match target for option " + opt.getOrd() + "."));
            }
        }

        checkNearDuplicates(item, compCode, stemEn, violations);
        return violations;
    }

    /**
     * Compares the English stem with the other live items of the same competency. Variations of the same item
     * family are meant to be alike and are skipped. A word-frequency cosine stands in for text embeddings until
     * the generation pipeline (Phase 3) supplies them.
     */
    private void checkNearDuplicates(Question item, String compCode, String stemEn, List<RuleViolation> violations) {
        if (questionRepository == null || compCode.isEmpty() || stemEn.isEmpty()) {
            return;
        }
        java.util.Map<String, Integer> mine = wordCounts(stemEn);
        if (mine.size() < 4) {
            return;
        }
        Long myFamily = item.getId() == null ? null : item.familyId();
        double best = 0;
        Question closest = null;
        for (Question other : questionRepository.findByCompetencyCode(compCode)) {
            if (other.getId() == null || other.getId().equals(item.getId())) continue;
            if (myFamily != null && myFamily.equals(other.familyId())) continue;
            if (item.getParentId() != null && item.getParentId().equals(other.getId())) continue;
            String st = other.getStatus() == null ? "" : other.getStatus().toUpperCase(Locale.ROOT);
            if (Question.RETIRED.equals(st) || Question.REJECTED.equals(st)) continue;
            double sim = cosine(mine, wordCounts(other.getStemEn()));
            if (sim > best) {
                best = sim;
                closest = other;
            }
        }
        if (closest == null || best <= DUPLICATE_WARN) {
            return;
        }
        String pct = String.format(Locale.ROOT, "%.0f%%", best * 100);
        violations.add(new RuleViolation("DUP", SEVERITY_WARN,
                "Stem is " + pct + " alike to " + closest.getCode() + ". Rewrite it so it tests something different, "
                        + "or make it a variation of that item."));
    }

    /** GEN-05 threshold: a new draft this alike to an Active item of the same unit is rejected. */
    public static final double GENERATION_DUPLICATE = 0.85;

    /**
     * Duplicate control for generated and imported drafts (SRS GEN-05): rejected when its stem and key match an
     * existing item, or when it is more than 85% alike to an Active item of the same sub-topic (else the same
     * sub-competency, else the same competency). Returns why, or empty.
     */
    public java.util.Optional<String> findGenerationDuplicate(Question item, List<QuestionOption> options) {
        if (questionRepository == null || item.getCompetencyCode() == null || item.getStemEn() == null) {
            return java.util.Optional.empty();
        }
        String stem = normalise(item.getStemEn());
        String key = keyText(options);
        java.util.Map<String, Integer> mine = wordCounts(item.getStemEn());
        for (Question other : questionRepository.findByCompetencyCode(item.getCompetencyCode())) {
            if (other.getId() != null && other.getId().equals(item.getId())) continue;
            String st = other.getStatus() == null ? "" : other.getStatus().toUpperCase(Locale.ROOT);
            if (Question.RETIRED.equals(st) || Question.REJECTED.equals(st)) continue;
            if (stem.equals(normalise(other.getStemEn()))) {
                String otherKey = optionRepository == null || other.getId() == null ? null
                        : keyText(optionRepository.findByQuestionIdOrderByOrdAsc(other.getId()));
                if (otherKey == null || otherKey.equals(key)) {
                    return java.util.Optional.of("same stem and key as " + other.getCode());
                }
            }
            if (!Question.APPROVED.equals(st) || !sameUnit(item, other)) continue;
            double sim = cosine(mine, wordCounts(other.getStemEn()));
            if (sim > GENERATION_DUPLICATE) {
                return java.util.Optional.of(String.format(Locale.ROOT, "%.0f%% alike to Active item %s",
                        sim * 100, other.getCode()));
            }
        }
        return java.util.Optional.empty();
    }

    private QuestionOptionRepository optionRepository;

    @Autowired(required = false)
    public void setOptionRepository(QuestionOptionRepository optionRepository) {
        this.optionRepository = optionRepository;
    }

    private static boolean sameUnit(Question a, Question b) {
        if (a.getSubTopicId() != null) return a.getSubTopicId().equals(b.getSubTopicId());
        if (a.getSubCompetencyCode() != null) return a.getSubCompetencyCode().equals(b.getSubCompetencyCode());
        return true;
    }

    private static String normalise(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private static String keyText(List<QuestionOption> options) {
        if (options == null) return "";
        return options.stream().filter(QuestionOption::isCorrect).map(o -> normalise(o.getTextEn()))
                .sorted().collect(java.util.stream.Collectors.joining("|"));
    }

    static java.util.Map<String, Integer> wordCounts(String text) {
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        if (text == null) return counts;
        for (String w : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() >= 2) counts.merge(w, 1, Integer::sum);
        }
        return counts;
    }

    static double cosine(java.util.Map<String, Integer> a, java.util.Map<String, Integer> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        double dot = 0;
        for (var e : a.entrySet()) {
            Integer o = b.get(e.getKey());
            if (o != null) dot += (double) e.getValue() * o;
        }
        double na = a.values().stream().mapToDouble(v -> (double) v * v).sum();
        double nb = b.values().stream().mapToDouble(v -> (double) v * v).sum();
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private void validateFormatRulesR4(Question item, String qtype, String note, List<QuestionOption> opts,
                                       List<RuleViolation> violations) {
        int optCount = opts.size();
        long correctCount = opts.stream().filter(QuestionOption::isCorrect).count();

        switch (qtype) {
            case "single", "passage" -> {
                if (optCount == 3 && !note.isEmpty()) {
                    violations.add(new RuleViolation("R4", SEVERITY_WARN,
                            "Using 3 options for " + qtype + " with justification note: " + note));
                } else if (optCount < 4) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Requires 4 options for " + qtype + " questions (found " + optCount + ")."));
                }
                if (correctCount != 1) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Requires exactly 1 correct option for " + qtype + " (found " + correctCount + ")."));
                }
                if (optCount >= 4 && optCount < 7) {
                    violations.add(new RuleViolation("R4", SEVERITY_WARN,
                            "Option pool has " + optCount + " options (D1). A question needs 1 correct + 6 wrong options, so each "
                                    + "candidate sees the correct option with 3 wrong ones drawn at random."));
                }
                String why = (item.getSolutionText() == null ? "" : item.getSolutionText())
                        + " " + (item.getRationaleEn() == null ? "" : item.getRationaleEn());
                if (why.trim().length() < 120) {
                    violations.add(new RuleViolation("R4", SEVERITY_WARN,
                            "The solution should say why the answer is right and why each wrong option is wrong."));
                }
            }
            case "sjt" -> {
                if (optCount == 3 && !note.isEmpty()) {
                    violations.add(new RuleViolation("R4", SEVERITY_WARN,
                            "Using 3 SJT options with justification note: " + note));
                } else if (optCount < 4) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Requires 4 options for sjt questions (found " + optCount + ")."));
                }
                boolean hasTopWeight = false;
                for (QuestionOption o : opts) {
                    if (o.getWeight() == null || o.getWeight() < 0.0 || o.getWeight() > 1.0) {
                        violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                                "SJT option " + o.getOrd() + " must define weight between 0.0 and 1.0."));
                    } else if (o.getWeight() >= 0.999) {
                        hasTopWeight = true;
                    }
                }
                if (!opts.isEmpty() && !hasTopWeight) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "SJT requires at least one option with weight 1.0."));
                }
            }
            case "multi" -> {
                if (optCount < 5) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Requires at least 5 options for multi-select questions (found " + optCount + ")."));
                }
                if (correctCount < 2) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Multi-select requires at least 2 correct options (found " + correctCount + ")."));
                }
                if (correctCount > 4) {
                    violations.add(new RuleViolation("R4", SEVERITY_WARN,
                            "Multi-select pool has " + correctCount + " correct options; SRS 6.1 allows up to 4."));
                }
                if (optCount - correctCount < 3) {
                    violations.add(new RuleViolation("R4", SEVERITY_WARN,
                            "Multi-select pool has " + (optCount - correctCount) + " distractors. Write at least 3 "
                                    + "(SRS 6.1: up to 5), so a candidate can be shown 4 options with only 1 correct."));
                }
            }
            case "truefalse" -> {
                if (optCount != 2 || correctCount != 1) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "True/False requires exactly 2 options and 1 correct option (found opts="
                                    + optCount + ", correct=" + correctCount + ")."));
                }
            }
            case "sequence" -> {
                if (optCount < 3) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Sequence questions require at least 3 steps (found " + optCount + ")."));
                }
                Set<Integer> positions = new HashSet<>();
                for (QuestionOption o : opts) {
                    if (o.getSeqPosition() == null || o.getSeqPosition() < 1 || o.getSeqPosition() > optCount
                            || !positions.add(o.getSeqPosition())) {
                        violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                                "Sequence option " + o.getOrd() + " requires a unique seqPosition between 1 and " + optCount + "."));
                        break;
                    }
                }
            }
            case "match" -> {
                if (optCount < 3) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Match questions require at least 3 pairs (found " + optCount + ")."));
                } else if (optCount < 6) {
                    violations.add(new RuleViolation("R4", SEVERITY_WARN,
                            "Match item has " + optCount + " pairs. SRS 6.1 asks for 6, of which each candidate sees 4."));
                }
                for (QuestionOption o : opts) {
                    if (o.getMatchEn() == null || o.getMatchEn().isBlank()) {
                        violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                                "Match option " + o.getOrd() + " is missing English target match_en."));
                        break;
                    }
                }
            }
            case "numeric" -> {
                if (item.getAnswerNumeric() == null) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Numeric questions require answer_numeric to be set."));
                }
            }
            case "fill_blank" -> {
                if (item.getAcceptedAnswers() == null || item.getAcceptedAnswers().isBlank()) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Fill-in-the-blank questions require accepted_answers."));
                }
            }
            case "short_text", "audio_response" -> {
                if (item.getRubricEn() == null || item.getRubricEn().isBlank()) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            qtype + " questions require a grading rubric (rubric_en)."));
                }
            }
            default -> {
                if (optCount < 2) {
                    violations.add(new RuleViolation("R4", SEVERITY_BLOCK,
                            "Question requires at least 2 options (found " + optCount + ")."));
                }
            }
        }
    }

    private void checkLengthRatioR5(List<QuestionOption> opts, boolean english, List<RuleViolation> violations) {
        int minLen = Integer.MAX_VALUE;
        int maxLen = Integer.MIN_VALUE;
        for (QuestionOption opt : opts) {
            String t = english ? opt.getTextEn() : opt.getTextMr();
            int len = t != null ? t.trim().length() : 0;
            if (len > 0) {
                minLen = Math.min(minLen, len);
                maxLen = Math.max(maxLen, len);
            }
        }
        if (minLen < Integer.MAX_VALUE && minLen > 0 && ((double) maxLen / minLen) > 1.5) {
            String label = english ? "EN" : "MR";
            violations.add(new RuleViolation("R5", SEVERITY_WARN,
                    label + " option length ratio exceeds 1.5 ("
                            + String.format(Locale.ROOT, "%.2f", (double) maxLen / minLen)
                            + "). Keep option lengths consistent."));
        }
    }

    private void validateGiveawaysR7(String stemEn, List<QuestionOption> opts, List<RuleViolation> violations) {
        List<QuestionOption> keys = opts.stream().filter(QuestionOption::isCorrect).toList();
        List<QuestionOption> distractors = opts.stream().filter(o -> !o.isCorrect()).toList();

        // 1. Absolute words in distractors
        for (QuestionOption opt : distractors) {
            if (opt.getTextEn() != null) {
                for (String w : opt.getTextEn().toLowerCase(Locale.ROOT).split("\\W+")) {
                    if (ABSOLUTE_WORDS.contains(w)) {
                        violations.add(new RuleViolation("R7", SEVERITY_WARN,
                                "Distractor contains absolute giveaway word: '" + w + "'."));
                        break;
                    }
                }
            }
        }

        // 2. Hedge words ONLY in key (not present in any distractor)
        Set<String> distractorWords = new HashSet<>();
        for (QuestionOption d : distractors) {
            if (d.getTextEn() != null) {
                distractorWords.addAll(Arrays.asList(d.getTextEn().toLowerCase(Locale.ROOT).split("\\W+")));
            }
        }
        for (QuestionOption key : keys) {
            if (key.getTextEn() != null) {
                for (String w : key.getTextEn().toLowerCase(Locale.ROOT).split("\\W+")) {
                    if (HEDGE_WORDS.contains(w) && !distractorWords.contains(w)) {
                        violations.add(new RuleViolation("R7", SEVERITY_WARN,
                                "Correct key contains hedge giveaway word '" + w + "' absent from distractors."));
                        break;
                    }
                }
            }
        }

        // 3. Stem-word echo (content word in stem repeated in key and in ZERO distractors)
        if (!keys.isEmpty() && !distractors.isEmpty()) {
            Set<String> stemWords = new HashSet<>();
            for (String w : stemEn.toLowerCase(Locale.ROOT).split("\\W+")) {
                if (w.length() >= 5 && w.chars().allMatch(Character::isLetter) && !ECHO_STOPWORDS.contains(w)) {
                    stemWords.add(w);
                }
            }
            for (QuestionOption key : keys) {
                if (key.getTextEn() == null) continue;
                for (String kw : key.getTextEn().toLowerCase(Locale.ROOT).split("\\W+")) {
                    if (stemWords.contains(kw) && !distractorWords.contains(kw)) {
                        violations.add(new RuleViolation("R7", SEVERITY_WARN,
                                "Key echoes stem word '" + kw + "' while zero distractors contain it."));
                        break;
                    }
                }
            }
        }
    }

    private void checkTechnicalAcronymsR10(String enText, String mrText, String locationLabel, List<RuleViolation> violations) {
        if (enText == null || enText.isBlank() || mrText == null || mrText.isBlank()) {
            return;
        }
        Matcher m = EN_ACRONYM_PATTERN.matcher(enText);
        while (m.find()) {
            String acr = m.group();
            if (!IGNORED_ACRONYMS.contains(acr) && !mrText.contains(acr)) {
                violations.add(new RuleViolation("R10", SEVERITY_WARN,
                        "English technical acronym '" + acr + "' in " + locationLabel + " should stay in English script inside Marathi text."));
                break;
            }
        }
    }

    private void checkMarathiPedagogyR10(String mrText, String locationLabel, List<RuleViolation> violations) {
        if (mrText.contains("मुलांनो")) {
            violations.add(new RuleViolation("R10", SEVERITY_WARN,
                    locationLabel + " uses prohibited casual greeting 'मुलांनो'."));
        }
        if (mrText.contains("पायरी")) {
            violations.add(new RuleViolation("R10", SEVERITY_WARN,
                    locationLabel + " uses 'पायरी'; replace with 'टप्पा'."));
        }
        if (mrText.contains("छेदनबिंदू")) {
            violations.add(new RuleViolation("R10", SEVERITY_WARN,
                    locationLabel + " uses 'छेदनबिंदू'; replace with 'छेदबिंदू'."));
        }
        if (mrText.contains("**")) {
            violations.add(new RuleViolation("R10", SEVERITY_WARN,
                    locationLabel + " contains literal '**' Markdown bold markers."));
        }
    }
}
