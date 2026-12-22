package in.mahametro.competency.employees;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** One member of staff. empId is the SAP personnel number and is the login name. */
@Entity
@Table(name = "employee")
public class Employee {

    public static final String CAT_OPERATIONAL_STAFF = "OPERATIONAL_STAFF";
    public static final String CAT_GOVERNANCE_STAFF = "GOVERNANCE_STAFF";
    public static final String CAT_SYSTEM_ADMIN = "SYSTEM_ADMIN";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String empId;
    private String nameEn;
    private String nameMr = "";
    private String email = "";
    private String mobile = "";
    private String designation = "";
    private String department = "";
    private String location = "";
    private Integer age;
    private String sector = "";
    private String roleFamilyCode;
    private String gradeCode;
    private String reportingOfficer = "";
    private String preferredLang = "en";
    private int extraTimePct;
    private String passwordHash;
    private boolean active = true;
    private String accountCategory = CAT_OPERATIONAL_STAFF;
    @jakarta.persistence.Column(name = "is_assessee")
    private boolean assessee = true;
    /** Practical rating from another platform, out of 100. Null = not received yet (counted as full marks). */
    @jakarta.persistence.Column(name = "external_practical_rating")
    private java.math.BigDecimal externalPracticalRating;
    private LocalDateTime consentAt;
    private LocalDateTime lastLogin;
    private String source = "manual";
    private int failedLogins;
    private LocalDateTime lockedUntil;
    @jakarta.persistence.Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword = false;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    protected Employee() {
    }

    public Employee(String empId, String nameEn) {
        this.empId = empId;
        this.nameEn = nameEn;
    }

    @PrePersist
    void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getEmpId() { return empId; }
    public String getNameEn() { return nameEn; }
    public void setNameEn(String nameEn) { this.nameEn = nameEn; }
    public String getNameMr() { return nameMr; }
    public void setNameMr(String nameMr) { this.nameMr = nameMr; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getMobile() { return mobile; }
    public void setMobile(String mobile) { this.mobile = mobile; }
    public String getDesignation() { return designation; }
    public void setDesignation(String designation) { this.designation = designation; }
    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }
    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }
    public Integer getAge() { return age; }
    public void setAge(Integer age) { this.age = age; }
    public String getSector() { return sector; }
    public void setSector(String sector) { this.sector = sector != null ? sector : ""; }
    public String getRoleFamilyCode() { return roleFamilyCode; }
    public void setRoleFamilyCode(String roleFamilyCode) { this.roleFamilyCode = roleFamilyCode; }
    public String getGradeCode() { return gradeCode; }
    public void setGradeCode(String gradeCode) { this.gradeCode = gradeCode; }
    public String getReportingOfficer() { return reportingOfficer; }
    public void setReportingOfficer(String reportingOfficer) { this.reportingOfficer = reportingOfficer; }
    public String getPreferredLang() { return preferredLang; }
    public void setPreferredLang(String preferredLang) { this.preferredLang = preferredLang; }
    public int getExtraTimePct() { return extraTimePct; }
    public void setExtraTimePct(int extraTimePct) { this.extraTimePct = extraTimePct; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public String getAccountCategory() { return accountCategory; }
    public void setAccountCategory(String accountCategory) { this.accountCategory = accountCategory != null ? accountCategory : CAT_OPERATIONAL_STAFF; }
    public boolean isAssessee() { return assessee; }
    public java.math.BigDecimal getExternalPracticalRating() { return externalPracticalRating; }
    public void setExternalPracticalRating(java.math.BigDecimal v) { this.externalPracticalRating = v; }
    /** Outside-platform practical rating used in the score: the stored value, or full marks (100) until one arrives. */
    public double effectiveExternalRating() {
        return externalPracticalRating == null ? 100.0 : Math.max(0, Math.min(100, externalPracticalRating.doubleValue()));
    }
    public void setAssessee(boolean assessee) { this.assessee = assessee; }
    public boolean isSystemAdmin() { return CAT_SYSTEM_ADMIN.equalsIgnoreCase(accountCategory) || "ADMIN".equalsIgnoreCase(empId); }
    public LocalDateTime getConsentAt() { return consentAt; }
    public void setConsentAt(LocalDateTime consentAt) { this.consentAt = consentAt; }
    public LocalDateTime getLastLogin() { return lastLogin; }
    public void setLastLogin(LocalDateTime lastLogin) { this.lastLogin = lastLogin; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public int getFailedLogins() { return failedLogins; }
    public void setFailedLogins(int failedLogins) { this.failedLogins = failedLogins; }
    public LocalDateTime getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(LocalDateTime lockedUntil) { this.lockedUntil = lockedUntil; }

    public boolean isLocked() {
        return lockedUntil != null && lockedUntil.isAfter(LocalDateTime.now());
    }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public boolean isMustChangePassword() { return mustChangePassword; }
    public void setMustChangePassword(boolean mustChangePassword) { this.mustChangePassword = mustChangePassword; }
}
