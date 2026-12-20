package in.mahametro.competency.access;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Tracks incoming login, registration, account unlock, password reset, role change,
 * HR metadata correction, and exam appeal requests pending Administrator review (Accept / Deny).
 */
@Entity
@Table(name = "access_request")
public class AccessRequest {

    public static final String TYPE_NEW_ACCOUNT = "NEW_ACCOUNT";
    public static final String TYPE_UNLOCK_ACCOUNT = "UNLOCK_ACCOUNT";
    public static final String TYPE_PASSWORD_RESET = "PASSWORD_RESET";
    public static final String TYPE_PROFILE_CHANGE = "PROFILE_CHANGE";
    public static final String TYPE_ROLE_REQUEST = "ROLE_REQUEST";
    public static final String TYPE_EXAM_REOPEN = "EXAM_REOPEN";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_DENIED = "DENIED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String requestType;
    private String empId = "";
    private String requesterName = "";
    private String email = "";
    private String mobile = "";
    private boolean emailVerified;
    private boolean mobileVerified;
    private String department = "";
    private String designation = "";
    private String requestedRole = "";
    private Long targetId;
    private String payloadJson = "";
    private String reason = "";
    private String status = STATUS_PENDING;
    private String reviewedBy = "";
    private String reviewNote = "";
    private LocalDateTime reviewedAt;
    private LocalDateTime createdAt;

    protected AccessRequest() {
    }

    public AccessRequest(String requestType, String empId, String requesterName, String reason) {
        this.requestType = requestType;
        this.empId = empId != null ? empId.trim() : "";
        this.requesterName = requesterName != null ? requesterName.trim() : "";
        this.reason = reason != null ? reason.trim() : "";
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    public Long getId() { return id; }
    public String getRequestType() { return requestType; }
    public void setRequestType(String requestType) { this.requestType = requestType; }
    public String getEmpId() { return empId; }
    public void setEmpId(String empId) { this.empId = empId != null ? empId : ""; }
    public String getRequesterName() { return requesterName; }
    public void setRequesterName(String requesterName) { this.requesterName = requesterName != null ? requesterName : ""; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email != null ? email : ""; }
    public boolean isEmailVerified() { return emailVerified; }
    public void setEmailVerified(boolean emailVerified) { this.emailVerified = emailVerified; }
    public boolean isMobileVerified() { return mobileVerified; }
    public void setMobileVerified(boolean mobileVerified) { this.mobileVerified = mobileVerified; }
    public String getMobile() { return mobile; }
    public void setMobile(String mobile) { this.mobile = mobile != null ? mobile : ""; }
    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department != null ? department : ""; }
    public String getDesignation() { return designation; }
    public void setDesignation(String designation) { this.designation = designation != null ? designation : ""; }
    public String getRequestedRole() { return requestedRole; }
    public void setRequestedRole(String requestedRole) { this.requestedRole = requestedRole != null ? requestedRole : ""; }
    public Long getTargetId() { return targetId; }
    public void setTargetId(Long targetId) { this.targetId = targetId; }
    public String getPayloadJson() { return payloadJson; }
    public void setPayloadJson(String payloadJson) { this.payloadJson = payloadJson != null ? payloadJson : ""; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason != null ? reason : ""; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getReviewedBy() { return reviewedBy; }
    public void setReviewedBy(String reviewedBy) { this.reviewedBy = reviewedBy != null ? reviewedBy : ""; }
    public String getReviewNote() { return reviewNote; }
    public void setReviewNote(String reviewNote) { this.reviewNote = reviewNote != null ? reviewNote : ""; }
    public LocalDateTime getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(LocalDateTime reviewedAt) { this.reviewedAt = reviewedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
