package in.mahametro.competency.questions;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** Exclusive section lock so concurrent Programmers or Approvers do not collide on the same section. */
@Entity
@Table(name = "section_lock")
public class SectionLock {

    public static final String ROLE_PROGRAMMER = "PROGRAMMER";
    public static final String ROLE_APPROVER = "APPROVER";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String roleKind;
    private String sectionKey;
    private String lockedByEmpId;
    private String lockedByName = "";
    private String notes = "";
    private LocalDateTime lockedAt;

    protected SectionLock() {}

    public SectionLock(String roleKind, String sectionKey, String lockedByEmpId, String lockedByName, String notes) {
        this.roleKind = roleKind;
        this.sectionKey = sectionKey;
        this.lockedByEmpId = lockedByEmpId;
        this.lockedByName = lockedByName != null ? lockedByName : "";
        this.notes = notes != null ? notes : "";
    }

    @PrePersist
    void onCreate() {
        if (lockedAt == null) lockedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getRoleKind() { return roleKind; }
    public String getSectionKey() { return sectionKey; }
    public String getLockedByEmpId() { return lockedByEmpId; }
    public void setLockedByEmpId(String lockedByEmpId) { this.lockedByEmpId = lockedByEmpId; }
    public String getLockedByName() { return lockedByName; }
    public void setLockedByName(String lockedByName) { this.lockedByName = lockedByName; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public LocalDateTime getLockedAt() { return lockedAt; }
    public void setLockedAt(LocalDateTime lockedAt) { this.lockedAt = lockedAt; }
}
