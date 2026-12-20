package in.mahametro.competency.scoring;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * A supervisor's work score (1-10) for one team member, and where it is in the publish flow:
 * SCORED (supervisor saved it) -> SUBMITTED (sent to the HoD) -> PUBLISHED (HoD approved; results released),
 * or SENT_BACK (HoD returned it with a comment). VOID means the person changed supervisor or department
 * before it was published, so the new supervisor scores them afresh.
 */
@Entity
@Table(name = "team_rating")
public class TeamRating {

    public static final String SCORED = "SCORED";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String SENT_BACK = "SENT_BACK";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String VOID = "VOID";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long employeeId;
    private String supervisorEmpId;
    private String department = "";
    private int workScore;
    private String remark = "";
    private String status = SCORED;
    private String hodEmpId;
    private String hodComment = "";
    private LocalDateTime scoredAt;
    private LocalDateTime submittedAt;
    private LocalDateTime publishedAt;

    protected TeamRating() {
    }

    public TeamRating(Long employeeId, String supervisorEmpId, String department) {
        this.employeeId = employeeId;
        this.supervisorEmpId = supervisorEmpId;
        this.department = department == null ? "" : department;
    }

    public boolean isOpen() {
        return SCORED.equals(status) || SUBMITTED.equals(status) || SENT_BACK.equals(status);
    }

    public void score(int workScore, String remark) {
        this.workScore = workScore;
        this.remark = remark == null ? "" : remark.trim();
        this.status = SCORED;
        this.scoredAt = LocalDateTime.now();
    }

    public void submit() {
        this.status = SUBMITTED;
        this.submittedAt = LocalDateTime.now();
    }

    public void sendBack(String hodEmpId, String comment) {
        this.status = SENT_BACK;
        this.hodEmpId = hodEmpId;
        this.hodComment = comment == null ? "" : comment.trim();
    }

    public void publish(String hodEmpId, String comment) {
        this.status = PUBLISHED;
        this.hodEmpId = hodEmpId;
        if (comment != null && !comment.isBlank()) {
            this.hodComment = comment.trim();
        }
        this.publishedAt = LocalDateTime.now();
    }

    public void voidIt() {
        this.status = VOID;
    }

    public Long getId() { return id; }
    public Long getEmployeeId() { return employeeId; }
    public String getSupervisorEmpId() { return supervisorEmpId; }
    public String getDepartment() { return department; }
    public int getWorkScore() { return workScore; }
    public String getRemark() { return remark; }
    public String getStatus() { return status; }
    public String getHodEmpId() { return hodEmpId; }
    public String getHodComment() { return hodComment; }
    public LocalDateTime getScoredAt() { return scoredAt; }
    public LocalDateTime getSubmittedAt() { return submittedAt; }
    public LocalDateTime getPublishedAt() { return publishedAt; }
}
