package in.mahametro.competency.framework;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * A learning point inside a competency, e.g. D07.3 Brake and pneumatic systems (SRS v4 Appendix A).
 * Each one is a unit of coverage for the question bank. maxDod is a ceiling: items exist from DoD 1 up to it.
 */
@Entity
@Table(name = "sub_competency")
public class SubCompetency {

    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_PROPOSED = "PROPOSED";

    @Id
    private String code;
    private String competencyCode;
    private int seq;
    private String nameEn;
    private String nameMr = "";
    private boolean safetyCritical;
    private int maxDod;
    private String highDodTask = "";
    private String referenceDocs;
    private String misconceptions;
    private String status = STATUS_APPROVED;
    private int versionNo = 1;
    private String updatedBy;
    private LocalDateTime updatedAt;

    protected SubCompetency() {
    }

    public SubCompetency(String code, String competencyCode, int seq, String nameEn, int maxDod) {
        this.code = code;
        this.competencyCode = competencyCode;
        this.seq = seq;
        this.nameEn = nameEn;
        this.maxDod = maxDod;
    }

    public String getCode() { return code; }
    public String getCompetencyCode() { return competencyCode; }
    public int getSeq() { return seq; }
    public String getNameEn() { return nameEn; }
    public void setNameEn(String nameEn) { this.nameEn = nameEn; }
    public String getNameMr() { return nameMr != null ? nameMr : ""; }
    public void setNameMr(String nameMr) { this.nameMr = nameMr != null ? nameMr : ""; }
    /** Marathi name, or the English one until the language editor has supplied it. */
    public String getDisplayNameMr() { return getNameMr().isBlank() ? nameEn : nameMr; }
    public boolean isSafetyCritical() { return safetyCritical; }
    public void setSafetyCritical(boolean safetyCritical) { this.safetyCritical = safetyCritical; }
    public int getMaxDod() { return maxDod; }
    public void setMaxDod(int maxDod) { this.maxDod = Math.max(1, Math.min(5, maxDod)); }
    public String getHighDodTask() { return highDodTask != null ? highDodTask : ""; }
    public void setHighDodTask(String highDodTask) { this.highDodTask = highDodTask != null ? highDodTask : ""; }
    public String getReferenceDocs() { return referenceDocs != null ? referenceDocs : ""; }
    public void setReferenceDocs(String referenceDocs) { this.referenceDocs = referenceDocs; }
    public String getMisconceptions() { return misconceptions != null ? misconceptions : ""; }
    public void setMisconceptions(String misconceptions) { this.misconceptions = misconceptions; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public boolean isProposed() { return STATUS_PROPOSED.equals(status); }
    public int getVersionNo() { return versionNo; }
    public String getUpdatedBy() { return updatedBy; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }

    /** Number of non-blank lines in the misconception library (the spec asks for 10 to 20). */
    public int getMisconceptionCount() {
        return (int) getMisconceptions().lines().filter(l -> !l.isBlank()).count();
    }

    public int getReferenceCount() {
        return (int) getReferenceDocs().lines().filter(l -> !l.isBlank()).count();
    }

    public void touch(String empId) {
        this.versionNo++;
        this.updatedBy = empId;
        this.updatedAt = LocalDateTime.now();
    }
}
