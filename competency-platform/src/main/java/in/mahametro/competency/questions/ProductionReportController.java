package in.mahametro.competency.questions;

import in.mahametro.competency.access.CurrentUser;
import java.security.Principal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Weekly production report (SRS GEN-01). */
@Controller
public class ProductionReportController {

    private final ProductionReportService reports;
    private final ReviewRoutes routes;
    private final QuestionRepository questions;
    private final QuestionWorkflowService workflow;
    private final CurrentUser currentUser;

    public ProductionReportController(ProductionReportService reports, ReviewRoutes routes, QuestionRepository questions,
                                      QuestionWorkflowService workflow, CurrentUser currentUser) {
        this.reports = reports;
        this.routes = routes;
        this.questions = questions;
        this.workflow = workflow;
        this.currentUser = currentUser;
    }

    @GetMapping("/questions/production-report")
    public String report(@RequestParam(value = "week", required = false) String week, Principal principal, Model model) {
        currentUser.requireAny(principal, "question.manage", "framework.manage", "question.approve", "access.manage");
        LocalDate day = LocalDate.now();
        if (week != null && !week.isBlank()) {
            try {
                day = LocalDate.parse(week.trim());
            } catch (DateTimeParseException ignored) {
                // fall back to this week
            }
        }
        ProductionReportService.Report report = reports.build(day, routes, questions, workflow.isMultiStage());
        model.addAttribute("report", report);
        model.addAttribute("prevWeek", report.weekStart().minusWeeks(1));
        model.addAttribute("nextWeek", report.weekStart().plusWeeks(1));
        model.addAttribute("isCurrentWeek", !report.weekStart().isBefore(ProductionReportService.weekStart(LocalDate.now())));
        return "questions/production_report";
    }
}
