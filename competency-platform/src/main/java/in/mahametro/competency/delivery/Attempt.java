package in.mahametro.competency.delivery;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Represents a test attempt by a candidate. */
@Entity
@Table(name = "attempt")
public class Attempt {

    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    public static final String STATUS_SUBMITTED = "SUBMITTED";
    public static final String STATUS_SCORED = "SCORED";
    public static final String STATUS_FLAGGED = "FLAGGED";
    public static final String STATUS_VOID = "VOID";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long testId;
    private Long employeeId;
    private String kind = "T0";
    private Long seed;
    private String lang = "en";
    private LocalDateTime startedAt;
    private LocalDateTime deadlineAt;
    private LocalDateTime submittedAt;
    private String status = STATUS_IN_PROGRESS;
    private BigDecimal score = BigDecimal.ZERO;
    private BigDecimal maxScore = BigDecimal.ZERO;
    private BigDecimal percent;
    private int tabSwitches = 0;
    private String flagReason = "";
    private String clientInfo = "";
    private String reviewedBy;
    private LocalDateTime reviewedAt;
    private String displayLang = "EN";
    /** Highest question position the candidate has opened; used to block going back when the test forbids it. */
    private int furthestPos = 1;
    /** Last time the exam page checked in with the server. */
    private LocalDateTime lastHeartbeatAt;
    /** Last time a webcam photo reached the server. */
    private LocalDateTime lastSnapshotAt;
    /** The photo taken just before the first question was shown. */
    private Long startPhotoMediaId;
    /** While set and in the future, the paper is locked after too many alerts. */
    private LocalDateTime pausedUntil;
    /** Total seconds the exam page was out of contact with the server. */
    private int offlineSeconds = 0;
    /** Total seconds the camera sent nothing on a test that needs a camera. */
    private int cameraMissingSeconds = 0;
    /** The question currently open, and since when, so time per question is measured by the server. */
    private Integer currentPos;
    private LocalDateTime currentPosEnteredAt;
    private String clientIp = "";
    /** Question set number (SRS QB-14), e.g. COM-F-2026H2-000342. Unique across the platform. */
    private String questionSetNo;

    public String getQuestionSetNo() { return questionSetNo; }
    public void setQuestionSetNo(String questionSetNo) { this.questionSetNo = questionSetNo; }

    protected Attempt() {
    }

    public Attempt(Long testId, Long employeeId, String kind, Long seed, LocalDateTime deadlineAt) {
        this.testId = testId;
        this.employeeId = employeeId;
        this.kind = kind;
        this.seed = seed;
        this.deadlineAt = deadlineAt;
    }

    @PrePersist
    void onCreate() {
        if (startedAt == null) {
            startedAt = LocalDateTime.now();
        }
    }

    public int getFurthestPos() {
        return furthestPos;
    }

    public void setFurthestPos(int furthestPos) {
        this.furthestPos = Math.max(1, furthestPos);
    }

    public LocalDateTime getLastHeartbeatAt() { return lastHeartbeatAt; }
    public void setLastHeartbeatAt(LocalDateTime v) { this.lastHeartbeatAt = v; }
    public LocalDateTime getLastSnapshotAt() { return lastSnapshotAt; }
    public void setLastSnapshotAt(LocalDateTime v) { this.lastSnapshotAt = v; }
    public Long getStartPhotoMediaId() { return startPhotoMediaId; }
    public void setStartPhotoMediaId(Long v) { this.startPhotoMediaId = v; }
    public LocalDateTime getPausedUntil() { return pausedUntil; }
    public void setPausedUntil(LocalDateTime v) { this.pausedUntil = v; }
    public boolean isPausedAt(LocalDateTime now) { return pausedUntil != null && now.isBefore(pausedUntil); }
    public int getOfflineSeconds() { return offlineSeconds; }
    public void setOfflineSeconds(int v) { this.offlineSeconds = Math.max(0, v); }
    public int getCameraMissingSeconds() { return cameraMissingSeconds; }
    public void setCameraMissingSeconds(int v) { this.cameraMissingSeconds = Math.max(0, v); }
    public Integer getCurrentPos() { return currentPos; }
    public void setCurrentPos(Integer v) { this.currentPos = v; }
    public LocalDateTime getCurrentPosEnteredAt() { return currentPosEnteredAt; }
    public void setCurrentPosEnteredAt(LocalDateTime v) { this.currentPosEnteredAt = v; }
    public String getClientIp() { return clientIp; }
    public void setClientIp(String v) { this.clientIp = v == null ? "" : (v.length() > 64 ? v.substring(0, 64) : v); }

    public boolean isExpired() {
        return LocalDateTime.now().isAfter(deadlineAt);
    }

    public boolean isInProgress() {
        return STATUS_IN_PROGRESS.equalsIgnoreCase(status);
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTestId() {
        return testId;
    }

    public void setTestId(Long testId) {
        this.testId = testId;
    }

    public Long getEmployeeId() {
        return employeeId;
    }

    public void setEmployeeId(Long employeeId) {
        this.employeeId = employeeId;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public Long getSeed() {
        return seed;
    }

    public void setSeed(Long seed) {
        this.seed = seed;
    }

    public String getLang() {
        return lang;
    }

    public void setLang(String lang) {
        this.lang = lang;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getDeadlineAt() {
        return deadlineAt;
    }

    public void setDeadlineAt(LocalDateTime deadlineAt) {
        this.deadlineAt = deadlineAt;
    }

    public LocalDateTime getSubmittedAt() {
        return submittedAt;
    }

    public void setSubmittedAt(LocalDateTime submittedAt) {
        this.submittedAt = submittedAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public BigDecimal getScore() {
        return score;
    }

    public void setScore(BigDecimal score) {
        this.score = score;
    }

    public BigDecimal getMaxScore() {
        return maxScore;
    }

    public void setMaxScore(BigDecimal maxScore) {
        this.maxScore = maxScore;
    }

    public BigDecimal getPercent() {
        return percent;
    }

    public void setPercent(BigDecimal percent) {
        this.percent = percent;
    }

    public int getTabSwitches() {
        return tabSwitches;
    }

    public void setTabSwitches(int tabSwitches) {
        this.tabSwitches = tabSwitches;
    }

    public String getFlagReason() {
        return flagReason;
    }

    public void setFlagReason(String flagReason) {
        this.flagReason = flagReason;
    }

    public String getClientInfo() {
        return clientInfo;
    }

    public void setClientInfo(String clientInfo) {
        this.clientInfo = clientInfo;
    }

    public String getReviewedBy() {
        return reviewedBy;
    }

    public void setReviewedBy(String reviewedBy) {
        this.reviewedBy = reviewedBy;
    }

    public LocalDateTime getReviewedAt() {
        return reviewedAt;
    }

    public void setReviewedAt(LocalDateTime reviewedAt) {
        this.reviewedAt = reviewedAt;
    }

    public String getDisplayLang() {
        return displayLang != null && !displayLang.isBlank() ? displayLang : "EN";
    }

    public void setDisplayLang(String displayLang) {
        this.displayLang = displayLang != null && !displayLang.isBlank() ? displayLang.trim().toUpperCase() : "EN";
    }
}
