package in.mahametro.competency.questions;

import in.mahametro.competency.core.ContentCipher;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * At start-up, encrypts any question text still stored in plain text (rows written before encryption was
 * switched on, or inserted by seed migrations). Safe to run on every start: encrypted rows are skipped.
 */
@Component
@Order(0)
public class QuestionContentEncryptor implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(QuestionContentEncryptor.class);

    static final String[] QUESTION_COLUMNS = {"stem_en", "stem_mr", "solution_text", "rationale_en", "rationale_mr",
            "accepted_answers", "rubric_en", "rubric_mr"};
    static final String[] OPTION_COLUMNS = {"text_en", "text_mr", "match_en", "match_mr", "misconception"};

    private final JdbcTemplate jdbc;

    public QuestionContentEncryptor(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        int rows = encryptAll();
        if (rows > 0) {
            log.info("Encrypted question content in {} row(s) (key fingerprint {})", rows, ContentCipher.keyFingerprint());
        }
    }

    public int encryptAll() {
        if (!ContentCipher.isEnabled()) {
            return 0;
        }
        return encryptTable("question", QUESTION_COLUMNS) + encryptTable("question_option", OPTION_COLUMNS);
    }

    private int encryptTable(String table, String[] columns) {
        StringBuilder where = new StringBuilder();
        for (String c : columns) {
            if (where.length() > 0) {
                where.append(" OR ");
            }
            where.append("(").append(c).append(" IS NOT NULL AND ").append(c).append(" <> '' AND ")
                    .append(c).append(" NOT LIKE 'enc:v1:%')");
        }
        String select = "SELECT id, " + String.join(", ", columns) + " FROM " + table + " WHERE " + where;
        StringBuilder set = new StringBuilder();
        for (String c : columns) {
            if (set.length() > 0) {
                set.append(", ");
            }
            set.append(c).append(" = ?");
        }
        String update = "UPDATE " + table + " SET " + set + " WHERE id = ?";
        int count = 0;
        List<Map<String, Object>> found = jdbc.queryForList(select);
        for (Map<String, Object> row : found) {
            Object[] params = new Object[columns.length + 1];
            for (int i = 0; i < columns.length; i++) {
                Object v = row.get(columns[i]);
                String text = v == null ? null : v.toString();
                params[i] = (text == null || text.isEmpty()) ? text : ContentCipher.encrypt(text);
            }
            params[columns.length] = row.get("id");
            jdbc.update(update, params);
            count++;
        }
        return count;
    }
}
