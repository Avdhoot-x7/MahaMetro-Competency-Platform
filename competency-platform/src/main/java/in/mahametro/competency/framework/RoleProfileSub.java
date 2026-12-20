package in.mahametro.competency.framework;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Required level (0 = not required, 1 to 5) of one role family in one sub-competency,
 * as marked by SME panels in the role-marking workbook. Changes need HoD approval (SRS MD-07),
 * so imported or edited values wait as PENDING_HOD until approved.
 */
@Entity
@Table(name = "role_profile_sub")
public class RoleProfileSub {

    public static final String STATUS_PENDING_HOD = "PENDING_HOD";
    public static final String STATUS_APPROVED = "APPROVED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String roleFamilyCode;
    private String subCompetencyCode;
    private int requiredLevel;
    private String approvalStatus = STATUS_PENDING_HOD;
    private String source = "manual";
    private String importBatch;
    private int versionNo = 1;
    private String proposedBy;
    private LocalDateTime proposedAt;
    private String approvedBy;
    private LocalDateTime approvedAt;

    protected RoleProfileSub() {
    }

    public RoleProfileSub(String roleFamilyCode, String subCompetencyCode, int requiredLevel) {
        this.roleFamilyCode = roleFamilyCode;
        this.subCompetencyCode = subCompetencyCode;
        this.requiredLevel = requiredLevel;
    }

    public Long getId() { return id; }
    public String getRoleFamilyCode() { return roleFamilyCode; }
    public String getSubCompetencyCode() { return subCompetencyCode; }
    public int getRequiredLevel() { return requiredLevel; }
    public String getApprovalStatus() { return approvalStatus; }
    public boolean isPending() { return STATUS_PENDING_HOD.equals(approvalStatus); }
    public String getSource() { return source; }
    public String getImportBatch() { return importBatch; }
    public int getVersionNo() { return versionNo; }
    public String getProposedBy() { return proposedBy; }
    public LocalDateTime getProposedAt() { return proposedAt; }
    public String getApprovedBy() { return approvedBy; }
    public LocalDateTime getApprovedAt() { return approvedAt; }

    /** Records a new proposed level. Returns false when nothing changed. */
    public boolean propose(int level, String empId, String source, String batch) {
        int bounded = Math.max(0, Math.min(5, level));
        if (id != null && bounded == requiredLevel) {
            return false;
        }
        if (id != null) {
            versionNo++;
        }
        this.requiredLevel = bounded;
        this.source = source;
        this.importBatch = batch;
        this.proposedBy = empId;
        this.proposedAt = LocalDateTime.now();
        this.approvalStatus = STATUS_PENDING_HOD;
        this.approvedBy = null;
        this.approvedAt = null;
        return true;
    }

    public void approve(String empId) {
        this.approvedBy = empId;
        this.approvedAt = LocalDateTime.now();
        this.approvalStatus = STATUS_APPROVED;
    }
}
