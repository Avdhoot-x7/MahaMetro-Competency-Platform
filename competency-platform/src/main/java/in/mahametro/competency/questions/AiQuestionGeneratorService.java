package in.mahametro.competency.questions;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * High-rigor, bilingual (English + Marathi) Question Synthesis Studio Engine.
 * Supports grounded offline SOP/domain extraction across all 10 question types (including truefalse & passage)
 * as well as chunked BYOK external LLM generation with R1-R10 validation, 1-retry recovery,
 * sequential Spec section-3 item codes, and Marathi back-translation drift checks.
 */
@Service
public class AiQuestionGeneratorService {

    public static final String PROMPT_VERSION = "4.0-spec-r10";
    private static final int EXTERNAL_CHUNK_SIZE = 5;
    private static final Pattern NUMBER_UNIT_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(%|km/h|kV|V|mA|A|days?|hours?|minutes?|min|sec|seconds?|meters?|m|mm)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern CODE_SUFFIX_PATTERN = Pattern.compile("^[A-Za-z0-9]+-(\\d{4,6})$");
    private static final Set<String> RAIL_PREFIXES = Set.of(
            "C01", "C02", "C03", "C06", "B03",
            "D01", "D02", "D03", "D04", "D05", "D06", "D07", "D08", "D09", "D10", "D11", "D12", "D13", "D14", "D15", "D16", "D17", "D18"
    );

    /** Legacy request kept compatible with QuestionController. */
    public static class GenerationRequest {
        public String competencyCode;
        public int targetLevel = 3;
        public String qtype = "single";
        public int nItems = 5;
        public String bloom = "Apply";
        public String difficultyBand = "medium";
        public String sourceRef = "";
        public String referenceText = "";
        public List<String> misconceptions = new ArrayList<>();
        public String authorEmpId = "SYSTEM";
    }

    public static class StudioRequest {
        public String provider = "builtin";
        public String apiKey = "";
        public String modelName = "";
        public String customEndpoint = "";
        public String department = "Operations";
        public String sectionKey = "train_ops";
        public String competencyCode = "C01";
        public String roleFamilies = "ALL";
        public int targetLevel = 4; // Depth of Difficulty (DoD 1-5)
        public int timeSeconds = 90;
        /** True: the AI (or, for the built-in engine, the time estimator) decides each item's seconds. */
        public boolean aiTime = true;
        /** "exam" (sealed after approval, used in tests) or "practice" (shown with answers in drills). */
        public String pool = "exam";
        public Long topicId;
        public Long subTopicId;
        public String qtype = "single";
        public int nItems = 5;
        public double marks = 1.0;
        public boolean partialCredit = false;
        public String confusionLevel = "HIGH"; // STANDARD, HIGH, EXTREME
        public String sourceRef = "";
        public Long resourceId;
        public String referenceText = "";
        public String scenarioPrompt = "";
        public String extraPrompt = "";
        public String refinementFeedback = "";
        public boolean includeWeaknessLoop = true;
        public boolean saveAsDraft = true;
        public boolean previewApproved = true;
        public String authorEmpId = "SYSTEM";
        public List<String> misconceptions = new ArrayList<>();
        /** Unit of coverage (SRS 7.1): the sub-competency the batch is for. Optional. */
        public String subCompetencyCode;
        /** Filled by the service: why reviewers rejected earlier drafts here (GEN-03). */
        public String reviewerFeedback = "";
        /** Filled by the service: what a DoD 4-5 item for the sub-competency must make the candidate do. */
        public String highDodTask = "";
        /** Difficulty mix in percent (easy = DoD 2, medium = DoD 3, hard = DoD 4 or the chosen DoD if higher). */
        public boolean useMix = false;
        public int mixEasy = 20;
        public int mixMedium = 50;
        public int mixHard = 30;
        /** Highest DoD allowed for the chosen sub-competency (FR-28); 5 when none is chosen. */
        public int maxLevel = 5;
    }

    public record PreviewDraft(
            String qtype,
            String bloom,
            int targetLevel,
            int timeSeconds,
            String difficultyBand,
            String stemEn,
            String stemMr,
            String rationaleEn,
            String rationaleMr,
            String sourceRef,
            Double answerNumeric,
            Double numericTolerance,
            String acceptedAnswers,
            List<PreviewOption> options,
            List<String> qcWarnings,
            String rubricEn,
            String rubricMr,
            String note,
            String roleFamilies,
            double marks,
            boolean partialCredit,
            String passageId,
            Integer passageOrder
    ) {}

    public record PreviewOption(
            String textEn,
            String textMr,
            boolean correct,
            String misconception,
            Double weight,
            Integer seqPosition,
            String matchEn,
            String matchMr
    ) {}

    public static class GeneratedBatchResult {
        public String batchId;
        public int generatedCount;
        public int passedCount;
        public int warnedCount;
        public int blockedCount;
        public List<String> batchLogs = new ArrayList<>();
        public List<QuestionView> items = new ArrayList<>();
        public List<Long> questionIds = new ArrayList<>();
    }

    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final CompetencyRepository competencies;
    private final KnowledgeResourceRepository resources;
    private final QuestionQualityValidator validator;
    private final QuestionWorkflowService workflow;
    private final WeaknessLoopService weaknessLoop;
    private final LlmProviderService llm;
    private final AuditService audit;

    public AiQuestionGeneratorService(QuestionRepository questions,
                                      QuestionOptionRepository options,
                                      CompetencyRepository competencies,
                                      KnowledgeResourceRepository resources,
                                      QuestionQualityValidator validator,
                                      QuestionWorkflowService workflow,
                                      WeaknessLoopService weaknessLoop,
                                      LlmProviderService llm,
                                      AuditService audit) {
        this.questions = questions;
        this.options = options;
        this.competencies = competencies;
        this.resources = resources;
        this.validator = validator;
        this.workflow = workflow;
        this.weaknessLoop = weaknessLoop;
        this.llm = llm;
        this.audit = audit;
    }

    private in.mahametro.competency.framework.SubCompetencyRepository subCompetencies;
    private ItemCodeService itemCodes;
    private ReviewFeedbackService reviewFeedback;

    private TimeAdjustmentService timeAdjustments;

    private EmbeddingDuplicateService embeddingDuplicates;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEmbeddingDuplicates(EmbeddingDuplicateService embeddingDuplicates) {
        this.embeddingDuplicates = embeddingDuplicates;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTimeAdjustments(TimeAdjustmentService timeAdjustments) {
        this.timeAdjustments = timeAdjustments;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPhase3Dependencies(in.mahametro.competency.framework.SubCompetencyRepository subCompetencies,
                                      ItemCodeService itemCodes, ReviewFeedbackService reviewFeedback) {
        this.subCompetencies = subCompetencies;
        this.itemCodes = itemCodes;
        this.reviewFeedback = reviewFeedback;
    }

    /**
     * Uses the sub-competency as the unit of coverage (QB section 11, step 4): its competency, its maximum DoD,
     * its misconception library (the wrong options are built from it, R3), its reference documents and the
     * reviewers' recent rejection reasons. Returns an error, or null.
     */
    String applySubCompetencyInputs(StudioRequest req, List<String> logs) {
        if (reviewFeedback != null) {
            req.reviewerFeedback = reviewFeedback.promptFeedback(req.competencyCode,
                    req.subCompetencyCode == null || req.subCompetencyCode.isBlank() ? null : req.subCompetencyCode.trim());
        }
        if (req.subCompetencyCode == null || req.subCompetencyCode.isBlank() || subCompetencies == null) {
            req.subCompetencyCode = null;
            return null;
        }
        in.mahametro.competency.framework.SubCompetency sub = subCompetencies.findById(req.subCompetencyCode.trim()).orElse(null);
        if (sub == null) {
            return "Unknown sub-competency " + req.subCompetencyCode + ".";
        }
        req.subCompetencyCode = sub.getCode();
        req.competencyCode = sub.getCompetencyCode();
        req.maxLevel = Math.max(1, Math.min(5, sub.getMaxDod()));
        if (req.targetLevel > sub.getMaxDod()) {
            logs.add("DoD " + req.targetLevel + " lowered to " + sub.getMaxDod() + ", the maximum for " + sub.getCode() + " (FR-28).");
            req.targetLevel = sub.getMaxDod();
        }
        if ((req.misconceptions == null || req.misconceptions.isEmpty()) && !sub.getMisconceptions().isBlank()) {
            req.misconceptions = java.util.Arrays.stream(sub.getMisconceptions().split("\\R"))
                    .map(String::trim).filter(x -> !x.isEmpty()).toList();
            logs.add("Using " + req.misconceptions.size() + " misconceptions from the " + sub.getCode() + " library.");
        }
        if (!sub.getReferenceDocs().isBlank()) {
            String refs = "Reference documents approved for " + sub.getCode() + " " + sub.getNameEn() + ":\n" + sub.getReferenceDocs();
            req.referenceText = req.referenceText == null || req.referenceText.isBlank() ? refs : req.referenceText + "\n\n" + refs;
            if (req.sourceRef == null || req.sourceRef.isBlank()) {
                req.sourceRef = sub.getReferenceDocs().split("\\R")[0].trim();
            }
        }
        if (req.targetLevel >= 4 && sub.getHighDodTask() != null && !sub.getHighDodTask().isBlank()) {
            req.highDodTask = sub.getHighDodTask();
        }
        return null;
    }

    /** Legacy entrypoint from /questions/generate kept compatible. */
    @Transactional
    public GeneratedBatchResult generateBatch(GenerationRequest req) {
        StudioRequest sr = new StudioRequest();
        sr.competencyCode = req.competencyCode;
        sr.sectionKey = inferTopic(req.competencyCode);
        sr.targetLevel = req.targetLevel;
        sr.qtype = req.qtype;
        sr.nItems = req.nItems;
        sr.sourceRef = req.sourceRef;
        sr.referenceText = req.referenceText;
        sr.misconceptions = req.misconceptions;
        sr.authorEmpId = req.authorEmpId;
        sr.saveAsDraft = false;
        sr.includeWeaknessLoop = true;
        return generateBatchFromStudio(sr);
    }

    /** Step 1 Preview: produces sample questions BEFORE writing batch into Question Bank. */
    public List<PreviewDraft> previewQuestions(StudioRequest req) throws Exception {
        int previewCount = "passage".equalsIgnoreCase(req.qtype) ? 2 : Math.max(1, Math.min(5, req.nItems <= 0 ? 5 : Math.min(5, req.nItems)));
        StudioRequest copy = cloneWithCount(req, previewCount);
        String inputError = applySubCompetencyInputs(copy, new ArrayList<>());
        if (inputError != null) {
            throw new IllegalArgumentException(inputError);
        }
        String resolvedContext = assembleContext(copy);
        String weaknessCtx = copy.includeWeaknessLoop
                ? weaknessLoop.buildWeaknessPromptContext(copy.department, copy.sectionKey, copy.competencyCode)
                : "";

        return synthesizeWithMix(copy, resolvedContext, weaknessCtx, previewCount, new ArrayList<>());
    }

    /** Step 2 Batch Commit: persists N validated items as DRAFT or SUBMITTED. */
    @Transactional
    public GeneratedBatchResult generateBatchFromStudio(StudioRequest req) {
        GeneratedBatchResult result = new GeneratedBatchResult();
        String batchId = "GEN-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now());
        result.batchId = batchId;

        int requested = Math.max(1, Math.min(MAX_BATCH, req.nItems));
        String inputError = applySubCompetencyInputs(req, result.batchLogs);
        if (inputError != null) {
            result.batchLogs.add(inputError);
            result.blockedCount = requested;
            return result;
        }
        String resolvedContext = assembleContext(req);
        String weaknessCtx = req.includeWeaknessLoop
                ? weaknessLoop.buildWeaknessPromptContext(req.department, req.sectionKey, req.competencyCode)
                : "";

        List<PreviewDraft> drafts;
        String usedModel = llm.findProvider(req.provider).id() + ":"
                + llm.resolveEffectiveModel(req.authorEmpId, req.provider, req.modelName);

        if (!"builtin".equalsIgnoreCase(req.provider)) {
            try {
                drafts = synthesizeWithMix(req, resolvedContext, weaknessCtx, requested, result.batchLogs);
            } catch (Exception ex) {
                result.batchLogs.add("Provider error (" + req.provider + "): " + ex.getMessage());
                audit.record(req.authorEmpId, "ai_generation_failed", "question_batch", batchId,
                        req.provider + ": " + shorten(ex.getMessage(), 300));
                result.blockedCount = requested;
                return result;
            }
        } else {
            try {
                drafts = synthesizeWithMix(req, resolvedContext, weaknessCtx, requested, result.batchLogs);
            } catch (Exception ex) {
                result.batchLogs.add("Generation error: " + ex.getMessage());
                result.blockedCount = requested;
                return result;
            }
        }

        String compCode = (req.competencyCode != null && !req.competencyCode.isBlank())
                ? shortenRaw(req.competencyCode.trim().toUpperCase(Locale.ROOT), 8) : "C01";
        Competency comp = competencies.findById(compCode).orElse(null);
        boolean safetyCritical = comp != null && comp.isSafetyCritical();
        List<String> allowedRefs = collectAllowedSourceRefs(req);

        int nextCodeNum = findNextCodeSequence(compCode);
        String initialStatus = req.saveAsDraft ? Question.DRAFT : Question.SUBMITTED;
        int idx = 0;

        for (PreviewDraft d : drafts) {
            idx++;
            String code = String.format(Locale.ROOT, "%s-%04d", compCode, nextCodeNum++);

            Question q = new Question(code, compCode, shortenRaw(d.stemEn(), 4000), shortenRaw(req.authorEmpId, 40));
            q.setStemMr(shortenRaw(d.stemMr(), 4000));
            q.setTopicNo(req.sectionKey != null && !req.sectionKey.isBlank() ? shortenRaw(req.sectionKey, 60) : inferTopic(compCode));
            q.setDepartment(shortenRaw(req.department, 120));
            q.setVariationNo(idx);
            q.setQuestionType("Text");
            q.setQtype(shortenRaw(d.qtype(), 20));
            q.setAnswerType(resolveAnswerType(d.qtype()));
            q.setTargetLevel(d.targetLevel());
            int secs = d.timeSeconds();
            if (req.aiTime && "builtin".equalsIgnoreCase(req.provider)) {
                secs = TimeEstimator.estimate(d.stemEn(), d.options().stream().map(PreviewOption::textEn).toList(), d.targetLevel(), d.qtype());
            } else if (!req.aiTime && req.timeSeconds >= 10 && req.timeSeconds <= 1800) {
                secs = req.timeSeconds;
            }
            q.setTimeSeconds(secs);
            q.setPool(req.pool);
            q.setBloom(shortenRaw(d.bloom(), 12));
            q.setDifficulty(String.valueOf(d.targetLevel()));
            q.setDifficultyBand(shortenRaw(d.difficultyBand(), 20));
            q.setOrigin("ai_draft");
            q.setGenModel(shortenRaw(usedModel, 100));
            q.setGenPromptVersion(PROMPT_VERSION);
            q.setGenBatchId(batchId);
            q.setSourceRef(shortenRaw(d.sourceRef(), 500));
            q.setSourceResourceId(req.resourceId);
            q.setWeaknessTarget(shorten(weaknessCtx, 450));
            q.setPreviewApproved(req.previewApproved);
            q.setNeedsSmeValidation(safetyCritical);
            q.setStatus(initialStatus);
            q.setAnswerNumeric(d.answerNumeric());
            q.setNumericTolerance(d.numericTolerance());
            q.setAcceptedAnswers(shortenRaw(d.acceptedAnswers(), 500));
            q.setRubricEn(shortenRaw(d.rubricEn(), 2000));
            q.setRubricMr(shortenRaw(d.rubricMr(), 2000));
            q.setNote(shortenRaw(d.note(), 500));
            q.setRoleFamilies(shortenRaw(d.roleFamilies(), 255));
            q.setMarks(BigDecimal.valueOf(Math.max(0.5, d.marks())));
            q.setPartialCredit(d.partialCredit());
            q.setPassageId(d.passageId());
            q.setPassageOrder(d.passageOrder());
            q.setRationaleEn(shortenRaw(d.rationaleEn(), 4000));
            q.setRationaleMr(shortenRaw(d.rationaleMr(), 4000));
            q.setSolutionText(shortenRaw((d.rationaleEn() == null ? "" : d.rationaleEn())
                    + "\n" + (d.rationaleMr() == null ? "" : d.rationaleMr()), 4000));

            if (req.subCompetencyCode != null) {
                q.setSubCompetencyCode(req.subCompetencyCode);
                q.setTopicId(req.topicId);
                q.setSubTopicId(req.topicId == null ? null : req.subTopicId);
                q.setDod(Math.max(1, Math.min(5, d.targetLevel())));
                if (!req.aiTime && timeAdjustments != null && (req.timeSeconds <= 0 || req.timeSeconds == 90)) {
                    q.setTimeSeconds(timeAdjustments.baseSecondsFor(q.getDod()));   // starting time from dod_timing
                }
                if (itemCodes != null) {
                    itemCodes.assignIfNeeded(q, req.authorEmpId);
                    code = q.getCode();
                }
            }
            q.setSourceExcerpt(shortenRaw(SourcePassage.best(resolvedContext,
                    d.stemEn() + " " + d.rationaleEn() + " " + d.sourceRef()), 1500));

            List<QuestionOption> optionEntities = buildOptionEntities(q, d.options());
            // GEN-05 applies to real AI drafts. The built-in demo engine writes templated stems on purpose, so its
            // look-alikes are only logged.
            java.util.Optional<String> duplicate = validator.findGenerationDuplicate(q, optionEntities);
            if (duplicate.isEmpty() && embeddingDuplicates != null && !"builtin".equalsIgnoreCase(req.provider)) {
                duplicate = embeddingDuplicates.findSimilar(req.authorEmpId, compCode, q.getSubCompetencyCode(), q.getStemEn())
                        .map(c -> "same meaning as " + c + " (embedding check)");
            }
            if (duplicate.isPresent() && "builtin".equalsIgnoreCase(req.provider)) {
                result.batchLogs.add("Item #" + idx + " looks like an existing item (" + duplicate.get() + "); kept, built-in engine.");
                duplicate = java.util.Optional.empty();
            }
            if (duplicate.isPresent()) {
                result.generatedCount++;
                result.blockedCount++;
                result.batchLogs.add("Item #" + idx + " dropped as a duplicate (GEN-05): " + duplicate.get());
                continue;
            }
            List<QuestionQualityValidator.RuleViolation> violations = validator.validate(q, optionEntities, allowedRefs);
            boolean hasBlock = violations.stream().anyMatch(QuestionQualityValidator.RuleViolation::isBlock);
            boolean hasWarn = violations.stream().anyMatch(QuestionQualityValidator.RuleViolation::isWarn);
            if (!violations.isEmpty()) {
                q.setQcWarnings(shortenRaw(violations.stream()
                        .map(QuestionQualityValidator.RuleViolation::toString)
                        .collect(Collectors.joining("; ")), 1000));
            }

            result.generatedCount++;
            if (hasBlock) {
                result.blockedCount++;
                result.batchLogs.add("Item #" + idx + " blocked by QC: " + q.getQcWarnings());
                continue;
            }
            if (hasWarn) {
                result.warnedCount++;
                result.batchLogs.add("Item #" + idx + " saved as " + initialStatus + " with warning (" + code + "): " + q.getQcWarnings());
            } else {
                result.passedCount++;
                result.batchLogs.add("Item #" + idx + " passed R1-R10 clean & saved as " + initialStatus + " (" + code + ").");
            }

            q = questions.save(q);
            List<QuestionOption> savedOpts = new ArrayList<>();
            int ord = 1;
            for (QuestionOption o : optionEntities) {
                QuestionOption saved = new QuestionOption(q.getId(), ord++,
                        shortenRaw(o.getTextEn(), 2000), shortenRaw(o.getTextMr(), 2000),
                        o.isCorrect(), shortenRaw(o.getMisconception(), 500));
                saved.setWeight(o.getWeight());
                saved.setSeqPosition(o.getSeqPosition());
                saved.setMatchEn(shortenRaw(o.getMatchEn(), 500));
                saved.setMatchMr(shortenRaw(o.getMatchMr(), 500));
                savedOpts.add(saved);
            }
            if (!savedOpts.isEmpty()) {
                savedOpts = options.saveAll(savedOpts);
            }
            workflow.recordSubmitted(q, new in.mahametro.competency.employees.Employee(req.authorEmpId, req.authorEmpId),
                    "Generated via " + usedModel + " [" + initialStatus + "]");
            result.items.add(new QuestionView(q, savedOpts));
            result.questionIds.add(q.getId());
        }

        if (req.includeWeaknessLoop && !result.items.isEmpty()) {
            double topErrPct = weaknessLoop.analyseWeaknesses(req.department, req.sectionKey).stream()
                    .findFirst().map(WeaknessLoopService.WeaknessPattern::errorRatePct).orElse(0.0);
            String summary = !weaknessCtx.isBlank()
                    ? shorten(weaknessCtx, 900)
                    : ("Engine=" + usedModel + " | Batch " + batchId);
            weaknessLoop.recordRemediationCycle(req.sectionKey, req.competencyCode, req.department,
                    summary, topErrPct, result.items.size(), req.authorEmpId);
        }

        audit.record(req.authorEmpId, "ai_studio_batch_generated", "question", batchId,
                "provider=" + usedModel + " status=" + initialStatus + " saved=" + result.items.size());
        return result;
    }

    /** External LLM synthesis: chunks <= 5 items per call, includes Spec §8 placeholders, 1-retry & MR check. */
    private List<PreviewDraft> synthesizeViaExternalLlm(StudioRequest req, String sopContext, String weaknessCtx,
                                                      int totalCount, List<String> batchLogs) throws Exception {
        Competency comp = req.competencyCode != null ? competencies.findById(req.competencyCode).orElse(null) : null;
        String compCode = comp != null ? comp.getCode() : (req.competencyCode != null ? req.competencyCode : "C01");
        String compName = comp != null ? comp.getNameEn() : compCode;
        String compDesc = comp != null && comp.getDescriptionEn() != null ? comp.getDescriptionEn() : compName;
        String roleFamilies = (req.roleFamilies == null || req.roleFamilies.isBlank()) ? "ALL" : req.roleFamilies.trim();
        int level = Math.max(1, Math.min(5, req.targetLevel));
        String levelLabel = levelLabel(level);
        String bloom = bloomForLevel(level);
        String diffBand = bandForLevel(level);
        String complexity = complexityForLevel(level);

        String relevantContext = extractRelevantChunks(sopContext, compCode, compName, req.scenarioPrompt, 6500);
        List<Question> existingSame = questions.findByCompetencyCodeAndTargetLevel(compCode, level);
        String avoidStems = existingSame.stream()
                .map(Question::getStemEn)
                .filter(s -> s != null && !s.isBlank())
                .limit(8)
                .map(s -> "- " + shorten(s, 140))
                .collect(Collectors.joining("\n"));
        if (avoidStems.isBlank()) avoidStems = "(None yet)";

        String goodExample = findGoodExampleJson(compCode);
        String effectiveSrc = effectiveSource(req);
        double temperature = "sjt".equalsIgnoreCase(req.qtype) ? 0.7 : 0.3;
        List<String> allowedRefs = collectAllowedSourceRefs(req);

        String systemPrompt = """
                You write assessment questions for Maha Metro. A good question tells us whether a person can do the job and must not be answerable from wording alone.
                Follow EVERY rule R1-R10:
                R1: Start from a real job situation (who, where, what happened) and ask what to do first, next or best. Never ask for a definition.
                R2: Test exactly one point matching competency_code. Stem has at most one question mark.
                R3: Every wrong option represents a real employee misconception from operational/department incidents; fill misconception on wrong options.
                R4: single: a pool of 7 options, 1 correct + 6 wrong (each candidate is shown the correct one and 3 wrong ones); sjt: 4 options; multi: up to 4 correct + 6 wrong; 2 options for truefalse; >=3 ordered steps (seqPosition 1..n) for sequence; 6 pairs (matchEn/matchMr) for match; answerNumeric+numericTolerance for numeric; acceptedAnswers for fill_blank; rubricEn/rubricMr for short_text/audio_response. If only 3 good options exist for single/sjt, return 3 and explain why in "note".
                R5: Keep option lengths consistent in EN and MR (longest/shortest <= 1.5); key must NOT be the unique longest option.
                R6: Never use "all of the above", "none of the above", "both A and B", "वरील सर्व", or "वरीलपैकी काहीही नाही".
                R7: Avoid absolute words ("always","never","only","all") in distractors, avoid hedge words only in key, and do not echo stem words only in the key.
                R8: Avoid negative stems; if unavoidable use uppercase NOT once.
                R9: Use ONLY facts in the reference text; set source_ref to the supplied sourceRef and fill rationale_en and rationale_mr. rationale_en is the solution: one line on why the correct option is right, then one line per wrong option ("Option X is wrong because ...") covering all 6 wrong options.
                R11: Set time_seconds to how long a trained employee needs to read and answer this item (reading time plus thinking time for its DoD), between 20 and 600.
                R10: Write fluent, formal academic Marathi in stem_mr, text_mr, rationale_mr (NO "मुलांनो", use "टप्पा" not "पायरी", "छेदबिंदू" not "छेदनबिंदू", NO "**"). Keep English technical acronyms (OCC, ATP, MCB, CBTC, GFR, TDS, etc.) in English inside Marathi text. Final Marathi rationale sentence must explicitly name the correct option/step.
                Return ONLY valid JSON: {"items":[{...}]}.
                """;

        List<PreviewDraft> allItems = new ArrayList<>();
        int remaining = totalCount;
        int chunkIndex = 0;

        while (remaining > 0) {
            chunkIndex++;
            int chunkCount = Math.min(EXTERNAL_CHUNK_SIZE, remaining);
            String baseUserPrompt = buildExternalUserPrompt(
                    compCode, compName, compDesc, roleFamilies, level, levelLabel, bloom, diffBand,
                    complexity, req, chunkCount, effectiveSrc, relevantContext, weaknessCtx, avoidStems, goodExample);

            List<PreviewDraft> chunkDrafts = null;
            String retryFeedback = null;
            Exception lastException = null;

            for (int attempt = 1; attempt <= 2; attempt++) {
                String promptToSend = (attempt == 1 || retryFeedback == null)
                        ? baseUserPrompt
                        : baseUserPrompt + "\n\nRETRY INSTRUCTION — FIX ALL ERRORS BELOW:\n" + retryFeedback;

                try {
                    JsonNode root = llm.generateStructuredJson(
                            req.authorEmpId, req.provider, req.apiKey, req.modelName, req.customEndpoint,
                            systemPrompt, promptToSend, temperature);
                    List<PreviewDraft> parsed = parseExternalJson(root, req, compCode, roleFamilies);
                    if (parsed.isEmpty()) {
                        throw new IllegalStateException("External LLM returned zero items matching schema.");
                    }
                    // Validate parsed drafts against R1-R10 blocking rules
                    List<String> blockErrors = new ArrayList<>();
                    for (int k = 0; k < parsed.size(); k++) {
                        PreviewDraft pd = parsed.get(k);
                        Question tmp = toValidationQuestion(pd, compCode);
                        List<QuestionOption> opts = buildOptionEntities(tmp, pd.options());
                        List<QuestionQualityValidator.RuleViolation> vs = validator.validate(tmp, opts, allowedRefs);
                        for (QuestionQualityValidator.RuleViolation v : vs) {
                            if (v.isBlock()) {
                                blockErrors.add("Item " + (k + 1) + ": " + v);
                            }
                        }
                    }
                    if (!blockErrors.isEmpty() && attempt == 1) {
                        retryFeedback = String.join("\n", blockErrors);
                        String msg = "Chunk " + chunkIndex + " attempt 1 failed R1-R10 block check -> retrying once: "
                                + shorten(retryFeedback, 300);
                        batchLogs.add(msg);
                        audit.record(req.authorEmpId, "ai_llm_retry", "question", compCode, msg);
                        continue;
                    }
                    chunkDrafts = runBackTranslationCheck(req, parsed, batchLogs);
                    break;
                } catch (Exception ex) {
                    lastException = ex;
                    if (attempt == 1) {
                        retryFeedback = "JSON/schema parsing failed (" + ex.getMessage()
                                + "). Return strictly valid JSON with {\"items\":[...]} only.";
                        String msg = "Chunk " + chunkIndex + " JSON/schema failure -> retrying once: " + ex.getMessage();
                        batchLogs.add(msg);
                        audit.record(req.authorEmpId, "ai_llm_retry", "question", compCode, shorten(msg, 400));
                    }
                }
            }

            if (chunkDrafts == null || chunkDrafts.isEmpty()) {
                if (lastException != null) {
                    throw lastException;
                }
                throw new IllegalStateException("External model failed to produce valid items after retry.");
            }
            allItems.addAll(chunkDrafts);
            remaining -= chunkCount;
        }
        return allItems;
    }

    private String buildExternalUserPrompt(String compCode, String compName, String compDesc,
                                           String roleFamilies, int level, String levelLabel, String bloom,
                                           String diffBand, String complexity, StudioRequest req, int chunkCount,
                                           String effectiveSrc, String relevantContext, String weaknessCtx,
                                           String avoidStems, String goodExample) {
        String misconceptionsText = (req.misconceptions != null && !req.misconceptions.isEmpty())
                ? String.join("; ", req.misconceptions)
                : (weaknessCtx != null && !weaknessCtx.isBlank() ? weaknessCtx : "Domain procedural errors from field audits");

        StringBuilder sb = new StringBuilder();
        sb.append("Competency: ").append(compCode).append(" ").append(compName).append(" - ").append(compDesc).append("\n");
        sb.append("Role families: ").append(roleFamilies).append("\n");
        sb.append("Target level: ").append(level).append(" (").append(levelLabel).append("); Bloom: ").append(bloom)
                .append("; difficulty: ").append(diffBand).append("\n");
        sb.append("Situation complexity: ").append(complexity).append("\n");
        sb.append("Question type: ").append(req.qtype).append("; number of items: ").append(chunkCount)
                .append("; marks: ").append(req.marks).append("; partial_credit: ").append(req.partialCredit).append("\n");
        sb.append("Source: ").append(effectiveSrc).append("\n");
        sb.append("Reference text (use only this):\n<<<\n").append(relevantContext).append("\n>>>\n");
        sb.append("Known misconceptions to use as wrong options:\n").append(misconceptionsText).append("\n");
        sb.append("Do not duplicate these existing stems:\n").append(avoidStems).append("\n");
        sb.append("Example of a good item:\n").append(goodExample).append("\n");
        if (req.scenarioPrompt != null && !req.scenarioPrompt.isBlank()) {
            sb.append("Scenario context: ").append(req.scenarioPrompt.trim()).append("\n");
        }
        if (req.extraPrompt != null && !req.extraPrompt.isBlank()) {
            sb.append("Extra guidance: ").append(req.extraPrompt.trim()).append("\n");
        }
        if (req.refinementFeedback != null && !req.refinementFeedback.isBlank()) {
            sb.append("Refinement instructions: ").append(req.refinementFeedback.trim()).append("\n");
        }
        if (req.subCompetencyCode != null) {
            sb.append("Sub-competency: ").append(req.subCompetencyCode).append("\n");
        }
        if (req.highDodTask != null && !req.highDodTask.isBlank()) {
            sb.append("At this DoD the item must make the candidate do this: ").append(req.highDodTask.trim()).append("\n");
        }
        if (req.reviewerFeedback != null && !req.reviewerFeedback.isBlank()) {
            sb.append(req.reviewerFeedback.trim()).append("\n");
        }
        sb.append("""
                Return JSON object {"items":[{
                  "qtype":"single",
                  "target_level":3,
                  "bloom":"Apply",
                  "difficulty_band":"medium",
                  "role_families":"ALL",
                  "marks":1.0,
                  "partial_credit":false,
                  "passage_id":null,
                  "passage_order":null,
                  "stem_en":"...",
                  "stem_mr":"...",
                  "time_seconds":60,
                  "options":[{"text_en":"...","text_mr":"...","is_correct":true,"weight":null,"seq_position":null,"match_en":"","match_mr":"","misconception":""}],
                  "answer_numeric":null,
                  "numeric_tolerance":null,
                  "accepted_answers":"",
                  "rubric_en":"",
                  "rubric_mr":"",
                  "rationale_en":"...",
                  "rationale_mr":"...",
                  "source_ref":"...",
                  "note":""
                }]}
                """);
        return sb.toString();
    }

    private List<PreviewDraft> parseExternalJson(JsonNode root, StudioRequest req, String compCode, String defaultRoleFamilies) {
        JsonNode arr = root.isArray() ? root : root.path("items");
        if (!arr.isArray() || arr.isEmpty()) {
            arr = root.path("questions");
        }
        List<PreviewDraft> out = new ArrayList<>();
        if (!arr.isArray()) {
            return out;
        }
        List<String> allowedRefs = collectAllowedSourceRefs(req);
        for (JsonNode n : arr.values()) {
            String qt = textField(n, "qtype", "", "single".equalsIgnoreCase(req.qtype) ? "single" : req.qtype)
                    .toLowerCase(Locale.ROOT);
            if ("mixed".equals(qt)) qt = "single";
            int lvl = n.has("target_level") ? n.path("target_level").asInt(req.targetLevel) : n.path("targetLevel").asInt(req.targetLevel);
            lvl = Math.max(1, Math.min(5, lvl));
            String bloom = textField(n, "bloom", "bloom", bloomForLevel(lvl));
            String diffBand = textField(n, "difficulty_band", "difficultyBand", bandForLevel(lvl));
            String stemEn = textField(n, "stem_en", "stemEn", "");
            String stemMr = sanitizeMarathi(textField(n, "stem_mr", "stemMr", ""));
            String ratEn = textField(n, "rationale_en", "rationaleEn", "");
            String ratMr = sanitizeMarathi(textField(n, "rationale_mr", "rationaleMr", ""));
            String srcRef = textField(n, "source_ref", "sourceRef", effectiveSource(req));
            String note = textField(n, "note", "note", "");
            String roleFam = textField(n, "role_families", "roleFamilies", defaultRoleFamilies);
            double marks = n.has("marks") && !n.path("marks").isNull() ? n.path("marks").asDouble(req.marks) : req.marks;
            boolean partial = n.has("partial_credit") ? n.path("partial_credit").asBoolean(req.partialCredit)
                    : n.path("partialCredit").asBoolean(req.partialCredit);
            String passageId = blankToNull(textField(n, "passage_id", "passageId", ""));
            Integer passageOrder = nullableInt(n, "passage_order", "passageOrder");

            Double ansNum = nullableDouble(n, "answer_numeric", "answerNumeric");
            Double tolNum = nullableDouble(n, "numeric_tolerance", "numericTolerance");
            String accTxt = textField(n, "accepted_answers", "acceptedAnswers", "");
            String rubEn = textField(n, "rubric_en", "rubricEn", "");
            String rubMr = sanitizeMarathi(textField(n, "rubric_mr", "rubricMr", ""));

            List<PreviewOption> opts = new ArrayList<>();
            JsonNode optArr = n.path("options");
            if (optArr.isArray()) {
                for (JsonNode on : optArr.values()) {
                    boolean corr = on.has("is_correct") ? on.path("is_correct").asBoolean(false)
                            : on.path("correct").asBoolean(false);
                    Double wt = nullableDouble(on, "weight", "weight");
                    if ("sjt".equals(qt) && wt != null && wt >= 0.999) {
                        corr = true;
                    }
                    opts.add(new PreviewOption(
                            textField(on, "text_en", "textEn", ""),
                            sanitizeMarathi(textField(on, "text_mr", "textMr", "")),
                            corr,
                            textField(on, "misconception", "misconception", ""),
                            wt,
                            nullableInt(on, "seq_position", "seqPosition"),
                            textField(on, "match_en", "matchEn", ""),
                            sanitizeMarathi(textField(on, "match_mr", "matchMr", ""))
                    ));
                }
            }

            List<String> qc = previewQc(compCode, qt, stemEn, stemMr, ratEn, ratMr, srcRef, rubEn, rubMr,
                    note, ansNum, accTxt, opts, allowedRefs);
            int aiSecs = n.path("time_seconds").asInt(0);
            int secs = req.aiTime && aiSecs >= 20 && aiSecs <= 600 ? aiSecs
                    : (req.aiTime ? TimeEstimator.estimate(stemEn, opts.stream().map(PreviewOption::textEn).toList(), lvl, qt)
                    : calibrateTimeForType(qt, req));
            out.add(new PreviewDraft(qt, bloom, lvl, secs, diffBand,
                    stemEn, stemMr, ratEn, ratMr, srcRef, ansNum, tolNum, accTxt, opts, qc,
                    rubEn, rubMr, note, roleFam, marks, partial, passageId, passageOrder));
        }
        return out;
    }

    private List<PreviewDraft> runBackTranslationCheck(StudioRequest req, List<PreviewDraft> drafts, List<String> batchLogs) {
        List<PreviewDraft> checked = new ArrayList<>();
        for (int i = 0; i < drafts.size(); i++) {
            PreviewDraft d = drafts.get(i);
            if (d.stemMr() == null || d.stemMr().isBlank()) {
                checked.add(d);
                continue;
            }
            try {
                String backEn = llm.generateText(
                        req.authorEmpId, req.provider, req.apiKey, req.modelName, req.customEndpoint,
                        "Translate the following Marathi technical assessment question faithfully back into plain English. Reply with the English text only.",
                        d.stemMr(), 0.1);
                double sim = tokenJaccardSimilarity(d.stemEn(), backEn);
                if (backEn != null && !backEn.isBlank() && sim < 0.25) {
                    List<String> warns = new ArrayList<>(d.qcWarnings());
                    String drift = "R10 [warn]: Marathi back-translation meaning drift suspected (similarity "
                            + String.format(Locale.ROOT, "%.2f", sim) + ").";
                    warns.add(drift);
                    batchLogs.add("Item #" + (i + 1) + " " + drift);
                    checked.add(new PreviewDraft(d.qtype(), d.bloom(), d.targetLevel(), d.timeSeconds(), d.difficultyBand(),
                            d.stemEn(), d.stemMr(), d.rationaleEn(), d.rationaleMr(), d.sourceRef(),
                            d.answerNumeric(), d.numericTolerance(), d.acceptedAnswers(), d.options(), warns,
                            d.rubricEn(), d.rubricMr(), d.note(), d.roleFamilies(), d.marks(), d.partialCredit(),
                            d.passageId(), d.passageOrder()));
                    continue;
                }
            } catch (Exception ignored) {
                // Non-fatal optional quality verification step
            }
            checked.add(d);
        }
        return checked;
    }

    /** Offline Adaptive Synthesizer: grounded in Competency metadata & extracted SOP text across all 10 qtypes + passage. */
    private List<PreviewDraft> synthesizeViaAdaptiveEngine(StudioRequest req, String sopContext, String weaknessCtx, int count) {
        String compCode = (req.competencyCode != null && !req.competencyCode.isBlank())
                ? req.competencyCode.trim().toUpperCase(Locale.ROOT) : "C01";
        Competency comp = competencies.findById(compCode).orElse(null);
        String compName = comp != null ? comp.getNameEn() : compCode;
        String compDesc = comp != null && comp.getDescriptionEn() != null && !comp.getDescriptionEn().isBlank()
                ? comp.getDescriptionEn() : compName;
        String compMr = (comp != null && comp.getNameMr() != null && !comp.getNameMr().isBlank()) ? comp.getNameMr() : compCode;

        // Parse structural refinement commands cleanly without mutating prose with [Constraint: ...]
        String effectiveQtype = req.qtype != null ? req.qtype.toLowerCase(Locale.ROOT).trim() : "single";
        int effectiveLevel = Math.max(1, Math.min(5, req.targetLevel));
        String refinementKeyword = "";
        boolean hasUnstructuredRefinement = false;
        if (req.refinementFeedback != null && !req.refinementFeedback.isBlank()) {
            String rfLower = req.refinementFeedback.toLowerCase(Locale.ROOT).trim();
            if (rfLower.contains("truefalse") || rfLower.contains("true/false")) effectiveQtype = "truefalse";
            else if (rfLower.contains("passage")) effectiveQtype = "passage";
            else if (rfLower.contains("sjt")) effectiveQtype = "sjt";
            else if (rfLower.contains("multi")) effectiveQtype = "multi";
            else if (rfLower.contains("sequence") || rfLower.contains("order")) effectiveQtype = "sequence";
            else if (rfLower.contains("numeric") || rfLower.contains("calc")) effectiveQtype = "numeric";
            else if (rfLower.contains("match")) effectiveQtype = "match";
            else if (rfLower.contains("fill_blank") || rfLower.contains("blank")) effectiveQtype = "fill_blank";
            else if (rfLower.contains("audio")) effectiveQtype = "audio_response";
            else if (rfLower.contains("short_text") || rfLower.contains("rubric")) effectiveQtype = "short_text";

            if (rfLower.contains("harder") || rfLower.contains("level 5") || rfLower.contains("l5")) effectiveLevel = 5;
            else if (rfLower.contains("level 4") || rfLower.contains("l4")) effectiveLevel = 4;
            else if (rfLower.contains("easier") || rfLower.contains("level 2") || rfLower.contains("l2")) effectiveLevel = 2;

            refinementKeyword = extractFocusKeyword(rfLower);
            hasUnstructuredRefinement = refinementKeyword.isBlank() && effectiveQtype.equalsIgnoreCase(req.qtype);
        }

        List<String> clauses = extractClauses(sopContext, compName, compDesc, refinementKeyword);
        List<NumericFact> numericFacts = extractNumericFacts(sopContext, compCode, compName);
        List<MatchPair> matchPairs = extractMatchPairs(sopContext, compCode, compName, compMr);
        List<String> mixedTypes = List.of("single", "multi", "sjt", "sequence", "numeric", "truefalse", "fill_blank", "match");

        String deptLoc = (req.department == null || req.department.isBlank()) ? "General Department" : req.department.trim();
        String effectiveSrc = effectiveSource(req);
        String roleFamilies = (req.roleFamilies == null || req.roleFamilies.isBlank()) ? "ALL" : req.roleFamilies.trim();
        boolean railContext = isRailOperational(compCode, deptLoc);
        String complexity = complexityForLevel(effectiveLevel);
        String band = bandForLevel(effectiveLevel);
        String bloom = bloomForLevel(effectiveLevel);
        List<String> allowedRefs = collectAllowedSourceRefs(req);

        String batchPassageId = "passage".equals(effectiveQtype)
                ? ("PSG-" + compCode + "-" + DateTimeFormatter.ofPattern("mmssSSS").format(LocalDateTime.now()))
                : null;

        List<PreviewDraft> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String qt = "mixed".equals(effectiveQtype)
                    ? mixedTypes.get(i % mixedTypes.size())
                    : effectiveQtype;
            int timeSec = calibrateTimeForType(qt, req);
            String clause = clauses.get(i % clauses.size()).replace('?', '.');
            String focus = shorten(clause, 100);
            String cleanScenario = (req.scenarioPrompt != null) ? req.scenarioPrompt.trim().replace('?', '.') : "";
            String scenarioLeadEn = buildScenarioLeadEn(railContext, deptLoc, compName, effectiveLevel, complexity, cleanScenario, i);
            String scenarioLeadMr = buildScenarioLeadMr(railContext, deptLoc, compMr, effectiveLevel, i);

            String stemEn;
            String stemMr;
            Double ansNum = null;
            Double tolNum = null;
            String accAns = "";
            String rubEn = "";
            String rubMr = "";
            String passageId = null;
            Integer passageOrder = null;
            List<PreviewOption> opts = new ArrayList<>();

            if ("passage".equals(qt)) {
                qt = "single"; // Playable & scorable as passage-linked single MCQ items
                passageId = batchPassageId;
                passageOrder = i + 1;
                String excerpt = shorten(clauses.get(0), 220);
                stemEn = "Passage (" + effectiveSrc + "): \"" + excerpt + "\" — Based on Clause item #" + passageOrder
                        + " (" + focus + ") for " + deptLoc + " (" + compName + "), which action complies directly with the documented standard?";
                stemMr = sanitizeMarathi(effectiveSrc + " उतारा संदर्भ: \"" + excerpt + "\" — " + deptLoc
                        + " मधील " + compMr + " नियम क्र. " + passageOrder + " नुसार कोणती कार्यवाही योग्य ठरेल?");
                opts.addAll(buildGroundedMcqOptions(false, false, effectiveLevel, compCode, compName, compMr,
                        focus, weaknessCtx, req.misconceptions, railContext, deptLoc, i));
            } else if ("truefalse".equals(qt)) {
                boolean statementIsTrue = (i % 2 == 0);
                String ruleBody = shorten(focus, 120);
                if (statementIsTrue) {
                    stemEn = scenarioLeadEn + " per " + effectiveSrc + ", is the following statement mandatory for "
                            + compName + ": \"" + ruleBody + "\"?";
                    stemMr = sanitizeMarathi(scenarioLeadMr + " " + effectiveSrc + " नियमानुसार \"" + ruleBody
                            + "\" ही कार्यवाही अनिवार्य आहे का?");
                } else {
                    stemEn = scenarioLeadEn + " per " + effectiveSrc + ", is it permitted to bypass documented sign-off and skip verification of \""
                            + ruleBody + "\"?";
                    stemMr = sanitizeMarathi(scenarioLeadMr + " " + effectiveSrc + " नियमाविरुद्ध नोंदणी किंवा पडताळणी वगळून थेट काम सुरू करणे मान्य आहे का?");
                }
                opts.add(new PreviewOption("True — mandatory requirement as per documented procedure",
                        "बरोबर — अधिकृत नियमांनुसार ही कार्यवाही अनिवार्य आहे",
                        statementIsTrue, statementIsTrue ? "" : "Treats a prohibited shortcut as permitted under " + effectiveSrc,
                        null, null, "", ""));
                opts.add(new PreviewOption("False — violates required verification and sign-off control",
                        "चूक — अधिकृत पडताळणी व नियंत्रण नियमांचे उल्लंघन होते",
                        !statementIsTrue, !statementIsTrue ? "" : "Fails to enforce mandatory control rule in " + compCode,
                        null, null, "", ""));
            } else if ("sequence".equals(qt)) {
                stemEn = scenarioLeadEn + " applying " + compName + " under " + effectiveSrc + " (Ref: \"" + focus
                        + "\"), arrange the mandatory steps in exact execution order?";
                stemMr = sanitizeMarathi(scenarioLeadMr + " " + compMr + " व " + effectiveSrc
                        + " नियमानुसार कार्यवाहीचा अचूक टप्प्यानुसार क्रम निवडा:");
                List<StepPair> steps = buildGroundedSteps(clauses, railContext, compName, compMr, effectiveSrc, deptLoc);
                for (int s = 0; s < steps.size(); s++) {
                    StepPair sp = steps.get(s);
                    opts.add(new PreviewOption(sp.en(), sanitizeMarathi(sp.mr()), false, "", null, s + 1, "", ""));
                }
            } else if ("match".equals(qt)) {
                stemEn = scenarioLeadEn + " evaluating " + compName + " under " + effectiveSrc
                        + ", match each condition or finding to its corresponding required control?";
                stemMr = sanitizeMarathi(scenarioLeadMr + " " + compMr
                        + " नुसार प्रत्येक स्थितीची योग्य नियंत्रक कृतीशी जोडी जुळवा:");
                for (MatchPair mp : matchPairs) {
                    opts.add(new PreviewOption(mp.leftEn(), sanitizeMarathi(mp.leftMr()), false, "", null, null,
                            mp.rightEn(), sanitizeMarathi(mp.rightMr())));
                }
            } else if ("numeric".equals(qt)) {
                NumericFact nf = numericFacts.get(i % numericFacts.size());
                String unitTxt = nf.unit().isEmpty() ? "" : " (in " + nf.unit() + ")";
                stemEn = scenarioLeadEn + " per " + effectiveSrc + " (" + compName + "), referencing \""
                        + shorten(nf.context(), 110) + "\", what is the specified numeric limit or value" + unitTxt + "?";
                stemMr = sanitizeMarathi(scenarioLeadMr + " " + compMr + " व " + effectiveSrc
                        + " नियमानुसार नमूद केलेले अचूक संख्यात्मक मूल्य" + unitTxt + " किती आहे?");
                ansNum = nf.value();
                tolNum = nf.tolerance();
            } else if ("fill_blank".equals(qt) || "short_text".equals(qt) || "audio_response".equals(qt)) {
                String extractedKeywords = extractAcceptedTerms(focus, compCode, railContext);
                if ("fill_blank".equals(qt)) {
                    stemEn = scenarioLeadEn + " per " + effectiveSrc + " (" + compName + "), complete the required control checkpoint for \""
                            + shorten(focus, 90) + "\": Mandatory verification must be logged before __________?";
                    stemMr = sanitizeMarathi(scenarioLeadMr + " " + compMr + " व " + effectiveSrc
                            + " नियमानुसार प्रक्रिया पुढे नेण्यापूर्वी अनिवार्य __________ पडताळणी नोंदवणे आवश्यक आहे.");
                    accAns = extractedKeywords;
                } else {
                    stemEn = scenarioLeadEn + " per " + effectiveSrc + " (" + compName + "), explain the exact control checks, authority sign-off, and risk mitigation required for: \""
                            + shorten(focus, 110) + "\"?";
                    stemMr = sanitizeMarathi(scenarioLeadMr + " " + compMr + " व " + effectiveSrc
                            + " अंतर्गत संबंधित जोखीम नियंत्रण, अधिकृत मंजुरी आणि पडताळणीचे टप्पे स्पष्ट करा.");
                    rubEn = "Award full marks (" + req.marks + ") if candidate covers: (1) trigger condition from " + effectiveSrc
                            + ", (2) primary verification/control (" + extractedKeywords + "), and (3) documented authority sign-off before closure.";
                    rubMr = sanitizeMarathi("पहिला टप्पा: संबंधित नियम स्थिती ओळखणे; दुसरा टप्पा: मुख्य नियंत्रण व तपासणी (" + extractedKeywords
                            + ") स्पष्ट करणे; तिसरा टप्पा: अधिकृत मंजुरी नोंदवूनच पुढील कार्यवाही पूर्ण करणे.");
                }
            } else {
                boolean isMulti = "multi".equals(qt);
                boolean isSjt = "sjt".equals(qt);
                stemEn = scenarioLeadEn + " per " + effectiveSrc + " regarding \"" + shorten(focus, 95) + "\""
                        + (isMulti ? ". Select ALL critical actions mandatory before proceeding?"
                        : (isSjt ? ". Judging risk severity and time pressure (" + timeSec + "s window), which response demonstrates best professional judgement?"
                        : ". Balancing operational demands, which immediate action maintains compliance?"));
                stemMr = sanitizeMarathi(scenarioLeadMr + " " + compMr + " व " + effectiveSrc
                        + " नियमानुसार सुरक्षित व अचूक कार्यवाहीसाठी कोणता पहिला टप्पा योग्य ठरेल?");
                opts.addAll(buildGroundedMcqOptions(isMulti, isSjt, effectiveLevel, compCode, compName, compMr,
                        focus, weaknessCtx, req.misconceptions, railContext, deptLoc, i));
                if (!isSjt) {
                    Collections.shuffle(opts);
                }
            }

            String validOptionHint = opts.stream().filter(PreviewOption::correct).findFirst()
                    .map(o -> shorten(o.textMr(), 45))
                    .orElse("योग्य तांत्रिक टप्पा");
            String ratEn = "Per " + effectiveSrc + " (" + compCode + ", DoD " + effectiveLevel + "/5, " + complexity + "): "
                    + focus + ". Distractors reflect real procedural misconceptions rather than trivial wording."
                    + (!weaknessCtx.isBlank() ? " Targets weakness pattern: " + shorten(weaknessCtx, 120) : "");
            String ratMr = sanitizeMarathi(effectiveSrc + " नियमानुसार पहिला टप्पा म्हणजे योग्य पडताळणी करणे होय. "
                    + "दुसरा टप्पा म्हणजे संबंधित प्राधिकाऱ्यांच्या नोंदीसह कार्यवाही पूर्ण करणे. "
                    + "म्हणून, " + validOptionHint + " हा पर्याय अचूक आहे.");

            List<String> qc = new ArrayList<>(previewQc(compCode, qt, stemEn, stemMr, ratEn, ratMr,
                    effectiveSrc, rubEn, rubMr, "", ansNum, accAns, opts, allowedRefs));
            if (hasUnstructuredRefinement) {
                qc.add("INFO: Offline synthesizer preserved rule structure; connect an external LLM for open-ended prose rewriting.");
            }
            list.add(new PreviewDraft(qt, bloom, effectiveLevel, timeSec, band, stemEn, stemMr, ratEn, ratMr,
                    effectiveSrc, ansNum, tolNum, accAns, opts, qc, rubEn, rubMr, "", roleFamilies,
                    req.marks, req.partialCredit || "multi".equals(qt), passageId, passageOrder));
        }
        return list;
    }

    private List<PreviewOption> buildGroundedMcqOptions(boolean isMulti, boolean isSjt, int level,
                                                        String compCode, String compName, String compMr,
                                                        String focus, String weaknessCtx, List<String> suppliedMisconceptions,
                                                        boolean railContext, String deptLoc, int seedIdx) {
        List<PreviewOption> opts = new ArrayList<>();
        String clauseSnippet = shorten(focus, 52);

        String keyEn = railContext
                ? shorten("Verify track/system safety isolation per '" + clauseSnippet + "' and log formal OCC authorization first", 110)
                : shorten("Complete documented control check for '" + clauseSnippet + "' and record formal supervisory sign-off first", 110);
        String keyMr = railContext
                ? "प्रथम सुरक्षित विलगीकरण करून OCC अधिकृत नोंदीसह '" + compMr + "' नियमाची पडताळणी करावी"
                : "प्रथम '" + compMr + "' नियमाची दस्तऐवजीकृत तपासणी करून अधिकृत मंजुरी नोंदवावी";
        opts.add(new PreviewOption(keyEn, sanitizeMarathi(keyMr), true, "", isSjt ? 1.0 : null, null, "", ""));

        if (isMulti) {
            String key2En = railContext
                    ? "Record timestamped fault status and cross-check interlocking/ATP state prior to normal resumption"
                    : "Cross-verify supporting compliance evidence and update audit log for " + deptLoc + " review";
            String key2Mr = railContext
                    ? "तांत्रिक त्रुटीची अचूक वेळ व ATP इंटरलॉकिंग संकेतांची नोंद ठेवूनच पुढील कार्यवाही करावी"
                    : deptLoc + " मधील संबंधित पुराव्यांची पडताळणी करून अचूक लेखापरीक्षण नोंद करावी";
            opts.add(new PreviewOption(shorten(key2En, 110), sanitizeMarathi(key2Mr), true, "", null, null, "", ""));
        }

        // Build domain-aware distractors
        String[] wrongEnPool = railContext
                ? new String[]{
                    "Proceed cautiously up to next station block while logging movement informally after arrival",
                    "Reset secondary protection relay twice at 30-second intervals before notifying control room",
                    "Continue restricted manual run while asking station staff to confirm clear indicators verbally",
                    "Defer formal equipment verification until shift handover if service headway pressure increases",
                    "Ask the train operator to self-certify the fault cleared and resume normal speed without OCC record",
                    "Hand the fault to the next shift by phone and leave the written failure log for the morning team"
                }
                : new String[]{
                    "Approve processing conditionally based on verbal assurance and attach supporting proof after cycle close",
                    "Bypass secondary checker approval to clear departmental backlog before month-end cutoff date",
                    "Use previous quarter template figures as a proxy estimate without validating updated source entries",
                    "Close the discrepancy ticket immediately once primary operator confirms informal corrective follow-up",
                    "Sign the register on behalf of the absent approver and inform them after the work is released",
                    "Accept the vendor's summary sheet as final evidence without matching it against site records"
                };

        String[] wrongMrPool = railContext
                ? new String[]{
                    "नियंत्रण कक्षाची पूर्वपरवानगी न घेता पुढील स्थानकापर्यंत चालन सुरू ठेवून नंतर नोंद करावी",
                    "अधिकृत सूचनेपूर्वी सुरक्षा ब्रेकर दोनदा रीसेट करून प्रणाली स्वतःहून तपासण्याचा प्रयत्न करावा",
                    "तांत्रिक पडताळणी पूर्ण न करता केवळ तोंडी सूचनेवरून मर्यादित वेगाने पुढील मार्ग क्रमण करावा",
                    "वेळापत्रकाचा ताण असल्यास प्रत्यक्ष तपासणी पुढील पाळीपर्यंत पुढे ढकलून सेवा चालू ठेवावी",
                    "OCC नोंदीविना ट्रेन चालकाच्या स्वतःच्या खात्रीवर दोष दूर झाला मानून सामान्य वेगाने सेवा सुरू करावी",
                    "दोषाची माहिती फोनवरून पुढील पाळीला देऊन लेखी नोंद सकाळच्या पथकावर सोडावी"
                }
                : new String[]{
                    "आवश्यक कागदपत्रे नंतर जोडण्याच्या अटीवर तोंडी खात्रीने तात्काळ पुढील मंजुरी प्रक्रिया पूर्ण करावी",
                    "विभागीय कामकाजाचा वेग वाढवण्यासाठी दुय्यम तपासणी टप्पा वगळून अंतिम नोंदणी पूर्ण करावी",
                    "अद्ययावत स्त्रोत नोंदी न तपासता मागील कालावधीतील अंदाजित आकडेवारीनुसार निर्णय घ्यावा",
                    "प्राथमिक कर्मचाऱ्यांच्या अनौपचारिक खात्रीनंतर औपचारिक पुराव्याविना त्रुटी प्रकरण बंद करावे",
                    "अनुपस्थित मंजुरी अधिकाऱ्याच्या वतीने नोंदवहीत सही करून काम सोडल्यानंतर त्यांना कळवावे",
                    "प्रत्यक्ष स्थळ नोंदींशी जुळवणी न करता विक्रेत्याचा सारांश अंतिम पुरावा म्हणून स्वीकारावा"
                };

        String[] miscPool = railContext
                ? new String[]{
                    "Applies permissive movement rule instead of mandatory isolation and OCC authorization",
                    "Attempts premature protection reset violating lockout-tagout and safety verification sequence",
                    "Relies on unverified verbal clearance rather than formal rule-book authority",
                    "Prioritizes schedule recovery over mandatory pre-resumption verification",
                    "Treats the operator's own word as clearance instead of an OCC-recorded fault closure",
                    "Believes a verbal handover replaces the written failure log"
                }
                : new String[]{
                    "Substitutes informal verbal assurance for mandatory documentary audit evidence",
                    "Bypasses segregation-of-duties secondary check under workload pressure",
                    "Applies stale historical baseline values without validating current source records",
                    "Closes exception workflow prior to documented verification and sign-off",
                    "Thinks signing for an absent approver is acceptable if they are told later",
                    "Trusts a third-party summary without checking it against primary records"
                };

        int wrongNeeded = isSjt ? 3 : 6; // single / multi: 6 wrong options (each candidate sees 3 of them); sjt: 1+3
        double[] sjtWeights = level >= 5
                ? new double[]{0.6, 0.3, 0.0}
                : (level == 4 ? new double[]{0.5, 0.2, 0.0} : new double[]{0.3, 0.2, 0.0});

        for (int w = 0; w < wrongNeeded; w++) {
            String misc = (!weaknessCtx.isBlank() && w == 0)
                    ? "Observed candidate weakness: " + shorten(weaknessCtx, 110)
                    : ((suppliedMisconceptions != null && w < suppliedMisconceptions.size() && !suppliedMisconceptions.get(w).isBlank())
                        ? suppliedMisconceptions.get(w)
                        : miscPool[(seedIdx + w) % miscPool.length]);
            opts.add(new PreviewOption(
                    shorten(wrongEnPool[(seedIdx + w) % wrongEnPool.length], 112),
                    sanitizeMarathi(wrongMrPool[(seedIdx + w) % wrongMrPool.length]),
                    false,
                    misc,
                    isSjt ? sjtWeights[w] : null,
                    null, "", ""
            ));
        }
        return opts;
    }

    private List<StepPair> buildGroundedSteps(List<String> clauses, boolean railContext, String compName, String compMr,
                                              String effectiveSrc, String deptLoc) {
        if (clauses.size() >= 4 && !clauses.get(0).equals(clauses.get(1))) {
            return List.of(
                    new StepPair("Step 1: Identify and secure initial condition per " + shorten(clauses.get(0), 58),
                            "पहिला टप्पा: " + compMr + " अंतर्गत प्रारंभिक स्थिती सुरक्षित करावी"),
                    new StepPair("Step 2: Record and escalate state via " + shorten(clauses.get(1), 58),
                            "दुसरा टप्पा: संबंधित प्राधिकाऱ्यांकडे अचूक नोंद कळवावी"),
                    new StepPair("Step 3: Perform verification check per " + shorten(clauses.get(2), 58),
                            "तिसरा टप्पा: " + effectiveSrc + " नुसार प्रत्यक्ष पडताळणी करावी"),
                    new StepPair("Step 4: Obtain formal sign-off before closure per " + shorten(clauses.get(3), 58),
                            "चौथा टप्पा: अधिकृत मंजुरी नोंदवूनच प्रक्रिया पूर्ण करावी")
            );
        }
        if (railContext) {
            return List.of(
                    new StepPair("Protect track/equipment state immediately & log exact fault time",
                            "पहिला टप्पा: मार्ग व उपकरणे सुरक्षित करून तात्काळ वेळ नोंदवावी"),
                    new StepPair("Report failure telemetry to Operations Control Centre (OCC)",
                            "दुसरा टप्पा: नियंत्रण कक्षाला (OCC) अचूक तांत्रिक माहिती द्यावी"),
                    new StepPair("Execute physical verification check per " + effectiveSrc,
                            "तिसरा टप्पा: नियमांनुसार प्रत्यक्ष क्षेत्रीय तपासणी पूर्ण करावी"),
                    new StepPair("Obtain formal logged OCC authority before resuming service",
                            "चौथा टप्पा: OCC ची अधिकृत परवानगी घेऊनच सेवा सुरू करावी")
            );
        }
        return List.of(
                new StepPair("Log initial case parameters and verify source authority in " + deptLoc,
                        "पहिला टप्पा: " + deptLoc + " मध्ये प्रकरणाची नोंद करून मूळ स्त्रोत तपासावा"),
                new StepPair("Cross-check compliance criteria against " + effectiveSrc + " rules",
                        "दुसरा टप्पा: " + effectiveSrc + " मधील अनिवार्य निकषांची पडताळणी करावी"),
                new StepPair("Route documented exception/calculation for secondary review",
                        "तिसरा टप्पा: दस्तऐवजीकृत पुराव्यासह दुय्यम तपासणीसाठी पाठवावे"),
                new StepPair("Record formal supervisory approval before closing workflow",
                        "चौथा टप्पा: सक्षम प्राधिकाऱ्यांची अंतिम मंजुरी नोंदवून कामकाज पूर्ण करावे")
        );
    }

    private List<MatchPair> extractMatchPairs(String sopContext, String compCode, String compName, String compMr) {
        List<MatchPair> parsed = new ArrayList<>();
        if (sopContext != null && !sopContext.isBlank()) {
            for (String line : sopContext.split("\\R")) {
                String clean = line.trim();
                int sep = clean.indexOf(':');
                if (sep <= 4 || sep >= clean.length() - 6) sep = clean.indexOf("->");
                if (sep > 4 && sep < clean.length() - 6 && clean.length() < 180) {
                    String left = clean.substring(0, sep).trim();
                    String right = clean.substring(sep + (clean.charAt(sep) == '-' ? 2 : 1)).trim();
                    if (!left.isEmpty() && !right.isEmpty()) {
                        parsed.add(new MatchPair(shorten(left, 75), shorten(left, 75) + " (" + compMr + ")",
                                shorten(right, 85), shorten(right, 85) + " — नियंत्रण कृती"));
                        if (parsed.size() >= 4) return parsed;
                    }
                }
            }
        }
        if (isRailOperational(compCode, "")) {
            return List.of(
                    new MatchPair("Red / Zero-speed aspect failure", "लाल सिग्नल / शून्य वेग त्रुटी",
                            "Halt train before aspect & seek OCC authority", "सिग्नलपूर्वी गाडी थांबवून OCC परवानगी घ्यावी"),
                    new MatchPair("25 kV OHE neutral-section trip", "25 kV OHE विद्युत पुरवठा खंडित होणे",
                            "Check coasting state & verify VCB before reset", "कोस्टिंग तपासून VCB स्थितीची खात्री करावी"),
                    new MatchPair("Passenger emergency alarm in tunnel", "बोगद्यात प्रवासी आणीबाणी अलार्म",
                            "Clear tunnel safely to next station platform", "बोगद्यात न थांबता पुढील स्थानकावर थांबावे"),
                    new MatchPair("Platform screen door interlock fault", "प्लॅटफॉर्म दरवाजा इंटरलॉक बिघाड",
                            "Verify physical door closure before key bypass", "प्रत्यक्ष दरवाजा बंद खात्री करून की वापरावी")
            );
        }
        if (compCode.startsWith("FA") || compCode.equals("D19") || compCode.equals("D20") || compCode.equals("D21")) {
            return List.of(
                    new MatchPair("Capital expenditure proposal beyond threshold", "मर्यादेपेक्षा जास्त भांडवली खर्च प्रस्ताव",
                            "Obtain prior Finance concurrence & competent sanction", "अर्थ विभागाची पूर्वसहमती व सक्षम मंजुरी घ्यावी"),
                    new MatchPair("Vendor invoice lacking GRN/measurement sign-off", "GRN स्वाक्षरी नसलेले पुरवठादार देयक",
                            "Place on hold and return for stores/engineering verification", "स्टोअर्स पडताळणीसाठी देयक तात्पुरते रोखून ठेवावे"),
                    new MatchPair("TDS deduction mismatch under statutory section", "वैधानिक TDS कपातीतील तफावत",
                            "Reconcile challan rate & deduct correct statutory percentage", "अचूक वैधानिक दर तपासून दुरुस्त कपात करावी"),
                    new MatchPair("Unreconciled suspense ledger balance", "न जुळवलेली तात्पुरती खाते शिल्लक",
                            "Trace voucher trail & clear before quarterly close", "तिमाही अखेरीपूर्वी व्हाउचर तपासून खाते जुळवावे")
            );
        }
        if (compCode.startsWith("HRA") || compCode.equals("D22") || compCode.equals("D23") || compCode.equals("D24") || compCode.equals("D30")) {
            return List.of(
                    new MatchPair("RTI application requesting service records", "सेवा अभिलेख मागणारा RTI अर्ज",
                            "Route to CPIO for statutory 30-day disposal", "वैधानिक 30 दिवसांत उत्तर देण्यासाठी CPIO कडे पाठवावे"),
                    new MatchPair("Medical fitness renewal overdue for duty staff", "कर्तव्य कर्मचाऱ्याचे वैद्यकीय नूतनीकरण प्रलंबित",
                            "Schedule PME check before roster assignment", "ड्युटी नेमणुकीपूर्वी वैद्यकीय तपासणी निश्चित करावी"),
                    new MatchPair("Payroll allowance claim without attendance log", "उपस्थिती नोंदीशिवाय भत्ता दावा",
                            "Verify biometric/roster record prior to disbursement", "बायोमेट्रिक नोंदीची खात्री करूनच भत्ता मंजूर करावा"),
                    new MatchPair("Training nomination for recurring competency gap", "सातत्यपूर्ण कौशल्य त्रुटीसाठी प्रशिक्षण नामनिर्देशन",
                            "Map to CoE intervention with defined target date", "निश्चित अंतिम दिनांकासह CoE प्रशिक्षणास जोडावे")
            );
        }
        return List.of(
                new MatchPair("Missing audit/source verification evidence", compMr + ": पुराव्याची कमतरता",
                        "Collect documented source record prior to sign-off", "मंजुरीपूर्वी अधिकृत स्त्रोत पुरावा संकलित करावा"),
                new MatchPair("Unresolved compliance deviation in " + compName, compMr + ": नियम विचलन",
                        "Escalate to department HoD with corrective action note", "सुधारणा नोंदीसह विभाग प्रमुखांकडे पाठवावे"),
                new MatchPair("Outdated operational circular or SLA parameter", compMr + ": जुने परिपत्रक",
                        "Validate current approved version before execution", "कार्यवाहीपूर्वी अद्ययावत अधिकृत प्रत तपासावी"),
                new MatchPair("Concurrent role-conflict or approval overlap", compMr + ": मंजुरी अधिकार संदिग्धता",
                        "Enforce dual-control maker-checker separation", "निर्माता-तपासणीस वेगळेपणा काटेकोरपणे पाळावा")
        );
    }

    private List<NumericFact> extractNumericFacts(String sopContext, String compCode, String compName) {
        List<NumericFact> found = new ArrayList<>();
        if (sopContext != null && !sopContext.isBlank()) {
            for (String sentence : sopContext.split("[.\\n;]+")) {
                String clean = sentence.trim();
                if (clean.length() < 15) continue;
                Matcher m = NUMBER_UNIT_PATTERN.matcher(clean);
                while (m.find()) {
                    try {
                        double v = Double.parseDouble(m.group(1));
                        String unit = m.group(2) != null ? m.group(2).trim() : "";
                        if (!unit.isEmpty() || v > 1.0) {
                            double tol = Math.max(0.5, Math.round(v * 0.05 * 10.0) / 10.0);
                            found.add(new NumericFact(v, tol, unit, clean));
                            if (found.size() >= 4) return found;
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        if (isRailOperational(compCode, "")) {
            return List.of(new NumericFact(25.0, 2.0, "km/h",
                    "Standard restricted-manual ceiling speed before visual track clearance verification"));
        }
        if (compCode.equals("D19") || compCode.equals("D20") || compCode.equals("D21")) {
            return List.of(new NumericFact(18.0, 0.5, "%",
                    "Standard GST rate / statutory reconciliation benchmark for " + compName));
        }
        if (compCode.equals("D22") || compCode.equals("D23") || compCode.equals("D24") || compCode.equals("D30")) {
            return List.of(new NumericFact(30.0, 1.0, "days",
                    "Statutory RTI / administrative disposal timeline for " + compName));
        }
        return List.of(new NumericFact(70.0, 2.0, "%",
                "Minimum benchmark compliance threshold required for " + compName));
    }

    private String extractAcceptedTerms(String focus, String compCode, boolean railContext) {
        if (railContext) {
            return "OCC authorization, physical inspection, verification";
        }
        List<String> keywords = Arrays.stream(focus.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                .filter(w -> w.length() >= 5)
                .distinct()
                .limit(3)
                .toList();
        if (!keywords.isEmpty()) {
            return String.join(", ", keywords) + ", supervisory sign-off";
        }
        return compCode + " verification, supervisory sign-off";
    }

    private String extractFocusKeyword(String rfLower) {
        for (String token : rfLower.split("[^a-z0-9]+")) {
            if (token.length() >= 5 && !Set.of("change", "switch", "level", "easier", "harder", "make", "please", "multi", "single", "sequence", "numeric", "match").contains(token)) {
                return token;
            }
        }
        return "";
    }

    private List<String> previewQc(String competencyCode, String qt, String stemEn, String stemMr, String ratEn,
                                   String ratMr, String src, String rubEn, String rubMr, String note,
                                   Double ansNum, String accAns, List<PreviewOption> opts, List<String> allowedRefs) {
        String comp = (competencyCode != null && !competencyCode.isBlank()) ? competencyCode.trim() : "C01";
        Question tmp = new Question("PREVIEW", comp, stemEn, "SYS");
        tmp.setQtype(qt);
        tmp.setStemMr(stemMr);
        tmp.setRationaleEn(ratEn);
        tmp.setRationaleMr(ratMr);
        tmp.setRubricEn(rubEn);
        tmp.setRubricMr(rubMr);
        tmp.setNote(note);
        tmp.setAnswerNumeric(ansNum);
        tmp.setAcceptedAnswers(accAns);
        tmp.setSourceRef(src != null && !src.isBlank() ? src : "SOP");
        List<QuestionOption> optList = buildOptionEntities(tmp, opts);
        return validator.validate(tmp, optList, allowedRefs).stream()
                .map(QuestionQualityValidator.RuleViolation::toString)
                .toList();
    }

    private Question toValidationQuestion(PreviewDraft d, String compCode) {
        Question tmp = new Question("PREVIEW", compCode, d.stemEn(), "SYS");
        tmp.setQtype(d.qtype());
        tmp.setStemMr(d.stemMr());
        tmp.setRationaleEn(d.rationaleEn());
        tmp.setRationaleMr(d.rationaleMr());
        tmp.setRubricEn(d.rubricEn());
        tmp.setRubricMr(d.rubricMr());
        tmp.setNote(d.note());
        tmp.setAnswerNumeric(d.answerNumeric());
        tmp.setAcceptedAnswers(d.acceptedAnswers());
        tmp.setSourceRef(d.sourceRef());
        return tmp;
    }

    private List<QuestionOption> buildOptionEntities(Question q, List<PreviewOption> preOpts) {
        List<QuestionOption> entities = new ArrayList<>();
        if (preOpts == null) return entities;
        int ord = 1;
        for (PreviewOption po : preOpts) {
            QuestionOption qo = new QuestionOption(q.getId(), ord++, po.textEn(), po.textMr(), po.correct(), po.misconception());
            qo.setWeight(po.weight());
            qo.setSeqPosition(po.seqPosition());
            qo.setMatchEn(po.matchEn());
            qo.setMatchMr(po.matchMr());
            entities.add(qo);
        }
        return entities;
    }

    private int findNextCodeSequence(String compCode) {
        int max = 0;
        for (Question existing : questions.findByCompetencyCode(compCode)) {
            if (existing.getCode() == null) continue;
            Matcher m = CODE_SUFFIX_PATTERN.matcher(existing.getCode().trim());
            if (m.matches()) {
                try {
                    max = Math.max(max, Integer.parseInt(m.group(1)));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return max + 1;
    }

    private String findGoodExampleJson(String compCode) {
        // Never send sealed exam wording to an outside AI service: examples come from the practice pool only.
        List<Question> approved = questions.findByCompetencyCodeAndStatus(compCode, Question.APPROVED).stream()
                .filter(QuestionSeal::isPracticePool).toList();
        if (!approved.isEmpty()) {
            Question q = approved.get(0);
            List<QuestionOption> opts = options.findByQuestionIdOrderByOrdAsc(q.getId());
            StringBuilder sb = new StringBuilder("{\"qtype\":\"").append(q.getQtype())
                    .append("\",\"stem_en\":\"").append(shorten(q.getStemEn(), 180).replace("\"", "'"))
                    .append("\",\"source_ref\":\"").append(q.getSourceRef().replace("\"", "'")).append("\",\"options\":[");
            for (int i = 0; i < Math.min(4, opts.size()); i++) {
                if (i > 0) sb.append(",");
                sb.append("{\"text_en\":\"").append(shorten(opts.get(i).getTextEn(), 80).replace("\"", "'"))
                        .append("\",\"is_correct\":").append(opts.get(i).isCorrect()).append("}");
            }
            sb.append("]}");
            return sb.toString();
        }
        return "{\"qtype\":\"single\",\"stem_en\":\"While operating a service shift under degraded control, an operator detects an abnormal warning indicator. What is the first mandatory action?\",\"source_ref\":\"CoE SOP Guide v1.3\"}";
    }

    private String extractRelevantChunks(String fullContext, String compCode, String compName, String scenarioPrompt, int maxChars) {
        if (fullContext == null || fullContext.isBlank()) return "";
        if (fullContext.length() <= maxChars) return fullContext;

        Set<String> queryTerms = new HashSet<>();
        for (String src : List.of(compCode, compName != null ? compName : "", scenarioPrompt != null ? scenarioPrompt : "")) {
            for (String w : src.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
                if (w.length() >= 3) queryTerms.add(w);
            }
        }

        String[] paragraphs = fullContext.split("\\n{2,}|(?<=\\.)\\s+(?=[A-Z0-9])");
        List<Map.Entry<Integer, String>> scored = new ArrayList<>();
        for (int i = 0; i < paragraphs.length; i++) {
            String p = paragraphs[i].trim();
            if (p.length() < 20) continue;
            String low = p.toLowerCase(Locale.ROOT);
            int score = (i == 0) ? 10 : 0; // keep document header first
            for (String t : queryTerms) {
                if (low.contains(t)) score += 3;
            }
            scored.add(Map.entry(score, p));
        }
        scored.sort(Comparator.<Map.Entry<Integer, String>>comparingInt(Map.Entry::getKey).reversed());

        StringBuilder out = new StringBuilder();
        for (Map.Entry<Integer, String> e : scored) {
            if (out.length() + e.getValue().length() + 2 > maxChars) continue;
            if (out.length() > 0) out.append("\n\n");
            out.append(e.getValue());
        }
        return out.isEmpty() ? shortenRaw(fullContext, maxChars) : out.toString();
    }

    private List<String> collectAllowedSourceRefs(StudioRequest req) {
        Set<String> refs = new LinkedHashSet<>();
        if (req.sourceRef != null && !req.sourceRef.isBlank()) {
            refs.add(req.sourceRef.trim());
        }
        if (req.resourceId != null) {
            resources.findById(req.resourceId).ifPresent(res -> {
                if (res.getSourceRef() != null && !res.getSourceRef().isBlank()) refs.add(res.getSourceRef().trim());
                if (res.getTitle() != null && !res.getTitle().isBlank()) refs.add(res.getTitle().trim());
            });
        }
        return new ArrayList<>(refs);
    }

    private String assembleContext(StudioRequest req) {
        StringBuilder sb = new StringBuilder();
        if (req.resourceId != null) {
            resources.findById(req.resourceId).ifPresent(res -> {
                sb.append("Source Manual [").append(res.getTitle()).append("]:\n").append(res.getExtractedText());
                if ((req.sourceRef == null || req.sourceRef.isBlank()) && !res.getSourceRef().isBlank()) {
                    req.sourceRef = res.getSourceRef();
                }
            });
        }
        if (req.referenceText != null && !req.referenceText.isBlank()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(req.referenceText.trim());
        }
        if (sb.length() == 0 && req.scenarioPrompt != null && !req.scenarioPrompt.isBlank()) {
            sb.append(req.scenarioPrompt.trim());
        }
        return sb.toString();
    }

    private List<String> extractClauses(String text, String compName, String compDesc, String filterKeyword) {
        if (text != null && !text.isBlank()) {
            List<String> raw = Arrays.stream(text.split("[.;\\n]+"))
                    .map(String::trim)
                    .filter(s -> s.length() >= 14)
                    .toList();
            if (!raw.isEmpty()) {
                if (filterKeyword != null && !filterKeyword.isBlank()) {
                    List<String> matched = raw.stream()
                            .filter(s -> s.toLowerCase(Locale.ROOT).contains(filterKeyword))
                            .toList();
                    if (!matched.isEmpty()) return matched;
                }
                return raw;
            }
        }
        return List.of(
                "Verify primary control criteria and documented evidence for " + compName + " (" + compDesc + ") prior to operational sign-off",
                "Log exception parameters accurately and obtain supervisory verification under " + compName,
                "Validate compliance thresholds and escalation authority per departmental SOP before task closure",
                "Confirm physical/documentary readiness checklist before releasing workflow status"
        );
    }

    private String buildScenarioLeadEn(boolean railContext, String deptLoc, String compName, int level,
                                       String complexity, String cleanScenario, int idx) {
        if (!cleanScenario.isBlank()) {
            return "Scenario (" + shorten(cleanScenario, 120) + "): While handling " + deptLoc + " duties in "
                    + compName + " (" + complexity + "),";
        }
        if (railContext) {
            String[] vignettes = {
                "During peak headway rush hours in " + deptLoc + " (" + complexity + "), an operator handles a fault related to " + compName + ":",
                "During degraded working handover at " + deptLoc + " (" + complexity + "), staff encounter an abnormality under " + compName + ":",
                "At an interchange station in " + deptLoc + " (" + complexity + "), simultaneous alarms arise affecting " + compName + ":",
                "Prior to commercial service turnaround at " + deptLoc + " (" + complexity + "), pre-departure testing indicates an issue in " + compName + ":"
            };
            return vignettes[idx % vignettes.length];
        }
        String[] nonRail = {
            "While reviewing a time-sensitive case file in " + deptLoc + " (" + complexity + ") involving " + compName + ",",
            "During an internal audit and compliance review in " + deptLoc + " (" + complexity + ") covering " + compName + ",",
            "When handling a concurrent submission deadline in " + deptLoc + " (" + complexity + ") under " + compName + ",",
            "During quarterly governance verification in " + deptLoc + " (" + complexity + ") for " + compName + ","
        };
        return nonRail[idx % nonRail.length];
    }

    private String buildScenarioLeadMr(boolean railContext, String deptLoc, String compMr, int level, int idx) {
        if (railContext) {
            return deptLoc + " विभागात (पातळी " + level + ") " + compMr + " संबंधित तांत्रिक परिस्थिती उद्भवली असता:";
        }
        return deptLoc + " विभागात (पातळी " + level + ") " + compMr + " संबंधित नियम व तपासणी कार्यवाही दरम्यान:";
    }

    private boolean isRailOperational(String compCode, String dept) {
        if (compCode != null && RAIL_PREFIXES.contains(compCode.toUpperCase(Locale.ROOT))) {
            return true;
        }
        String d = dept != null ? dept.toLowerCase(Locale.ROOT) : "";
        return d.contains("operation") || d.contains("rolling") || d.contains("signal") || d.contains("traction") || d.contains("track");
    }

    private StudioRequest cloneWithCount(StudioRequest src, int count) {
        StudioRequest c = new StudioRequest();
        c.provider = src.provider;
        c.apiKey = src.apiKey;
        c.modelName = src.modelName;
        c.customEndpoint = src.customEndpoint;
        c.department = src.department;
        c.sectionKey = src.sectionKey;
        c.competencyCode = src.competencyCode;
        c.roleFamilies = src.roleFamilies;
        c.targetLevel = src.targetLevel;
        c.timeSeconds = src.timeSeconds;
        c.qtype = src.qtype;
        c.nItems = count;
        c.marks = src.marks;
        c.partialCredit = src.partialCredit;
        c.confusionLevel = src.confusionLevel;
        c.sourceRef = src.sourceRef;
        c.resourceId = src.resourceId;
        c.referenceText = src.referenceText;
        c.scenarioPrompt = src.scenarioPrompt;
        c.extraPrompt = src.extraPrompt;
        c.refinementFeedback = src.refinementFeedback;
        c.includeWeaknessLoop = src.includeWeaknessLoop;
        c.saveAsDraft = src.saveAsDraft;
        c.authorEmpId = src.authorEmpId;
        c.misconceptions = src.misconceptions;
        c.subCompetencyCode = src.subCompetencyCode;
        c.aiTime = src.aiTime;
        c.pool = src.pool;
        c.topicId = src.topicId;
        c.subTopicId = src.subTopicId;
        c.reviewerFeedback = src.reviewerFeedback;
        c.highDodTask = src.highDodTask;
        c.useMix = src.useMix;
        c.mixEasy = src.mixEasy;
        c.mixMedium = src.mixMedium;
        c.mixHard = src.mixHard;
        c.maxLevel = src.maxLevel;
        return c;
    }

    private int calibrateTimeForType(String qtype, StudioRequest req) {
        if (req.timeSeconds >= 20 && req.timeSeconds <= 600 && req.timeSeconds != 90) {
            return req.timeSeconds;
        }
        return switch (qtype == null ? "single" : qtype.toLowerCase(Locale.ROOT)) {
            case "truefalse", "fill_blank" -> 45;
            case "single", "multi", "match" -> 60;
            case "sjt", "sequence" -> 90;
            case "numeric" -> 120;
            case "short_text", "audio_response" -> 180;
            default -> 90;
        };
    }

    /** Most questions one batch may ask for (the programmer types the number). */
    public static final int MAX_BATCH = 100;

    /**
     * Splits n questions into [easy, medium, hard] by percentages using largest remainders; a tie goes to the
     * harder band. 5 questions at 20/50/30 gives 1 easy, 2 medium, 2 hard.
     */
    public static int[] mixCounts(int n, int easyPct, int mediumPct, int hardPct) {
        int e = Math.max(0, easyPct), m = Math.max(0, mediumPct), h = Math.max(0, hardPct);
        int total = e + m + h;
        if (n <= 0) return new int[]{0, 0, 0};
        if (total <= 0) return new int[]{0, n, 0};
        double[] exact = {n * e / (double) total, n * m / (double) total, n * h / (double) total};
        int[] out = {(int) Math.floor(exact[0]), (int) Math.floor(exact[1]), (int) Math.floor(exact[2])};
        int left = n - out[0] - out[1] - out[2];
        while (left > 0) {
            int best = -1;
            double bestRem = -1;
            for (int i = 2; i >= 0; i--) {           // hard first on ties
                double rem = exact[i] - out[i];
                if (rem > bestRem + 1e-9) { bestRem = rem; best = i; }
            }
            out[best]++;
            exact[best] = out[best];                  // each band gets at most one extra
            left--;
        }
        return out;
    }

    /** Generates count drafts, split into easy / medium / hard groups when the mix is on. */
    private List<PreviewDraft> synthesizeWithMix(StudioRequest req, String ctx, String weaknessCtx,
                                                 int count, List<String> logs) throws Exception {
        if (!req.useMix) {
            return synthesizeOnce(req, ctx, weaknessCtx, count, logs);
        }
        int[] split = mixCounts(count, req.mixEasy, req.mixMedium, req.mixHard);
        int cap = Math.max(1, Math.min(5, req.maxLevel));
        int[] levels = {Math.min(2, cap), Math.min(3, cap), Math.min(Math.max(4, req.targetLevel), cap)};
        String[] names = {"easy", "medium", "hard"};
        logs.add("Difficulty mix: " + split[0] + " easy, " + split[1] + " medium, " + split[2] + " hard.");
        List<PreviewDraft> all = new ArrayList<>();
        for (int i = 2; i >= 0; i--) {               // hard first: the costliest group fails early if the provider is down
            if (split[i] == 0) continue;
            StudioRequest part = cloneWithCount(req, split[i]);
            part.targetLevel = levels[i];
            if (part.targetLevel < 4) part.highDodTask = "";
            if (levels[i] < new int[]{2, 3, 4}[i]) {
                logs.add("The " + names[i] + " group uses DoD " + levels[i] + ", the highest allowed for this topic.");
            }
            all.addAll(synthesizeOnce(part, ctx, weaknessCtx, split[i], logs));
        }
        return all;
    }

    private List<PreviewDraft> synthesizeOnce(StudioRequest req, String ctx, String weaknessCtx,
                                              int count, List<String> logs) throws Exception {
        if (!"builtin".equalsIgnoreCase(req.provider)) {
            return synthesizeViaExternalLlm(req, ctx, weaknessCtx, count, logs);
        }
        return synthesizeViaAdaptiveEngine(req, ctx, weaknessCtx, count);
    }

    private String bandForLevel(int level) {
        if (level <= 2) return "easy";
        if (level == 3) return "medium";
        return "hard";
    }

    private String levelLabel(int level) {
        return switch (level) {
            case 1 -> "Aware";
            case 2 -> "Basic";
            case 3 -> "Competent";
            case 4 -> "Advanced";
            default -> "Expert";
        };
    }

    private String bloomForLevel(int level) {
        if (level <= 1) return "Remember";
        if (level == 2) return "Understand";
        if (level == 3) return "Apply";
        return "Analyse";
    }

    private String complexityForLevel(int level) {
        return switch (level) {
            case 1 -> "One clear fact, normal working";
            case 2 -> "Routine task, one condition";
            case 3 -> "Normal plus one abnormal condition";
            case 4 -> "2-3 interacting conditions, time pressure";
            default -> "Several conditions, incomplete information, competing priorities";
        };
    }

    private String effectiveSource(StudioRequest req) {
        return (req.sourceRef != null && !req.sourceRef.isBlank()) ? req.sourceRef.trim() : "Maha Metro CoE SOP Reference";
    }

    private String resolveAnswerType(String qtype) {
        return "multi".equalsIgnoreCase(qtype) ? "Multiple" : "Single";
    }

    private String sanitizeMarathi(String text) {
        if (text == null) return "";
        return text.replace("**", "")
                .replace("मुलांनो,", "")
                .replace("मुलांनो", "")
                .replace("पायरी", "टप्पा")
                .replace("छेदनबिंदू", "छेदबिंदू")
                .trim();
    }

    private static String textField(JsonNode node, String snake, String camel, String fallback) {
        if (node.has(snake) && !node.path(snake).isNull()) return node.path(snake).asString(fallback);
        if (camel != null && !camel.isEmpty() && node.has(camel) && !node.path(camel).isNull()) return node.path(camel).asString(fallback);
        return fallback;
    }

    private static Double nullableDouble(JsonNode node, String snake, String camel) {
        if (node.has(snake) && !node.path(snake).isNull() && !node.path(snake).asString("").isBlank()) return node.path(snake).asDouble();
        if (camel != null && node.has(camel) && !node.path(camel).isNull() && !node.path(camel).asString("").isBlank()) return node.path(camel).asDouble();
        return null;
    }

    private static Integer nullableInt(JsonNode node, String snake, String camel) {
        if (node.has(snake) && !node.path(snake).isNull() && !node.path(snake).asString("").isBlank()) return node.path(snake).asInt();
        if (camel != null && node.has(camel) && !node.path(camel).isNull() && !node.path(camel).asString("").isBlank()) return node.path(camel).asInt();
        return null;
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static double tokenJaccardSimilarity(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) return 1.0;
        Set<String> sa = Arrays.stream(a.toLowerCase(Locale.ROOT).split("\\W+")).filter(w -> w.length() >= 3).collect(Collectors.toSet());
        Set<String> sb = Arrays.stream(b.toLowerCase(Locale.ROOT).split("\\W+")).filter(w -> w.length() >= 3).collect(Collectors.toSet());
        if (sa.isEmpty() || sb.isEmpty()) return 1.0;
        long inter = sa.stream().filter(sb::contains).count();
        long union = new HashSet<>(sa) {{ addAll(sb); }}.size();
        return union == 0 ? 1.0 : (double) inter / union;
    }

    private String shortenRaw(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private String shorten(String s, int max) {
        if (s == null) return "";
        String clean = s.replaceAll("\\s+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max - 3) + "...";
    }

    private String inferTopic(String compCode) {
        if (compCode == null) return "train_ops";
        String up = compCode.toUpperCase(Locale.ROOT);
        if (up.startsWith("B")) return "workplace_ethics";
        if (up.equals("C01") || up.equals("C02")) return "safety_fire";
        if (up.equals("D01") || up.equals("D02")) return "station_control";
        if (up.contains("SIG") || up.contains("TEL") || up.equals("D05") || up.equals("D06") || up.equals("D09")) return "signaling_telecom";
        if (up.contains("RS") || up.contains("TR") || up.equals("D03") || up.equals("D04") || up.equals("D11")) return "rolling_stock";
        return "train_ops";
    }

    private record StepPair(String en, String mr) {}
    private record MatchPair(String leftEn, String leftMr, String rightEn, String rightMr) {}
    private record NumericFact(double value, double tolerance, String unit, String context) {}
}
