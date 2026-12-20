package in.mahametro.competency.development;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Study material, course link, text guidance, book reference, or uploaded PDF/media
 * authored by Programmers or Assessment Cell for candidate IDP pages.
 */
@Entity
@Table(name = "idp_resource")
public class IdpResource {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String competencyCode;
    private String title;
    private String guidanceText = "";
    private String courseUrl = "";
    private String bookRef = "";
    private Long mediaId;
    private String mediaFilename = "";
    private String mediaKind = "";
    private String createdBy = "";
    private LocalDateTime createdAt;

    protected IdpResource() {
    }

    public IdpResource(String competencyCode, String title, String guidanceText, String courseUrl,
                       String bookRef, String createdBy) {
        this.competencyCode = competencyCode;
        this.title = title;
        this.guidanceText = guidanceText != null ? guidanceText : "";
        this.courseUrl = courseUrl != null ? courseUrl : "";
        this.bookRef = bookRef != null ? bookRef : "";
        this.createdBy = createdBy != null ? createdBy : "";
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    public Long getId() { return id; }
    public String getCompetencyCode() { return competencyCode; }
    public void setCompetencyCode(String competencyCode) { this.competencyCode = competencyCode; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getGuidanceText() { return guidanceText; }
    public void setGuidanceText(String guidanceText) { this.guidanceText = guidanceText; }
    public String getCourseUrl() { return courseUrl; }
    public void setCourseUrl(String courseUrl) { this.courseUrl = courseUrl; }
    public String getBookRef() { return bookRef; }
    public void setBookRef(String bookRef) { this.bookRef = bookRef; }
    public Long getMediaId() { return mediaId; }
    public void setMediaId(Long mediaId) { this.mediaId = mediaId; }
    public String getMediaFilename() { return mediaFilename; }
    public void setMediaFilename(String mediaFilename) { this.mediaFilename = mediaFilename; }
    public String getMediaKind() { return mediaKind; }
    public void setMediaKind(String mediaKind) { this.mediaKind = mediaKind; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
