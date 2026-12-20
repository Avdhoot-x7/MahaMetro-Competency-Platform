package in.mahametro.competency.questions;

import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.CompetencyRepository;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Bulk tagging of items already in the bank with sub-competency, DoD and content category (SRS QB-01).
 *
 * This is the only way to tag approved exam items, because they are sealed and can no longer be opened in
 * the editor. Only the tags change here: the wording of a sealed item is never shown, just its code.
 */
@Controller
@RequestMapping("/questions/tagging")
public class QuestionTaggingController {

    private final QuestionRepository questions;
    private final CompetencyRepository competencies;
    private final QuestionTaggingService tagging;
    private final AuditService audit;
    private final CurrentUser currentUser;

    public QuestionTaggingController(QuestionRepository questions, CompetencyRepository competencies,
                                     QuestionTaggingService tagging, AuditService audit, CurrentUser currentUser) {
        this.questions = questions;
        this.competencies = competencies;
        this.tagging = tagging;
        this.audit = audit;
        this.currentUser = currentUser;
    }

    /** One row of the page. */
    public record Row(Question question, String preview, boolean sealed) {
    }

    @GetMapping
    public String page(@RequestParam(value = "competency", required = false) String competency,
                       @RequestParam(value = "untagged", required = false, defaultValue = "false") boolean untaggedOnly,
                       Principal principal, Model model) {
        currentUser.requireAny(principal, "question.manage", "framework.manage", "access.manage");
        String comp = competency == null || competency.isBlank() ? null : competency.trim().toUpperCase(Locale.ROOT);
        List<Row> rows = new ArrayList<>();
        int untagged = 0;
        if (comp != null) {
            for (Question q : questions.findByCompetencyCodeOrderByIdAsc(comp)) {
                if (Question.RETIRED.equalsIgnoreCase(q.getStatus()) || Question.REJECTED.equalsIgnoreCase(q.getStatus())) {
                    continue;
                }
                boolean isUntagged = q.getSubCompetencyCode() == null;
                if (isUntagged) untagged++;
                if (untaggedOnly && !isUntagged) continue;
                boolean sealed = QuestionSeal.sealed(q);
                String preview = sealed ? QuestionSeal.SEALED_PLACEHOLDER : shorten(q.getStemEn());
                rows.add(new Row(q, preview, sealed));
            }
        }
        model.addAttribute("competencies", competencies.findAllByOrderByCodeAsc());
        model.addAttribute("competency", comp);
        model.addAttribute("untaggedOnly", untaggedOnly);
        model.addAttribute("untaggedCount", untagged);
        model.addAttribute("rows", rows);
        model.addAttribute("subCompetencies", tagging.subsFor(comp));
        model.addAttribute("contentCategories", QuestionTaggingService.CONTENT_CATEGORIES);
        return "questions/tagging";
    }

    @PostMapping
    @Transactional
    public String save(@RequestParam("competency") String competency,
                       @RequestParam(value = "untagged", required = false, defaultValue = "false") boolean untaggedOnly,
                       @RequestParam(value = "qid", required = false) List<Long> ids,
                       @RequestParam(value = "sub", required = false) List<String> subs,
                       @RequestParam(value = "dod", required = false) List<Integer> dods,
                       @RequestParam(value = "cat", required = false) List<String> cats,
                       Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "question.manage", "framework.manage", "access.manage");
        int changed = 0;
        List<String> errors = new ArrayList<>();
        if (ids != null) {
            for (int i = 0; i < ids.size(); i++) {
                Question q = questions.findById(ids.get(i)).orElse(null);
                if (q == null || !q.getCompetencyCode().equalsIgnoreCase(competency)) continue;
                String sub = value(subs, i);
                Integer dod = dods != null && i < dods.size() ? dods.get(i) : null;
                String cat = value(cats, i);
                boolean same = Objects.equals(blankToNull(sub), q.getSubCompetencyCode())
                        && Objects.equals(dod, q.getDod() != null ? q.getDod() : q.getTargetLevel())
                        && Objects.equals(blankToNull(cat), q.getContentCategory());
                if (same) continue;
                String oldTags = describe(q);
                // Topics are kept only while the sub-competency stays the same.
                boolean sameSub = Objects.equals(blankToNull(sub), q.getSubCompetencyCode());
                String error = tagging.apply(q, sub, sameSub ? q.getTopicId() : null, sameSub ? q.getSubTopicId() : null,
                        dod, cat, actor.getEmpId());
                if (error != null) {
                    errors.add(q.getCode() + ": " + error);
                    continue;
                }
                questions.save(q);
                audit.record(actor.getEmpId(), "question_tagged", "question", q.getCode(), oldTags + " -> " + describe(q));
                changed++;
            }
        }
        if (changed > 0) {
            redirect.addFlashAttribute("successMsg", "Tagged " + changed + " item(s).");
        }
        if (!errors.isEmpty()) {
            redirect.addFlashAttribute("errorMsg", String.join(" | ", errors.subList(0, Math.min(10, errors.size())))
                    + (errors.size() > 10 ? " (and " + (errors.size() - 10) + " more)" : ""));
        }
        if (changed == 0 && errors.isEmpty()) {
            redirect.addFlashAttribute("successMsg", "No changes to save.");
        }
        redirect.addAttribute("competency", competency);
        redirect.addAttribute("untagged", untaggedOnly);
        return "redirect:/questions/tagging";
    }

    private static String describe(Question q) {
        return "sub=" + q.getSubCompetencyCode() + ", dod=" + q.getDod() + ", cat=" + q.getContentCategory();
    }

    private static String value(List<String> list, int i) {
        return list != null && i < list.size() ? list.get(i) : null;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String shorten(String text) {
        if (text == null) return "";
        String plain = text.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return plain.length() > 140 ? plain.substring(0, 137) + "..." : plain;
    }
}
