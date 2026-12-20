package in.mahametro.competency.questions;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.core.NumberingService;
import in.mahametro.competency.framework.SubCompetency;
import in.mahametro.competency.framework.SubCompetencyRepository;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * Item codes follow the sub-competency codes of the role-marking workbook
 * (MahaMetro_SubCompetency_Role_Marking.xlsx): sub-competency code - DoD - serial, e.g. D07.3-4-0118
 * means sub-competency D07.3, DoD 4, item 118. The serial is counted per competency, so it never repeats
 * within a competency. Codes in the older SRS shape (D07-03-4-0118) are still recognised.
 *
 * An item gets its code once it is tagged with a sub-competency and a DoD. Until it is approved, changing the
 * tags gives it a new code to match. After approval the code stays fixed even if the DoD is later revised, so
 * reports and audit lines keep pointing at the same item. Older items keep their old code until they are tagged.
 */
@Service
public class ItemCodeService {

    private final NumberingService numbering;
    private final SubCompetencyRepository subCompetencies;
    private final QuestionRepository questions;
    private final AuditService audit;

    public ItemCodeService(NumberingService numbering, SubCompetencyRepository subCompetencies,
                           QuestionRepository questions, AuditService audit) {
        this.numbering = numbering;
        this.subCompetencies = subCompetencies;
        this.questions = questions;
        this.audit = audit;
    }

    /** The code prefix for the item's tags, or null when it is not fully tagged. */
    public String prefixFor(Question q) {
        if (q.getSubCompetencyCode() == null || q.getDod() == null) {
            return null;
        }
        SubCompetency sub = subCompetencies.findById(q.getSubCompetencyCode()).orElse(null);
        if (sub == null || !sub.getCompetencyCode().equalsIgnoreCase(q.getCompetencyCode())) {
            return null;
        }
        return prefix(sub.getCode(), q.getDod());
    }

    /** e.g. prefix("D07.3", 4) = "D07.3-4". */
    static String prefix(String subCompetencyCode, int dod) {
        return subCompetencyCode.trim().toUpperCase(Locale.ROOT) + "-" + dod;
    }

    /**
     * Gives the item a QB-12 code if its tags call for one. Does not save the item.
     *
     * @return true when the code changed
     */
    public boolean assignIfNeeded(Question q, String actorEmpId) {
        String prefix = prefixFor(q);
        if (prefix == null) {
            return false;
        }
        if (q.hasStructuredCode()) {
            if (q.getCode().startsWith(prefix + "-")) {
                return false;
            }
            String s = q.getStatus() == null ? "" : q.getStatus().toUpperCase(Locale.ROOT);
            if (Question.APPROVED.equals(s) || Question.RETIRED.equals(s)) {
                return false;
            }
        }
        String counter = "ITEM:" + q.getCompetencyCode().trim().toUpperCase(Locale.ROOT);
        String newCode;
        do {
            newCode = prefix + "-" + String.format(Locale.ROOT, "%04d", numbering.next(counter));
        } while (questions.existsByCode(newCode));
        String oldCode = q.getCode();
        q.setCode(newCode);
        audit.record(actorEmpId, "question_recoded", "question", newCode, "was " + oldCode);
        return true;
    }
}
