package in.mahametro.competency.scoring;

import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.security.Principal;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** HoD "Approve ratings" (practical ratings pending HoD approval). The old "Score my team" page now redirects. */
@Controller
public class TeamScoringController {

    private final TeamScoringService service;
    private final ModerationService scope;
    private final EmployeeRepository employees;
    private final CurrentUser currentUser;

    private in.mahametro.competency.development.LeaderWorkService leaderWork;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLeaderWork(in.mahametro.competency.development.LeaderWorkService leaderWork) {
        this.leaderWork = leaderWork;
    }

    public TeamScoringController(TeamScoringService service, ModerationService scope,
                                 EmployeeRepository employees, CurrentUser currentUser) {
        this.service = service;
        this.scope = scope;
        this.employees = employees;
        this.currentUser = currentUser;
    }

    /** "Score my team" was removed: rating now happens in Rate practical on the My Team page. */
    @GetMapping("/team/scoring")
    public String team(Principal principal) {
        currentUser.requireAny(principal, "team.rate", "team.view");
        return "redirect:/team#ratePractical";
    }

    @PostMapping("/team/scoring/{employeeId:\\d+}")
    public String score(@PathVariable Long employeeId, @RequestParam int workScore,
                        @RequestParam(defaultValue = "") String remark,
                        Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "team.rate", "team.view");
        try {
            service.score(me, employeeId, workScore, remark);
            redirect.addFlashAttribute("successMsg", "Score saved. Send it to your HoD when your team is done.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
        }
        return "redirect:/team/scoring";
    }

    @PostMapping("/team/scoring/submit")
    public String submit(Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "team.rate", "team.view");
        int n = service.submit(me);
        redirect.addFlashAttribute(n > 0 ? "successMsg" : "errorMsg",
                n > 0 ? n + " score(s) sent to your HoD." : "Nothing new to send. Score someone first.");
        return "redirect:/team/scoring";
    }

    /** HoD: practical ratings pending HoD approval, grouped by the supervisor who rated, most urgent first. */
    @GetMapping("/results-release")
    public String hod(@RequestParam(defaultValue = "") String dept, Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal,
                "department.view", "scoring.manual", "test.manage", "framework.manage", "access.manage");
        Set<String> allowed = scope.resolveAllowedDepartments(me);
        List<String> depts = allowed == null ? employees.findDistinctAssesseeDepartments() : List.copyOf(allowed);
        String selected = dept.isBlank() && allowed != null && !depts.isEmpty() ? depts.get(0) : dept;
        model.addAttribute("groups", leaderWork == null ? List.of() : leaderWork.approvals(me, selected));
        model.addAttribute("departments", depts);
        model.addAttribute("selectedDept", selected);
        model.addAttribute("activeTab", "moderation");
        return "team/publish";
    }

    @PostMapping("/results-release/approve/{scoreId:\\d+}")
    public String approve(@PathVariable Long scoreId, @RequestParam(defaultValue = "") String dept,
                          Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal,
                "department.view", "scoring.manual", "test.manage", "framework.manage", "access.manage");
        try {
            CompetencyScore cs = scope.approveRating(scoreId, me);
            String who = employees.findById(cs.getEmployeeId()).map(Employee::getNameEn).orElse("the employee");
            redirect.addFlashAttribute("successMsg", "Approved: " + who + ", " + cs.getCompetencyCode() + " "
                    + cs.getScore().stripTrailingZeros().toPlainString() + "%. It now counts in their score.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
        }
        return "redirect:/results-release?dept=" + java.net.URLEncoder.encode(dept, java.nio.charset.StandardCharsets.UTF_8);
    }

    @PostMapping("/results-release/approve-all")
    public String approveAll(@RequestParam(defaultValue = "") String rater, @RequestParam(defaultValue = "") String dept,
                             Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal,
                "department.view", "scoring.manual", "test.manage", "framework.manage", "access.manage");
        int n = 0;
        if (leaderWork != null) {
            for (var g : leaderWork.approvals(me, dept)) {
                if (!g.raterEmpId().equals(rater)) continue;
                for (var p : g.items()) {
                    scope.approveRating(p.score().getId(), me);
                    n++;
                }
            }
        }
        redirect.addFlashAttribute(n > 0 ? "successMsg" : "errorMsg",
                n > 0 ? "Approved " + n + " rating(s). They now count in each person's score." : "Nothing waiting to approve.");
        return "redirect:/results-release?dept=" + java.net.URLEncoder.encode(dept, java.nio.charset.StandardCharsets.UTF_8);
    }

    @PostMapping("/results-release/publish")
    public String publish(@RequestParam(defaultValue = "") String supervisor,
                          @RequestParam(required = false) Long ratingId,
                          @RequestParam(defaultValue = "") String comment,
                          @RequestParam(defaultValue = "") String dept,
                          Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal,
                "department.view", "scoring.manual", "test.manage", "framework.manage", "access.manage");
        int n = service.publish(me, supervisor, ratingId, comment);
        redirect.addFlashAttribute(n > 0 ? "successMsg" : "errorMsg",
                n > 0 ? "Published " + n + " result(s). Their profiles are updated." : "Nothing waiting to publish.");
        return "redirect:/results-release?dept=" + java.net.URLEncoder.encode(dept, java.nio.charset.StandardCharsets.UTF_8);
    }

    @PostMapping("/results-release/send-back/{ratingId:\\d+}")
    public String sendBack(@PathVariable Long ratingId, @RequestParam(defaultValue = "") String comment,
                           @RequestParam(defaultValue = "") String dept,
                           Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal,
                "department.view", "scoring.manual", "test.manage", "framework.manage", "access.manage");
        try {
            service.sendBack(me, ratingId, comment);
            redirect.addFlashAttribute("successMsg", "Sent back to the supervisor with your comment.");
        } catch (IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
        }
        return "redirect:/results-release?dept=" + java.net.URLEncoder.encode(dept, java.nio.charset.StandardCharsets.UTF_8);
    }
}
