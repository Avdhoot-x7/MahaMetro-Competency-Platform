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

    public record Row(String competencyCode, String name, Integer requiredLevel, boolean forMyRole, List<Drill> drills) {
        public long total() { return drills.isEmpty() ? 0 : drills.get(0).questions(); }
    }

    private final QuestionRepository questions;
    private final CompetencyRepository competencies;
    private final RoleProfileRepository roleProfiles;

    public PracticeCatalogService(QuestionRepository questions, CompetencyRepository competencies,
                                  RoleProfileRepository roleProfiles) {
        this.questions = questions;
        this.competencies = competencies;
        this.roleProfiles = roleProfiles;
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

        List<Row> rows = new ArrayList<>();
        counts.forEach((code, byLevel) -> {
            long total = byLevel.values().stream().mapToLong(Long::longValue).sum();
            List<Drill> drills = new ArrayList<>();
            drills.add(new Drill("comp:" + code, "All levels", total));
            drills.add(new Drill("comp:" + code + ":quick", "Quick 10", Math.min(10, total)));
            byLevel.forEach((lvl, n) -> {
                if (lvl > 0) drills.add(new Drill("comp:" + code + ":" + lvl, "Level " + lvl, n));
            });
            rows.add(new Row(code, names.getOrDefault(code, code), required.get(code), required.containsKey(code), drills));
        });
        rows.sort(Comparator.comparing(Row::forMyRole).reversed()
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
