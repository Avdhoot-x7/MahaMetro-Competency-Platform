package in.mahametro.competency.questions;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Review reason codes (SRS GEN-03) and the feedback loop: why reviewers rejected or returned drafts on a
 * competency or sub-competency is summarised and added to the next generation prompt.
 */
@Service
public class ReviewFeedbackService {

    /** Reason codes offered to reviewers, code to label. */
    public static final Map<String, String> REASONS;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("WRONG_KEY", "Key is wrong or disputable");
        m.put("NOT_IN_SOURCE", "Not supported by the reference text (R9)");
        m.put("NOT_JOB_SITUATION", "Not a real job situation / asks a definition (R1)");
        m.put("TWO_POINTS", "Tests more than one point (R2)");
        m.put("WEAK_DISTRACTOR", "Wrong options are not real mistakes (R3)");
        m.put("CLUEING", "Answer can be guessed from wording or length (R5, R7)");
        m.put("AMBIGUOUS", "Stem or options are ambiguous");
        m.put("LEVEL_MISMATCH", "DoD / level does not match the item");
        m.put("MARATHI", "Marathi is wrong or does not match the English (R10)");
        m.put("DUPLICATE", "Duplicates an existing item");
        m.put("SAFETY", "Safety content is unsafe or out of date");
        m.put("OTHER", "Other (see comment)");
        REASONS = java.util.Collections.unmodifiableMap(m);
    }

    private final QuestionReviewNoteRepository notes;

    public ReviewFeedbackService(QuestionReviewNoteRepository notes) {
        this.notes = notes;
    }

    public QuestionReviewNote record(Question q, String reviewerEmpId, String stage, String decision,
                                     String reasonCode, String comment) {
        String reason = reasonCode != null && REASONS.containsKey(reasonCode.trim()) ? reasonCode.trim() : null;
        return notes.save(new QuestionReviewNote(q, reviewerEmpId, stage, decision, reason, comment));
    }

    public List<QuestionReviewNote> history(Long questionId) {
        return notes.findByQuestionIdOrderByIdAsc(questionId);
    }

    /**
     * Prompt text listing the most common reasons reviewers rejected or returned drafts in the last 90 days,
     * for the sub-competency if given (else the competency), with a few of their comments. Empty when none.
     */
    public String promptFeedback(String competencyCode, String subCompetencyCode) {
        if (competencyCode == null) return "";
        List<QuestionReviewNote> recent = notes.findByCompetencyCodeAndCreatedAtAfterOrderByIdDesc(
                        competencyCode, LocalDateTime.now().minusDays(90)).stream()
                .filter(QuestionReviewNote::isNegative)
                .filter(n -> subCompetencyCode == null || subCompetencyCode.equals(n.getSubCompetencyCode()))
                .toList();
        if (recent.isEmpty()) return "";
        Map<String, Long> byReason = recent.stream()
                .collect(Collectors.groupingBy(n -> n.getReasonCode() == null ? "OTHER" : n.getReasonCode(),
                        LinkedHashMap::new, Collectors.counting()));
        StringBuilder sb = new StringBuilder("Reviewers recently rejected or returned drafts here for these reasons; avoid them:\n");
        byReason.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(5)
                .forEach(e -> sb.append("- ").append(REASONS.getOrDefault(e.getKey(), e.getKey()))
                        .append(" (").append(e.getValue()).append(")\n"));
        recent.stream().map(QuestionReviewNote::getCommentText).filter(c -> c != null && !c.isBlank())
                .distinct().limit(5)
                .forEach(c -> sb.append("  Reviewer: \"").append(c.length() > 200 ? c.substring(0, 200) : c).append("\"\n"));
        return sb.toString();
    }
}
