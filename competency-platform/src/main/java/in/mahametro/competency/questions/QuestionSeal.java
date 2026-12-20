package in.mahametro.competency.questions;

import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * The sealing rule for the official question bank.
 *
 * Once an exam-pool question is approved it is sealed: nobody (super admin, Assessment Cell, subject expert,
 * proctor) can read or edit its wording, options or solution through the application again. Staff screens show
 * only its code, competency, topic, difficulty and statistics. The text is used only to build a candidate's
 * paper. A sealed item can be retired, never edited or moved back to draft; a fix means writing a new item.
 *
 * Practice-pool items are never sealed, because practice shows answers and explanations by design, and that is
 * exactly why practice and exam pools never share a question.
 *
 * Templates call this as {@code ${@questionSeal.isSealed(q)}}.
 */
@Component("questionSeal")
public class QuestionSeal {

    public static final String POOL_EXAM = "exam";
    public static final String POOL_PRACTICE = "practice";

    /** Text shown wherever sealed wording would otherwise appear. */
    public static final String SEALED_PLACEHOLDER = "Sealed exam item: content hidden after approval";

    public static String normalisePool(String pool) {
        String p = pool == null ? "" : pool.trim().toLowerCase(Locale.ROOT);
        return POOL_PRACTICE.equals(p) ? POOL_PRACTICE : POOL_EXAM;
    }

    public static boolean isPracticePool(Question q) {
        return q != null && POOL_PRACTICE.equals(normalisePool(q.getPool()));
    }

    public static boolean isExamPool(Question q) {
        return q != null && !isPracticePool(q);
    }

    /** Approved (or later retired) exam-pool items are sealed. */
    public static boolean sealed(Question q) {
        if (q == null || !isExamPool(q)) {
            return false;
        }
        String s = q.getStatus() == null ? "" : q.getStatus().trim().toUpperCase(Locale.ROOT);
        return Question.APPROVED.equals(s) || Question.RETIRED.equals(s);
    }

    /** Instance form for templates. */
    public boolean isSealed(Question q) {
        return sealed(q);
    }
}
