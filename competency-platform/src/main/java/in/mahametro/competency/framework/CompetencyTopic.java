package in.mahametro.competency.framework;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Topic or sub-topic under a sub-competency (SRS MD-03: Competency, Sub-competency, Topic, Sub-topic).
 * A row with no parent is a topic; a row with a parent is a sub-topic of it.
 */
@Entity
@Table(name = "competency_topic")
public class CompetencyTopic {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String subCompetencyCode;
    private Long parentId;
    private String code;
    private String nameEn;
    private String nameMr = "";
    private boolean active = true;

    protected CompetencyTopic() {
    }

    public CompetencyTopic(String subCompetencyCode, Long parentId, String code, String nameEn) {
        this.subCompetencyCode = subCompetencyCode;
        this.parentId = parentId;
        this.code = code;
        this.nameEn = nameEn;
    }

    public Long getId() { return id; }
    public String getSubCompetencyCode() { return subCompetencyCode; }
    public Long getParentId() { return parentId; }
    public boolean isSubTopic() { return parentId != null; }
    public String getCode() { return code; }
    public String getNameEn() { return nameEn; }
    public void setNameEn(String nameEn) { this.nameEn = nameEn; }
    public String getNameMr() { return nameMr != null ? nameMr : ""; }
    public void setNameMr(String nameMr) { this.nameMr = nameMr != null ? nameMr : ""; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
