package in.mahametro.competency.development;

import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

/**
 * "Start training" on the IDP page: one page per topic with its files, links and practice test.
 * Downloads and link opens pass through here so they count towards the topic's training score.
 */
@Controller
public class TrainingController {

    private static final String CODE = "{code:[A-Za-z0-9._-]{1,40}}";

    private final DevelopmentPlanRepository plans;
    private final PrescriptionService prescriptions;
    private final IdpResourceRepository resources;
    private final CompetencyRepository competencies;
    private final TrainingProgressService training;
    private final CurrentUser currentUser;

    public TrainingController(DevelopmentPlanRepository plans, PrescriptionService prescriptions, IdpResourceRepository resources,
                              CompetencyRepository competencies, TrainingProgressService training, CurrentUser currentUser) {
        this.plans = plans;
        this.prescriptions = prescriptions;
        this.resources = resources;
        this.competencies = competencies;
        this.training = training;
        this.currentUser = currentUser;
    }

    @GetMapping("/plans/training/" + CODE)
    public String page(@PathVariable("code") String code, Principal principal, Model model) {
        Employee me = currentUser.get(principal);
        DevelopmentPlanItem item = planItem(me, code);
        List<IdpResource> res = resourcesFor(code);
        List<IdpResource> files = new ArrayList<>();
        List<IdpResource> links = new ArrayList<>();
        for (IdpResource r : res) {
            if (r.getMediaId() != null) files.add(r);
            if (TrainingProgressService.isWebLink(r.getCourseUrl())) links.add(r);
        }
        TrainingProgressService.Progress progress = training.progress(me, List.of(code), Map.of(code, res)).get(code);
        Competency comp = competencies.findById(code).orElse(null);
        model.addAttribute("code", code);
        model.addAttribute("topicName", comp != null ? comp.getNameEn() : code);
        model.addAttribute("item", item);
        model.addAttribute("files", files);
        model.addAttribute("links", links);
        model.addAttribute("progress", progress);
        model.addAttribute("currentUser", me);
        return "plans/training";
    }

    /** Counts the download, then sends the file as a download. */
    @GetMapping("/plans/training/" + CODE + "/file/{id:\\d+}")
    public String file(@PathVariable("code") String code, @PathVariable("id") Long id, Principal principal) {
        Employee me = currentUser.get(principal);
        planItem(me, code);
        IdpResource r = resourceFor(code, id);
        if (r.getMediaId() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No file on this item.");
        training.record(me.getId(), code, TrainingProgressService.SRC_FILE, r.getId(), null);
        return "redirect:/idp-resources/" + r.getId() + "/file?download=true";
    }

    /** Counts the link as opened, then goes to it. Only web links (http/https) and pages of this site are followed. */
    @GetMapping("/plans/training/" + CODE + "/link/{id:\\d+}")
    public String link(@PathVariable("code") String code, @PathVariable("id") Long id, Principal principal) {
        Employee me = currentUser.get(principal);
        planItem(me, code);
        IdpResource r = resourceFor(code, id);
        if (!TrainingProgressService.isWebLink(r.getCourseUrl())) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No link on this item.");
        training.record(me.getId(), code, TrainingProgressService.SRC_LINK, r.getId(), null);
        return "redirect:" + r.getCourseUrl().trim();
    }

    /** The topic must be in the person's own current plan. */
    private DevelopmentPlanItem planItem(Employee me, String code) {
        DevelopmentPlan plan = plans.findFirstByEmployeeIdOrderByCreatedAtDescIdDesc(me.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "You have no development plan yet."));
        return prescriptions.getItems(plan.getId()).stream()
                .filter(it -> code.equals(it.getCompetencyCode()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This topic is not in your plan."));
    }

    private List<IdpResource> resourcesFor(String code) {
        List<IdpResource> all = resources.findByCompetencyCodeOrCompetencyCodeIsNullOrderByCompetencyCodeDescCreatedAtDesc(code);
        return all == null ? List.of() : all;
    }

    private IdpResource resourceFor(String code, Long id) {
        return resourcesFor(code).stream().filter(r -> id.equals(r.getId())).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Not found."));
    }
}
