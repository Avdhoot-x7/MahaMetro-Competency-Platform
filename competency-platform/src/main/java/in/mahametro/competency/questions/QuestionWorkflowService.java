package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.RoleProfileRepository;
import java.time.LocalDateTime;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Complete question editorial lifecycle:
 * DRAFT (Not sent for approval) -> SUBMITTED (Pending SME) -> APPROVED / CHANGES_REQUESTED / REJECTED / RETIRED.
 * Also supports moving APPROVED items back to Non-Approved (DRAFT / SUBMITTED) and two-way comments.
 */
@Service
public class QuestionWorkflowService {

    public static final String SCOPE_COMPETENCY = "COMPETENCY";

    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final QuestionHistoryRepository history;
    private final AccessService access;
    private final EmployeeRoleRepository employeeRoles;
    private final RoleProfileRepository roleProfiles;
    private final AuditService audit;

    public QuestionWorkflowService(QuestionRepository questions,
                                   QuestionOptionRepository options,
                                   QuestionHistoryRepository history,
                                   AccessService access,
                                   EmployeeRoleRepository employeeRoles,
                                   RoleProfileRepository roleProfiles,
                                   AuditService audit) {
        this.questions = questions;
        this.options = options;
        this.history = history;
        this.access = access;
        this.employeeRoles = employeeRoles;
        this.roleProfiles = roleProfiles;
        this.audit = audit;
    }

    /**
     * Checks whether actor has Assessment Cell/Admin clearance or SME approval clearance
     * for the given competency (supporting both COMPETENCY and ROLE_FAMILY scopes).
     */
    public boolean canSmeApprove(Employee actor, String competencyCode) {
        if (actor == null) {
            return false;
        }
        if (access.hasAny(actor.getId(), "question.manage", "access.manage")) {
            return true;
        }
        if (competencyCode == null || competencyCode.isBlank()) {
            return access.hasAny(actor.getId(), "question.approve");
        }
        if (access.can(actor.getId(), "question.approve", SCOPE_COMPETENCY, competencyCode)) {
            return true;
        }
        if (!access.hasAny(actor.getId(), "question.approve")) {
            return false;
        }
        for (EmployeeRole grant : employeeRoles.findByEmployeeId(actor.getId())) {
            if ("ROLE_FAMILY".equalsIgnoreCase(grant.getScopeType()) && grant.getScopeValue() != null) {
                boolean matchesFamily = roleProfiles.findByRoleFamilyCode(grant.getScopeValue()).stream()
                        .anyMatch(rp -> competencyCode.equalsIgnoreCase(rp.getCompetencyCode()));
                if (matchesFamily) {
                    return true;
                }
            }
        }
        return false;
    }

    private ReviewRoutes routes;
    private boolean multiStage = true;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRoutes(ReviewRoutes routes,
                          @org.springframework.beans.factory.annotation.Value("${app.review.multi-stage:true}") boolean multiStage) {
        this.routes = routes;
        this.multiStage = multiStage;
    }

    public boolean isMultiStage() {
        return multiStage && routes != null;
    }

    /**
     * Signs the stage the item is waiting for. Only the last stage of its review route makes it APPROVED
     * (Active); before that it stays SUBMITTED with the sign-off recorded. With multi-stage review switched off
     * ({@code app.review.multi-stage=false}) one SME approval is enough, as before.
     */
    @Transactional
    public Question approve(Employee actor, Long questionId, String note) {
        if (!isMultiStage()) {
            return approveFinal(actor, loadForDecision(actor, questionId), note);
        }
        Question question = load(questionId);
        String stage = routes.stage(question);
        if (stage == null) {
            throw new WorkflowException("Question " + question.getCode() + " is " + question.getStatus()
                    + ", so it cannot be decided again");
        }
        switch (stage) {
            case ReviewRoutes.STAGE_SME -> {
                loadForDecision(actor, questionId);
                question.recordSme1(actor.getEmpId());
                return advance(question, actor, "SME review signed" + suffix(note));
            }
            case ReviewRoutes.STAGE_SECOND -> {
                loadForDecision(actor, questionId);
                if (actor.getEmpId().equalsIgnoreCase(question.getSme1EmpId())) {
                    throw new WorkflowException("Question " + question.getCode() + " needs a second, independent "
                            + "reviewer. You already signed the first review.");
                }
                question.recordSme2(actor.getEmpId());
                return advance(question, actor, "Second review signed" + suffix(note));
            }
            case ReviewRoutes.STAGE_LANGUAGE -> {
                if (!access.hasAny(actor.getId(), "question.language", "question.manage", "access.manage")) {
                    throw new WorkflowException("Only a language editor can sign the Marathi review.");
                }
                question.recordLanguage(actor.getEmpId());
                return advance(question, actor, "Marathi review signed" + suffix(note));
            }
            default -> {
                if (!access.hasAny(actor.getId(), "question.manage", "access.manage")) {
                    throw new WorkflowException("Final approval of exam items is given by the Assessment Cell.");
                }
                return approveFinal(actor, question, note);
            }
        }
    }

    /** Demo seeding only: approves a SUBMITTED item in one step, whatever its route. */
    @Transactional
    Question approveForDemoSeed(Employee actor, Long questionId, String note) {
        return approveFinal(actor, loadForDecision(actor, questionId), note);
    }

    /** After a sign-off: approve when nothing is left, else keep the item under review. */
    private Question advance(Question question, Employee actor, String note) {
        String next = routes.stage(question);
        if (ReviewRoutes.STAGE_CELL.equals(next) && !routes.needsCellApproval(question)) {
            return approveFinal(actor, question, note + "; practice item, approved (Cell samples 10%)");
        }
        Question saved = questions.save(question);
        log(saved, actor, Question.SUBMITTED, Question.SUBMITTED, note + "; next: " + routes.stageLabel(saved));
        return saved;
    }

    private static String suffix(String note) {
        return note == null || note.isBlank() ? "" : ": " + note.trim();
    }

    private Question approveFinal(Employee actor, Question question, String note) {
        question.setApproverEmpId(actor.getEmpId());
        if (question.getReviewerEmpId() == null || question.getReviewerEmpId().isBlank()) {
            question.setReviewerEmpId(actor.getEmpId());
        }
        question.setApprovedAt(LocalDateTime.now());
        question.setReviewChecked(false);
        return move(question, actor, Question.APPROVED, note);
    }

    @Transactional
    public Question reject(Employee actor, Long questionId, String note) {
        Question question = loadForDecision(actor, questionId);
        question.setReviewComment(note == null ? "" : note.trim());
        question.setReviewChecked(false);
        question.clearReviewSignOffs();
        return move(question, actor, Question.REJECTED, note);
    }

    /** Sends an item back to the programmer with mandatory actionable revision feedback. */
    @Transactional
    public Question sendBack(Employee actor, Long questionId, String comment) {
        Question question = loadForDecision(actor, questionId);
        String msg = comment == null ? "" : comment.trim();
        if (msg.isEmpty()) {
            throw new WorkflowException("Please write specific revision comments before sending back to the programmer.");
        }
        question.setReviewComment(msg);
        question.setReviewChecked(false);
        question.clearReviewSignOffs();
        return move(question, actor, Question.CHANGES_REQUESTED, "Sent back: " + msg);
    }

    /** A language editor returns an item whose Marathi needs fixing (language stage of the review route). */
    @Transactional
    public Question languageSendBack(Employee actor, Long questionId, String comment) {
        Question question = load(questionId);
        if (!Question.SUBMITTED.equals(question.getStatus())) {
            throw new WorkflowException("Question " + question.getCode() + " is not under review.");
        }
        if (!access.hasAny(actor.getId(), "question.language", "question.manage", "access.manage")) {
            throw new WorkflowException("Only a language editor can return an item for its Marathi.");
        }
        String msg = comment == null ? "" : comment.trim();
        if (msg.isEmpty()) {
            throw new WorkflowException("Please say what needs fixing in the Marathi.");
        }
        question.setReviewComment(msg);
        question.clearReviewSignOffs();
        return move(question, actor, Question.CHANGES_REQUESTED, "Sent back (Marathi): " + msg);
    }

    /** Submits a DRAFT or resubmits a CHANGES_REQUESTED item back to SME review queue. */
    @Transactional
    public Question submitForApproval(Employee actor, Long questionId, String note) {
        Question question = load(questionId);
        boolean allowed = access.hasAny(actor.getId(), "question.write", "question.manage", "access.manage");
        if (!allowed) {
            throw new WorkflowException("You do not have permission to submit questions.");
        }
        if (!Question.DRAFT.equalsIgnoreCase(question.getStatus())
                && !Question.CHANGES_REQUESTED.equalsIgnoreCase(question.getStatus())) {
            throw new WorkflowException("Question " + question.getCode() + " is " + question.getStatus()
                    + " and cannot be sent for approval right now.");
        }
        question.setReviewChecked(false);
        question.clearReviewSignOffs();
        return move(question, actor, Question.SUBMITTED,
                (note == null || note.isBlank()) ? "Submitted for SME review" : note.trim());
    }

    /** Moves an APPROVED item back into Non-Approved (DRAFT or SUBMITTED) for re-editing or quarantine. */
    @Transactional
    public Question moveToNonApproved(Employee actor, Long questionId, String targetStatus, String note) {
        Question question = load(questionId);
        if (!canSmeApprove(actor, question.getCompetencyCode())) {
            throw new WorkflowException("You are not authorized to recall approved items.");
        }
        if (QuestionSeal.sealed(question)) {
            throw new WorkflowException("Question " + question.getCode() + " is a sealed exam item. It can be retired, "
                    + "but not reopened: write a new item instead.");
        }
        String nextStatus = Question.DRAFT.equalsIgnoreCase(targetStatus) ? Question.DRAFT : Question.SUBMITTED;
        if (note != null && !note.isBlank()) {
            question.setReviewComment(note.trim());
        }
        question.setReviewChecked(false);
        question.clearReviewSignOffs();
        return move(question, actor, nextStatus,
                (note == null || note.isBlank()) ? "Moved from Approved to " + nextStatus : note.trim());
    }

    /** Unsave / permanently remove an unsent DRAFT question before submission. */
    @Transactional
    public void discardDraft(Employee actor, Long questionId) {
        Question question = load(questionId);
        if (!Question.DRAFT.equalsIgnoreCase(question.getStatus())
                && !Question.CHANGES_REQUESTED.equalsIgnoreCase(question.getStatus())) {
            throw new WorkflowException("Only Draft / Returned items can be discarded. Approved items should be retired instead.");
        }
        boolean allowed = question.getAuthorEmpId().equalsIgnoreCase(actor.getEmpId())
                || access.hasAny(actor.getId(), "question.manage", "access.manage");
        if (!allowed) {
            throw new WorkflowException("You can only discard your own draft items.");
        }
        String code = question.getCode();
        try {
            options.deleteAll(options.findByQuestionIdOrderByOrdAsc(questionId));
            history.deleteAll(history.findByQuestionIdOrderByIdAsc(questionId));
            questions.delete(question);
            questions.flush();
            audit.record(actor.getEmpId(), "question_draft_discarded", "question", code, "Removed draft");
        } catch (DataIntegrityViolationException ex) {
            throw new WorkflowException("Question " + code + " has attempt or variation history and cannot be deleted; retire it instead.");
        }
    }

    /** Takes an approved question out of use. Past results that used it are kept. */
    @Transactional
    public Question retire(Employee actor, Long questionId, String note) {
        Question question = load(questionId);
        if (!canSmeApprove(actor, question.getCompetencyCode())) {
            throw new WorkflowException("You are not allowed to retire questions");
        }
        return move(question, actor, Question.RETIRED, note);
    }

    /** Records that a new question entered the flow. Called by Excel import or AI Studio. */
    public void recordSubmitted(Question question, Employee actor, String note) {
        log(question, actor, "", question.getStatus(), note);
    }

    private Question loadForDecision(Employee actor, Long questionId) {
        Question question = load(questionId);
        if (!Question.SUBMITTED.equals(question.getStatus())) {
            throw new WorkflowException("Question " + question.getCode() + " is " + question.getStatus()
                    + ", so it cannot be decided again");
        }
        if (!canSmeApprove(actor, question.getCompetencyCode())) {
            throw new WorkflowException("You are not the subject expert for " + question.getCompetencyCode());
        }
        if (question.getAuthorEmpId().equals(actor.getEmpId())
                && !access.hasAny(actor.getId(), "question.manage", "access.manage")) {
            throw new WorkflowException("You cannot approve or reject a question you wrote");
        }
        return question;
    }

    private Question move(Question question, Employee actor, String toStatus, String note) {
        String fromStatus = question.getStatus();
        question.setStatus(toStatus);
        Question saved = questions.save(question);
        log(saved, actor, fromStatus, toStatus, note);
        return saved;
    }

    private void log(Question question, Employee actor, String fromStatus, String toStatus, String note) {
        history.save(new QuestionHistory(question.getId(), actor.getEmpId(), fromStatus, toStatus, note));
        audit.record(actor.getEmpId(), "question_" + toStatus.toLowerCase(), "question", question.getCode(), note);
    }

    private Question load(Long questionId) {
        return questions.findById(questionId).orElseThrow(() -> new WorkflowException("No such question"));
    }
}
