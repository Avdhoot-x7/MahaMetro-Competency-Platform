package in.mahametro.competency.questions;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * One question in the bank. Questions of the same competency with the same topic number are variations
 * of each other: parentId points to the first of them, and a test uses at most one per candidate.
 */
@Entity
@Table(name = "question")
public class Question {

    public static final String DRAFT = "DRAFT";
    public static final String SUBMITTED = "SUBMITTED";
    public static final String CHANGES_REQUESTED = "CHANGES_REQUESTED";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String RETIRED = "RETIRED";

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_REVIEW = "SUBMITTED";
    public static final String STATUS_CHANGES_REQUESTED = "CHANGES_REQUESTED";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_RETIRED = "RETIRED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String code;
    private Long parentId;
    private Long assignmentId;
    private String competencyCode;
    private String topicNo = "";
    private int variationNo = 1;
    private String questionType = "";
    private String answerType = "";
    private int targetLevel = 3;
    private String bloom = "Understand";
    private String qtype = "single";
    @jakarta.persistence.Convert(converter = EncryptedTextConverter.class)
    private String stemEn;
    @jakarta.persistence.Convert(converter = EncryptedTextConverter.class)
    private String stemMr = "";
    private String mediaRef = "";
    @jakarta.persistence.Convert(converter = EncryptedTextConverter.class)
    private String solutionText = "";
    private String solutionMedia = "";
    private int timeSeconds = 60;
    private java.time.LocalDateTime timeAdjustedAt;
    private int timeBumps;
    private String difficulty = "";
    private String pool = "exam";
    private String status = SUBMITTED;
    private String authorEmpId;
    private String approverEmpId = "";
    private LocalDateTime approvedAt;
    private String uploadBatch = "";
    private int versionNo = 1;

    // Spec extensions: Nov 18, 2026 Question Bank Generation & Assessment Spec
    private String difficultyBand = "medium";
    private String origin = "sme";
    private String genModel = "";
    private String genPromptVersion = "";
    private String genBatchId = "";
    private String qcWarnings = "";
    private String sourceRef = "";
    @jakarta.persistence.Convert(converter = EncryptedTextConverter.class)
    private String rationaleEn = "";
    @jakarta.persistence.Convert(converter = EncryptedTextConverter.class)
    private String rationaleMr = "";
    private Double answerNumeric;
    private Double numericTolerance;
    @jakarta.persistence.Convert(converter = EncryptedTextConverter.class)
    private String acceptedAnswers = "";
    @jakarta.persistence.Convert(converter = EncryptedTextConverter.class)
    private String rubricEn = "";
    @jakarta.persistence.Convert(converter = EncryptedTextConverter.class)
    private String rubricMr = "";
    private boolean needsSmeValidation = false;
    private Double pValue;
    private Double pointBiserial;
    @Column(name = "stats_n")
    private int statsN = 0;

    private String department = "";
    private String reviewComment = "";
    private Long sourceResourceId;
    private String weaknessTarget = "";
    private boolean previewApproved = false;
    private boolean reviewChecked = false;
    @Column(name = "draft_checked", nullable = false)
    private boolean draftChecked = false;

    @Column(name = "role_families", nullable = false)
    private String roleFamilies = "ALL";
    @Column(name = "passage_id")
    private String passageId;
    @Column(name = "passage_order")
    private Integer passageOrder;
    @Column(name = "marks", precision = 5, scale = 2, nullable = false)
    private java.math.BigDecimal marks = java.math.BigDecimal.ONE;
    @Column(name = "negative_marks", precision = 5, scale = 2, nullable = false)
    private java.math.BigDecimal negativeMarks = java.math.BigDecimal.ZERO;
    @Column(name = "partial_credit", nullable = false)
    private boolean partialCredit = false;
    @Column(name = "exposure_count", nullable = false)
    private int exposureCount = 0;
    @Column(name = "note")
    private String note = "";
    @Column(name = "sub_competency_code")
    private String subCompetencyCode;
    @Column(name = "topic_id")
    private Long topicId;
    @Column(name = "sub_topic_id")
    private Long subTopicId;
    /** Degree of difficulty 1 to 5 (SRS 6.3); DoD k tests proficiency level k. */
    @Column(name = "dod")
    private Integer dod;
    /** basic_concept, formula, sjt, scenario, safety, procedure, equipment (SRS 6.1). */
    @Column(name = "content_category")
    private String contentCategory;

    /** Reference passage an AI draft was written from, shown beside it for the SME (GEN-03). */
    @Column(name = "source_excerpt")
    private String sourceExcerpt;
    /** Formula template (GEN-04) as JSON; null for fixed items. See FormulaTemplate. */
    @Column(name = "template_spec")
    private String templateSpec;
    // Review route sign-offs (QB section 11 step 7)
    @Column(name = "sme1_emp_id")
    private String sme1EmpId;
    @Column(name = "sme1_at")
    private LocalDateTime sme1At;
    @Column(name = "sme2_emp_id")
    private String sme2EmpId;
    @Column(name = "sme2_at")
    private LocalDateTime sme2At;
    @Column(name = "language_emp_id")
    private String languageEmpId;
    @Column(name = "language_at")
    private LocalDateTime languageAt;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public String getSourceExcerpt() { return sourceExcerpt; }
    public void setSourceExcerpt(String sourceExcerpt) { this.sourceExcerpt = blankToNull(sourceExcerpt); }
    public String getTemplateSpec() { return templateSpec; }
    public void setTemplateSpec(String templateSpec) { this.templateSpec = blankToNull(templateSpec); }
    public boolean isTemplate() { return templateSpec != null && !templateSpec.isBlank(); }
    public String getSme1EmpId() { return sme1EmpId; }
    public LocalDateTime getSme1At() { return sme1At; }
    public String getSme2EmpId() { return sme2EmpId; }
    public LocalDateTime getSme2At() { return sme2At; }
    public String getLanguageEmpId() { return languageEmpId; }
    public LocalDateTime getLanguageAt() { return languageAt; }
    public void recordSme1(String empId) { this.sme1EmpId = empId; this.sme1At = empId == null ? null : LocalDateTime.now(); }
    public void recordSme2(String empId) { this.sme2EmpId = empId; this.sme2At = empId == null ? null : LocalDateTime.now(); }
    public void recordLanguage(String empId) { this.languageEmpId = empId; this.languageAt = empId == null ? null : LocalDateTime.now(); }
    /** Clears every review sign-off, e.g. when the item is sent back or edited. */
    public void clearReviewSignOffs() { recordSme1(null); recordSme2(null); recordLanguage(null); }

    protected Question() {
    }

    public Question(String code, String competencyCode, String stemEn, String authorEmpId) {
        this.code = code;
        this.competencyCode = competencyCode;
        this.stemEn = stemEn;
        this.authorEmpId = authorEmpId;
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

    /** Item code with the version suffix used on edit (SRS QB-12), e.g. D07.3-4-0118v2. */
    public String getDisplayCode() {
        return code == null ? "" : (versionNo > 1 ? code + "v" + versionNo : code);
    }

    /** True when the code follows QB-12 (competency - sub-competency - DoD - serial). */
    public boolean hasStructuredCode() {
        return code != null && (code.matches("[A-Z0-9]+\\.\\d+-[1-5]-\\d{4,}")      // workbook shape: D07.3-4-0118
                || code.matches("[A-Z0-9]+-\\d{2}-[1-5]-\\d{4,}"));                  // older SRS shape: D07-03-4-0118
    }

    /**
     * Lifecycle stage in the SRS v4 words (QB-08): AI draft, Draft, SME review, Active, Under revision,
     * Rejected, Retired. The stored statuses stay as they are; this is how they read.
     */
    public String getLifecycleStage() {
        String s = status == null ? "" : status.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (s) {
            case DRAFT -> origin != null && origin.toLowerCase(java.util.Locale.ROOT).startsWith("ai") ? "AI draft" : "Draft";
            // One approval step today; the separate Reviewer approval step comes with the Phase 3 review routes.
            case SUBMITTED -> "SME review";
            case CHANGES_REQUESTED -> "Under revision";
            case APPROVED -> "Active";
            case REJECTED -> "Rejected";
            case RETIRED -> "Retired";
            default -> s;
        };
    }

    /** The id shared by all variations of one topic. */
    public Long familyId() {
        return parentId != null ? parentId : id;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    void setCode(String code) { this.code = code; }
    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public Long getAssignmentId() { return assignmentId; }
    public String getCompetencyCode() { return competencyCode; }
    public String getTopicNo() { return topicNo; }
    public void setTopicNo(String topicNo) { this.topicNo = topicNo; }
    public int getVariationNo() { return variationNo; }
    public void setVariationNo(int variationNo) { this.variationNo = variationNo; }
    public String getQuestionType() { return questionType; }
    public void setQuestionType(String questionType) { this.questionType = questionType; }
    public String getAnswerType() { return answerType; }
    public void setAnswerType(String answerType) { this.answerType = answerType; }
    public int getTargetLevel() { return targetLevel; }
    public void setTargetLevel(int targetLevel) { this.targetLevel = targetLevel; }
    public String getBloom() { return bloom; }
    public void setBloom(String bloom) { this.bloom = bloom; }
    public String getQtype() { return qtype; }
    public void setQtype(String qtype) { this.qtype = qtype; }
    public String getStemEn() { return stemEn; }
    public void setStemEn(String stemEn) { this.stemEn = stemEn; }
    public String getStemMr() { return stemMr; }
    public void setStemMr(String stemMr) { this.stemMr = stemMr; }
    public String getMediaRef() { return mediaRef; }
    public void setMediaRef(String mediaRef) { this.mediaRef = mediaRef; }
    public String getSolutionText() { return solutionText; }
    public void setSolutionText(String solutionText) { this.solutionText = solutionText; }
    public String getSolutionMedia() { return solutionMedia; }
    public void setSolutionMedia(String solutionMedia) { this.solutionMedia = solutionMedia; }
    public java.time.LocalDateTime getTimeAdjustedAt() { return timeAdjustedAt; }
    public int getTimeBumps() { return timeBumps; }
    /** Adds time because nobody answered this question (see TimeAdjustmentService). */
    public void bumpTime(int newSeconds) {
        this.timeSeconds = newSeconds;
        this.timeBumps++;
        this.timeAdjustedAt = java.time.LocalDateTime.now();
    }
    public int getTimeSeconds() { return timeSeconds; }
    public void setTimeSeconds(int timeSeconds) { this.timeSeconds = timeSeconds; }
    public String getDifficulty() { return difficulty; }
    public void setDifficulty(String difficulty) { this.difficulty = difficulty; }
    public String getPool() { return pool; }
    /** Only "exam" or "practice". A question is never in both: practice shows answers, exams must not. */
    public void setPool(String pool) { this.pool = QuestionSeal.normalisePool(pool); }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getAuthorEmpId() { return authorEmpId; }
    public String getApproverEmpId() { return approverEmpId; }
    public void setApproverEmpId(String approverEmpId) { this.approverEmpId = approverEmpId; }
    public String getReviewerEmpId() { return approverEmpId; }
    public void setReviewerEmpId(String reviewerEmpId) { this.approverEmpId = reviewerEmpId; }
    public String getUploadBatch() { return uploadBatch; }
    public void setUploadBatch(String uploadBatch) { this.uploadBatch = uploadBatch; }
    public LocalDateTime getApprovedAt() { return approvedAt; }
    public void setApprovedAt(LocalDateTime approvedAt) { this.approvedAt = approvedAt; }
    public int getVersionNo() { return versionNo; }
    public void setVersionNo(int versionNo) { this.versionNo = versionNo; }
    public String getDifficultyBand() { return difficultyBand; }
    public void setDifficultyBand(String difficultyBand) { this.difficultyBand = difficultyBand; }
    public String getOrigin() { return origin; }
    public void setOrigin(String origin) { this.origin = origin; }
    public String getGenModel() { return genModel; }
    public void setGenModel(String genModel) { this.genModel = genModel; }
    public String getGenPromptVersion() { return genPromptVersion; }
    public void setGenPromptVersion(String genPromptVersion) { this.genPromptVersion = genPromptVersion; }
    public String getGenBatchId() { return genBatchId; }
    public void setGenBatchId(String genBatchId) { this.genBatchId = genBatchId; }
    public String getQcWarnings() { return qcWarnings; }
    public void setQcWarnings(String qcWarnings) { this.qcWarnings = qcWarnings; }
    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
    public String getRationaleEn() { return rationaleEn; }
    public void setRationaleEn(String rationaleEn) { this.rationaleEn = rationaleEn; }
    public String getRationaleMr() { return rationaleMr; }
    public void setRationaleMr(String rationaleMr) { this.rationaleMr = rationaleMr; }
    public Double getAnswerNumeric() { return answerNumeric; }
    public void setAnswerNumeric(Double answerNumeric) { this.answerNumeric = answerNumeric; }
    public Double getNumericTolerance() { return numericTolerance; }
    public void setNumericTolerance(Double numericTolerance) { this.numericTolerance = numericTolerance; }
    public String getAcceptedAnswers() { return acceptedAnswers; }
    public void setAcceptedAnswers(String acceptedAnswers) { this.acceptedAnswers = acceptedAnswers; }
    public String getRubricEn() { return rubricEn; }
    public void setRubricEn(String rubricEn) { this.rubricEn = rubricEn; }
    public String getRubricMr() { return rubricMr; }
    public void setRubricMr(String rubricMr) { this.rubricMr = rubricMr; }
    public boolean isNeedsSmeValidation() { return needsSmeValidation; }
    public void setNeedsSmeValidation(boolean needsSmeValidation) { this.needsSmeValidation = needsSmeValidation; }
    public Double getPValue() { return pValue; }
    public void setPValue(Double pValue) { this.pValue = pValue; }
    public Double getPointBiserial() { return pointBiserial; }
    public void setPointBiserial(Double pointBiserial) { this.pointBiserial = pointBiserial; }
    public int getStatsN() { return statsN; }
    public void setStatsN(int statsN) { this.statsN = statsN; }
    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department != null ? department : ""; }
    public String getReviewComment() { return reviewComment != null ? reviewComment : ""; }
    public void setReviewComment(String reviewComment) { this.reviewComment = reviewComment != null ? reviewComment : ""; }
    public Long getSourceResourceId() { return sourceResourceId; }
    public void setSourceResourceId(Long sourceResourceId) { this.sourceResourceId = sourceResourceId; }
    public String getWeaknessTarget() { return weaknessTarget != null ? weaknessTarget : ""; }
    public void setWeaknessTarget(String weaknessTarget) { this.weaknessTarget = weaknessTarget != null ? weaknessTarget : ""; }
    public boolean isPreviewApproved() { return previewApproved; }
    public void setPreviewApproved(boolean previewApproved) { this.previewApproved = previewApproved; }
    public boolean isReviewChecked() { return reviewChecked; }
    public void setReviewChecked(boolean reviewChecked) { this.reviewChecked = reviewChecked; }
    public boolean isDraftChecked() { return draftChecked; }
    public void setDraftChecked(boolean draftChecked) { this.draftChecked = draftChecked; }
    public String getRoleFamilies() { return roleFamilies != null && !roleFamilies.isBlank() ? roleFamilies : "ALL"; }
    public void setRoleFamilies(String roleFamilies) { this.roleFamilies = (roleFamilies == null || roleFamilies.isBlank()) ? "ALL" : roleFamilies.trim(); }
    public String getPassageId() { return passageId; }
    public void setPassageId(String passageId) { this.passageId = (passageId != null && !passageId.isBlank()) ? passageId.trim() : null; }
    public Integer getPassageOrder() { return passageOrder; }
    public void setPassageOrder(Integer passageOrder) { this.passageOrder = passageOrder; }
    public java.math.BigDecimal getMarks() { return marks != null ? marks : java.math.BigDecimal.ONE; }
    public void setMarks(java.math.BigDecimal marks) { this.marks = marks != null ? marks : java.math.BigDecimal.ONE; }
    public java.math.BigDecimal getNegativeMarks() { return negativeMarks != null ? negativeMarks : java.math.BigDecimal.ZERO; }
    public void setNegativeMarks(java.math.BigDecimal negativeMarks) { this.negativeMarks = negativeMarks != null ? negativeMarks : java.math.BigDecimal.ZERO; }
    public boolean isPartialCredit() { return partialCredit; }
    public void setPartialCredit(boolean partialCredit) { this.partialCredit = partialCredit; }
    public int getExposureCount() { return exposureCount; }
    public String getSubCompetencyCode() { return subCompetencyCode; }
    public void setSubCompetencyCode(String subCompetencyCode) { this.subCompetencyCode = blankToNull(subCompetencyCode); }
    public Long getTopicId() { return topicId; }
    public void setTopicId(Long topicId) { this.topicId = topicId; }
    public Long getSubTopicId() { return subTopicId; }
    public void setSubTopicId(Long subTopicId) { this.subTopicId = subTopicId; }
    public Integer getDod() { return dod; }
    public void setDod(Integer dod) { this.dod = dod == null ? null : Math.max(1, Math.min(5, dod)); }
    public String getContentCategory() { return contentCategory; }
    public void setContentCategory(String contentCategory) { this.contentCategory = blankToNull(contentCategory); }
    private static String blankToNull(String v) { return v == null || v.isBlank() ? null : v.trim(); }
    public void setExposureCount(int exposureCount) { this.exposureCount = Math.max(0, exposureCount); }
    public String getNote() { return note != null ? note : ""; }
    public void setNote(String note) { this.note = note != null ? note : ""; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
