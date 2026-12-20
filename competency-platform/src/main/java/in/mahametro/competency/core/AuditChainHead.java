package in.mahametro.competency.core;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The single row that remembers the newest audit line, so every new line can be chained to it. */
@Entity
@Table(name = "audit_chain_head")
public class AuditChainHead {

    @Id
    private Integer id;
    private Long lastId = 0L;
    private String lastHash = "";

    protected AuditChainHead() {
    }

    public AuditChainHead(Integer id) {
        this.id = id;
    }

    public Integer getId() { return id; }
    public Long getLastId() { return lastId; }
    public void setLastId(Long lastId) { this.lastId = lastId; }
    public String getLastHash() { return lastHash; }
    public void setLastHash(String lastHash) { this.lastHash = lastHash == null ? "" : lastHash; }
}
