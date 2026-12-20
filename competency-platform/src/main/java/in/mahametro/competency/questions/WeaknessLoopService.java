package in.mahametro.competency.questions;

import in.mahametro.competency.core.AuditService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closed-loop adaptive remediation engine that inspects real employee wrong-answer
 * telemetry (attempt_item + selected wrong options/misconceptions + competency_score gaps)
 * and synthesizes weakness directives to inject into AI question generation.
 */
@Service
public class WeaknessLoopService {

    public record WeaknessPattern(
            String sectionKey,
            String competencyCode,
            String department,
            long totalAttempts,
            long wrongAttempts,
            double errorRatePct,
            double avgTimeSeconds,
            List<String> recurringMisconceptions,
            List<String> failedQuestionPrompts,
            String promptDirective
    ) {}

    private final JdbcTemplate jdbc;
    private final QuestionOptionRepository options;
    private final WeaknessRemediationLogRepository logs;
    private final AuditService audit;

    public WeaknessLoopService(JdbcTemplate jdbc,
                               QuestionOptionRepository options,
                               WeaknessRemediationLogRepository logs,
                               AuditService audit) {
        this.jdbc = jdbc;
        this.options = options;
        this.logs = logs;
        this.audit = audit;
    }

    /**
     * Computes live error patterns per (section/topic, competency, department) from
     * real attempt_item wrong answers, falling back/supplementing with low competency_score baselines.
     */
    public List<WeaknessPattern> analyseWeaknesses(String filterDepartment, String filterSection) {
        List<WeaknessPattern> patterns = new ArrayList<>();

        String sql = """
            SELECT COALESCE(NULLIF(q.topic_no, ''), 'general') AS section_key,
                   q.competency_code,
                   COALESCE(NULLIF(e.department, ''), 'ALL') AS dept,
                   COUNT(*) AS total_cnt,
                   SUM(CASE WHEN ai.is_correct = 0 THEN 1 ELSE 0 END) AS wrong_cnt,
                   AVG(ai.time_spent_seconds) AS avg_sec
            FROM attempt_item ai
            JOIN attempt a ON a.id = ai.attempt_id
            JOIN employee e ON e.id = a.employee_id
            JOIN question q ON q.id = ai.question_id
            WHERE ai.is_correct IS NOT NULL
              AND (? = '' OR ? = 'ALL' OR LOWER(e.department) = LOWER(?))
              AND (? = '' OR ? = 'ALL' OR LOWER(q.topic_no) = LOWER(?))
            GROUP BY section_key, q.competency_code, dept
            HAVING SUM(CASE WHEN ai.is_correct = 0 THEN 1 ELSE 0 END) > 0
            ORDER BY wrong_cnt DESC, total_cnt DESC
            """;

        String deptParam = filterDepartment == null ? "" : filterDepartment.trim();
        String secParam = filterSection == null ? "" : filterSection.trim();

        List<Map<String, Object>> rows = jdbc.queryForList(sql,
                deptParam, deptParam, deptParam,
                secParam, secParam, secParam);

        for (Map<String, Object> row : rows) {
            String sec = String.valueOf(row.get("section_key"));
            String comp = String.valueOf(row.get("competency_code"));
            String dept = String.valueOf(row.get("dept"));
            long total = ((Number) row.get("total_cnt")).longValue();
            long wrong = ((Number) row.get("wrong_cnt")).longValue();
            double avgSec = row.get("avg_sec") != null ? ((Number) row.get("avg_sec")).doubleValue() : 0.0;
            double errPct = total > 0 ? Math.round((wrong * 1000.0 / total)) / 10.0 : 0.0;

            List<String> miscs = fetchWrongMisconceptions(comp, sec, dept);
            List<String> missedStems = fetchFailedStems(comp, sec);
            String directive = buildDirective(sec, comp, dept, errPct, avgSec, miscs, missedStems);

            patterns.add(new WeaknessPattern(sec, comp, dept, total, wrong, errPct,
                    Math.round(avgSec * 10.0) / 10.0, miscs, missedStems, directive));
        }

        // Supplement with baseline competency score gaps where live exam misses are still sparse
        if (patterns.size() < 4) {
            String scoreSql = """
                SELECT c.code AS competency_code,
                       COALESCE(NULLIF(e.department, ''), 'Operations') AS dept,
                       AVG(cs.score) AS avg_score,
                       COUNT(*) AS score_cnt
                FROM competency_score cs
                JOIN employee e ON e.id = cs.employee_id
                JOIN competency c ON c.code = cs.competency_code
                WHERE e.is_assessee = TRUE
                  AND (? = '' OR ? = 'ALL' OR LOWER(e.department) = LOWER(?))
                GROUP BY c.code, dept
                HAVING AVG(cs.score) < 68.0
                ORDER BY AVG(cs.score) ASC
                LIMIT 8
                """;
            for (Map<String, Object> r : jdbc.queryForList(scoreSql, deptParam, deptParam, deptParam)) {
                String comp = String.valueOf(r.get("competency_code"));
                String dept = String.valueOf(r.get("dept"));
                String inferredSec = inferSection(comp);
                if (!secParam.isBlank() && !"ALL".equalsIgnoreCase(secParam) && !inferredSec.equalsIgnoreCase(secParam)) {
                    continue;
                }
                boolean already = patterns.stream().anyMatch(p -> p.competencyCode().equals(comp) && p.department().equals(dept));
                if (already) continue;

                double avgSc = ((Number) r.get("avg_score")).doubleValue();
                double gapPct = Math.round((100.0 - avgSc) * 10.0) / 10.0;
                long cnt = ((Number) r.get("score_cnt")).longValue();
                List<String> miscs = List.of("Confusion between normal vs degraded operating limits in " + comp);
                List<String> stems = fetchFailedStems(comp, inferredSec);
                String directive = "Target baseline score deficit (" + Math.round(avgSc) + "% avg in " + dept + " on " + comp
                        + "). Probe multi-condition edge cases and realistic procedural traps.";
                patterns.add(new WeaknessPattern(inferredSec, comp, dept, cnt, Math.max(1, cnt / 3),
                        gapPct, 45.0, miscs, stems, directive));
            }
        }

        patterns.sort(Comparator.comparingDouble(WeaknessPattern::errorRatePct).reversed());
        return patterns;
    }

    public String buildWeaknessPromptContext(String department, String sectionKey, String competencyCode) {
        List<WeaknessPattern> all = analyseWeaknesses(department, sectionKey);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (WeaknessPattern p : all) {
            if (competencyCode != null && !competencyCode.isBlank()
                    && !p.competencyCode().equalsIgnoreCase(competencyCode) && count >= 2) {
                continue;
            }
            sb.append("- ").append(p.promptDirective()).append('\n');
            if (++count >= 4) break;
        }
        return sb.toString().trim();
    }

    @Transactional
    public void recordRemediationCycle(String sectionKey, String competencyCode, String department,
                                       String summary, double errorRatePct, int generatedCount, String actorEmpId) {
        logs.save(new WeaknessRemediationLog(sectionKey, competencyCode, department, summary, errorRatePct, generatedCount, actorEmpId));
        audit.record(actorEmpId, "weakness_loop_triggered", "weakness_remediation_log", sectionKey,
                "comp=" + competencyCode + " generated=" + generatedCount);
    }

    public List<WeaknessRemediationLog> getRecentCycles() {
        return logs.findTop20ByOrderByCreatedAtDesc();
    }

    private List<String> fetchWrongMisconceptions(String comp, String sec, String dept) {
        String sql = """
            SELECT ai.selected_options, ai.question_id
            FROM attempt_item ai
            JOIN attempt a ON a.id = ai.attempt_id
            JOIN employee e ON e.id = a.employee_id
            JOIN question q ON q.id = ai.question_id
            WHERE ai.is_correct = 0
              AND q.competency_code = ?
              AND COALESCE(NULLIF(q.topic_no, ''), 'general') = ?
              AND COALESCE(NULLIF(e.department, ''), 'ALL') = ?
              AND ai.selected_options IS NOT NULL AND ai.selected_options <> ''
            LIMIT 40
            """;
        Map<String, Integer> counts = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(sql, comp, sec, dept)) {
            String sel = String.valueOf(r.get("selected_options"));
            Long qid = ((Number) r.get("question_id")).longValue();
            List<QuestionOption> qOpts = options.findByQuestionIdOrderByOrdAsc(qid);
            for (String idStr : sel.split(",")) {
                try {
                    long oid = Long.parseLong(idStr.trim());
                    qOpts.stream()
                            .filter(o -> o.getId().equals(oid) && !o.isCorrect())
                            .findFirst()
                            .ifPresent(o -> {
                                String label = (o.getMisconception() != null && !o.getMisconception().isBlank())
                                        ? o.getMisconception()
                                        : ("Wrong option chosen: " + shorten(o.getTextEn(), 75));
                                counts.merge(label, 1, Integer::sum);
                            });
                } catch (NumberFormatException ignored) {}
            }
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(3)
                .map(e -> e.getKey() + " (" + e.getValue() + "x)")
                .toList();
    }

    private List<String> fetchFailedStems(String comp, String sec) {
        String sql = """
            SELECT q.stem_en
            FROM attempt_item ai
            JOIN question q ON q.id = ai.question_id
            WHERE ai.is_correct = 0 AND q.competency_code = ? AND COALESCE(NULLIF(q.topic_no, ''), 'general') = ?
              AND q.pool = 'practice'
            GROUP BY q.id, q.stem_en
            ORDER BY COUNT(*) DESC
            LIMIT 2
            """;
        List<String> stems = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList(sql, comp, sec)) {
            stems.add(shorten(in.mahametro.competency.core.ContentCipher.decrypt(String.valueOf(r.get("stem_en"))), 95));
        }
        return stems;
    }

    private String buildDirective(String sec, String comp, String dept, double errPct, double avgSec,
                                  List<String> miscs, List<String> stems) {
        StringBuilder sb = new StringBuilder();
        sb.append("[").append(dept).append(" / ").append(sec).append(" / ").append(comp).append("] ");
        sb.append("Error rate ").append(errPct).append("% (avg ").append(Math.round(avgSec)).append("s). ");
        if (!miscs.isEmpty()) {
            sb.append("Recurring employee traps: ").append(String.join("; ", miscs)).append(". ");
        }
        if (!stems.isEmpty()) {
            sb.append("Generate fresh higher-order variations testing the exact boundary condition behind: '")
                    .append(stems.get(0)).append("'.");
        } else {
            sb.append("Craft confusing near-miss distractors targeting SOP exception rules.");
        }
        return sb.toString();
    }

    private String inferSection(String comp) {
        if (comp == null) return "train_ops";
        String u = comp.toUpperCase();
        if (u.startsWith("B")) return "workplace_ethics";
        if (u.equals("C01") || u.equals("C02")) return "safety_fire";
        if (u.equals("D01") || u.equals("D02")) return "station_control";
        if (u.equals("D05") || u.equals("D06") || u.equals("D09")) return "signaling_telecom";
        if (u.equals("D03") || u.equals("D04") || u.equals("D11")) return "rolling_stock";
        return "train_ops";
    }

    private String shorten(String s, int max) {
        if (s == null) return "";
        String clean = s.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max - 3) + "...";
    }
}
