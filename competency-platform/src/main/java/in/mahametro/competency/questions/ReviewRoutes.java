package in.mahametro.competency.questions;

import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.framework.SubCompetencyRepository;
import org.springframework.stereotype.Component;

/**
 * Review routes by risk (QB spec section 11, step 7; SRS QB-08):
 *
 * <table>
 *   <tr><th>Item</th><th>Content and key</th><th>Marathi</th><th>Approval</th></tr>
 *   <tr><td>Exam, safety-critical</td><td>2 SMEs, independently</td><td>Language editor</td><td>Cell</td></tr>
 *   <tr><td>Exam, other</td><td>1 SME + a second reviewer</td><td>Language editor</td><td>Cell</td></tr>
 *   <tr><td>Practice</td><td>1 SME</td><td>Language editor</td><td>none (the Cell samples 10%)</td></tr>
 * </table>
 *
 * The item stays SUBMITTED until the last stage is signed; the stage is worked out from the sign-offs recorded.
 */
@Component
public class ReviewRoutes {

    public static final String STAGE_SME = "SME";
    public static final String STAGE_SECOND = "SECOND";
    public static final String STAGE_LANGUAGE = "LANGUAGE";
    public static final String STAGE_CELL = "CELL";

    private final CompetencyRepository competencies;
    private final SubCompetencyRepository subCompetencies;

    public ReviewRoutes(CompetencyRepository competencies, SubCompetencyRepository subCompetencies) {
        this.competencies = competencies;
        this.subCompetencies = subCompetencies;
    }

    public boolean isSafetyCritical(Question q) {
        if (q.isNeedsSmeValidation()) return true;
        if (q.getSubCompetencyCode() != null) {
            var sub = subCompetencies.findById(q.getSubCompetencyCode()).orElse(null);
            if (sub != null && sub.isSafetyCritical()) return true;
        }
        return q.getCompetencyCode() != null
                && competencies.findById(q.getCompetencyCode()).map(c -> c.isSafetyCritical()).orElse(false);
    }

    /** Content reviewers needed: 2 for exam items (2 SMEs if safety-critical, else SME + peer), 1 for practice. */
    public int reviewersRequired(Question q) {
        return QuestionSeal.isPracticePool(q) ? 1 : 2;
    }

    public boolean needsCellApproval(Question q) {
        return !QuestionSeal.isPracticePool(q);
    }

    /** The stage waiting for a sign-off, or null when the item is not under review. */
    public String stage(Question q) {
        if (!Question.SUBMITTED.equalsIgnoreCase(q.getStatus())) return null;
        if (q.getSme1EmpId() == null) return STAGE_SME;
        if (reviewersRequired(q) > 1 && q.getSme2EmpId() == null) return STAGE_SECOND;
        if (q.getLanguageEmpId() == null) return STAGE_LANGUAGE;
        return STAGE_CELL;
    }

    /** Plain words for the stage, e.g. "Second review (2 SMEs, safety-critical)". */
    public String stageLabel(Question q) {
        String stage = stage(q);
        if (stage == null) return q.getLifecycleStage();
        return switch (stage) {
            case STAGE_SME -> "SME review";
            case STAGE_SECOND -> isSafetyCritical(q) ? "Second SME review (safety-critical)" : "Peer review";
            case STAGE_LANGUAGE -> "Language review";
            default -> "Cell approval";
        };
    }
}
