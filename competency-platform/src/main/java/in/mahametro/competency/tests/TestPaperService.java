package in.mahametro.competency.tests;

import in.mahametro.competency.core.ContentCipher;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The fixed paper of a test.
 *
 * When a test is created the questions are picked once from the approved exam pool that matches the chosen
 * competencies / sub-competencies / topics / sub-topics and filters (question type, DoD, seconds). Each question sits
 * in a numbered slot (test_item). The Cell can preview it, swap or remove a question (the slot stays, empty, until
 * filled) but never change the number of questions. The answer key is stored encrypted. A test with an empty slot,
 * or with a question that has since been retired, cannot be published or started.
 */
@Service
public class TestPaperService {

    public static final Set<String> LEVELS = Set.of("executive", "hod", "supervisor", "employee");

    private final JdbcTemplate jdbc;

    public TestPaperService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The filters a paper is built from. */
    public record Filter(List<String> scope, List<String> qtypes, List<Integer> dods, Integer timeMin, Integer timeMax) {

        public static Filter of(AssessmentTest t) {
            return new Filter(split(t.getScopeTokens()), split(t.getQtypes()),
                    split(t.getDodFilter()).stream().map(Integer::valueOf).toList(), t.getTimeMin(), t.getTimeMax());
        }
    }

    public static List<String> split(String csv) {
        if (csv == null || csv.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        for (String s : csv.split(",")) {
            String v = s.trim();
            if (!v.isEmpty() && !out.contains(v)) out.add(v);
        }
        return out;
    }

    /** SQL WHERE (with arguments) for approved exam questions matching the filter. */
    private String where(Filter f, List<Object> args) {
        StringBuilder w = new StringBuilder("q.status = 'APPROVED' AND q.pool = 'exam'");
        List<String> scope = new ArrayList<>();
        for (String token : f.scope()) {
            int i = token.indexOf(':');
            if (i < 0) continue;
            String kind = token.substring(0, i).toUpperCase(Locale.ROOT);
            String val = token.substring(i + 1);
            switch (kind) {
                case "C" -> { scope.add("q.competency_code = ?"); args.add(val); }
                case "S" -> { scope.add("q.sub_competency_code = ?"); args.add(val); }
                case "T" -> { scope.add("q.topic_id = ?"); args.add(Long.valueOf(val)); }
                case "ST" -> { scope.add("q.sub_topic_id = ?"); args.add(Long.valueOf(val)); }
                default -> { }
            }
        }
        if (scope.isEmpty()) {
            w.append(" AND 1 = 0");          // nothing chosen yet
        } else {
            w.append(" AND (").append(String.join(" OR ", scope)).append(")");
        }
        if (!f.qtypes().isEmpty()) {
            w.append(" AND q.qtype IN (").append(f.qtypes().stream().map(x -> "?").collect(Collectors.joining(","))).append(")");
            args.addAll(f.qtypes());
        }
        if (!f.dods().isEmpty()) {
            w.append(" AND COALESCE(q.dod, q.target_level) IN (").append(f.dods().stream().map(x -> "?").collect(Collectors.joining(","))).append(")");
            args.addAll(f.dods());
        }
        if (f.timeMin() != null) { w.append(" AND q.time_seconds >= ?"); args.add(f.timeMin()); }
        if (f.timeMax() != null) { w.append(" AND q.time_seconds <= ?"); args.add(f.timeMax()); }
        return w.toString();
    }

    /** How many matching questions exist, plus their total seconds (to suggest a duration). */
    @Transactional(readOnly = true)
    public Map<String, Object> available(Filter f) {
        List<Object> args = new ArrayList<>();
        String w = where(f, args);
        Map<String, Object> row = jdbc.queryForMap("SELECT COUNT(*) AS n, COALESCE(AVG(q.time_seconds), 0) AS avgSecs FROM question q WHERE " + w, args.toArray());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", ((Number) row.get("n")).longValue());
        out.put("avgSeconds", Math.round(((Number) row.get("avgSecs")).doubleValue()));
        List<Object> a2 = new ArrayList<>();
        String w2 = where(f, a2);
        out.put("byType", jdbc.queryForList("SELECT q.qtype AS type, COUNT(*) AS n FROM question q WHERE " + w2 + " GROUP BY q.qtype ORDER BY q.qtype", a2.toArray()));
        return out;
    }

    /** Approved exam question counts per competency, sub-competency, topic and sub-topic, for the picker. */
    @Transactional(readOnly = true)
    public Map<String, Long> countsByNode() {
        Map<String, Long> m = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT competency_code AS c, sub_competency_code AS s, topic_id AS t, sub_topic_id AS st, COUNT(*) AS n "
                + "FROM question WHERE status = 'APPROVED' AND pool = 'exam' GROUP BY competency_code, sub_competency_code, topic_id, sub_topic_id")) {
            long n = ((Number) r.get("n")).longValue();
            m.merge("C:" + r.get("c"), n, Long::sum);
            if (r.get("s") != null) m.merge("S:" + r.get("s"), n, Long::sum);
            if (r.get("t") != null) m.merge("T:" + r.get("t"), n, Long::sum);
            if (r.get("st") != null) m.merge("ST:" + r.get("st"), n, Long::sum);
        }
        return m;
    }

    /**
     * Picks the questions for a new test and fixes them in slots 1..count. Spreads the picks across
     * sub-competencies so one area does not take the whole paper. Throws if too few questions match.
     */
    @Transactional
    public void buildPaper(AssessmentTest test, int count, long seed) {
        buildPaper(test, count, seed, java.util.Set.of());
    }

    /**
     * Same as {@link #buildPaper(AssessmentTest, int, long)} but avoids the given questions (used for a retest, so it
     * does not repeat the first paper). Avoided questions are used only when the bank has too few others.
     */
    @Transactional
    public void buildPaper(AssessmentTest test, int count, long seed, java.util.Set<Long> avoid) {
        Filter f = Filter.of(test);
        List<Object> args = new ArrayList<>();
        String w = where(f, args);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT q.id AS id, COALESCE(q.sub_competency_code, q.competency_code) AS grp FROM question q WHERE "
                + w + " ORDER BY q.exposure_count, q.id", args.toArray());
        if (avoid != null && !avoid.isEmpty()) {
            List<Map<String, Object>> fresh = rows.stream().filter(r -> !avoid.contains(((Number) r.get("id")).longValue())).toList();
            if (fresh.size() >= count) {
                rows = fresh;
            }
        }
        if (rows.size() < count) {
            throw new IllegalArgumentException("Only " + rows.size() + " approved exam questions match what you chose, but the test needs "
                    + count + ". Choose more areas, relax the filters, lower the number of questions, or add questions first.");
        }
        Random rng = new Random(seed);
        Map<String, List<Long>> byGroup = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            byGroup.computeIfAbsent(String.valueOf(r.get("grp")), k -> new ArrayList<>()).add(((Number) r.get("id")).longValue());
        }
        byGroup.values().forEach(l -> Collections.shuffle(l, rng));
        List<List<Long>> groups = new ArrayList<>(byGroup.values());
        Collections.shuffle(groups, rng);
        List<Long> picked = new ArrayList<>();
        for (int round = 0; picked.size() < count; round++) {
            boolean any = false;
            for (List<Long> g : groups) {
                if (round < g.size() && picked.size() < count) {
                    picked.add(g.get(round));
                    any = true;
                }
            }
            if (!any) break;
        }
        jdbc.update("DELETE FROM test_item WHERE test_id = ?", test.getId());
        for (int i = 0; i < picked.size(); i++) {
            jdbc.update("INSERT INTO test_item (test_id, slot, question_id) VALUES (?, ?, ?)", test.getId(), i + 1, picked.get(i));
        }
        refreshAnswerKey(test);
    }

    /** Slot -> question id (null for an empty slot), in slot order. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> slots(Long testId) {
        return jdbc.queryForList("SELECT slot, question_id FROM test_item WHERE test_id = ? ORDER BY slot", testId);
    }

    public boolean hasPaper(Long testId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM test_item WHERE test_id = ?", Integer.class, testId);
        return n != null && n > 0;
    }

    /** Question ids of a fixed paper in slot order (empty slots left out). */
    @Transactional(readOnly = true)
    public List<Long> paperQuestionIds(Long testId) {
        return jdbc.queryForList("SELECT question_id FROM test_item WHERE test_id = ? AND question_id IS NOT NULL ORDER BY slot", Long.class, testId);
    }

    /** Problems that stop the test being published or started: empty slots, retired questions. */
    @Transactional(readOnly = true)
    public List<String> paperProblems(Long testId) {
        List<String> out = new ArrayList<>();
        List<Integer> empty = jdbc.queryForList("SELECT slot FROM test_item WHERE test_id = ? AND question_id IS NULL ORDER BY slot", Integer.class, testId);
        if (!empty.isEmpty()) out.add("Empty slot(s): " + empty.stream().map(String::valueOf).collect(Collectors.joining(", ")) + ". Add a question to each.");
        List<Integer> retired = jdbc.queryForList("SELECT ti.slot FROM test_item ti JOIN question q ON q.id = ti.question_id "
                + "WHERE ti.test_id = ? AND q.status <> 'APPROVED' ORDER BY ti.slot", Integer.class, testId);
        if (!retired.isEmpty()) out.add("Question(s) no longer approved in slot(s): " + retired.stream().map(String::valueOf).collect(Collectors.joining(", ")) + ". Replace them.");
        return out;
    }

    /** Empties a slot (the question is taken out of this test only). */
    @Transactional
    public void clearSlot(AssessmentTest test, int slot) {
        jdbc.update("UPDATE test_item SET question_id = NULL WHERE test_id = ? AND slot = ?", test.getId(), slot);
        refreshAnswerKey(test);
    }

    /** Puts a question in a slot. It must match the test's areas and filters and not already be on the paper. */
    @Transactional
    public void fillSlot(AssessmentTest test, int slot, long questionId) {
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM test_item WHERE test_id = ? AND slot = ?", Integer.class, test.getId(), slot);
        if (exists == null || exists == 0) throw new IllegalArgumentException("Slot " + slot + " is not on this paper.");
        Integer dup = jdbc.queryForObject("SELECT COUNT(*) FROM test_item WHERE test_id = ? AND question_id = ? AND slot <> ?", Integer.class, test.getId(), questionId, slot);
        if (dup != null && dup > 0) throw new IllegalArgumentException("That question is already on this paper.");
        List<Object> args = new ArrayList<>();
        String w = where(Filter.of(test), args);
        args.add(questionId);
        Integer ok = jdbc.queryForObject("SELECT COUNT(*) FROM question q WHERE " + w + " AND q.id = ?", Integer.class, args.toArray());
        if (ok == null || ok == 0) throw new IllegalArgumentException("That question is not an approved exam question in this test's areas and filters.");
        jdbc.update("UPDATE test_item SET question_id = ? WHERE test_id = ? AND slot = ?", questionId, test.getId(), slot);
        refreshAnswerKey(test);
    }

    /** Questions that could go into a slot: matching, approved, not on the paper yet. Newest 100 (optionally searched). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> candidates(AssessmentTest test, String search) {
        List<Object> args = new ArrayList<>();
        String w = where(Filter.of(test), args);
        args.add(test.getId());
        String like = search == null || search.isBlank() ? null : "%" + search.trim().toUpperCase(Locale.ROOT) + "%";
        String extra = "";
        if (like != null) {
            extra = " AND (UPPER(q.code) LIKE ? OR UPPER(COALESCE(q.sub_competency_code,'')) LIKE ?)";
            args.add(like);
            args.add(like);
        }
        return jdbc.queryForList("SELECT q.id AS id, q.code AS code, q.qtype AS type, COALESCE(q.dod, q.target_level) AS dod, q.time_seconds AS secs, "
                + "q.sub_competency_code AS sub FROM question q WHERE " + w
                + " AND q.id NOT IN (SELECT question_id FROM test_item WHERE test_id = ? AND question_id IS NOT NULL)" + extra
                + " ORDER BY q.id DESC LIMIT 100", args.toArray());
    }

    /** Rebuilds the encrypted answer key: {questionId: [correct option ids]}. */
    @Transactional
    public void refreshAnswerKey(AssessmentTest test) {
        Map<Object, List<Object>> key = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT ti.question_id AS q, o.id AS o FROM test_item ti JOIN question_option o "
                + "ON o.question_id = ti.question_id AND o.correct = TRUE WHERE ti.test_id = ? ORDER BY ti.slot, o.id", test.getId())) {
            key.computeIfAbsent(r.get("q"), k -> new ArrayList<>()).add(r.get("o"));
        }
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<Object, List<Object>> e : key.entrySet()) {
            sb.append(first ? "" : ",").append('"').append(e.getKey()).append("\":")
                    .append(e.getValue().stream().map(String::valueOf).collect(Collectors.joining(",", "[", "]")));
            first = false;
        }
        sb.append('}');
        String enc = ContentCipher.encrypt(sb.toString());
        jdbc.update("UPDATE test SET answer_key_enc = ?, paper_frozen = TRUE WHERE id = ?", enc, test.getId());
        test.setAnswerKeyEnc(enc);
        test.setPaperFrozen(true);
    }

    /** Level of an employee in the organisation: executive, hod, supervisor or employee. */
    @Transactional(readOnly = true)
    public String levelOf(Long employeeDbId, String empId) {
        List<String> roles = jdbc.queryForList("SELECT role_code FROM employee_role WHERE employee_id = ?", String.class, employeeDbId);
        if (roles.contains("management")) return "executive";
        if (roles.contains("hod")) return "hod";
        if (roles.contains("supervisor")) return "supervisor";
        Integer reports = jdbc.queryForObject("SELECT COUNT(*) FROM employee WHERE reporting_officer = ? AND active = TRUE", Integer.class, empId);
        return reports != null && reports > 0 ? "supervisor" : "employee";
    }
}
