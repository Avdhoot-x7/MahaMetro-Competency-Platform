package in.mahametro.competency.delivery;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.framework.RoleProfile;
import in.mahametro.competency.framework.RoleProfileRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.questions.QuestionSeal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Practice drills grouped by competency: one row per competency, with a drill for each difficulty level
 * that has practice questions. Competencies the person's role requires come first.
 * Drill keys look like "comp:D07" (all levels) or "comp:D07:3" (DoD 3 only).
 */
@Service
public class PracticeCatalogService {

    public record Drill(String key, String label, long questions) {}

    /**
     * One competency on the practice list. currentLevel is the level from official tests (null = not tested yet);
     * bestPct is the best practice score so far (null = never practised).
     */
    public record Row(String competencyCode, String name, Integer requiredLevel, boolean forMyRole, List<Drill> drills,
                      Integer currentLevel, Double bestPct) {
        public long total() { return drills.isEmpty() ? 0 : drills.get(0).questions(); }

        /** Practised with 60% or more: shows a green tick. */
        public boolean practised() { return bestPct != null && bestPct >= 60.0; }

        /** met / below / untested - colours the row. */
        public String state() {
            if (currentLevel == null || requiredLevel == null) return "untested";
            return currentLevel >= requiredLevel ? "met" : "below";
        }

        public String note() {
            if (requiredLevel == null) return currentLevel == null ? "Optional practice" : "Your level " + currentLevel;
            if (currentLevel == null) return "Not tested yet - practise before your test";
            int gap = requiredLevel - currentLevel;
            if (gap <= 0) return "Meets the required level - keep it sharp";
            return gap == 1 ? "1 level below required - practise this" : gap + " levels below required - practise this first";
        }
    }

    private final QuestionRepository questions;
    private final CompetencyRepository competencies;
    private final RoleProfileRepository roleProfiles;

    private in.mahametro.competency.scoring.ProfileService profileService;
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    public PracticeCatalogService(QuestionRepository questions, CompetencyRepository competencies,
                                  RoleProfileRepository roleProfiles) {
        this.questions = questions;
        this.competencies = competencies;
        this.roleProfiles = roleProfiles;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setProgressSources(in.mahametro.competency.scoring.ProfileService profileService,
                                   org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.profileService = profileService;
        this.jdbc = jdbc;
    }

    /** Saves practice scores per competency: keeps the best and the latest. Never throws. */
    public void recordScores(Long employeeId, Map<String, double[]> correctAndTotalByComp) {
        if (jdbc == null || employeeId == null || correctAndTotalByComp == null) return;
        correctAndTotalByComp.forEach((code, ct) -> {
            if (code == null || code.isBlank() || ct[1] <= 0) return;
            double pct = Math.round(ct[0] * 1000.0 / ct[1]) / 10.0;
            try {
                int n = jdbc.update("UPDATE practice_score SET best_pct = GREATEST(best_pct, ?), last_pct = ?, attempts = attempts + 1, "
                        + "updated_at = CURRENT_TIMESTAMP WHERE employee_id = ? AND competency_code = ?", pct, pct, employeeId, code);
                if (n == 0) {
                    jdbc.update("INSERT INTO practice_score (employee_id, competency_code, best_pct, last_pct, attempts, updated_at) "
                            + "VALUES (?, ?, ?, ?, 1, CURRENT_TIMESTAMP)", employeeId, code, pct, pct);
                }
            } catch (Exception ignored) {
                // a missing score row must never break the practice result page
            }
            try {
                // also counts towards the topic's training score on the IDP page
                jdbc.update("INSERT INTO training_event (employee_id, competency_code, source, ref_id, pct, created_at) VALUES (?, ?, 'practice', NULL, ?, CURRENT_TIMESTAMP)",
                        employeeId, code, pct);
            } catch (Exception ignored) {
                // table missing on an old database
            }
        });
    }

    private Map<String, Double> bestScores(Long employeeId) {
        Map<String, Double> out = new HashMap<>();
        if (jdbc == null || employeeId == null) return out;
        try {
            jdbc.query("SELECT competency_code, best_pct FROM practice_score WHERE employee_id = ?",
                    rs -> { out.put(rs.getString(1), rs.getDouble(2)); }, employeeId);
        } catch (Exception ignored) {
            // table may not exist yet on an old database
        }
        return out;
    }

    private Map<String, Integer> currentLevels(Employee me) {
        Map<String, Integer> out = new HashMap<>();
        if (profileService == null || me == null) return out;
        try {
            for (in.mahametro.competency.scoring.ProfileRow r : profileService.build(me).getRows()) {
                if (r.isAssessed()) out.put(r.getCode(), r.getLevel());
            }
        } catch (Exception ignored) {
            // levels are a hint on the practice list only
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<Row> rows(Employee me) {
        Map<String, TreeMap<Integer, Long>> counts = new HashMap<>();
        for (Question q : questions.findByStatus(Question.APPROVED)) {
            if (q.getCompetencyCode() == null || !QuestionSeal.isPracticePool(q)) continue;
            int dod = q.getDod() != null ? q.getDod() : (q.getTargetLevel() > 0 ? q.getTargetLevel() : 0);
            counts.computeIfAbsent(q.getCompetencyCode(), k -> new TreeMap<>()).merge(dod, 1L, Long::sum);
        }
        Map<String, Integer> required = new HashMap<>();
        if (me != null && me.getRoleFamilyCode() != null) {
            for (RoleProfile rp : roleProfiles.findByRoleFamilyCode(me.getRoleFamilyCode())) {
                required.put(rp.getCompetencyCode(), rp.getBaseLevel());
            }
        }
        Map<String, String> names = new HashMap<>();
        for (Competency c : competencies.findAll()) names.put(c.getCode(), c.getNameEn());
        Map<String, Integer> levels = currentLevels(me);
        Map<String, Double> best = bestScores(me == null ? null : me.getId());

        List<Row> rows = new ArrayList<>();
        counts.forEach((code, byLevel) -> {
            long total = byLevel.values().stream().mapToLong(Long::longValue).sum();
            List<Drill> drills = new ArrayList<>();
            drills.add(new Drill("comp:" + code, "All levels", total));
            drills.add(new Drill("comp:" + code + ":quick", "Quick 10", Math.min(10, total)));
            byLevel.forEach((lvl, n) -> {
                if (lvl > 0) drills.add(new Drill("comp:" + code + ":" + lvl, "Level " + lvl, n));
            });
            rows.add(new Row(code, names.getOrDefault(code, code), required.get(code), required.containsKey(code), drills,
                    levels.get(code), best.get(code)));
        });
        rows.sort(Comparator.comparing(Row::forMyRole).reversed()
                .thenComparing(r -> "below".equals(r.state()) ? 0 : ("untested".equals(r.state()) ? 1 : 2))
                .thenComparing(Row::name, String.CASE_INSENSITIVE_ORDER));
        return rows;
    }

    /** Questions for a drill key, practice pool only. Returns null if the key is not a competency drill. */
    @Transactional(readOnly = true)
    public List<Question> questionsFor(String key) {
        if (key == null || !key.startsWith("comp:")) return null;
        String[] parts = key.split(":");
        if (parts.length < 2) return List.of();
        String code = parts[1];
        String mode = parts.length > 2 ? parts[2] : "";
        List<Question> list = new ArrayList<>(questions.findByCompetencyCodeAndStatus(code, Question.APPROVED).stream()
                .filter(QuestionSeal::isPracticePool).toList());
        if (!mode.isEmpty() && !"quick".equals(mode)) {
            try {
                int lvl = Integer.parseInt(mode);
                list.removeIf(q -> {
                    int d = q.getDod() != null ? q.getDod() : q.getTargetLevel();
                    return d != lvl;
                });
            } catch (NumberFormatException ignored) {
                return List.of();
            }
        }
        java.util.Collections.shuffle(list);
        if ("quick".equals(mode) && list.size() > 10) list = new ArrayList<>(list.subList(0, 10));
        return list;
    }

    /** Title for a drill key, e.g. "Rolling Stock Systems · Level 3". */
    public String titleFor(String key) {
        String[] parts = key.split(":");
        String name = parts.length > 1 ? competencies.findById(parts[1]).map(Competency::getNameEn).orElse(parts[1]) : "Practice";
        String mode = parts.length > 2 ? parts[2] : "";
        return name + ("quick".equals(mode) ? " · Quick 10" : (mode.isEmpty() ? "" : " · Level " + mode));
    }
}
