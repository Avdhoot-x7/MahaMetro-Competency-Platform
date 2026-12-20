package in.mahametro.competency.framework;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The four-level question hierarchy: Competency -> Sub-competency -> Topic -> Sub-topic.
 * Topics and sub-topics live in competency_topic (a sub-topic is a topic with a parent).
 * Used by the question explorer, the AI studio, bulk upload, test set-up and work assignment, so codes are made
 * the same way everywhere: B07, B07.3, B07.3.T2, B07.3.T2.1.
 */
@Service
public class HierarchyService {

    private final JdbcTemplate jdbc;

    public HierarchyService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The whole tree in four small queries, for drop-downs. Each node: code, name, children. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> tree() {
        List<Map<String, Object>> comps = new ArrayList<>();
        Map<String, Map<String, Object>> compBy = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT code, name_en, category FROM competency ORDER BY code")) {
            Map<String, Object> n = node("competency", (String) r.get("code"), (String) r.get("name_en"));
            n.put("category", r.get("category"));
            comps.add(n);
            compBy.put((String) r.get("code"), n);
        }
        Map<String, Map<String, Object>> subBy = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT code, competency_code, name_en, max_dod FROM sub_competency ORDER BY competency_code, seq")) {
            Map<String, Object> parent = compBy.get((String) r.get("competency_code"));
            if (parent == null) continue;
            Map<String, Object> n = node("sub", (String) r.get("code"), (String) r.get("name_en"));
            n.put("maxDod", r.get("max_dod"));
            children(parent).add(n);
            subBy.put((String) r.get("code"), n);
        }
        Map<Long, Map<String, Object>> topicBy = new LinkedHashMap<>();
        List<Map<String, Object>> topics = jdbc.queryForList(
                "SELECT id, sub_competency_code, parent_id, code, name_en FROM competency_topic WHERE active = TRUE ORDER BY parent_id IS NOT NULL, code");
        for (Map<String, Object> r : topics) {
            if (r.get("parent_id") != null) continue;
            Map<String, Object> parent = subBy.get((String) r.get("sub_competency_code"));
            if (parent == null) continue;
            Map<String, Object> n = node("topic", (String) r.get("code"), (String) r.get("name_en"));
            n.put("id", ((Number) r.get("id")).longValue());
            children(parent).add(n);
            topicBy.put(((Number) r.get("id")).longValue(), n);
        }
        for (Map<String, Object> r : topics) {
            if (r.get("parent_id") == null) continue;
            Map<String, Object> parent = topicBy.get(((Number) r.get("parent_id")).longValue());
            if (parent == null) continue;
            Map<String, Object> n = node("subtopic", (String) r.get("code"), (String) r.get("name_en"));
            n.put("id", ((Number) r.get("id")).longValue());
            children(parent).add(n);
        }
        return comps;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> children(Map<String, Object> n) {
        return (List<Map<String, Object>>) n.get("children");
    }

    private static Map<String, Object> node(String level, String code, String name) {
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("level", level);
        n.put("code", code);
        n.put("name", name);
        n.put("children", new ArrayList<Map<String, Object>>());
        return n;
    }

    /** Adds a competency. The code is the category letter plus the next number, e.g. D15. */
    @Transactional
    public String addCompetency(String name, String category) {
        String nm = clean(name, 160);
        String cat = switch (category == null ? "" : category.trim().toLowerCase(Locale.ROOT)) {
            case "behavioural" -> "Behavioural";
            case "core" -> "Core";
            case "functional" -> "Functional";
            default -> "Domain";
        };
        exists("A competency with this name already exists.", "SELECT COUNT(*) FROM competency WHERE LOWER(name_en) = LOWER(?)", nm);
        String prefix = cat.substring(0, 1);
        int next = 1;
        for (String c : jdbc.queryForList("SELECT code FROM competency WHERE code LIKE ?", String.class, prefix + "%")) {
            try { next = Math.max(next, Integer.parseInt(c.substring(1)) + 1); } catch (NumberFormatException ignored) { }
        }
        String code = prefix + String.format("%02d", next);
        jdbc.update("INSERT INTO competency (code, name_en, name_mr, category, safety_critical, description_en, description_mr, methods, status) "
                + "VALUES (?, ?, '', ?, FALSE, '', '', '', 'APPROVED')", code, nm, cat);
        return code;
    }

    /** Adds a sub-competency under a competency, e.g. D15.1. */
    @Transactional
    public String addSub(String competencyCode, String name, Integer maxDod) {
        String nm = clean(name, 200);
        Integer ok = jdbc.queryForObject("SELECT COUNT(*) FROM competency WHERE code = ?", Integer.class, competencyCode);
        if (ok == null || ok == 0) throw new IllegalArgumentException("Pick a competency first.");
        exists("This sub-competency already exists.",
                "SELECT COUNT(*) FROM sub_competency WHERE competency_code = ? AND LOWER(name_en) = LOWER(?)", competencyCode, nm);
        Integer seq = jdbc.queryForObject("SELECT COALESCE(MAX(seq), 0) + 1 FROM sub_competency WHERE competency_code = ?", Integer.class, competencyCode);
        String code = competencyCode + "." + seq;
        int dod = maxDod == null ? 3 : Math.max(1, Math.min(5, maxDod));
        jdbc.update("INSERT INTO sub_competency (code, competency_code, seq, name_en, name_mr, safety_critical, max_dod, high_dod_task, status, version_no) "
                + "VALUES (?, ?, ?, ?, '', FALSE, ?, '', 'APPROVED', 1)", code, competencyCode, seq, nm, dod);
        return code;
    }

    /** Adds a topic under a sub-competency (parentTopicId null) or a sub-topic under a topic. Returns the new id. */
    @Transactional
    public long addTopic(String subCode, Long parentTopicId, String name) {
        String nm = clean(name, 200);
        String sub = subCode;
        String prefix;
        if (parentTopicId != null) {
            Map<String, Object> p = jdbc.queryForList("SELECT sub_competency_code, code FROM competency_topic WHERE id = ? AND parent_id IS NULL", parentTopicId)
                    .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Pick a topic first."));
            sub = (String) p.get("sub_competency_code");
            prefix = p.get("code") + ".";
            exists("This sub-topic already exists.", "SELECT COUNT(*) FROM competency_topic WHERE parent_id = ? AND LOWER(name_en) = LOWER(?)", parentTopicId, nm);
        } else {
            Integer ok = jdbc.queryForObject("SELECT COUNT(*) FROM sub_competency WHERE code = ?", Integer.class, sub);
            if (ok == null || ok == 0) throw new IllegalArgumentException("Pick a sub-competency first.");
            prefix = sub + ".T";
            exists("This topic already exists.",
                    "SELECT COUNT(*) FROM competency_topic WHERE parent_id IS NULL AND sub_competency_code = ? AND LOWER(name_en) = LOWER(?)", sub, nm);
        }
        int next = 1;
        for (String c : jdbc.queryForList("SELECT code FROM competency_topic WHERE code LIKE ?", String.class, prefix + "%")) {
            String rest = c.substring(prefix.length());
            if (rest.contains(".")) continue;
            try { next = Math.max(next, Integer.parseInt(rest) + 1); } catch (NumberFormatException ignored) { }
        }
        String code = prefix + next;
        jdbc.update("INSERT INTO competency_topic (sub_competency_code, parent_id, code, name_en, name_mr, active) VALUES (?, ?, ?, ?, '', TRUE)",
                sub, parentTopicId, code, nm);
        Long id = jdbc.queryForObject("SELECT id FROM competency_topic WHERE code = ?", Long.class, code);
        return id == null ? 0 : id;
    }

    /** Checks that a topic / sub-topic pair belongs to the sub-competency. Returns an error or null. */
    public String checkPlacement(String subCode, Long topicId, Long subTopicId) {
        if (topicId != null) {
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM competency_topic WHERE id = ? AND parent_id IS NULL AND sub_competency_code = ?",
                    Integer.class, topicId, subCode == null ? "" : subCode);
            if (n == null || n == 0) return "That topic is not under the chosen sub-competency.";
        }
        if (subTopicId != null) {
            if (topicId == null) return "Pick a topic before a sub-topic.";
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM competency_topic WHERE id = ? AND parent_id = ?", Integer.class, subTopicId, topicId);
            if (n == null || n == 0) return "That sub-topic is not under the chosen topic.";
        }
        return null;
    }

    private void exists(String message, String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        if (n != null && n > 0) throw new IllegalArgumentException(message);
    }

    private static String clean(String s, int max) {
        String v = s == null ? "" : s.trim().replaceAll("\\s+", " ");
        if (v.length() < 2) throw new IllegalArgumentException("Type a name (at least 2 letters).");
        return v.length() > max ? v.substring(0, max) : v;
    }
}
