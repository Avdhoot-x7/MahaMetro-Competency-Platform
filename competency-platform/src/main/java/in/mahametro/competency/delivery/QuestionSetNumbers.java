package in.mahametro.competency.delivery;

import in.mahametro.competency.core.NumberingService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.tests.AssessmentTest;
import java.time.LocalDateTime;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * Numbers for papers and instances (SRS v4 section 6.4).
 *
 * <ul>
 *   <li>Question set number (QB-14): role family - P or F - cycle - serial, e.g. {@code COM-F-2026H2-000342}.
 *       The serial is one platform-wide counter, so the number is unique across the platform.</li>
 *   <li>Instance ID (QB-13): item code + a unique instance serial, e.g. {@code D07-03-4-0118-I000981}.
 *       The serial is the instance's own row id, which is never reused.</li>
 * </ul>
 */
@Service
public class QuestionSetNumbers {

    static final String QSET_KEY = "QSET";

    private final NumberingService numbering;

    public QuestionSetNumbers(NumberingService numbering) {
        this.numbering = numbering;
    }

    public String nextQuestionSetNo(AssessmentTest test, Employee candidate, LocalDateTime at) {
        return format(candidate.getRoleFamilyCode(), test.isPractice(), at, numbering.next(QSET_KEY));
    }

    static String format(String roleFamily, boolean practice, LocalDateTime at, long serial) {
        String family = roleFamily == null || roleFamily.isBlank()
                ? "GEN" : roleFamily.trim().toUpperCase(Locale.ROOT);
        return family + "-" + (practice ? "P" : "F") + "-" + cycle(at) + "-" + String.format(Locale.ROOT, "%06d", serial);
    }

    /** Half-year assessment cycle, e.g. 2026H2. */
    static String cycle(LocalDateTime at) {
        return at.getYear() + (at.getMonthValue() <= 6 ? "H1" : "H2");
    }

    public static String instanceCode(Question question, AttemptItem item) {
        String itemCode = question != null && question.getCode() != null ? question.getDisplayCode() : "Q" + item.getQuestionId();
        return itemCode + "-I" + String.format(Locale.ROOT, "%06d", item.getId());
    }
}
