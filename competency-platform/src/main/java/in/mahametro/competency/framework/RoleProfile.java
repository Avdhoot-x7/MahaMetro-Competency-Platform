package in.mahametro.competency.framework;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** The base level (1 to 5) a role family needs in one competency. */
@Entity
@Table(name = "role_profile")
public class RoleProfile {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PENDING_HOD = "PENDING_HOD";
    public static final String STATUS_APPROVED = "APPROVED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String roleFamilyCode;
    private String competencyCode;
    private int baseLevel;
    private String approvedBy;
    private LocalDateTime approvedAt;
    private String approvalStatus = STATUS_APPROVED;
    private Integer pendingBaseLevel;
    private String proposedBy;
    private LocalDateTime proposedAt;
    private LocalDateTime expiresAt;

    protected RoleProfile() {
    }

    public RoleProfile(String roleFamilyCode, String competencyCode, int baseLevel) {
        this.roleFamilyCode = roleFamilyCode;
        this.competencyCode = competencyCode;
        this.baseLevel = baseLevel;
    }

    public Long getId() { return id; }
    public String getRoleFamilyCode() { return roleFamilyCode; }
    public String getCompetencyCode() { return competencyCode; }
    public int getBaseLevel() { return baseLevel; }
    public void setBaseLevel(int baseLevel) { this.baseLevel = baseLevel; }
    public String getApprovedBy() { return approvedBy; }
    public LocalDateTime getApprovedAt() { return approvedAt; }
    public String getApprovalStatus() { return approvalStatus != null ? approvalStatus : STATUS_APPROVED; }
    public void setApprovalStatus(String approvalStatus) { this.approvalStatus = approvalStatus; }
    public Integer getPendingBaseLevel() { return pendingBaseLevel; }
    public void setPendingBaseLevel(Integer pendingBaseLevel) { this.pendingBaseLevel = pendingBaseLevel; }
    public String getProposedBy() { return proposedBy; }
    public void setProposedBy(String proposedBy) { this.proposedBy = proposedBy; }
    public LocalDateTime getProposedAt() { return proposedAt; }
    public void setProposedAt(LocalDateTime proposedAt) { this.proposedAt = proposedAt; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }

    public boolean isExpiredOrExpiringSoon() {
        return expiresAt != null && expiresAt.isBefore(LocalDateTime.now().plusDays(30));
    }

    public void propose(int proposedLevel, String empId) {
        this.pendingBaseLevel = proposedLevel;
        this.proposedBy = empId;
        this.proposedAt = LocalDateTime.now();
        this.approvalStatus = STATUS_PENDING_HOD;
    }

    public void approve(String empId) {
        if (this.pendingBaseLevel != null) {
            this.baseLevel = this.pendingBaseLevel;
            this.pendingBaseLevel = null;
        }
        this.approvedBy = empId;
        this.approvedAt = LocalDateTime.now();
        this.expiresAt = this.approvedAt.plusYears(1);
        this.approvalStatus = STATUS_APPROVED;
    }

    public void rejectProposal() {
        this.pendingBaseLevel = null;
        this.approvalStatus = STATUS_APPROVED;
    }
}
