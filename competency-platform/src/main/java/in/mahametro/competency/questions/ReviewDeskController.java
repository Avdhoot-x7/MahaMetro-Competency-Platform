package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.CompetencyRepository;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The review desk (SRS GEN-03): the queue of items under review by stage, and the screen that shows a draft
 * beside the reference passage it came from, with one-click accept, edit, send back or reject. Every decision
 * carries a reason code; rejection reasons feed later generation prompts.
 */
@Controller
@RequestMapping("/questions/review-desk")
public class ReviewDeskController {

    private static final String[] VIEW_PERMISSIONS = {"question.approve", "question.language", "question.manage", "access.manage"};

    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final CompetencyRepository competencies;
    private final QuestionWorkflowService workflow;
    private final ReviewRoutes routes;
    private final ReviewFeedbackService feedback;
    private final QuestionQualityValidator validator;
    private final AccessService access;
    private final CurrentUser currentUser;

    public ReviewDeskController(QuestionRepository questions, QuestionOptionRepository options,
                                CompetencyRepository competencies, QuestionWorkflowService workflow,
                                ReviewRoutes routes, ReviewFeedbackService feedback, QuestionQualityValidator validator,
                                AccessService access, CurrentUser currentUser) {
        this.questions = questions;
        this.options = options;
        this.competencies = competencies;
        this.workflow = workflow;
        this.routes = routes;
        this.feedback = feedback;
        this.validator = validator;
        this.access = access;
        this.currentUser = currentUser;
    }

    /** One queue row. */
    public record QueueRow(Question question, String stage, String stageLabel, boolean canAct) {
    }

    @GetMapping
    public String queue(@RequestParam(value = "stage", required = false, defaultValue = "") String stageFilter,
                        @RequestParam(value = "competency", required = false, defaultValue = "") String competency,
                        Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, VIEW_PERMISSIONS);
        String comp = competency.isBlank() ? null : competency.trim().toUpperCase(Locale.ROOT);
        List<QueueRow> rows = new ArrayList<>();
        for (Question q : questions.findByStatus(Question.SUBMITTED)) {
            if (comp != null && !comp.equalsIgnoreCase(q.getCompetencyCode())) continue;
            String stage = workflow.isMultiStage() ? routes.stage(q) : ReviewRoutes.STAGE_SME;
            if (!stageFilter.isBlank() && !stageFilter.equalsIgnoreCase(stage)) continue;
            rows.add(new QueueRow(q, stage, workflow.isMultiStage() ? routes.stageLabel(q) : "SME review", canAct(me, q, stage)));
        }
        // Reviewers work one sub-competency at a time, so they see the whole pool (QB 11, step 7).
        rows.sort(Comparator.comparing((QueueRow r) -> r.question().getCompetencyCode())
                .thenComparing(r -> r.question().getSubCompetencyCode() == null ? "~" : r.question().getSubCompetencyCode())
                .thenComparing(r -> r.question().getId()));
        model.addAttribute("rows", rows);
        model.addAttribute("stageFilter", stageFilter);
        model.addAttribute("competency", comp);
        model.addAttribute("competencies", competencies.findAllByOrderByCodeAsc());
        model.addAttribute("multiStage", workflow.isMultiStage());
        return "questions/review_desk";
    }

    @GetMapping("/{id:\\d+}")
    public String item(@PathVariable("id") Long id, Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, VIEW_PERMISSIONS);
        Question q = questions.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (QuestionSeal.sealed(q)) {
            throw new AccessDeniedException("Question " + q.getCode() + " is a sealed exam item.");
        }
        List<QuestionOption> opts = options.findByQuestionIdOrderByOrdAsc(id);
        String stage = workflow.isMultiStage() ? routes.stage(q) : (Question.SUBMITTED.equals(q.getStatus()) ? ReviewRoutes.STAGE_SME : null);
        model.addAttribute("view", new QuestionView(q, opts));
        model.addAttribute("question", q);
        model.addAttribute("options", opts);
        model.addAttribute("stage", stage);
        model.addAttribute("stageLabel", workflow.isMultiStage() ? routes.stageLabel(q) : q.getLifecycleStage());
        model.addAttribute("safetyCritical", routes.isSafetyCritical(q));
        model.addAttribute("reviewersRequired", routes.reviewersRequired(q));
        model.addAttribute("multiStage", workflow.isMultiStage());
        model.addAttribute("canAct", stage != null && canAct(me, q, stage));
        model.addAttribute("qcViolations", validator.validate(q, opts));
        model.addAttribute("reasons", ReviewFeedbackService.REASONS);
        model.addAttribute("notes", feedback.history(id));
        return "questions/review_item";
    }

    @PostMapping("/{id:\\d+}")
    public String decide(@PathVariable("id") Long id,
                         @RequestParam("decision") String decision,
                         @RequestParam(value = "reasonCode", required = false, defaultValue = "") String reasonCode,
                         @RequestParam(value = "comment", required = false, defaultValue = "") String comment,
                         Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, VIEW_PERMISSIONS);
        Question q = questions.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String stage = workflow.isMultiStage() ? routes.stage(q) : ReviewRoutes.STAGE_SME;
        String d = decision.trim().toUpperCase(Locale.ROOT);
        String reasonLabel = ReviewFeedbackService.REASONS.getOrDefault(reasonCode, "");
        String message = (reasonLabel.isBlank() ? "" : reasonLabel + (comment.isBlank() ? "" : ": ")) + comment.trim();
        try {
            switch (d) {
                case "ACCEPT" -> workflow.approve(me, id, comment);
                case "SEND_BACK" -> {
                    if (message.isBlank()) throw new WorkflowException("Choose a reason or write what needs changing.");
                    if (ReviewRoutes.STAGE_LANGUAGE.equals(stage) && !workflow.canSmeApprove(me, q.getCompetencyCode())) {
                        workflow.languageSendBack(me, id, message);
                    } else {
                        workflow.sendBack(me, id, message);
                    }
                }
                case "REJECT" -> {
                    if (reasonCode.isBlank()) throw new WorkflowException("Choose a reason for rejecting the item.");
                    workflow.reject(me, id, message);
                }
                default -> throw new WorkflowException("Unknown decision " + decision);
            }
        } catch (WorkflowException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
            return "redirect:/questions/review-desk/" + id;
        }
        feedback.record(q, me.getEmpId(), stage == null ? "" : stage, d, reasonCode, comment);
        Question after = questions.findById(id).orElse(q);
        redirect.addFlashAttribute("successMsg", after.getCode() + ": " + switch (d) {
            case "ACCEPT" -> Question.APPROVED.equals(after.getStatus()) ? "approved, now Active."
                    : "signed. Next: " + routes.stageLabel(after) + ".";
            case "SEND_BACK" -> "sent back to the author.";
            default -> "rejected.";
        });
        return "redirect:/questions/review-desk";
    }

    private boolean canAct(Employee me, Question q, String stage) {
        if (stage == null) return false;
        return switch (stage) {
            case ReviewRoutes.STAGE_SME -> workflow.canSmeApprove(me, q.getCompetencyCode());
            case ReviewRoutes.STAGE_SECOND -> workflow.canSmeApprove(me, q.getCompetencyCode())
                    && !me.getEmpId().equalsIgnoreCase(q.getSme1EmpId());
            case ReviewRoutes.STAGE_LANGUAGE -> access.hasAny(me.getId(), "question.language", "question.manage", "access.manage");
            default -> access.hasAny(me.getId(), "question.manage", "access.manage");
        };
    }
}
