package in.mahametro.competency.core;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** One line of the audit trail: who did what to which record. */
@Entity
@Table(name = "audit_log")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private LocalDateTime at = LocalDateTime.now();
    private String actor = "";
    private String action;
    private String entity = "";
    private String entityId = "";
    private String detail = "";
    /** Fingerprint of the previous audit line (blank for lines written before the chain existed). */
    private String prevHash = "";
    /** Fingerprint of this line: SHA-256 over prevHash and every field below. */
    private String rowHash = "";

    protected AuditLog() {
    }

    public AuditLog(String actor, String action, String entity, String entityId, String detail) {
        this.actor = actor;
        this.action = action;
        this.entity = entity;
        this.entityId = entityId;
        this.detail = detail;
    }

    public String getPrevHash() { return prevHash; }
    public void setPrevHash(String prevHash) { this.prevHash = prevHash == null ? "" : prevHash; }
    public String getRowHash() { return rowHash; }
    public void setRowHash(String rowHash) { this.rowHash = rowHash == null ? "" : rowHash; }
    public void setAt(LocalDateTime at) { this.at = at; }

    public Long getId() { return id; }
    public LocalDateTime getAt() { return at; }
    public String getActor() { return actor; }
    public String getAction() { return action; }
    public String getEntity() { return entity; }
    public String getEntityId() { return entityId; }
    public String getDetail() { return detail; }
}
