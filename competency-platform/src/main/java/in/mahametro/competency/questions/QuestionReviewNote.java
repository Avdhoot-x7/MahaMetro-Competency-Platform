package in.mahametro.competency.questions;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** One review decision on an item, with its reason code (SRS GEN-03). Reasons for rejection feed later prompts. */
@Entity
@Table(name = "question_review_note")
public class QuestionReviewNote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long questionId;
    private String competencyCode;
    private String subCompetencyCode;
    private String origin = "";
    private String reviewerEmpId;
    private String stage;
    private String decision;
    private String reasonCode;
    @Column(name = "comment_text")
    private String commentText = "";
    private LocalDateTime createdAt;

    protected QuestionReviewNote() {
    }

    public QuestionReviewNote(Question q, String reviewerEmpId, String stage, String decision, String reasonCode,
                              String comment) {
        this.questionId = q.getId();
        this.competencyCode = q.getCompetencyCode();
        this.subCompetencyCode = q.getSubCompetencyCode();
        this.origin = q.getOrigin() == null ? "" : q.getOrigin();
        this.reviewerEmpId = reviewerEmpId;
        this.stage = stage;
        this.decision = decision;
        this.reasonCode = reasonCode == null || reasonCode.isBlank() ? null : reasonCode.trim();
        String c = comment == null ? "" : comment.trim();
        this.commentText = c.length() > 1000 ? c.substring(0, 1000) : c;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getQuestionId() { return questionId; }
    public String getCompetencyCode() { return competencyCode; }
    public String getSubCompetencyCode() { return subCompetencyCode; }
    public String getOrigin() { return origin; }
    public String getReviewerEmpId() { return reviewerEmpId; }
    public String getStage() { return stage; }
    public String getDecision() { return decision; }
    public String getReasonCode() { return reasonCode; }
    public String getCommentText() { return commentText; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public boolean isNegative() { return "REJECT".equals(decision) || "SEND_BACK".equals(decision); }
}
