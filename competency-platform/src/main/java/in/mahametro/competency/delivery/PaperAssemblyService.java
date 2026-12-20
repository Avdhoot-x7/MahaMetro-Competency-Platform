package in.mahametro.competency.delivery;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.employees.Grade;
import in.mahametro.competency.employees.GradeRepository;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.framework.LevelRules;
import in.mahametro.competency.framework.RoleProfile;
import in.mahametro.competency.framework.RoleProfileRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionSeal;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.BlueprintRule;
import in.mahametro.competency.tests.BlueprintRuleRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Builds a deterministic test paper for a candidate according to Spec §6 Blueprint Rules:
 * - Only approved items matching pool (exam/both vs practice/both) & role_families
 * - Centers difficulty around required_level (required-1, required, required+1)
 * - Enforces >=4 items for safety-critical competencies when available
 * - Excludes items seen by the candidate in previous cycles (T1-T3), prefers lowest exposure_count
 * - Targets ~30% easy / 50% medium / 20% hard and >=60% Apply/Analyse, <=15% Remember
 * - Groups passage_id items sequentially by passage_order and deduplicates non-blank topicNo variations
 */
@Service
public class PaperAssemblyService {

    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final RoleProfileRepository roleProfiles;
    private final BlueprintRuleRepository blueprintRules;
    private AttemptRepository attemptRepository;
    private AttemptItemRepository attemptItemRepository;
    private GradeRepository gradeRepository;
    private CompetencyRepository competencyRepository;
    private EmployeeRepository employeeRepository;

    public PaperAssemblyService(QuestionRepository questions, QuestionOptionRepository options,
            RoleProfileRepository roleProfiles, BlueprintRuleRepository blueprintRules) {
        this.questions = questions;
        this.options = options;
        this.roleProfiles = roleProfiles;
        this.blueprintRules = blueprintRules;
    }

    @Autowired(required = false)
    public void setExtendedDependencies(AttemptRepository attemptRepository,
                                        AttemptItemRepository attemptItemRepository,
                                        GradeRepository gradeRepository,
                                        CompetencyRepository competencyRepository,
                                        EmployeeRepository employeeRepository) {
        this.attemptRepository = attemptRepository;
        this.attemptItemRepository = attemptItemRepository;
        this.gradeRepository = gradeRepository;
        this.competencyRepository = competencyRepository;
        this.employeeRepository = employeeRepository;
    }

    private in.mahametro.competency.tests.TestPaperService paperService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPaperService(in.mahametro.competency.tests.TestPaperService paperService) {
        this.paperService = paperService;
    }

    public List<AttemptItem> assemble(AssessmentTest test, Employee employee, Long attemptId, long seed) {
        Random rng = new Random(seed);
        // Official papers are always randomised (variant choice, question order, option order),
        // whatever the test's shuffle settings say. Practice papers follow the settings.
        boolean official = !test.isPractice();
        boolean shuffleQuestions = official || test.isShuffleQuestions();
        boolean shuffleOptions = official || test.isShuffleOptions();

        // A test with a fixed paper (new test set-up) always uses exactly those questions, in a shuffled order.
        if (paperService != null && test.getId() != null && test.isPaperFrozen()) {
            List<Long> ids = paperService.paperQuestionIds(test.getId());
            Map<Long, Question> byId = new HashMap<>();
            questions.findAllById(ids).forEach(q -> byId.put(q.getId(), q));
            List<Question> fixed = new ArrayList<>();
            for (Long qid : ids) {
                Question q = byId.get(qid);
                if (q != null && Question.APPROVED.equalsIgnoreCase(q.getStatus())) fixed.add(q);
            }
            if (shuffleQuestions) java.util.Collections.shuffle(fixed, rng);
            return buildItems(fixed, employee, attemptId, shuffleOptions, rng);
        }

        Map<String, Integer> blueprintAllocations = new LinkedHashMap<>();
        Map<String, Integer> blueprintLevels = new HashMap<>();
        if (test.getBlueprintId() != null) {
            for (BlueprintRule rule : blueprintRules.findByBlueprintId(test.getBlueprintId())) {
                if (rule.getCompetencyCode() != null && !rule.getCompetencyCode().isBlank() && rule.getItemCount() > 0) {
                    blueprintAllocations.merge(rule.getCompetencyCode(), rule.getItemCount(), Integer::sum);
                    blueprintLevels.putIfAbsent(rule.getCompetencyCode(), rule.getTargetLevel());
                }
            }
        }

        Map<String, Competency> compMap = new HashMap<>();
        if (competencyRepository != null) {
            competencyRepository.findAll().forEach(c -> compMap.put(c.getCode(), c));
        }

        Grade empGrade = (gradeRepository != null && employee.getGradeCode() != null)
                ? gradeRepository.findById(employee.getGradeCode()).orElse(null) : null;

        Map<String, Integer> requiredLevels = new HashMap<>();
        List<String> targetCompetencies = new ArrayList<>();
        if (!blueprintAllocations.isEmpty()) {
            targetCompetencies.addAll(blueprintAllocations.keySet());
            requiredLevels.putAll(blueprintLevels);
        } else if (employee.getRoleFamilyCode() != null && !employee.getRoleFamilyCode().isBlank()) {
            for (RoleProfile rp : roleProfiles.findByRoleFamilyCode(employee.getRoleFamilyCode())) {
                if (rp.getBaseLevel() <= 0) continue;
                targetCompetencies.add(rp.getCompetencyCode());
                Competency comp = compMap.get(rp.getCompetencyCode());
                int req = comp != null
                        ? LevelRules.requiredLevel(rp.getBaseLevel(), empGrade, comp.getCategory())
                        : Math.max(1, Math.min(5, rp.getBaseLevel()));
                requiredLevels.put(rp.getCompetencyCode(), req);
            }
        }

        if (targetCompetencies.isEmpty()) {
            for (Question q : questions.findByStatus(Question.APPROVED)) {
                if (matchesPool(q, test) && matchesRoleFamily(q, employee) && !targetCompetencies.contains(q.getCompetencyCode())) {
                    targetCompetencies.add(q.getCompetencyCode());
                }
            }
        }

        // Prior cycle unseen-item tracking for T1/T2/T3
        Set<Long> previouslySeenIds = collectPreviouslySeenQuestionIds(test, employee);

        long totalAssessees = employeeRepository != null
                ? Math.max(10L, employeeRepository.findByActiveTrueAndAssesseeTrue().size())
                : 100L;
        int exposureCap = (int) Math.max(3L, Math.floor(totalAssessees * 0.30));

        List<Question> chosenQuestions = new ArrayList<>();
        Set<Long> chosenIds = new HashSet<>();

        int easyCount = 0;
        int mediumCount = 0;
        int hardCount = 0;
        int applyAnalyseCount = 0;
        int rememberCount = 0;

        for (String compCode : targetCompetencies) {
            List<Question> approvedBank = questions.findByCompetencyCodeAndStatus(compCode, Question.APPROVED);
            if (approvedBank.isEmpty()) continue;

            List<Question> eligible = approvedBank.stream()
                    .filter(q -> matchesPool(q, test))
                    .filter(q -> matchesRoleFamily(q, employee))
                    .toList();
            if (eligible.isEmpty()) continue;

            // Prefer unseen items for T1/T2/T3; fall back only if zero unseen exist
            List<Question> unseen = eligible.stream()
                    .filter(q -> !previouslySeenIds.contains(q.getId()))
                    .toList();
            List<Question> bank = unseen.isEmpty() ? eligible : unseen;

            // Group by non-blank topicNo so distinct blank-topic items are NOT collapsed
            Map<String, List<Question>> byTopic = new LinkedHashMap<>();
            for (Question q : bank) {
                String topicKey = (q.getTopicNo() != null && !q.getTopicNo().isBlank())
                        ? q.getTopicNo().trim()
                        : ("__SINGLE_" + q.getId());
                byTopic.computeIfAbsent(topicKey, k -> new ArrayList<>()).add(q);
            }

            List<Question> topicRepresentatives = new ArrayList<>();
            for (List<Question> variations : byTopic.values()) {
                List<Question> pool = new ArrayList<>(variations);
                pool.sort(Comparator.comparingLong(Question::getId));
                if (pool.size() > 1 && shuffleQuestions) {
                    // Any variant still under the exposure cap may be drawn, with equal chance, so two
                    // neighbours rarely get the same wording. Only when every variant is over the cap do
                    // we fall back to drawing from all of them.
                    List<Question> underCap = pool.stream().filter(q -> q.getExposureCount() < exposureCap).toList();
                    List<Question> drawFrom = underCap.isEmpty() ? pool : underCap;
                    topicRepresentatives.add(drawFrom.get(rng.nextInt(drawFrom.size())));
                } else {
                    pool.sort(Comparator.comparingInt(Question::getExposureCount).thenComparingLong(Question::getId));
                    topicRepresentatives.add(pool.get(0));
                }
            }

            int reqLevel = requiredLevels.getOrDefault(compCode, 3);
            Competency comp = compMap.get(compCode);
            int baseDesired = blueprintAllocations.getOrDefault(compCode, Math.max(1, test.getItemsPerCompetency()));
            int desired = (!test.isPractice() && comp != null && comp.isSafetyCritical() && blueprintAllocations.isEmpty())
                    ? Math.max(baseDesired, 4)
                    : baseDesired;
            int targetTotalSoFar = Math.max(1, chosenQuestions.size() + desired);

            // Partition into requiredLevel (add extra here first), required+-1, and others
            List<Question> exactReq = new ArrayList<>();
            List<Question> adjReq = new ArrayList<>();
            List<Question> otherLvl = new ArrayList<>();
            for (Question q : topicRepresentatives) {
                int diff = Math.abs(q.getTargetLevel() - reqLevel);
                if (diff == 0) exactReq.add(q);
                else if (diff == 1) adjReq.add(q);
                else otherLvl.add(q);
            }

            Comparator<Question> mixAndExposure = buildMixComparator(
                    easyCount, mediumCount, hardCount, applyAnalyseCount, rememberCount, targetTotalSoFar, exposureCap, rng);
            exactReq.sort(mixAndExposure);
            adjReq.sort(mixAndExposure);
            otherLvl.sort(mixAndExposure);

            // Spec §6: 1 at required-1, 1 at required, 1 at required+1, extra at required first
            List<Question> orderedForComp = new ArrayList<>();
            Question minusOne = takeMatchingLevel(adjReq, Math.max(1, reqLevel - 1));
            Question atExact = exactReq.isEmpty() ? null : exactReq.remove(0);
            Question plusOne = takeMatchingLevel(adjReq, Math.min(5, reqLevel + 1));

            if (atExact != null) orderedForComp.add(atExact);
            if (minusOne != null) orderedForComp.add(minusOne);
            if (plusOne != null) orderedForComp.add(plusOne);
            orderedForComp.addAll(exactReq);
            orderedForComp.addAll(adjReq);
            orderedForComp.addAll(otherLvl);

            int perComp = Math.min(orderedForComp.size(), desired);
            for (int i = 0; i < perComp; i++) {
                Question picked = orderedForComp.get(i);
                if (chosenIds.add(picked.getId())) {
                    chosenQuestions.add(picked);
                    // Include linked passage siblings atomically if picked is part of a passage set
                    if (picked.getPassageId() != null && !picked.getPassageId().isBlank()) {
                        for (Question sibling : bank) {
                            if (picked.getPassageId().equals(sibling.getPassageId())
                                    && chosenIds.add(sibling.getId())) {
                                chosenQuestions.add(sibling);
                            }
                        }
                    }
                    String dbBand = picked.getDifficultyBand() != null ? picked.getDifficultyBand().toLowerCase(Locale.ROOT) : "medium";
                    if (dbBand.contains("easy")) easyCount++;
                    else if (dbBand.contains("hard")) hardCount++;
                    else mediumCount++;
                    String bl = picked.getBloom() != null ? picked.getBloom().toLowerCase(Locale.ROOT) : "";
                    if (bl.contains("apply") || bl.contains("analyse")) applyAnalyseCount++;
                    else if (bl.contains("remember")) rememberCount++;
                }
            }
        }

        // Strict fallback preserving pool, roleFamily, and unseen preference
        if (chosenQuestions.isEmpty()) {
            List<Question> fallback = new ArrayList<>(questions.findByStatus(Question.APPROVED).stream()
                    .filter(q -> matchesPool(q, test))
                    .filter(q -> matchesRoleFamily(q, employee))
                    .sorted(Comparator.comparingLong(Question::getId))
                    .toList());
            Collections.shuffle(fallback, rng);
            // Still never two variations of the same topic family in one paper.
            Set<String> usedFamilies = new HashSet<>();
            for (Question q : fallback) {
                String family = (q.getTopicNo() == null || q.getTopicNo().isBlank())
                        ? "__SINGLE_" + q.getId()
                        : q.getCompetencyCode() + "|" + q.getTopicNo().trim();
                if (usedFamilies.add(family)) {
                    chosenQuestions.add(q);
                }
            }
        }

        // Group passage sets contiguously before applying shuffle & maxItems cap
        chosenQuestions = groupAndOrderQuestions(chosenQuestions, shuffleQuestions, rng);
        if (chosenQuestions.size() > test.getMaxItems()) {
            chosenQuestions = new ArrayList<>(chosenQuestions.subList(0, test.getMaxItems()));
        }

        return buildItems(chosenQuestions, employee, attemptId, shuffleOptions, rng);
    }

    private List<AttemptItem> buildItems(List<Question> chosenQuestions, Employee employee, Long attemptId,
                                         boolean shuffleOptions, Random rng) {
        // SRS D1 / QB-05: each item is served as a fresh instance. Where the option pool is larger than what is
        // shown, the candidate gets a combination of options they have not had before for that item.
        Map<Long, Set<String>> servedCombos = collectServedCombos(employee, chosenQuestions);
        List<AttemptItem> items = new ArrayList<>();
        int position = 1;
        for (Question q : chosenQuestions) {
            List<QuestionOption> optList = options.findByQuestionIdOrderByOrdAsc(q.getId());
            List<Long> optIds = OptionDraw.draw(q.getQtype(), optList, shuffleOptions, rng,
                    servedCombos.getOrDefault(q.getId(), Set.of()));
            String shuffledIds = optIds.stream().map(String::valueOf).collect(Collectors.joining(","));

            BigDecimal itemMarks = q.getMarks() != null && q.getMarks().compareTo(BigDecimal.ZERO) > 0
                    ? q.getMarks() : BigDecimal.ONE;
            AttemptItem item = new AttemptItem(
                    attemptId,
                    q.getId(),
                    position++,
                    q.getCompetencyCode(),
                    q.getTopicNo(),
                    q.getQtype(),
                    itemMarks,
                    shuffledIds
            );
            items.add(item);
        }

        return items;
    }

    /** Option combinations this candidate was already served, per item (any earlier attempt, practice included). */
    private Map<Long, Set<String>> collectServedCombos(Employee employee, List<Question> chosen) {
        if (attemptRepository == null || attemptItemRepository == null || employee == null
                || employee.getId() == null || chosen.isEmpty()) {
            return Map.of();
        }
        List<Long> priorAttemptIds = attemptRepository.findByEmployeeIdOrderByStartedAtDesc(employee.getId()).stream()
                .map(Attempt::getId)
                .toList();
        if (priorAttemptIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> chosenIds = chosen.stream().map(Question::getId).collect(Collectors.toSet());
        Map<Long, Set<String>> out = new HashMap<>();
        for (AttemptItem prior : attemptItemRepository.findByAttemptIdIn(priorAttemptIds)) {
            if (prior.getQuestionId() != null && chosenIds.contains(prior.getQuestionId())
                    && prior.getShuffledOptionIds() != null && !prior.getShuffledOptionIds().isBlank()) {
                out.computeIfAbsent(prior.getQuestionId(), k -> new HashSet<>())
                        .add(OptionDraw.comboKey(prior.getShuffledOptionIds()));
            }
        }
        return out;
    }

    private Set<Long> collectPreviouslySeenQuestionIds(AssessmentTest test, Employee employee) {
        if (attemptRepository == null || attemptItemRepository == null || employee.getId() == null) {
            return Set.of();
        }
        String kind = test.getKind() != null ? test.getKind().toUpperCase(Locale.ROOT) : "T0";
        if (!Set.of("T1", "T2", "T3").contains(kind)) {
            return Set.of();
        }
        List<Long> priorAttemptIds = attemptRepository.findByEmployeeIdOrderByStartedAtDesc(employee.getId()).stream()
                .filter(a -> !AssessmentTest.KIND_PRACTICE.equalsIgnoreCase(a.getKind())
                        && !Attempt.STATUS_VOID.equalsIgnoreCase(a.getStatus()))
                .map(Attempt::getId)
                .toList();
        if (priorAttemptIds.isEmpty()) {
            return Set.of();
        }
        return attemptItemRepository.findByAttemptIdIn(priorAttemptIds).stream()
                .map(AttemptItem::getQuestionId)
                .collect(Collectors.toSet());
    }

    private boolean matchesPool(Question q, AssessmentTest test) {
        // Practice papers use only practice items; official papers use only exam items. Never mixed.
        return test.isPractice() ? QuestionSeal.isPracticePool(q) : QuestionSeal.isExamPool(q);
    }

    private boolean matchesRoleFamily(Question q, Employee employee) {
        String rf = q.getRoleFamilies() != null ? q.getRoleFamilies().trim() : "ALL";
        if (rf.isEmpty() || "ALL".equalsIgnoreCase(rf) || employee == null
                || employee.getRoleFamilyCode() == null || employee.getRoleFamilyCode().isBlank()) {
            return true;
        }
        String empRf = employee.getRoleFamilyCode().trim();
        return Arrays.stream(rf.split("[,;]"))
                .map(String::trim)
                .anyMatch(token -> "ALL".equalsIgnoreCase(token) || empRf.equalsIgnoreCase(token));
    }

    private Comparator<Question> buildMixComparator(int easyCount, int mediumCount, int hardCount,
                                                      int applyAnalyseCount, int rememberCount,
                                                      int projectedTotal, int exposureCap, Random rng) {
        return Comparator.comparingInt((Question q) -> q.getExposureCount() >= exposureCap ? 1 : 0)
                .thenComparingInt(q -> {
                    // Lower priority value = better fit for blueprint 30/50/20 + >=60% Apply/Analyse + <=15% Remember
                    int score = 0;
                    String band = q.getDifficultyBand() != null ? q.getDifficultyBand().toLowerCase(Locale.ROOT) : "medium";
                    double easyShare = (double) easyCount / projectedTotal;
                    double medShare = (double) mediumCount / projectedTotal;
                    double hardShare = (double) hardCount / projectedTotal;
                    if (band.contains("easy") && easyShare > 0.35) score += 2;
                    if (band.contains("medium") && medShare > 0.55) score += 2;
                    if (band.contains("hard") && hardShare > 0.25) score += 2;

                    String bl = q.getBloom() != null ? q.getBloom().toLowerCase(Locale.ROOT) : "";
                    double appShare = (double) applyAnalyseCount / projectedTotal;
                    double remShare = (double) rememberCount / projectedTotal;
                    if (bl.contains("remember") && remShare >= 0.15) score += 3;
                    if (appShare < 0.60 && (bl.contains("apply") || bl.contains("analyse"))) score -= 2;
                    return score;
                })
                .thenComparingInt(Question::getExposureCount)
                .thenComparingInt(q -> rng.nextInt(1000));
    }

    private Question takeMatchingLevel(List<Question> list, int level) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).getTargetLevel() == level) {
                return list.remove(i);
            }
        }
        return null;
    }

    private List<Question> groupAndOrderQuestions(List<Question> raw, boolean shuffle, Random rng) {
        List<List<Question>> blocks = new ArrayList<>();
        Map<String, List<Question>> passages = new LinkedHashMap<>();
        for (Question q : raw) {
            if (q.getPassageId() != null && !q.getPassageId().isBlank()) {
                passages.computeIfAbsent(q.getPassageId(), k -> {
                    List<Question> block = new ArrayList<>();
                    blocks.add(block);
                    return block;
                }).add(q);
            } else {
                blocks.add(new ArrayList<>(List.of(q)));
            }
        }
        for (List<Question> block : blocks) {
            if (block.size() > 1) {
                block.sort(Comparator.comparingInt(q -> q.getPassageOrder() != null ? q.getPassageOrder() : 0));
            }
        }
        if (shuffle) {
            Collections.shuffle(blocks, rng);
        }
        List<Question> flat = new ArrayList<>(raw.size());
        for (List<Question> b : blocks) {
            flat.addAll(b);
        }
        return flat;
    }
}
