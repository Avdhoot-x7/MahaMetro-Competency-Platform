package in.mahametro.competency.development;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.TestService;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Training progress per topic on the IDP page.
 *
 * <p>The training score is the average of the parts that exist for the topic: share of files downloaded, share of
 * links opened, and the best practice score. A missing part is left out (one part only: that part is the score).
 * Practice counts wherever it was done (from the IDP or straight from the Practice page).
 *
 * <p>Reset: when a new official test covering the topic is set up for the person, only training done after that
 * test was created counts, so the topic starts again from zero.
 *
 * <p>More sources can be added later in {@link #progress}: each is one more {@link Part}.
 */
@Service
public class TrainingProgressService {

    public static final String SRC_FILE = "file";
    public static final String SRC_LINK = "link";
    public static final String SRC_PRACTICE = "practice";
    private static final String ALL = "*";

    private final JdbcTemplate jdbc;
    private TestService testService;

    public TrainingProgressService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired(required = false)
    public void setTestService(@Lazy TestService testService) {
        this.testService = testService;
    }

    /** One part of the training: done out of total (practice: best score out of 100). */
    public record Part(String key, boolean available, int done, int total, int pct) {
        public boolean complete() { return available && (SRC_PRACTICE.equals(key) ? done > 0 : done >= total); }
    }

    public record Progress(Part files, Part links, Part practice, Integer score, boolean practiceDone, boolean done) {
        public boolean hasAnything() { return files.available() || links.available() || practice.available(); }
    }

    /** Records one training step. Never throws: training tracking must not break a download or a result page. */
    public void record(Long employeeId, String competencyCode, String source, Long refId, Double pct) {
        if (employeeId == null || competencyCode == null || competencyCode.isBlank()) return;
        try {
            jdbc.update("INSERT INTO training_event (employee_id, competency_code, source, ref_id, pct, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    employeeId, competencyCode, source, refId, pct, Timestamp.valueOf(LocalDateTime.now()));
        } catch (Exception ignored) {
            // table missing on an old database
        }
    }

    /** Progress for each topic, using the topic's study material. */
    public Map<String, Progress> progress(Employee me, List<String> comps, Map<String, List<IdpResource>> resByComp) {
        Map<String, Progress> out = new HashMap<>();
        if (me == null || comps == null || comps.isEmpty()) return out;
        Map<String, LocalDateTime> since = resetTimes(me);
        Map<String, Integer> practiceQuestions = practiceQuestionCounts();
        List<Map<String, Object>> events;
        try {
            events = jdbc.queryForList("SELECT competency_code, source, ref_id, pct, created_at FROM training_event WHERE employee_id = ?", me.getId());
        } catch (Exception e) {
            events = List.of();
        }
        for (String code : comps) {
            LocalDateTime from = since.getOrDefault(code, since.get(ALL));
            Set<Long> files = new HashSet<>();
            Set<Long> links = new HashSet<>();
            double bestPractice = -1;
            for (Map<String, Object> ev : events) {
                if (!code.equals(ev.get("competency_code"))) continue;
                LocalDateTime at = toTime(ev.get("created_at"));
                if (from != null && at != null && at.isBefore(from)) continue;
                String src = String.valueOf(ev.get("source"));
                Long ref = ev.get("ref_id") == null ? null : ((Number) ev.get("ref_id")).longValue();
                if (SRC_FILE.equals(src) && ref != null) files.add(ref);
                else if (SRC_LINK.equals(src) && ref != null) links.add(ref);
                else if (SRC_PRACTICE.equals(src) && ev.get("pct") != null) bestPractice = Math.max(bestPractice, ((Number) ev.get("pct")).doubleValue());
            }
            List<IdpResource> res = resByComp == null ? List.of() : resByComp.getOrDefault(code, List.of());
            Set<Long> fileIds = new HashSet<>();
            Set<Long> linkIds = new HashSet<>();
            for (IdpResource r : res) {
                if (r.getMediaId() != null) fileIds.add(r.getId());
                if (isWebLink(r.getCourseUrl())) linkIds.add(r.getId());
            }
            files.retainAll(fileIds);
            links.retainAll(linkIds);
            Part f = share("files", files.size(), fileIds.size());
            Part l = share("links", links.size(), linkIds.size());
            boolean practiceAvail = practiceQuestions.getOrDefault(code, 0) > 0;
            boolean practiced = bestPractice >= 0;
            Part p = new Part(SRC_PRACTICE, practiceAvail, practiced ? 1 : 0, 1, practiced ? (int) Math.round(bestPractice) : 0);

            List<Integer> scores = new ArrayList<>();
            boolean allDone = true;
            for (Part part : List.of(f, l, p)) {
                if (!part.available()) continue;
                scores.add(part.pct());
                if (!part.complete()) allDone = false;
            }
            Integer score = scores.isEmpty() ? null
                    : (int) Math.round(scores.stream().mapToInt(Integer::intValue).average().orElse(0));
            out.put(code, new Progress(f, l, p, score, practiced, !scores.isEmpty() && allDone));
        }
        return out;
    }

    private static Part share(String key, int done, int total) {
        return new Part(key, total > 0, done, total, total == 0 ? 0 : (int) Math.round(done * 100.0 / total));
    }

    public static boolean isWebLink(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(java.util.Locale.ROOT);
        // web links, or a page of this site ("/practice/..."); never "//host" or "javascript:"
        return u.startsWith("https://") || u.startsWith("http://") || (u.startsWith("/") && !u.startsWith("//") && !u.startsWith("/\\"));
    }

    private Map<String, Integer> practiceQuestionCounts() {
        Map<String, Integer> out = new HashMap<>();
        try {
            jdbc.query("SELECT competency_code, COUNT(*) FROM question WHERE pool = 'practice' AND status = 'APPROVED' GROUP BY competency_code",
                    rs -> { out.put(rs.getString(1), rs.getInt(2)); });
        } catch (Exception ignored) {
            // no question table in some slices
        }
        return out;
    }

    /**
     * For each topic, when the newest official test covering it was set up for this person. A test with no chosen
     * areas covers every topic ("*").
     */
    Map<String, LocalDateTime> resetTimes(Employee me) {
        Map<String, LocalDateTime> out = new HashMap<>();
        if (testService == null) return out;
        List<AssessmentTest> tests;
        try {
            tests = testService.findAvailableTests(me);
        } catch (Exception e) {
            return out;
        }
        for (AssessmentTest t : tests) {
            if (t.isPractice() || t.getCreatedAt() == null) continue;
            for (String code : coveredCompetencies(t)) {
                out.merge(code, t.getCreatedAt(), (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        return out;
    }

    private Set<String> coveredCompetencies(AssessmentTest t) {
        Set<String> out = new HashSet<>();
        try {
            out.addAll(jdbc.queryForList("SELECT DISTINCT q.competency_code FROM test_item ti JOIN question q ON q.id = ti.question_id WHERE ti.test_id = ?",
                    String.class, t.getId()));
            if (!out.isEmpty()) return out;
            String scope = t.getScopeTokens();
            if (scope == null || scope.isBlank()) return Set.of(ALL);
            for (String token : scope.split(",")) {
                int i = token.indexOf(':');
                if (i < 0) continue;
                String kind = token.substring(0, i).trim().toUpperCase(java.util.Locale.ROOT);
                String val = token.substring(i + 1).trim();
                switch (kind) {
                    case "C" -> out.add(val);
                    case "S" -> out.addAll(jdbc.queryForList("SELECT DISTINCT competency_code FROM question WHERE sub_competency_code = ?", String.class, val));
                    case "T" -> out.addAll(jdbc.queryForList("SELECT DISTINCT competency_code FROM question WHERE topic_id = ?", String.class, Long.valueOf(val)));
                    case "ST" -> out.addAll(jdbc.queryForList("SELECT DISTINCT competency_code FROM question WHERE sub_topic_id = ?", String.class, Long.valueOf(val)));
                    default -> { }
                }
            }
        } catch (Exception ignored) {
            // keep what we have
        }
        out.remove(null);
        return out;
    }

    private static LocalDateTime toTime(Object v) {
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof LocalDateTime ldt) return ldt;
        return null;
    }
}
