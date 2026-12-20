package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.CompetencyRepository;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Concurrent Section-Based SME & Assessment Cell Review Console:
 * - Approver selects one unclaimed section at a time (sections locked by peers are hidden).
 * - Explicit "Leave Section" button releases lock cleanly.
 * - Two-tab layout inside every section:
 *   1) Non-Approved Queue (Select One / Select All -> Approve, Save Checked Progress, Send Back w/ Comment, Reject)
 *   2) Approved Bank (Dropdown Search -> Move Specific or Selected All to Non-Approved)
 */
@Controller
@RequestMapping("/questions/review")
public class QuestionApprovalController {

    private static final List<String> NON_APPROVED_STATUSES = List.of(
            Question.SUBMITTED, Question.CHANGES_REQUESTED, Question.DRAFT, Question.REJECTED);

    public record ReviewSectionCard(
            SectionLockService.SectionDefinition section,
            SectionLock lock,
            boolean lockedByMe,
            boolean lockedByOther,
            long waitingCount,
            long sentBackCount,
            long draftCount,
            long rejectedCount,
            long nonApprovedTotal,
            long approvedCount,
            java.time.LocalDateTime deadline,
            long overdueCount,
            boolean redFlag,
            String status
    ) {
        /** Days left before the review deadline (negative = overdue), or null when nothing is waiting. */
        public Long daysLeft() {
            return deadline == null ? null : java.time.Duration.between(java.time.LocalDateTime.now(), deadline).toDays();
        }

        /** Text for the deadline column: a date while there is time, a warning once it has passed. */
        public String deadlineText() {
            if (deadline == null) return "Nothing waiting";
            long hours = java.time.Duration.between(java.time.LocalDateTime.now(), deadline).toHours();
            if (hours < 0) {
                long late = Math.max(1, -hours / 24);
                return "Deadline crossed " + late + (late == 1 ? " day" : " days") + " ago";
            }
            return hours < 24 ? "Due within " + Math.max(1, hours) + " h" : (hours / 24) + " days left";
        }
    }

    /** Reviewers have 7 days from submission to decide each question. */
    public static final int REVIEW_DAYS = 7;

    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @org.springframework.beans.factory.annotation.Autowired
    public void setJdbc(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final CompetencyRepository competencies;
    private final SectionLockService sectionLocks;
    private final QuestionWorkflowService workflow;
    private final AccessService access;
    private final CurrentUser currentUser;

    public QuestionApprovalController(QuestionRepository questions,
                                      QuestionOptionRepository options,
                                      CompetencyRepository competencies,
                                      SectionLockService sectionLocks,
                                      QuestionWorkflowService workflow,
                                      AccessService access,
                                      CurrentUser currentUser) {
        this.questions = questions;
        this.options = options;
        this.competencies = competencies;
        this.sectionLocks = sectionLocks;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
    }

    @GetMapping
    public String reviewBoard(Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, "question.approve", "question.manage", "access.manage");
        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");

        Map<String, SectionLock> lockMap = sectionLocks.getLocksByKind(SectionLock.ROLE_APPROVER);
        Optional<SectionLock> myLock = sectionLocks.getActiveLockForUser(SectionLock.ROLE_APPROVER, me.getEmpId());

        List<ReviewSectionCard> availableSections = new ArrayList<>();
        List<ReviewSectionCard> peerLockedSections = new ArrayList<>();

        for (SectionLockService.SectionDefinition sec : sectionLocks.getAllSections()) {
            SectionLock lock = lockMap.get(sec.key());
            boolean mine = lock != null && lock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId());
            boolean other = lock != null && !mine;

            long waiting = questions.countByTopicNoAndStatus(sec.key(), Question.SUBMITTED);
            long sentBack = questions.countByTopicNoAndStatus(sec.key(), Question.CHANGES_REQUESTED);
            long drafts = questions.countByTopicNoAndStatus(sec.key(), Question.DRAFT);
            long rejected = questions.countByTopicNoAndStatus(sec.key(), Question.REJECTED);
            long nonApproved = waiting + sentBack + drafts + rejected;
            long approved = questions.countByTopicNoAndStatus(sec.key(), Question.APPROVED);

            // Deadline: 7 days after the oldest waiting submission. Each question past 7 days is one missed milestone.
            java.time.LocalDateTime cutoff = java.time.LocalDateTime.now().minusDays(REVIEW_DAYS);
            Map<String, Object> agg = jdbc.queryForMap("SELECT MIN(updated_at) AS oldest, "
                    + "SUM(CASE WHEN updated_at < ? THEN 1 ELSE 0 END) AS late FROM question WHERE topic_no = ? AND status = ?",
                    java.sql.Timestamp.valueOf(cutoff), sec.key(), Question.SUBMITTED);
            Object o = agg.get("oldest");
            java.time.LocalDateTime oldest = o instanceof java.sql.Timestamp ts ? ts.toLocalDateTime()
                    : (o instanceof java.time.LocalDateTime ldt ? ldt : null);
            long late = agg.get("late") == null ? 0 : ((Number) agg.get("late")).longValue();
            boolean safety = competencies.findById(sec.defaultCompetency()).map(c -> c.isSafetyCritical()).orElse(false);
            boolean redFlag = safety && rejected > 0;
            String status = redFlag || late >= 2 ? "Critical" : (late == 1 ? "Behind" : "On track");
            ReviewSectionCard card = new ReviewSectionCard(
                    sec, lock, mine, other, waiting, sentBack, drafts, rejected, nonApproved, approved,
                    oldest == null ? null : oldest.plusDays(REVIEW_DAYS), late, redFlag, status);
            if (other) {
                peerLockedSections.add(card);
            } else {
                availableSections.add(card);
            }
        }

        model.addAttribute("activeTab", "review");
        model.addAttribute("employee", me);
        model.addAttribute("isCellOrAdmin", isCellOrAdmin);
        model.addAttribute("myLock", myLock.orElse(null));
        model.addAttribute("sectionMap", sectionLocks.getSectionMap());
        model.addAttribute("availableSections", availableSections);
        model.addAttribute("peerLockedSections", peerLockedSections);
        model.addAttribute("allLocks", isCellOrAdmin ? sectionLocks.listAllLocks() : List.of());

        model.addAttribute("totalWaiting", questions.countByStatus(Question.SUBMITTED));
        model.addAttribute("totalSentBack", questions.countByStatus(Question.CHANGES_REQUESTED));
        model.addAttribute("totalNonApproved", questions.countByStatusIn(NON_APPROVED_STATUSES));
        model.addAttribute("totalApproved", questions.countByStatus(Question.APPROVED));
        return "questions/review";
    }

    @PostMapping("/claim")
    public String claimReviewSection(@RequestParam("sectionKey") String sectionKey,
                                     Principal principal,
                                     RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.approve", "question.manage", "access.manage");
        try {
            sectionLocks.claimSection(SectionLock.ROLE_APPROVER, sectionKey, me, "SME approval session");
            redirect.addFlashAttribute("successMsg",
                    "Section '" + sectionKey + "' claimed for review (hidden from other approvers while active).");
            return "redirect:/questions/review/section/" + url(sectionKey);
        } catch (WorkflowException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
            return "redirect:/questions/review";
        }
    }

    @PostMapping("/release")
    public String releaseReviewSection(@RequestParam("sectionKey") String sectionKey,
                                       @RequestParam(value = "roleKind", defaultValue = SectionLock.ROLE_APPROVER) String roleKind,
                                       Principal principal,
                                       RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.approve", "question.manage", "access.manage");
        boolean overrideAllowed = access.hasAny(me.getId(), "question.manage", "access.manage");
        String effectiveKind = overrideAllowed && SectionLock.ROLE_PROGRAMMER.equalsIgnoreCase(roleKind)
                ? SectionLock.ROLE_PROGRAMMER : SectionLock.ROLE_APPROVER;
        try {
            sectionLocks.releaseSection(effectiveKind, sectionKey, me, overrideAllowed);
            redirect.addFlashAttribute("successMsg",
                    "Released " + effectiveKind + " section lock on '" + sectionKey + "'.");
        } catch (WorkflowException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
        }
        return "redirect:/questions/review";
    }

    @GetMapping("/section/{sectionKey}")
    public String reviewSection(@PathVariable("sectionKey") String sectionKey,
                                @RequestParam(value = "tab", defaultValue = "non_approved") String tab,
                                @RequestParam(value = "subStatus", defaultValue = "ALL") String subStatus,
                                @RequestParam(value = "competencyCode", defaultValue = "") String competencyCode,
                                @RequestParam(value = "qtype", defaultValue = "") String qtype,
                                @RequestParam(value = "difficultyBand", defaultValue = "") String difficultyBand,
                                @RequestParam(value = "q", defaultValue = "") String keyword,
                                @RequestParam(value = "size", defaultValue = "200") int size,
                                Principal principal,
                                RedirectAttributes redirect,
                                Model model) {
        Employee me = currentUser.requireAny(principal, "question.approve", "question.manage", "access.manage");
        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");

        Map<String, SectionLock> lockMap = sectionLocks.getLocksByKind(SectionLock.ROLE_APPROVER);
        SectionLock currentLock = lockMap.get(sectionKey);
        if (currentLock != null && !currentLock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId()) && !isCellOrAdmin) {
            redirect.addFlashAttribute("errorMsg",
                    "Section '" + sectionKey + "' is currently claimed by Approver " + currentLock.getLockedByName() + ".");
            return "redirect:/questions/review";
        }
        if (currentLock == null && !isCellOrAdmin) {
            redirect.addFlashAttribute("errorMsg",
                    "Please click Claim & Open on section '" + sectionKey + "' before entering the Approval Console.");
            return "redirect:/questions/review";
        }

        int pageLimit = Math.max(20, Math.min(200, size));
        List<Question> allSectionItems = questions.findByTopicNoOrderByIdDesc(sectionKey);

        long waitingCount = allSectionItems.stream().filter(i -> Question.SUBMITTED.equalsIgnoreCase(i.getStatus())).count();
        long sentBackCount = allSectionItems.stream().filter(i -> Question.CHANGES_REQUESTED.equalsIgnoreCase(i.getStatus())).count();
        long draftCount = allSectionItems.stream().filter(i -> Question.DRAFT.equalsIgnoreCase(i.getStatus())).count();
        long rejectedCount = allSectionItems.stream().filter(i -> Question.REJECTED.equalsIgnoreCase(i.getStatus())).count();
        long approvedCount = allSectionItems.stream().filter(i -> Question.APPROVED.equalsIgnoreCase(i.getStatus())).count();
        long nonApprovedCount = waitingCount + sentBackCount + draftCount + rejectedCount;

        boolean isApprovedTab = "approved".equalsIgnoreCase(tab);
        String kwLower = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String subNorm = subStatus == null ? "ALL" : subStatus.trim().toUpperCase(Locale.ROOT);

        List<Question> filtered = allSectionItems.stream()
                .filter(item -> {
                    if (isApprovedTab) {
                        return Question.APPROVED.equalsIgnoreCase(item.getStatus());
                    }
                    if (Question.APPROVED.equalsIgnoreCase(item.getStatus())
                            || Question.RETIRED.equalsIgnoreCase(item.getStatus())) {
                        return false;
                    }
                    return "ALL".equals(subNorm) || subNorm.equalsIgnoreCase(item.getStatus());
                })
                .filter(item -> competencyCode.isBlank() || competencyCode.equalsIgnoreCase(item.getCompetencyCode()))
                .filter(item -> qtype.isBlank() || qtype.equalsIgnoreCase(item.getQtype()))
                .filter(item -> difficultyBand.isBlank() || difficultyBand.equalsIgnoreCase(item.getDifficultyBand()))
                .filter(item -> kwLower.isEmpty()
                        || item.getCode().toLowerCase(Locale.ROOT).contains(kwLower)
                        || item.getStemEn().toLowerCase(Locale.ROOT).contains(kwLower)
                        || item.getAuthorEmpId().toLowerCase(Locale.ROOT).contains(kwLower)
                        || item.getReviewComment().toLowerCase(Locale.ROOT).contains(kwLower))
                .limit(pageLimit)
                .toList();

        List<QuestionView> itemViews = filtered.stream()
                .map(q -> new QuestionView(q, options.findByQuestionIdOrderByOrdAsc(q.getId())))
                .toList();

        SectionLockService.SectionDefinition secDef = sectionLocks.getSectionMap()
                .getOrDefault(sectionKey, new SectionLockService.SectionDefinition(sectionKey, sectionKey, "", "C01"));

        model.addAttribute("activeTab", "review");
        model.addAttribute("employee", me);
        model.addAttribute("isCellOrAdmin", isCellOrAdmin);
        model.addAttribute("lockedByMe", currentLock != null && currentLock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId()));
        model.addAttribute("section", secDef);
        model.addAttribute("sectionLock", currentLock);
        model.addAttribute("tab", isApprovedTab ? "approved" : "non_approved");
        model.addAttribute("subStatus", subNorm);
        model.addAttribute("competencyCode", competencyCode);
        model.addAttribute("qtype", qtype);
        model.addAttribute("difficultyBand", difficultyBand);
        model.addAttribute("keyword", keyword);
        model.addAttribute("pageLimit", pageLimit);

        model.addAttribute("itemViews", itemViews);
        model.addAttribute("competencies", competencies.findAllByOrderByCodeAsc());
        model.addAttribute("waitingCount", waitingCount);
        model.addAttribute("sentBackCount", sentBackCount);
        model.addAttribute("draftCount", draftCount);
        model.addAttribute("rejectedCount", rejectedCount);
        model.addAttribute("nonApprovedCount", nonApprovedCount);
        model.addAttribute("approvedCount", approvedCount);
        return "questions/review_section";
    }

    @PostMapping("/action")
    @Transactional
    public String reviewAction(@RequestParam("sectionKey") String sectionKey,
                               @RequestParam("action") String action,
                               @RequestParam(value = "tab", defaultValue = "non_approved") String tab,
                               @RequestParam(value = "subStatus", defaultValue = "ALL") String subStatus,
                               @RequestParam(value = "competencyCode", defaultValue = "") String competencyCode,
                               @RequestParam(value = "qtype", defaultValue = "") String qtype,
                               @RequestParam(value = "difficultyBand", defaultValue = "") String difficultyBand,
                               @RequestParam(value = "q", defaultValue = "") String keyword,
                               @RequestParam(value = "size", defaultValue = "200") int size,
                               @RequestParam(value = "singleId", required = false) Long singleId,
                               @RequestParam(value = "questionIds", required = false) List<Long> questionIds,
                               @RequestParam(value = "visibleIds", required = false) List<Long> visibleIds,
                               @RequestParam(value = "comment", defaultValue = "") String comment,
                               @RequestParam(value = "recallTargetStatus", defaultValue = Question.SUBMITTED) String recallTargetStatus,
                               Principal principal,
                               RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.approve", "question.manage", "access.manage");
        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");
        SectionLock currentLock = sectionLocks.getLocksByKind(SectionLock.ROLE_APPROVER).get(sectionKey);
        if (!isCellOrAdmin) {
            if (currentLock == null) {
                redirect.addFlashAttribute("errorMsg",
                        "Your section claim on '" + sectionKey + "' expired or was released. Please re-claim it to submit review decisions.");
                return "redirect:/questions/review";
            }
            if (!currentLock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId())) {
                redirect.addFlashAttribute("errorMsg",
                        "Section '" + sectionKey + "' is currently claimed by Approver " + currentLock.getLockedByName() + ".");
                return "redirect:/questions/review";
            }
        }
        List<Long> selected = (singleId != null)
                ? List.of(singleId)
                : (questionIds != null ? questionIds : List.of());

        int okCount = 0;
        List<String> errs = new ArrayList<>();

        switch (action.toUpperCase(Locale.ROOT)) {
            case "SAVE_CHECKED_PROGRESS" -> {
                Set<Long> checkedSet = Set.copyOf(selected);
                if (visibleIds != null && !visibleIds.isEmpty()) {
                    for (Question q : questions.findAllById(visibleIds)) {
                        if (!belongsToSection(q, sectionKey)) {
                            continue;
                        }
                        boolean ck = checkedSet.contains(q.getId());
                        if (q.isReviewChecked() != ck) {
                            q.setReviewChecked(ck);
                            questions.save(q);
                        }
                        if (ck) okCount++;
                    }
                }
                redirect.addFlashAttribute("successMsg",
                        "Saved review progress (" + okCount + " items marked as checked for next action).");
            }
            case "APPROVE_SINGLE", "APPROVE_SELECTED" -> {
                if (selected.isEmpty()) {
                    errs.add("Select at least one Waiting (SUBMITTED) question to approve.");
                } else {
                    for (Long qid : selected) {
                        try {
                            verifyQuestionInSection(qid, sectionKey);
                            workflow.approve(me, qid, comment.isBlank() ? "Approved in Section Review" : comment);
                            okCount++;
                        } catch (WorkflowException ex) {
                            errs.add(ex.getMessage());
                        }
                    }
                    if (okCount > 0) {
                        redirect.addFlashAttribute("successMsg", "Approved " + okCount + " question(s) into the live Question Bank.");
                    }
                }
            }
            case "APPROVE_ALL" -> {
                List<Question> waiting = questions.findByTopicNoAndStatus(sectionKey, Question.SUBMITTED);
                for (Question q : waiting) {
                    try {
                        workflow.approve(me, q.getId(), comment.isBlank() ? "Bulk approved section waiting queue" : comment);
                        okCount++;
                    } catch (WorkflowException ex) {
                        errs.add(ex.getMessage());
                    }
                }
                if (okCount > 0) {
                    redirect.addFlashAttribute("successMsg", "Approved " + okCount + " waiting question(s) in section '" + sectionKey + "'.");
                } else if (errs.isEmpty()) {
                    errs.add("No SUBMITTED questions waiting approval in this section.");
                }
            }
            case "SEND_BACK_SINGLE", "SEND_BACK_SELECTED" -> {
                if (selected.isEmpty()) {
                    errs.add("Select at least one Submitted question to send back to the Programmer.");
                } else if (comment == null || comment.isBlank()) {
                    errs.add("Please write specific revision feedback in the comment box before sending back to the Programmer.");
                } else {
                    for (Long qid : selected) {
                        try {
                            verifyQuestionInSection(qid, sectionKey);
                            workflow.sendBack(me, qid, comment);
                            okCount++;
                        } catch (WorkflowException ex) {
                            errs.add(ex.getMessage());
                        }
                    }
                    if (okCount > 0) {
                        redirect.addFlashAttribute("successMsg",
                                "Sent " + okCount + " question(s) back to Programmer with comment: \"" + comment.trim() + "\"");
                    }
                }
            }
            case "REJECT_SINGLE", "REJECT_SELECTED" -> {
                if (selected.isEmpty()) {
                    errs.add("Select at least one Submitted question to completely reject.");
                } else {
                    String reason = comment.isBlank() ? "Completely rejected during SME review" : comment.trim();
                    for (Long qid : selected) {
                        try {
                            verifyQuestionInSection(qid, sectionKey);
                            workflow.reject(me, qid, reason);
                            okCount++;
                        } catch (WorkflowException ex) {
                            errs.add(ex.getMessage());
                        }
                    }
                    if (okCount > 0) {
                        redirect.addFlashAttribute("successMsg", "Completely rejected " + okCount + " question(s).");
                    }
                }
            }
            case "MOVE_TO_NON_APPROVED" -> {
                if (selected.isEmpty()) {
                    errs.add("Select one or more Approved questions (or use Select All) to move to Non-Approved.");
                } else {
                    String target = Question.DRAFT.equalsIgnoreCase(recallTargetStatus) ? Question.DRAFT : Question.SUBMITTED;
                    for (Long qid : selected) {
                        try {
                            verifyQuestionInSection(qid, sectionKey);
                            workflow.moveToNonApproved(me, qid, target, comment.isBlank() ? "Recalled from Approved Bank" : comment);
                            okCount++;
                        } catch (WorkflowException ex) {
                            errs.add(ex.getMessage());
                        }
                    }
                    if (okCount > 0) {
                        redirect.addFlashAttribute("successMsg",
                                "Moved " + okCount + " approved question(s) back to Non-Approved (" + target + ").");
                    }
                }
            }
            default -> errs.add("Unsupported review action: " + action);
        }

        if (!errs.isEmpty()) {
            redirect.addFlashAttribute("errorMsg", String.join(" | ", errs.stream().distinct().limit(3).toList()));
        }
        StringBuilder redirectUrl = new StringBuilder("redirect:/questions/review/section/")
                .append(url(sectionKey))
                .append("?tab=").append(url(tab))
                .append("&subStatus=").append(url(subStatus));
        if (competencyCode != null && !competencyCode.isBlank()) {
            redirectUrl.append("&competencyCode=").append(url(competencyCode));
        }
        if (qtype != null && !qtype.isBlank()) {
            redirectUrl.append("&qtype=").append(url(qtype));
        }
        if (difficultyBand != null && !difficultyBand.isBlank()) {
            redirectUrl.append("&difficultyBand=").append(url(difficultyBand));
        }
        if (keyword != null && !keyword.isBlank()) {
            redirectUrl.append("&q=").append(url(keyword));
        }
        int clampedSize = Math.max(20, Math.min(200, size));
        if (clampedSize != 200) {
            redirectUrl.append("&size=").append(clampedSize);
        }
        return redirectUrl.toString();
    }

    private boolean belongsToSection(Question q, String sectionKey) {
        return q != null && sectionKey != null && sectionKey.equalsIgnoreCase(q.getTopicNo());
    }

    private void verifyQuestionInSection(Long qid, String sectionKey) {
        Question q = questions.findById(qid).orElseThrow(() -> new WorkflowException("No such question"));
        if (!belongsToSection(q, sectionKey)) {
            throw new WorkflowException("Question " + q.getCode() + " does not belong to section '" + sectionKey + "'.");
        }
    }

    private String url(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
