package in.mahametro.competency.framework;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One of the 44 approved competencies, or a proposed one (D32 to D39). category is Core, Behavioural or Domain. */
@Entity
@Table(name = "competency")
public class Competency {

    public static final String CORE = "Core";
    public static final String BEHAVIOURAL = "Behavioural";
    public static final String DOMAIN = "Domain";

    @Id
    private String code;
    private String nameEn;
    private String nameMr = "";
    private String category;
    private boolean safetyCritical;
    private String descriptionEn = "";
    private String descriptionMr = "";
    private String methods = "";
    private String status = "APPROVED";

    protected Competency() {
    }

    public Competency(String code, String nameEn, String category, boolean safetyCritical) {
        this.code = code;
        this.nameEn = nameEn;
        this.category = category;
        this.safetyCritical = safetyCritical;
    }

    public String getCode() { return code; }
    public String getNameEn() { return nameEn; }
    public void setNameEn(String nameEn) { this.nameEn = nameEn; }
    public String getNameMr() { return nameMr; }
    public void setNameMr(String nameMr) { this.nameMr = nameMr != null ? nameMr : ""; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public boolean isSafetyCritical() { return safetyCritical; }
    public void setSafetyCritical(boolean safetyCritical) { this.safetyCritical = safetyCritical; }
    public String getDescriptionEn() { return descriptionEn; }
    public void setDescriptionEn(String descriptionEn) { this.descriptionEn = descriptionEn != null ? descriptionEn : ""; }
    public String getDescriptionMr() { return descriptionMr; }
    public void setDescriptionMr(String descriptionMr) { this.descriptionMr = descriptionMr != null ? descriptionMr : ""; }
    public String getMethods() { return methods; }
    public String getStatus() { return status; }
    /** Proposed competencies (D32 to D39) wait for Maha Metro approval before items are generated. */
    public boolean isProposed() { return "PROPOSED".equals(status); }
}
