package in.mahametro.competency.tests;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/** An assessment test configuration, schedule window, target criteria, and status. */
@Entity
@Table(name = "test")
public class AssessmentTest {

    public static final String KIND_PRACTICE = "PRACTICE";
    public static final String KIND_T0 = "T0";
    public static final String KIND_T1 = "T1";
    public static final String KIND_T2 = "T2";
    public static final String KIND_T3 = "T3";

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PUBLISHED = "PUBLISHED";
    public static final String STATUS_CLOSED = "CLOSED";

    public static final String TARGET_ALL = "ALL";
    public static final String TARGET_ROLE_FAMILY = "ROLE_FAMILY";
    public static final String TARGET_GRADE = "GRADE";
    public static final String TARGET_DEPARTMENT = "DEPARTMENT";
    public static final String TARGET_EMPLOYEE = "EMPLOYEE";
    /** Departments plus levels (executive, HoD, supervisor, employee), set in the new test form. */
    public static final String TARGET_ORG = "ORG";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String code;
    private String titleEn;
    private String titleMr = "";
    private String instructionsEn = "";
    private String instructionsMr = "";
    private String kind = KIND_T0;
    private Long blueprintId;
    private int itemsPerCompetency = 3;
    private int maxItems = 80;
    private int durationMinutes = 90;
    private int passPercent = 60;
    private LocalDateTime startAt;
    private LocalDateTime endAt;
    private int maxAttempts = 1;
    private boolean shuffleQuestions = true;
    private boolean shuffleOptions = true;
    private boolean showFeedback = false;
    private boolean allowBack = true;
    private String targetType = TARGET_ALL;
    private String targetValue = "";
    private String status = STATUS_DRAFT;
    private int maxTabSwitches = 3;
    private boolean requireFullscreen = true;
    private boolean requireCamera = false;
    /** Optional PIN the invigilator reads out; candidates must type it to start. Blank = no PIN. */
    private String startPin = "";
    /** Optional comma-separated office networks (e.g. 10.20.0.0/16) the test may be taken from. Blank = any. */
    private String allowedNetworks = "";
    /** What the questions come from: C:B01, S:B01.2, T:15 (topic id), ST:22 (sub-topic id), comma-separated. */
    private String scopeTokens = "";
    /** Question types allowed (comma-separated); empty = all types. */
    private String qtypes = "";
    /** DoD levels allowed, e.g. "2,3"; empty = all. */
    private String dodFilter = "";
    /** Only questions whose time is within these seconds (either may be empty). */
    private Integer timeMin;
    private Integer timeMax;
    /** Who takes it: departments (comma-separated, empty = all) and levels (executive,hod,supervisor,employee; empty = all). */
    private String targetDepartments = "";
    private String targetLevels = "";
    /** For a retest: the test it repeats. Only people who did not pass that test can take it. */
    private Long retestOfTestId;
    /** The answer key of the fixed paper, encrypted. */
    private String answerKeyEnc;
    /** True once the paper (which question sits in which slot) is fixed at creation. */
    private boolean paperFrozen = false;
    private String createdBy = "";
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public int getMaxTabSwitches() { return maxTabSwitches; }
    public void setMaxTabSwitches(int maxTabSwitches) { this.maxTabSwitches = maxTabSwitches; }
    public boolean isRequireFullscreen() { return requireFullscreen; }
    public void setRequireFullscreen(boolean requireFullscreen) { this.requireFullscreen = requireFullscreen; }
    public boolean isRequireCamera() { return requireCamera; }
    /** True only if the (now removed) camera option was switched on for an older test. */
    public boolean isCameraMandatory() {
        if (isPractice()) return false;
        String k = kind == null ? "" : kind.trim().toUpperCase(java.util.Locale.ROOT);
        // Camera checks were removed from test set-up; only older tests that switched it on still ask for it.
        return requireCamera && !k.isEmpty();
    }
    public String getStartPin() { return startPin; }
    public void setStartPin(String startPin) { this.startPin = startPin == null ? "" : startPin.trim(); }
    public String getAllowedNetworks() { return allowedNetworks; }
    public void setAllowedNetworks(String allowedNetworks) { this.allowedNetworks = allowedNetworks == null ? "" : allowedNetworks.trim(); }
    public void setRequireCamera(boolean requireCamera) { this.requireCamera = requireCamera; }

    public String getScopeTokens() { return scopeTokens == null ? "" : scopeTokens; }
    public void setScopeTokens(String v) { this.scopeTokens = v == null ? "" : v; }
    public String getQtypes() { return qtypes == null ? "" : qtypes; }
    public void setQtypes(String v) { this.qtypes = v == null ? "" : v; }
    public String getDodFilter() { return dodFilter == null ? "" : dodFilter; }
    public void setDodFilter(String v) { this.dodFilter = v == null ? "" : v; }
    public Integer getTimeMin() { return timeMin; }
    public void setTimeMin(Integer v) { this.timeMin = v; }
    public Integer getTimeMax() { return timeMax; }
    public void setTimeMax(Integer v) { this.timeMax = v; }
    public String getTargetDepartments() { return targetDepartments == null ? "" : targetDepartments; }
    public void setTargetDepartments(String v) { this.targetDepartments = v == null ? "" : v; }
    public String getTargetLevels() { return targetLevels == null ? "" : targetLevels; }
    public void setTargetLevels(String v) { this.targetLevels = v == null ? "" : v; }
    public Long getRetestOfTestId() { return retestOfTestId; }
    public void setRetestOfTestId(Long v) { this.retestOfTestId = v; }
    public String getAnswerKeyEnc() { return answerKeyEnc; }
    public void setAnswerKeyEnc(String v) { this.answerKeyEnc = v; }
    public boolean isPaperFrozen() { return paperFrozen; }
    public void setPaperFrozen(boolean v) { this.paperFrozen = v; }

    /** Plain name of the kind: only "Test" and "Retest" are offered now; older kinds keep a readable name. */
    public String getKindLabel() {
        String k = kind == null ? "" : kind.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (k) {
            case "T0" -> "Test";
            case "T1" -> "Retest";
            case "T2" -> "Retest (2nd)";
            case "T3" -> "Retest (3rd)";
            case "PRACTICE" -> "Practice";
            default -> k;
        };
    }

    public AssessmentTest() {
    }

    public AssessmentTest(String code, String titleEn, String kind, int durationMinutes) {
        this.code = code;
        this.titleEn = titleEn;
        this.kind = kind;
        this.durationMinutes = durationMinutes;
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public boolean isPractice() {
        return KIND_PRACTICE.equalsIgnoreCase(kind);
    }

    public Long getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getTitleEn() {
        return titleEn;
    }

    public void setTitleEn(String titleEn) {
        this.titleEn = titleEn;
    }

    public String getTitleMr() {
        return titleMr;
    }

    public void setTitleMr(String titleMr) {
        this.titleMr = titleMr;
    }

    public String getInstructionsEn() {
        return instructionsEn;
    }

    public void setInstructionsEn(String instructionsEn) {
        this.instructionsEn = instructionsEn;
    }

    public String getInstructionsMr() {
        return instructionsMr;
    }

    public void setInstructionsMr(String instructionsMr) {
        this.instructionsMr = instructionsMr;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public Long getBlueprintId() {
        return blueprintId;
    }

    public void setBlueprintId(Long blueprintId) {
        this.blueprintId = blueprintId;
    }

    public int getItemsPerCompetency() {
        return itemsPerCompetency;
    }

    public void setItemsPerCompetency(int itemsPerCompetency) {
        this.itemsPerCompetency = itemsPerCompetency;
    }

    public int getMaxItems() {
        return maxItems;
    }

    public void setMaxItems(int maxItems) {
        this.maxItems = maxItems;
    }

    public int getPassPercent() { return passPercent; }
    public void setPassPercent(int passPercent) { this.passPercent = Math.max(1, Math.min(100, passPercent)); }

    public int getDurationMinutes() {
        return durationMinutes;
    }

    public void setDurationMinutes(int durationMinutes) {
        this.durationMinutes = durationMinutes;
    }

    public LocalDateTime getStartAt() {
        return startAt;
    }

    public void setStartAt(LocalDateTime startAt) {
        this.startAt = startAt;
    }

    public LocalDateTime getEndAt() {
        return endAt;
    }

    public void setEndAt(LocalDateTime endAt) {
        this.endAt = endAt;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public boolean isShuffleQuestions() {
        return shuffleQuestions;
    }

    public void setShuffleQuestions(boolean shuffleQuestions) {
        this.shuffleQuestions = shuffleQuestions;
    }

    public boolean isShuffleOptions() {
        return shuffleOptions;
    }

    public void setShuffleOptions(boolean shuffleOptions) {
        this.shuffleOptions = shuffleOptions;
    }

    public boolean isShowFeedback() {
        return showFeedback;
    }

    public void setShowFeedback(boolean showFeedback) {
        this.showFeedback = showFeedback;
    }

    public boolean isAllowBack() {
        return allowBack;
    }

    public void setAllowBack(boolean allowBack) {
        this.allowBack = allowBack;
    }

    public String getTargetType() {
        return targetType;
    }

    public void setTargetType(String targetType) {
        this.targetType = targetType;
    }

    public String getTargetValue() {
        return targetValue;
    }

    public void setTargetValue(String targetValue) {
        this.targetValue = targetValue;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    /** Clean English title without internal T0/T1/T2/T3 cycle suffixes for employee screens. */
    public String getDisplayTitleEn() {
        if (titleEn == null) return "";
        return titleEn.replaceAll("\\s*\\((?:T0|T1|T2|T3)\\)\\s*", " ").replaceAll("\\s{2,}", " ").trim();
    }

    /** Clean Marathi title without internal T0/T1/T2/T3 cycle suffixes for employee screens. */
    public String getDisplayTitleMr() {
        if (titleMr == null) return "";
        return titleMr.replaceAll("\\s*\\((?:T0|T1|T2|T3)\\)\\s*", " ").replaceAll("\\s{2,}", " ").trim();
    }

    /** Clean test code without internal T0/T1/T2/T3 cycle tokens for employee screens. */
    public String getDisplayCode() {
        if (code == null || code.isBlank()) return "ASSESSMENT";
        String cleaned = code.replaceAll("(?i)(?:^|[-_])T[0-3](?=[-_]|$)", "")
                .replaceAll("-{2,}", "-")
                .replaceAll("^[-_]+|[-_]+$", "")
                .trim();
        return cleaned.isEmpty() ? "ASSESSMENT" : cleaned;
    }
}
