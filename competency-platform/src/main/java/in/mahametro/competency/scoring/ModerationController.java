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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Departmental Moderation & Calibration Console (/moderation).
 * Accessible to HoD (department-scoped), Assessment Cell, and Superadmin.
 */
@Controller
@RequestMapping("/moderation")
public class ModerationController {

    private final ModerationService moderationService;
    private final EmployeeRepository employeeRepository;
    private final CurrentUser currentUser;

    public ModerationController(ModerationService moderationService,
                                EmployeeRepository employeeRepository,
                                CurrentUser currentUser) {
        this.moderationService = moderationService;
        this.employeeRepository = employeeRepository;
        this.currentUser = currentUser;
    }

    @GetMapping
    public String console(@RequestParam(value = "dept", required = false, defaultValue = "") String dept,
                          @RequestParam(value = "showAll", required = false, defaultValue = "false") boolean showAll,
                          Principal principal,
                          Model model) {
        Employee viewer = currentUser.requireAny(principal,
                "department.view", "scoring.manual", "test.manage", "framework.manage", "access.manage");
        if (!showAll) {
            return "redirect:/results-release";   // renamed: moderation is now "Publish results"
        }
        Set<String> allowedDepts = moderationService.resolveAllowedDepartments(viewer);
        List<ModerationService.ModerationRow> rows = moderationService.listModerationQueue(viewer, dept, !showAll);
        long flaggedCount = rows.stream().filter(ModerationService.ModerationRow::discrepancyFlagged).count();
        long pendingCount = rows.stream()
                .filter(r -> CompetencyScore.MOD_PENDING.equalsIgnoreCase(r.moderationStatus())).count();

        model.addAttribute("activeTab", "moderation");
        model.addAttribute("rows", rows);
        model.addAttribute("flaggedCount", flaggedCount);
        model.addAttribute("pendingCount", pendingCount);
        model.addAttribute("selectedDept", dept);
        model.addAttribute("showAll", showAll);
        model.addAttribute("departments", allowedDepts == null
                ? employeeRepository.findDistinctAssesseeDepartments()
                : List.copyOf(allowedDepts));
        return "moderation/console";
    }

    @PostMapping("/release/{scoreId:\\d+}")
    public String releaseItem(@PathVariable("scoreId") Long scoreId,
                              @RequestParam(value = "note", required = false, defaultValue = "") String note,
                              Principal principal,
                              RedirectAttributes redirect) {
        Employee moderator = currentUser.requireAny(principal,
                "department.view", "scoring.manual", "test.manage", "framework.manage", "access.manage");
        moderationService.releaseScoreGroup(scoreId, moderator, note);
        redirect.addFlashAttribute("successMsg", "Calibration verified & competency score released.");
        return "redirect:/moderation";
    }

    @PostMapping("/release-employee")
    public String releaseEmployee(@RequestParam("employeeId") Long employeeId,
                                  @RequestParam(value = "cycle", required = false, defaultValue = "") String cycle,
                                  @RequestParam(value = "note", required = false, defaultValue = "") String note,
                                  Principal principal,
                                  RedirectAttributes redirect) {
        Employee moderator = currentUser.requireAny(principal,
                "department.view", "scoring.manual", "test.manage", "framework.manage", "access.manage");
        int count = moderationService.releaseEmployeeCycle(employeeId, cycle, moderator, note);
        redirect.addFlashAttribute("successMsg", "Released " + count + " moderated result(s) for employee #" + employeeId + ".");
        return "redirect:/moderation";
    }
}
