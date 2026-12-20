package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.CompetencyRepository;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriUtils;

/**
 * UI editor and retirement controller for individual Question Bank entries.
 */
@Controller
@RequestMapping("/questions")
public class QuestionEditController {

    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final QuestionHistoryRepository history;
    private final CompetencyRepository competencies;
    private final SectionLockService sectionLocks;
    private final QuestionWorkflowService workflow;
    private final QuestionQualityValidator validator;
    private final AccessService access;
    private final AuditService audit;
    private final CurrentUser currentUser;
    private QuestionTaggingService tagging;

    @org.springframework.beans.factory.annotation.Autowired
    public void setTagging(QuestionTaggingService tagging) {
        this.tagging = tagging;
    }

    public QuestionEditController(QuestionRepository questions,
                                  QuestionOptionRepository options,
                                  QuestionHistoryRepository history,
                                  CompetencyRepository competencies,
                                  SectionLockService sectionLocks,
                                  QuestionWorkflowService workflow,
                                  QuestionQualityValidator validator,
                                  AccessService access,
                                  AuditService audit,
                                  CurrentUser currentUser) {
        this.questions = questions;
        this.options = options;
        this.history = history;
        this.competencies = competencies;
        this.sectionLocks = sectionLocks;
        this.workflow = workflow;
        this.validator = validator;
        this.access = access;
        this.audit = audit;
        this.currentUser = currentUser;
    }

    @GetMapping("/{id:\\d+}/edit")
    public String editForm(@PathVariable("id") Long id, Principal principal, Model model) {
        Employee actor = currentUser.requireAny(principal, "question.write", "question.approve", "question.manage", "access.manage");
        Question q = questions.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Question not found: " + id));
        requireEditAccess(actor, q);
        List<QuestionOption> opts = options.findByQuestionIdOrderByOrdAsc(id);

        boolean editableStatus = Question.DRAFT.equalsIgnoreCase(q.getStatus())
                || Question.CHANGES_REQUESTED.equalsIgnoreCase(q.getStatus());
        boolean isCellOrAdmin = access.hasAny(actor.getId(), "question.manage", "access.manage");
        boolean isAuthor = q.getAuthorEmpId() != null && q.getAuthorEmpId().equalsIgnoreCase(actor.getEmpId());
        List<QuestionQualityValidator.RuleViolation> qcViolations = validator.validate(q, opts);

        model.addAttribute("question", q);
        model.addAttribute("options", opts);
        model.addAttribute("qcViolations", qcViolations);
        model.addAttribute("competencies", competencies.findAllByOrderByCodeAsc());
        model.addAttribute("sections", sectionLocks.getAllSections());
        model.addAttribute("canSubmit", editableStatus && access.hasAny(actor.getId(), "question.write", "question.manage", "access.manage"));
        model.addAttribute("canDiscard", editableStatus && (isAuthor || isCellOrAdmin));
        model.addAttribute("historyEntries", history.findByQuestionIdOrderByIdAsc(id));
        model.addAttribute("subCompetencies", tagging.subsFor(q.getCompetencyCode()));
        model.addAttribute("topicsBySub", tagging.topicsBySub(q.getCompetencyCode()));
        model.addAttribute("contentCategories", QuestionTaggingService.CONTENT_CATEGORIES);
        model.addAttribute("canChangeOptions", editableStatus && isChoiceType(q.getQtype()));
        return "questions/edit";
    }

    @PostMapping("/{id:\\d+}/edit")
    @Transactional
    public String updateQuestion(@PathVariable("id") Long id,
                                 @RequestParam("stemEn") String stemEn,
                                 @RequestParam(value = "stemMr", required = false, defaultValue = "") String stemMr,
                                 @RequestParam(value = "topicNo", required = false, defaultValue = "") String topicNo,
                                 @RequestParam(value = "department", required = false, defaultValue = "") String department,
                                 @RequestParam(value = "qtype", required = false, defaultValue = "single") String qtype,
                                 @RequestParam(value = "bloom", required = false, defaultValue = "APPLY") String bloom,
                                 @RequestParam(value = "targetLevel", required = false, defaultValue = "1") int targetLevel,
                                 @RequestParam(value = "timeSeconds", required = false, defaultValue = "90") int timeSeconds,
                                 @RequestParam(value = "difficulty", required = false, defaultValue = "medium") String difficulty,
                                 @RequestParam(value = "sourceRef", required = false, defaultValue = "") String sourceRef,
                                 @RequestParam(value = "rationaleEn", required = false, defaultValue = "") String rationaleEn,
                                 @RequestParam(value = "rationaleMr", required = false, defaultValue = "") String rationaleMr,
                                 @RequestParam(value = "solutionText", required = false, defaultValue = "") String solutionText,
                                 @RequestParam(value = "mediaRef", required = false, defaultValue = "") String mediaRef,
                                 @RequestParam(value = "answerNumeric", required = false) Double answerNumeric,
                                 @RequestParam(value = "numericTolerance", required = false) Double numericTolerance,
                                 @RequestParam(value = "templateSpec", required = false) String templateSpec,
                                 @RequestParam(value = "acceptedAnswers", required = false, defaultValue = "") String acceptedAnswers,
                                 @RequestParam(value = "rubricEn", required = false, defaultValue = "") String rubricEn,
                                 @RequestParam(value = "rubricMr", required = false, defaultValue = "") String rubricMr,
                                 @RequestParam(value = "roleFamilies", required = false, defaultValue = "ALL") String roleFamilies,
                                 @RequestParam(value = "passageId", required = false, defaultValue = "") String passageId,
                                 @RequestParam(value = "passageOrder", required = false) Integer passageOrder,
                                 @RequestParam(value = "marks", required = false, defaultValue = "1.0") double marks,
                                 @RequestParam(value = "partialCredit", required = false, defaultValue = "false") boolean partialCredit,
                                 @RequestParam(value = "note", required = false, defaultValue = "") String note,
                                 @RequestParam(value = "optId", required = false) List<Long> optIds,
                                 @RequestParam(value = "optTextEn", required = false) List<String> optTextsEn,
                                 @RequestParam(value = "optTextMr", required = false) List<String> optTextsMr,
                                 @RequestParam(value = "optMisconception", required = false) List<String> optMisconceptions,
                                 @RequestParam(value = "correctOptIds", required = false) List<Long> correctOptIds,
                                 @RequestParam(value = "subCompetencyCode", required = false, defaultValue = "") String subCompetencyCode,
                                 @RequestParam(value = "topicId", required = false) Long topicId,
                                 @RequestParam(value = "subTopicId", required = false) Long subTopicId,
                                 @RequestParam(value = "contentCategory", required = false, defaultValue = "") String contentCategory,
                                 @RequestParam(value = "removeOptIds", required = false) List<Long> removeOptIds,
                                 @RequestParam(value = "newOptTextEn", required = false) List<String> newOptTextsEn,
                                 @RequestParam(value = "newOptTextMr", required = false) List<String> newOptTextsMr,
                                 @RequestParam(value = "newOptMisconception", required = false) List<String> newOptMisconceptions,
                                 @RequestParam(value = "newOptCorrect", required = false) List<Integer> newOptCorrect,
                                 @RequestParam(value = "saveAction", required = false, defaultValue = "save") String saveAction,
                                 Principal principal,
                                 RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "question.write", "question.approve", "question.manage", "access.manage");
        Question q = questions.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Question not found: " + id));
        requireEditAccess(actor, q);

        if ("discard".equalsIgnoreCase(saveAction)) {
            String sec = q.getTopicNo();
            try {
                workflow.discardDraft(actor, id);
                redirect.addFlashAttribute("successMsg", "Discarded unsent draft " + q.getCode() + ".");
                return (sec != null && !sec.isBlank())
                        ? "redirect:/questions/section/" + url(sec)
                        : "redirect:/questions";
            } catch (WorkflowException ex) {
                redirect.addFlashAttribute("errorMsg", ex.getMessage());
                return "redirect:/questions/" + id + "/edit";
            }
        }

        String trimmedTopic = topicNo == null ? "" : topicNo.trim();
        boolean isCellOrAdmin = access.hasAny(actor.getId(), "question.manage", "access.manage");
        boolean isSmeForItem = workflow.canSmeApprove(actor, q.getCompetencyCode());
        if (!isCellOrAdmin && !isSmeForItem && !trimmedTopic.isBlank() && !trimmedTopic.equalsIgnoreCase(q.getTopicNo())) {
            SectionLock targetLock = sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER).get(trimmedTopic);
            if (targetLock != null && !targetLock.getLockedByEmpId().equalsIgnoreCase(actor.getEmpId())) {
                redirect.addFlashAttribute("errorMsg", "Target section '" + trimmedTopic + "' is locked by " + targetLock.getLockedByName() + ".");
                return "redirect:/questions/" + id + "/edit";
            }
        }

        String cleanMedia = mediaRef == null ? "" : mediaRef.trim();
        if (!isSafeMediaRef(cleanMedia)) {
            redirect.addFlashAttribute("errorMsg", "Invalid media reference. Only /media/<id> or http(s) URLs are allowed.");
            return "redirect:/questions/" + id + "/edit";
        }

        List<QuestionOption> existing = options.findByQuestionIdOrderByOrdAsc(id);
        Set<Long> correctSet = correctOptIds != null ? new HashSet<>(correctOptIds) : Set.of();
        boolean isStructuredSequenceOrMatch = existing.stream()
                .anyMatch(o -> o.getSeqPosition() != null || (o.getMatchEn() != null && !o.getMatchEn().isBlank()));
        if (optIds != null && !optIds.isEmpty() && !isStructuredSequenceOrMatch && correctSet.isEmpty()) {
            redirect.addFlashAttribute("errorMsg", "Select at least one correct option before saving.");
            return "redirect:/questions/" + id + "/edit";
        }

        String cleanQtype = qtype.trim();
        int clampedLevel = Math.max(1, Math.min(5, targetLevel));
        // SRS QB-01 / QB-12: structure tags (checked first, so a wrong tag changes nothing).
        String tagError = tagging.apply(q, subCompetencyCode, topicId, subTopicId, clampedLevel, contentCategory,
                actor.getEmpId());
        if (tagError != null) {
            redirect.addFlashAttribute("errorMsg", tagError);
            return "redirect:/questions/" + id + "/edit";
        }
        if (templateSpec != null && !templateSpec.isBlank()) {
            // SRS GEN-04: a formula template must parse and have values that meet its constraints.
            List<String> problems = FormulaTemplate.problems(templateSpec);
            if (!problems.isEmpty()) {
                redirect.addFlashAttribute("errorMsg", "Formula template: " + problems.get(0));
                return "redirect:/questions/" + id + "/edit";
            }
        }
        if (templateSpec != null) {
            q.setTemplateSpec(templateSpec.trim());
        }
        q.setStemEn(stemEn.trim());
        q.setStemMr(stemMr.trim());
        q.setTopicNo(trimmedTopic);
        q.setDepartment(department.trim());
        q.setQtype(cleanQtype);
        q.setAnswerType("multi".equalsIgnoreCase(cleanQtype) ? "Multiple" : "Single");
        q.setBloom(bloom.trim());
        q.setTargetLevel(clampedLevel);
        q.setDifficultyBand(clampedLevel <= 2 ? "easy" : (clampedLevel == 3 ? "medium" : "hard"));
        q.setTimeSeconds(Math.max(20, Math.min(600, timeSeconds)));
        q.setDifficulty(difficulty.trim());
        q.setSourceRef(sourceRef.trim());
        q.setRationaleEn(rationaleEn.trim());
        q.setRationaleMr(rationaleMr.trim());
        q.setSolutionText(solutionText.isBlank() ? rationaleEn.trim() : solutionText.trim());
        q.setMediaRef(cleanMedia);
        q.setAnswerNumeric(answerNumeric);
        q.setNumericTolerance(numericTolerance);
        q.setAcceptedAnswers(acceptedAnswers != null && (!acceptedAnswers.isBlank()
                || "fill_blank".equalsIgnoreCase(cleanQtype)
                || "short_text".equalsIgnoreCase(cleanQtype)
                || "audio_response".equalsIgnoreCase(cleanQtype))
                ? acceptedAnswers.trim() : q.getAcceptedAnswers());
        q.setRubricEn(rubricEn != null ? rubricEn.trim() : "");
        q.setRubricMr(rubricMr != null ? rubricMr.trim() : "");
        q.setRoleFamilies(roleFamilies);
        q.setPassageId(passageId);
        q.setPassageOrder(passageOrder);
        q.setMarks(java.math.BigDecimal.valueOf(Math.max(0.5, marks)));
        q.setPartialCredit(partialCredit);
        q.setNote(note != null ? note.trim() : "");
        if ("ai_draft".equalsIgnoreCase(q.getOrigin())) {
            q.setOrigin("ai_edited");
        }
        q.setVersionNo(q.getVersionNo() + 1);
        // Spec §9: Editing a returned/existing item restarts item analysis statistics for the new version
        q.setPValue(null);
        q.setPointBiserial(null);
        q.setStatsN(0);

        if (optIds != null && optTextsEn != null) {
            for (int i = 0; i < optIds.size() && i < optTextsEn.size(); i++) {
                Long oid = optIds.get(i);
                existing.stream().filter(o -> o.getId().equals(oid)).findFirst().ifPresent(opt -> {
                    int idx = optIds.indexOf(oid);
                    opt.setTextEn(optTextsEn.get(idx).trim());
                    if (optTextsMr != null && idx < optTextsMr.size()) {
                        opt.setTextMr(optTextsMr.get(idx).trim());
                    }
                    if (optMisconceptions != null && idx < optMisconceptions.size()) {
                        opt.setMisconception(optMisconceptions.get(idx).trim());
                    }
                    if (!isStructuredSequenceOrMatch) {
                        opt.setCorrect(correctSet.contains(oid));
                    }
                    options.save(opt);
                });
            }
        }

        boolean editableStatus = Question.DRAFT.equalsIgnoreCase(q.getStatus())
                || Question.CHANGES_REQUESTED.equalsIgnoreCase(q.getStatus());
        if (editableStatus && isChoiceType(cleanQtype)) {
            changeOptionPool(id, removeOptIds, newOptTextsEn, newOptTextsMr, newOptMisconceptions, newOptCorrect);
        }

        List<QuestionOption> refreshedOpts = options.findByQuestionIdOrderByOrdAsc(id);
        List<QuestionQualityValidator.RuleViolation> violations = validator.validate(q, refreshedOpts);
        q.setQcWarnings(violations.stream()
                .map(QuestionQualityValidator.RuleViolation::toString)
                .collect(java.util.stream.Collectors.joining("; ")));
        if (q.getQcWarnings().length() > 1000) {
            q.setQcWarnings(q.getQcWarnings().substring(0, 1000));
        }
        questions.save(q);

        history.save(new QuestionHistory(q.getId(), actor.getEmpId(), q.getStatus(), q.getStatus(),
                "Edited item content (v" + q.getVersionNo() + ")"));
        audit.record(actor.getEmpId(), "question_edited", "question", q.getCode(), "v" + q.getVersionNo());

        List<String> blockingErrors = violations.stream()
                .filter(QuestionQualityValidator.RuleViolation::isBlock)
                .map(QuestionQualityValidator.RuleViolation::toString)
                .toList();

        if ("submit".equalsIgnoreCase(saveAction)
                && (Question.DRAFT.equalsIgnoreCase(q.getStatus())
                || Question.CHANGES_REQUESTED.equalsIgnoreCase(q.getStatus()))) {
            if (!blockingErrors.isEmpty()) {
                if (Question.CHANGES_REQUESTED.equalsIgnoreCase(q.getStatus())) {
                    q.setStatus(Question.DRAFT);
                    questions.save(q);
                }
                redirect.addFlashAttribute("errorMsg",
                        "Saved as DRAFT, but blocked from SME review by R1-R10 quality checks: "
                                + String.join(" | ", blockingErrors));
                return "redirect:/questions/" + id + "/edit";
            }
            try {
                workflow.submitForApproval(actor, q.getId(), "Saved updates & submitted for SME approval");
                redirect.addFlashAttribute("successMsg",
                        "Saved " + q.getCode() + " (v" + q.getVersionNo() + ") and submitted for SME approval.");
                return (q.getTopicNo() != null && !q.getTopicNo().isBlank())
                        ? "redirect:/questions/section/" + url(q.getTopicNo())
                        : "redirect:/questions/" + id;
            } catch (WorkflowException ex) {
                redirect.addFlashAttribute("errorMsg", ex.getMessage());
                return "redirect:/questions/" + id + "/edit";
            }
        }

        redirect.addFlashAttribute("successMsg", "Updated question " + q.getCode() + " (v" + q.getVersionNo() + ").");
        return "redirect:/questions/" + id;
    }

    @PostMapping("/{id:\\d+}/retire")
    @Transactional
    public String retireQuestion(@PathVariable("id") Long id,
                                 @RequestParam(value = "note", required = false, defaultValue = "Retired via Question Bank UI") String note,
                                 Principal principal,
                                 RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "question.manage", "question.approve", "access.manage");
        Question q = questions.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Question not found: " + id));
        try {
            workflow.retire(actor, id, note);
            redirect.addFlashAttribute("successMsg", "Retired question " + q.getCode() + ".");
        } catch (WorkflowException ex) {
            throw new AccessDeniedException(ex.getMessage());
        }
        return "redirect:/questions/" + id;
    }

    /** Formats whose options are a pool of written choices (SRS 6.1 D1). */
    private static boolean isChoiceType(String qtype) {
        String t = qtype == null ? "" : qtype.trim().toLowerCase(java.util.Locale.ROOT);
        return t.equals("single") || t.equals("multi") || t.equals("passage") || t.equals("sjt");
    }

    /**
     * Removes and adds options while the item is still a draft (it has never been served, so no answer refers
     * to these option ids yet). Blank new rows are skipped.
     */
    private void changeOptionPool(Long questionId, List<Long> removeIds, List<String> textsEn, List<String> textsMr,
                                  List<String> misconceptions, List<Integer> correctRows) {
        List<QuestionOption> current = options.findByQuestionIdOrderByOrdAsc(questionId);
        if (removeIds != null && !removeIds.isEmpty()) {
            Set<Long> remove = new HashSet<>(removeIds);
            for (QuestionOption o : current) {
                if (remove.contains(o.getId())) {
                    options.delete(o);
                }
            }
            current = options.findByQuestionIdOrderByOrdAsc(questionId);
        }
        if (textsEn == null) {
            return;
        }
        int nextOrd = current.stream().mapToInt(QuestionOption::getOrd).max().orElse(0) + 1;
        Set<Integer> correct = correctRows != null ? new HashSet<>(correctRows) : Set.of();
        for (int i = 0; i < textsEn.size(); i++) {
            String en = textsEn.get(i) == null ? "" : textsEn.get(i).trim();
            if (en.isEmpty()) continue;
            String mr = textsMr != null && i < textsMr.size() && textsMr.get(i) != null ? textsMr.get(i).trim() : "";
            String mis = misconceptions != null && i < misconceptions.size() && misconceptions.get(i) != null
                    ? misconceptions.get(i).trim() : "";
            options.save(new QuestionOption(questionId, nextOrd++, en, mr, correct.contains(i), mis));
        }
    }

    private void requireEditAccess(Employee actor, Question q) {
        if (QuestionSeal.sealed(q)) {
            audit.record(actor.getEmpId(), "sealed_question_edit_denied", "question", q.getCode(), q.getStatus());
            throw new AccessDeniedException("Question " + q.getCode() + " is a sealed exam item. Nobody can open or "
                    + "edit it after approval. Retire it and write a new item if it needs changing.");
        }
        if (access.hasAny(actor.getId(), "question.manage", "access.manage")) {
            return;
        }
        if (workflow.canSmeApprove(actor, q.getCompetencyCode())) {
            return;
        }
        if (access.hasAny(actor.getId(), "question.write")) {
            boolean editableStatus = Question.DRAFT.equalsIgnoreCase(q.getStatus())
                    || Question.CHANGES_REQUESTED.equalsIgnoreCase(q.getStatus());
            if (!editableStatus) {
                throw new AccessDeniedException("Programmers can only edit Draft or Changes-Requested items. Question "
                        + q.getCode() + " is " + q.getStatus() + ".");
            }
            Optional<SectionLock> lock = Optional.ofNullable(
                    sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER).get(q.getTopicNo()));
            boolean isAuthor = q.getAuthorEmpId() != null && q.getAuthorEmpId().equalsIgnoreCase(actor.getEmpId());
            boolean holdsLock = lock.isPresent() && lock.get().getLockedByEmpId().equalsIgnoreCase(actor.getEmpId());
            boolean peerLocked = lock.isPresent() && !holdsLock;
            if ((isAuthor && !peerLocked) || holdsLock) {
                return;
            }
        }
        throw new AccessDeniedException("You do not have permission to edit question " + q.getCode() + ".");
    }

    private boolean isSafeMediaRef(String ref) {
        if (ref == null || ref.isBlank()) {
            return true;
        }
        String t = ref.trim();
        return t.matches("^\\d+$")
                || (t.startsWith("/") && !t.startsWith("//") && !t.startsWith("/\\"))
                || t.startsWith("http://")
                || t.startsWith("https://");
    }

    private String url(String s) {
        return UriUtils.encodePathSegment(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
