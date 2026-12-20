package in.mahametro.competency.questions;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Meaning-based duplicate check (on top of the word-based check in QuestionQualityValidator).
 * Runs only when an embedding key is saved. Each question's vector is stored once in question_embedding, so a
 * check costs one embedding call for the new item plus a comparison with stored vectors of the same
 * sub-competency (or competency), newest 400 at most.
 */
@Service
public class EmbeddingDuplicateService {

    /** Cosine similarity at or above this means "the same question in other words". */
    public static final double THRESHOLD = 0.92;

    private static final Logger log = LoggerFactory.getLogger(EmbeddingDuplicateService.class);
    private final LlmProviderService llm;
    private final JdbcTemplate jdbc;

    public EmbeddingDuplicateService(LlmProviderService llm, JdbcTemplate jdbc) {
        this.llm = llm;
        this.jdbc = jdbc;
    }

    public boolean available(String empId) {
        try {
            return llm.embeddingAvailable(empId);
        } catch (Exception e) {
            return false;
        }
    }

    /** Returns the code of a question with the same meaning, if any. Never throws: a failed call means "no answer". */
    public Optional<String> findSimilar(String empId, String competency, String sub, String stem) {
        if (stem == null || stem.isBlank() || !available(empId)) return Optional.empty();
        try {
            double[] probe = llm.embed(empId, stem);
            List<Map<String, Object>> rows = sub != null && !sub.isBlank()
                    ? jdbc.queryForList("SELECT q.id, q.code, q.stem_en, e.vec FROM question q LEFT JOIN question_embedding e ON e.question_id = q.id "
                    + "WHERE q.sub_competency_code = ? AND q.status NOT IN ('RETIRED','REJECTED') ORDER BY q.id DESC LIMIT 400", sub)
                    : jdbc.queryForList("SELECT q.id, q.code, q.stem_en, e.vec FROM question q LEFT JOIN question_embedding e ON e.question_id = q.id "
                    + "WHERE q.competency_code = ? AND q.status NOT IN ('RETIRED','REJECTED') ORDER BY q.id DESC LIMIT 400", competency);
            int fresh = 0;
            for (Map<String, Object> r : rows) {
                double[] v = parse((String) r.get("vec"));
                if (v == null) {
                    if (fresh++ >= 25) continue;          // fill missing vectors a few at a time
                    v = llm.embed(empId, String.valueOf(r.get("stem_en")));
                    store(((Number) r.get("id")).longValue(), v);
                }
                if (cosine(probe, v) >= THRESHOLD) return Optional.of(String.valueOf(r.get("code")));
            }
        } catch (Exception e) {
            log.warn("Embedding duplicate check skipped: {}", e.getMessage());
        }
        return Optional.empty();
    }

    /** Stores the vector of a newly saved question so later checks need no call for it. */
    public void remember(String empId, long questionId, String stem) {
        if (!available(empId)) return;
        try {
            store(questionId, llm.embed(empId, stem));
        } catch (Exception e) {
            log.debug("Embedding not stored for {}: {}", questionId, e.getMessage());
        }
    }

    private void store(long id, double[] v) {
        StringBuilder sb = new StringBuilder(v.length * 9);
        for (int i = 0; i < v.length; i++) {
            if (i > 0) sb.append(',');
            sb.append((float) v[i]);
        }
        jdbc.update("DELETE FROM question_embedding WHERE question_id = ?", id);
        jdbc.update("INSERT INTO question_embedding (question_id, vec) VALUES (?, ?)", id, sb.toString());
    }

    private static double[] parse(String s) {
        if (s == null || s.isBlank()) return null;
        String[] p = s.split(",");
        double[] v = new double[p.length];
        for (int i = 0; i < p.length; i++) v[i] = Double.parseDouble(p[i]);
        return v;
    }

    static double cosine(double[] a, double[] b) {
        if (a.length != b.length || a.length == 0) return 0;
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0 : dot / Math.sqrt(na * nb);
    }

}
