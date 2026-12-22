package in.mahametro.competency.scoring;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.Grade;
import in.mahametro.competency.employees.GradeRepository;
import in.mahametro.competency.employees.RoleFamily;
import in.mahametro.competency.employees.RoleFamilyRepository;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.framework.CutScore;
import in.mahametro.competency.framework.CutScoreRepository;
import in.mahametro.competency.framework.LevelRules;
import in.mahametro.competency.framework.RoleProfile;
import in.mahametro.competency.framework.RoleProfileRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds competency profiles: required level from the job, composite score from the measurements,
 * level from the cut scores, gap and readiness. Ported from the Python pilot.
 */
@Service
public class ProfileService {


    private static final List<String> CYCLE_ORDER = List.of("T0", "T1", "T2", "T3", "EVENT");
    private static final List<String> CATEGORY_ORDER =
            List.of(Competency.CORE, Competency.BEHAVIOURAL, Competency.DOMAIN);

    private final CompetencyRepository competencies;
    private final GradeRepository grades;
    private final RoleFamilyRepository roleFamilies;
    private final RoleProfileRepository roleProfiles;
    private final CutScoreRepository cutScores;
    private final CompetencyScoreRepository scores;

    public ProfileService(CompetencyRepository competencies, GradeRepository grades,
            RoleFamilyRepository roleFamilies, RoleProfileRepository roleProfiles, CutScoreRepository cutScores,
            CompetencyScoreRepository scores) {
        this.competencies = competencies;
        this.grades = grades;
        this.roleFamilies = roleFamilies;
        this.roleProfiles = roleProfiles;
        this.cutScores = cutScores;
        this.scores = scores;
    }

    @Transactional(readOnly = true)
    public Profile build(Employee employee) {
        return buildAll(List.of(employee)).get(employee.getId());
    }

    /** Profiles for many employees with the framework loaded once. Key is the employee's database id. */
    @Transactional(readOnly = true)
    public Map<Long, Profile> buildAll(List<Employee> employees) {
        Map<Long, Profile> result = new HashMap<>();
        if (employees.isEmpty()) {
            return result;
        }
        Map<String, Competency> competencyByCode = new HashMap<>();
        for (Competency c : competencies.findAll()) {
            competencyByCode.put(c.getCode(), c);
        }
        Map<String, Grade> gradeByCode = new HashMap<>();
        for (Grade g : grades.findAll()) {
            gradeByCode.put(g.getCode(), g);
        }
        Map<String, String> groupByFamily = new HashMap<>();
        for (RoleFamily f : roleFamilies.findAll()) {
            groupByFamily.put(f.getCode(), f.getJobGroup());
        }
        List<CutScore> cuts = cutScores.findAllByOrderByLevelNoAsc();
        Map<String, List<RoleProfile>> profileByFamily = new HashMap<>();

        // employee id -> competency -> cycle -> method -> score (a later record replaces an earlier one)
        Map<Long, Map<String, Map<String, Map<String, Double>>>> measured = new HashMap<>();
        List<Long> ids = new ArrayList<>();
        for (Employee e : employees) {
            ids.add(e.getId());
        }
        for (CompetencyScore s : scores.findByEmployeeIdInOrderByIdAsc(ids)) {
            // Not counted yet: test results while the test window is open, practical ratings awaiting HoD approval.
            if (CompetencyScore.MOD_PENDING.equalsIgnoreCase(s.getModerationStatus())) {
                continue;
            }
            measured.computeIfAbsent(s.getEmployeeId(), k -> new HashMap<>())
                    .computeIfAbsent(s.getCompetencyCode(), k -> new HashMap<>())
                    .computeIfAbsent(s.getCycle(), k -> new HashMap<>())
                    .put(s.getMethod(), s.getScore().doubleValue());
        }

        for (Employee e : employees) {
            List<ProfileRow> rows = new ArrayList<>();
            String family = e.getRoleFamilyCode();
            if (family != null) {
                List<RoleProfile> needs = profileByFamily.computeIfAbsent(family, roleProfiles::findByRoleFamilyCode);
                Grade grade = e.getGradeCode() == null ? null : gradeByCode.get(e.getGradeCode());
                Map<String, Map<String, Map<String, Double>>> mine = measured.getOrDefault(e.getId(), Map.of());
                for (RoleProfile need : needs) {
                    Competency c = competencyByCode.get(need.getCompetencyCode());
                    if (c == null || need.getBaseLevel() <= 0) {
                        continue;
                    }
                    int required = LevelRules.requiredLevel(need.getBaseLevel(), grade, c.getCategory());
                    Double score = latestComposite(mine.get(c.getCode()), e.effectiveExternalRating());
                    rows.add(new ProfileRow(c.getCode(), c.getNameEn(), c.getCategory(), c.isSafetyCritical(),
                            required, score, LevelRules.levelFor(score, cuts)));
                }
                rows.sort(Comparator.comparingInt((ProfileRow r) -> CATEGORY_ORDER.indexOf(r.getCategory()))
                        .thenComparing(ProfileRow::getCode));
            }
            result.put(e.getId(), new Profile(rows));
        }
        return result;
    }

    /** Composite score of the most recent cycle that has any measurement, or null if there is none. */
    private static Double latestComposite(Map<String, Map<String, Double>> byCycle, double externalRating) {
        if (byCycle == null || byCycle.isEmpty()) {
            return null;
        }
        String latest = null;
        for (String cycle : byCycle.keySet()) {
            if (latest == null || CYCLE_ORDER.indexOf(cycle) > CYCLE_ORDER.indexOf(latest)) {
                latest = cycle;
            }
        }
        return composite(byCycle.get(latest), externalRating);
    }

    /** Share of the test mark, the supervisor's practical rating and the outside-platform practical rating. */
    static final double TEST_SHARE = 0.60;
    static final double SUPERVISOR_SHARE = 0.20;
    static final double OUTSIDE_SHARE = 0.20;

    /**
     * Competency score (internal rule, shown only to supervisors as a note on the rating page):
     * test mark x 60% + supervisor practical rating x 20% + outside-platform practical rating x 20%.
     * <ul>
     *   <li>Test mark: the average of the test methods measured (knowledge, situational judgement, ...).</li>
     *   <li>Supervisor rating: the practical score; a shift rating (L1-L5 midpoint) is averaged in when both exist.</li>
     *   <li>Outside rating: the person's stored value, or full marks until it arrives.</li>
     *   <li>No test: no score (a rating alone never makes a score).</li>
     *   <li>Tested but not rated yet: the score is the test mark; the practical part joins once the supervisor rates.</li>
     * </ul>
     */
    static Double composite(Map<String, Double> byMethod, double externalRating) {
        if (byMethod == null || byMethod.isEmpty()) {
            return null;
        }
        double testSum = 0;
        int testCount = 0;
        Double practical = null;
        Double rating = null;
        for (Map.Entry<String, Double> e : byMethod.entrySet()) {
            if (e.getValue() == null) continue;
            String m = e.getKey() == null ? "" : e.getKey().toLowerCase(java.util.Locale.ROOT);
            if ("practical".equals(m)) practical = e.getValue();
            else if ("rating".equals(m)) rating = e.getValue();
            else { testSum += e.getValue(); testCount++; }
        }
        if (testCount == 0) {
            return null;
        }
        double test = testSum / testCount;
        Double supervisor;
        if (practical != null && rating != null) {
            supervisor = (practical + rating) / 2.0;
        } else {
            supervisor = practical != null ? practical : rating;
        }
        if (supervisor == null) {
            return Math.round(10.0 * test) / 10.0;
        }
        double ext = Math.max(0, Math.min(100, externalRating));
        double total = test * TEST_SHARE + supervisor * SUPERVISOR_SHARE + ext * OUTSIDE_SHARE;
        return Math.round(10.0 * total) / 10.0;
    }

    public int scoreToLevel(double score) {
        return LevelRules.levelFor(score, cutScores.findAllByOrderByLevelNoAsc());
    }

    public static int ratingLevelToMidpoint(int ratingLevel) {
        return switch (Math.max(1, Math.min(5, ratingLevel))) {
            case 1 -> 25;
            case 2 -> 47;
            case 3 -> 62;
            case 4 -> 77;
            default -> 92;
        };
    }

    public static int scoreToNearestRatingLevel(double score) {
        if (score < 40.0) return 1;
        if (score < 55.0) return 2;
        if (score < 70.0) return 3;
        if (score < 85.0) return 4;
        return 5;
    }
}
