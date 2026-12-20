package in.mahametro.competency.questions;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** Extracted text from an uploaded SOP manual, rulebook (PDF/DOCX/XLSX/TXT), or pasted reference. */
@Entity
@Table(name = "knowledge_resource")
public class KnowledgeResource {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String title;
    private String department = "ALL";
    private String sectionKey = "train_ops";
    private String competencyCode = "";
    private String sourceRef = "";
    private String fileName = "";
    private String fileType = "PASTE";
    @Lob
    private String extractedText = "";
    private int charCount = 0;
    private String uploadedBy = "";
    private LocalDateTime createdAt;

    protected KnowledgeResource() {}

    public KnowledgeResource(String title, String department, String sectionKey, String competencyCode,
                             String sourceRef, String fileName, String fileType, String extractedText, String uploadedBy) {
        this.title = title;
        this.department = department != null && !department.isBlank() ? department : "ALL";
        this.sectionKey = sectionKey != null && !sectionKey.isBlank() ? sectionKey : "train_ops";
        this.competencyCode = competencyCode != null ? competencyCode : "";
        this.sourceRef = sourceRef != null ? sourceRef : "";
        this.fileName = fileName != null ? fileName : "";
        this.fileType = fileType != null ? fileType : "PASTE";
        this.extractedText = extractedText != null ? extractedText : "";
        this.charCount = this.extractedText.length();
        this.uploadedBy = uploadedBy != null ? uploadedBy : "";
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }
    public String getSectionKey() { return sectionKey; }
    public void setSectionKey(String sectionKey) { this.sectionKey = sectionKey; }
    public String getCompetencyCode() { return competencyCode; }
    public void setCompetencyCode(String competencyCode) { this.competencyCode = competencyCode; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public String getFileName() { return fileName; }
    public String getFileType() { return fileType; }
    public String getExtractedText() { return extractedText; }
    public int getCharCount() { return charCount; }
    public String getUploadedBy() { return uploadedBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
