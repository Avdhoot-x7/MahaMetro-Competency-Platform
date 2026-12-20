package in.mahametro.competency.reporting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Pre-aggregated competency profile summary for an employee.
 * Powers high-performance dashboards, filtering, and reporting across 25,000 staff.
 */
@Entity
@Table(name = "profile_summary")
public class ProfileSummary {

    @Id
    @Column(name = "employee_id")
    private Long employeeId;

    @Column(nullable = false, length = 20)
    private String readiness = "Not assessed";
    private String testOutcome;

    @Column(name = "index_pct", precision = 5, scale = 1)
    private java.math.BigDecimal indexPct;

    @Column(name = "assessed_count", nullable = false)
    private int assessedCount;

    @Column(name = "gaps_count", nullable = false)
    private int gapsCount;

    @Column(name = "safety_gates", nullable = false)
    private int safetyGates;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "moderation_status", nullable = false, length = 24)
    private String moderationStatus = "RELEASED";

    @Column(name = "moderated_by", length = 30)
    private String moderatedBy;

    @Column(name = "moderated_at")
    private LocalDateTime moderatedAt;

    @Column(name = "moderation_note", length = 500)
    private String moderationNote;

    @Column(name = "safety_duty_blocked", nullable = false)
    private boolean safetyDutyBlocked = false;

    @Column(name = "safety_gate_opened_at")
    private LocalDateTime safetyGateOpenedAt;

    @Column(name = "safety_gate_closed_at")
    private LocalDateTime safetyGateClosedAt;

    @Column(name = "safety_gate_closed_by", length = 30)
    private String safetyGateClosedBy;

    @Column(name = "closure_notes", length = 1000)
    private String closureNotes;

    protected ProfileSummary() {
    }

    public ProfileSummary(Long employeeId, String readiness, Double indexPct, int assessedCount, int gapsCount, int safetyGates) {
        this.employeeId = employeeId;
        this.readiness = readiness != null ? readiness : "Not assessed";
        this.indexPct = indexPct != null ? java.math.BigDecimal.valueOf(indexPct) : null;
        this.assessedCount = assessedCount;
        this.gapsCount = gapsCount;
        this.safetyGates = safetyGates;
        this.updatedAt = LocalDateTime.now();
    }

    @PrePersist
    @PreUpdate
    void onSave() {
        this.updatedAt = LocalDateTime.now();
    }

    public Long getEmployeeId() { return employeeId; }
    public void setEmployeeId(Long employeeId) { this.employeeId = employeeId; }

    public String getReadiness() { return readiness; }
    public void setReadiness(String readiness) { this.readiness = readiness != null ? readiness : "Not assessed"; }

    public Double getIndexPct() { return indexPct != null ? indexPct.doubleValue() : null; }
    public void setIndexPct(Double indexPct) { this.indexPct = indexPct != null ? java.math.BigDecimal.valueOf(indexPct) : null; }
    public java.math.BigDecimal getIndexPctBigDecimal() { return indexPct; }
    public void setIndexPctBigDecimal(java.math.BigDecimal indexPct) { this.indexPct = indexPct; }

    public int getAssessedCount() { return assessedCount; }
    public void setAssessedCount(int assessedCount) { this.assessedCount = assessedCount; }

    public int getGapsCount() { return gapsCount; }
    public void setGapsCount(int gapsCount) { this.gapsCount = gapsCount; }

    public int getSafetyGates() { return safetyGates; }
    public void setSafetyGates(int safetyGates) { this.safetyGates = safetyGates; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public String getModerationStatus() { return moderationStatus != null ? moderationStatus : "RELEASED"; }
    public void setModerationStatus(String moderationStatus) { this.moderationStatus = moderationStatus != null ? moderationStatus : "RELEASED"; }

    public String getModeratedBy() { return moderatedBy; }
    public void setModeratedBy(String moderatedBy) { this.moderatedBy = moderatedBy; }

    public LocalDateTime getModeratedAt() { return moderatedAt; }
    public void setModeratedAt(LocalDateTime moderatedAt) { this.moderatedAt = moderatedAt; }

    public String getTestOutcome() { return testOutcome; }
    public void setTestOutcome(String testOutcome) { this.testOutcome = testOutcome; }
    public String getModerationNote() { return moderationNote; }
    public void setModerationNote(String moderationNote) { this.moderationNote = moderationNote; }

    public boolean isSafetyDutyBlocked() { return safetyDutyBlocked; }
    public void setSafetyDutyBlocked(boolean safetyDutyBlocked) { this.safetyDutyBlocked = safetyDutyBlocked; }

    public LocalDateTime getSafetyGateOpenedAt() { return safetyGateOpenedAt; }
    public void setSafetyGateOpenedAt(LocalDateTime safetyGateOpenedAt) { this.safetyGateOpenedAt = safetyGateOpenedAt; }

    public LocalDateTime getSafetyGateClosedAt() { return safetyGateClosedAt; }
    public void setSafetyGateClosedAt(LocalDateTime safetyGateClosedAt) { this.safetyGateClosedAt = safetyGateClosedAt; }

    public String getSafetyGateClosedBy() { return safetyGateClosedBy; }
    public void setSafetyGateClosedBy(String safetyGateClosedBy) { this.safetyGateClosedBy = safetyGateClosedBy; }

    public String getClosureNotes() { return closureNotes; }
    public void setClosureNotes(String closureNotes) { this.closureNotes = closureNotes; }
}
