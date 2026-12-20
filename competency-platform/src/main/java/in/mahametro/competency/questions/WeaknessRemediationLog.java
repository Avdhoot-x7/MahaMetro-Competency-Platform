package in.mahametro.competency.questions;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** Logs automated closed-loop remediation batches generated from employee wrong-answer telemetry. */
@Entity
@Table(name = "weakness_remediation_log")
public class WeaknessRemediationLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String sectionKey;
    private String competencyCode = "";
    private String department = "";
    private String misconceptionSummary = "";
    private double errorRatePct = 0.0;
    private int generatedCount = 0;
    private String triggeredBy = "";
    private LocalDateTime createdAt;

    protected WeaknessRemediationLog() {}

    public WeaknessRemediationLog(String sectionKey, String competencyCode, String department,
                                  String misconceptionSummary, double errorRatePct, int generatedCount, String triggeredBy) {
        this.sectionKey = sectionKey;
        this.competencyCode = competencyCode != null ? competencyCode : "";
        this.department = department != null ? department : "";
        this.misconceptionSummary = misconceptionSummary != null ? misconceptionSummary : "";
        this.errorRatePct = errorRatePct;
        this.generatedCount = generatedCount;
        this.triggeredBy = triggeredBy != null ? triggeredBy : "";
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getSectionKey() { return sectionKey; }
    public String getCompetencyCode() { return competencyCode; }
    public String getDepartment() { return department; }
    public String getMisconceptionSummary() { return misconceptionSummary; }
    public double getErrorRatePct() { return errorRatePct; }
    public int getGeneratedCount() { return generatedCount; }
    public String getTriggeredBy() { return triggeredBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
