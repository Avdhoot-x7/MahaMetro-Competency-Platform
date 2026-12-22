package in.mahametro.competency.development;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.questions.QuestionTextRenderer;
import in.mahametro.competency.questions.QuestionView;
import java.math.BigDecimal;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Controller for Individual Development Plans (IDP), topic study resources,
 * and candidate wrong-question ledgers.
 */
@Controller
public class PlanController {

    public record WrongQuestionView(
            Long attemptId,
            String questionCode,
            String competencyCode,
            String stemHtml,
            String stemMr,
            String solutionHtml,
            String rationaleEn,
            String rationaleMr,
            String sourceRef,
            String answeredText,
            String mediaUrl,
            String mediaKind,
            List<QuestionOption> options,
            Set<Long> selectedOptionIds
    ) {}

    private final PrescriptionService prescriptionService;
    private final DevelopmentPlanRepository planRepository;
    private final DevelopmentPlanItemRepository itemRepository;
    private final InterventionRepository interventionRepository;
    private final IdpResourceRepository idpResourceRepository;
    private final AttemptRepository attemptRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository optionRepository;
    private final EmployeeRepository employeeRepository;
    private final CompetencyRepository competencyRepository;
    private final CurrentUser currentUser;
    private final AccessService accessService;
    private final AuditService auditService;
    private TrainingProgressService training;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setTraining(TrainingProgressService training) {
        this.training = training;
    }

    public PlanController(PrescriptionService prescriptionService,
                          DevelopmentPlanRepository planRepository,
                          DevelopmentPlanItemRepository itemRepository,
                          InterventionRepository interventionRepository,
                          IdpResourceRepository idpResourceRepository,
                          AttemptRepository attemptRepository,
                          AttemptItemRepository attemptItemRepository,
                          QuestionRepository questionRepository,
                          QuestionOptionRepository optionRepository,
                          EmployeeRepository employeeRepository,
                          CompetencyRepository competencyRepository,
                          CurrentUser currentUser,
                          AccessService accessService,
                          AuditService auditService) {
        this.prescriptionService = prescriptionService;
        this.planRepository = planRepository;
        this.itemRepository = itemRepository;
        this.interventionRepository = interventionRepository;
        this.idpResourceRepository = idpResourceRepository;
        this.attemptRepository = attemptRepository;
        this.attemptItemRepository = attemptItemRepository;
        this.questionRepository = questionRepository;
        this.optionRepository = optionRepository;
        this.employeeRepository = employeeRepository;
        this.competencyRepository = competencyRepository;
        this.currentUser = currentUser;
        this.accessService = accessService;
        this.auditService = auditService;
    }

    @GetMapping("/plans")
    public String listPlans(@RequestParam(value = "status", required = false) String statusFilter,
                            @RequestParam(value = "comp", required = false) String selectedComp,
                            @RequestParam(value = "view", required = false) String view,
                            Principal principal,
                            Model model) {
        Employee me = currentUser.get(principal);
        if (!me.isAssessee()
                && !accessService.hasAny(me.getId(), "org.view", "test.manage", "department.view", "team.view", "access.manage")) {
            throw new AccessDeniedException("Individual Development Plans are only available to operational personnel and authorized reviewers.");
        }

        boolean isSupervisoryOrCell = accessService.hasAny(
                me.getId(), "org.view", "test.manage", "department.view", "team.view", "access.manage");
        // Leaders who also take tests (supervisor, HoD) get their own plan under "My IDP" and the team list under "Team IDPs".
        boolean bothViews = me.isAssessee() && isSupervisoryOrCell;
        boolean isCandidateMode = me.isAssessee() && (!isSupervisoryOrCell || "mine".equalsIgnoreCase(view));
        model.addAttribute("bothViews", bothViews);

        if (isCandidateMode) {
            DevelopmentPlan activePlan = planRepository.findFirstByEmployeeIdOrderByCreatedAtDescIdDesc(me.getId())
                    .orElseGet(() -> prescriptionService.generatePlan(me, "T0"));
            List<DevelopmentPlanItem> allItems = prescriptionService.getItems(activePlan.getId());
            // Weakest topics first: the first one is the suggested place to start.
            List<DevelopmentPlanItem> gapItems = allItems.stream()
                    .filter(it -> !"strength".equalsIgnoreCase(it.getGapType()))
                    .sorted(java.util.Comparator.comparing((DevelopmentPlanItem it) -> it.getScore() == null ? java.math.BigDecimal.ZERO : it.getScore()))
                    .toList();

            List<String> compCodes = gapItems.stream().map(DevelopmentPlanItem::getCompetencyCode).distinct().toList();
            Map<String, Competency> compMap = competencyRepository.findAllById(compCodes).stream()
                    .collect(Collectors.toMap(Competency::getCode, c -> c));

            List<Long> ivIds = gapItems.stream()
                    .map(DevelopmentPlanItem::getInterventionId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            Map<Long, Intervention> ivMap = interventionRepository.findAllById(ivIds).stream()
                    .collect(Collectors.toMap(Intervention::getId, iv -> iv));

            Map<String, List<WrongQuestionView>> wrongMap = loadWrongQuestionsByCompetency(me.getId(), compCodes);
            Map<String, Integer> wrongCounts = new HashMap<>();
            Map<String, Integer> resourceCounts = new HashMap<>();
            Map<String, List<IdpResource>> resByComp = loadResourcesByCompetency(compCodes);
            for (String code : compCodes) {
                wrongCounts.put(code, wrongMap.getOrDefault(code, List.of()).size());
                resourceCounts.put(code, resByComp.getOrDefault(code, List.of()).size());
            }

            String initialComp = (selectedComp != null && compMap.containsKey(selectedComp))
                    ? selectedComp
                    : (gapItems.isEmpty() ? "" : gapItems.get(0).getCompetencyCode());

            model.addAttribute("candidateMode", true);
            model.addAttribute("activePlan", activePlan);
            model.addAttribute("gapItems", gapItems);
            model.addAttribute("competencies", compMap);
            model.addAttribute("interventions", ivMap);
            model.addAttribute("wrongCounts", wrongCounts);
            model.addAttribute("resourceCounts", resourceCounts);
            model.addAttribute("resourcesByComp", resByComp);
            model.addAttribute("training", training == null ? Map.of() : training.progress(me, compCodes, resByComp));
            model.addAttribute("initialComp", initialComp);
            model.addAttribute("employee", me);
            model.addAttribute("currentUser", me);
            return "plans/list";
        }

        List<DevelopmentPlan> allPlans;
        // IDPs need no approval: the team view always shows each person's latest plan.
        {
            allPlans = planRepository.findAll();
            allPlans.sort((a, b) -> {
                int c = b.getCreatedAt().compareTo(a.getCreatedAt());
                return c != 0 ? c : Long.compare(b.getId(), a.getId());
            });
            // One row per person: their latest plan.
            java.util.Set<Long> seen = new java.util.HashSet<>();
            allPlans = allPlans.stream().filter(p -> seen.add(p.getEmployeeId())).collect(Collectors.toCollection(ArrayList::new));
        }

        // Filter plans visible to current user
        List<DevelopmentPlan> visible = new ArrayList<>();
        Map<Long, Employee> employeeMap = new HashMap<>();
        Map<Long, Integer> totalItemMap = new HashMap<>();
        Map<Long, Integer> safetyGateMap = new HashMap<>();
        Map<Long, int[]> trainingMap = new HashMap<>();

        for (DevelopmentPlan p : allPlans) {
            Employee emp = employeeRepository.findById(p.getEmployeeId()).orElse(null);
            if (emp == null || emp.getId().equals(me.getId())) {
                continue; // a leader's own plan lives under "My IDP", not in the team list
            }
            if (canViewPlan(me, emp)) {
                visible.add(p);
                employeeMap.put(p.getId(), emp);
                List<DevelopmentPlanItem> items = itemRepository.findByPlanIdOrderByPriorityAscGapDescCompetencyCodeAsc(p.getId());
                totalItemMap.put(p.getId(), items.size());
                long safetyCount = items.stream().filter(it -> "safety".equalsIgnoreCase(it.getGapType())).count();
                safetyGateMap.put(p.getId(), (int) safetyCount);
                trainingMap.put(p.getId(), teamTraining(emp, items));
            }
        }

        model.addAttribute("candidateMode", false);
        model.addAttribute("plans", visible);
        model.addAttribute("employees", employeeMap);
        model.addAttribute("totalItemMap", totalItemMap);
        model.addAttribute("safetyGateMap", safetyGateMap);
        model.addAttribute("trainingMap", trainingMap);
        model.addAttribute("selectedStatus", statusFilter != null ? statusFilter : "all");
        model.addAttribute("employee", me);
        model.addAttribute("currentUser", me);
        return "plans/list";
    }

    /**
     * A person's training progress for the team list: {average training score or -1, topics done, topics with training}.
     * Same rule as the person's own IDP page (only the parts that exist for a topic count).
     */
    private int[] teamTraining(Employee emp, List<DevelopmentPlanItem> items) {
        if (training == null) {
            return new int[]{-1, 0, 0};
        }
        try {
            List<String> codes = items.stream()
                    .filter(it -> !"strength".equalsIgnoreCase(it.getGapType()))
                    .map(DevelopmentPlanItem::getCompetencyCode).distinct().toList();
            if (codes.isEmpty()) {
                return new int[]{-1, 0, 0};
            }
            Map<String, TrainingProgressService.Progress> prog = training.progress(emp, codes, loadResourcesByCompetency(codes));
            int sum = 0, n = 0, done = 0;
            for (TrainingProgressService.Progress pr : prog.values()) {
                if (pr == null || pr.score() == null) continue;
                sum += pr.score();
                n++;
                if (pr.done()) done++;
            }
            return new int[]{n == 0 ? -1 : Math.round(sum / (float) n), done, n};
        } catch (RuntimeException e) {
            return new int[]{-1, 0, 0};
        }
    }

    @GetMapping("/plans/{id:\\d+}")
    public String viewPlan(@PathVariable("id") Long id,
                           @RequestParam(value = "comp", required = false) String focusComp,
                           Principal principal,
                           Model model) {
        Employee me = currentUser.get(principal);
        DevelopmentPlan plan = planRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Development plan not found: " + id));

        Employee target = employeeRepository.findById(plan.getEmployeeId())
                .orElseThrow(() -> new IllegalArgumentException("Employee not found for plan: " + id));

        if (!canViewPlan(me, target)) {
            throw new AccessDeniedException("You do not have permission to view this development plan.");
        }

        List<DevelopmentPlanItem> allItems = prescriptionService.getItems(plan.getId());
        final String requestedComp = focusComp != null ? focusComp.trim() : "";
        String trimmedFocus = requestedComp;
        List<DevelopmentPlanItem> items = requestedComp.isEmpty()
                ? allItems
                : allItems.stream()
                    .filter(it -> requestedComp.equalsIgnoreCase(it.getCompetencyCode()))
                    .toList();
        if (items.isEmpty() && !requestedComp.isEmpty()) {
            items = allItems;
            trimmedFocus = "";
        }

        // Load competency metadata
        List<String> compCodes = items.stream().map(DevelopmentPlanItem::getCompetencyCode).distinct().toList();
        Map<String, Competency> compMap = competencyRepository.findAllById(compCodes).stream()
                .collect(Collectors.toMap(Competency::getCode, c -> c));

        // Load intervention metadata
        List<Long> ivIds = items.stream()
                .map(DevelopmentPlanItem::getInterventionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, Intervention> ivMap = interventionRepository.findAllById(ivIds).stream()
                .collect(Collectors.toMap(Intervention::getId, iv -> iv));

        // Load Programmer/Assessment Cell IDP resources & missed questions ALWAYS (regardless of proposed vs confirmed)
        Map<String, List<IdpResource>> resourcesByComp = loadResourcesByCompetency(compCodes);
        Map<String, List<WrongQuestionView>> wrongQuestionsByComp = loadWrongQuestionsByCompetency(target.getId(), compCodes);

        // IDPs are made by the system and need no approval (flow: fail -> IDP to 100% -> retest).
        boolean canConfirm = false;

        boolean canUpdateItems = me.getEmpId().equals(target.getReportingOfficer()) ||
                accessService.hasAny(me.getId(), "test.manage", "access.manage");

        boolean isCandidateSelfView = me.getId().equals(target.getId()) && !canConfirm && !canUpdateItems;

        model.addAttribute("plan", plan);
        model.addAttribute("employee", target);
        model.addAttribute("currentUser", me);
        model.addAttribute("items", items);
        model.addAttribute("focusComp", trimmedFocus);
        model.addAttribute("competencies", compMap);
        model.addAttribute("interventions", ivMap);
        model.addAttribute("resourcesByComp", resourcesByComp);
        model.addAttribute("wrongQuestionsByComp", wrongQuestionsByComp);
        model.addAttribute("canConfirm", canConfirm);
        model.addAttribute("canUpdateItems", canUpdateItems);
        model.addAttribute("isCandidateSelfView", isCandidateSelfView);
        return "plans/view";
    }

    @PostMapping("/plans/{id:\\d+}/confirm")
    public String confirmPlan(@PathVariable("id") Long id,
                              @RequestParam(value = "note", required = false) String note,
                              Principal principal,
                              RedirectAttributes redirectAttributes) {
        Employee me = currentUser.get(principal);
        DevelopmentPlan plan = planRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Development plan not found: " + id));
        Employee target = employeeRepository.findById(plan.getEmployeeId())
                .orElseThrow(() -> new IllegalArgumentException("Employee not found"));

        redirectAttributes.addFlashAttribute("msg", "Development plans need no approval. They start as soon as the system makes them.");
        return "redirect:/plans/" + id;
    }

    @PostMapping("/plans/{id:\\d+}/items/{itemId:\\d+}/status")
    public String updateItemStatus(@PathVariable("id") Long planId,
                                   @PathVariable("itemId") Long itemId,
                                   @RequestParam("status") String status,
                                   Principal principal,
                                   RedirectAttributes redirectAttributes) {
        Employee me = currentUser.get(principal);
        DevelopmentPlan plan = planRepository.findById(planId)
                .orElseThrow(() -> new IllegalArgumentException("Development plan not found: " + planId));
        Employee target = employeeRepository.findById(plan.getEmployeeId())
                .orElseThrow(() -> new IllegalArgumentException("Employee not found"));

        boolean allowed = me.getEmpId().equals(target.getReportingOfficer()) ||
                accessService.hasAny(me.getId(), "test.manage", "access.manage");
        if (!allowed) {
            throw new AccessDeniedException("You are not authorized to update development plan items.");
        }

        DevelopmentPlanItem item = itemRepository.findById(itemId)
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));
        if (!item.getPlanId().equals(planId)) {
            throw new IllegalArgumentException("Item does not belong to specified plan.");
        }

        if ("open".equalsIgnoreCase(status) || "scheduled".equalsIgnoreCase(status) || "done".equalsIgnoreCase(status)) {
            item.setStatus(status.toLowerCase());
            itemRepository.save(item);
            auditService.record(me.getEmpId(), "item_status_updated", "development_plan_item", itemId.toString(),
                    "planId=" + planId + " status=" + status);
            redirectAttributes.addFlashAttribute("msg", "Item status updated to " + status + ".");
        }

        return "redirect:/plans/" + planId;
    }

    @GetMapping("/admin/interventions")
    public String catalogue(Principal principal, Model model) {
        currentUser.requireAny(principal, "framework.manage", "test.manage", "access.manage");
        List<Intervention> list = interventionRepository.findAll();
        list.sort((a, b) -> {
            String ca = a.getCompetencyCode() != null ? a.getCompetencyCode() : "ZZZ";
            String cb = b.getCompetencyCode() != null ? b.getCompetencyCode() : "ZZZ";
            return ca.compareTo(cb);
        });
        model.addAttribute("interventions", list);
        model.addAttribute("competencies", competencyRepository.findAll());
        return "admin/interventions";
    }

    @PostMapping("/admin/interventions")
    public String addIntervention(@RequestParam(value = "competencyCode", required = false) String compCode,
                                  @RequestParam(value = "category", required = false) String category,
                                  @RequestParam("gapType") String gapType,
                                  @RequestParam("titleEn") String titleEn,
                                  @RequestParam(value = "provider", defaultValue = "CoE") String provider,
                                  @RequestParam(value = "mode", defaultValue = "Classroom") String mode,
                                  @RequestParam(value = "durationHours", defaultValue = "4.0") BigDecimal durationHours,
                                  @RequestParam(value = "link", defaultValue = "") String link,
                                  Principal principal,
                                  RedirectAttributes redirectAttributes) {
        Employee me = currentUser.requireAny(principal, "framework.manage", "test.manage", "access.manage");

        String safeLink = link != null ? link.trim() : "";
        if (!safeLink.isEmpty() && !safeLink.toLowerCase().startsWith("https://") && !safeLink.toLowerCase().startsWith("http://")) {
            redirectAttributes.addFlashAttribute("errorMsg", "Course link must begin with http:// or https:// (or be left blank).");
            return "redirect:/admin/interventions";
        }

        String cc = (compCode != null && !compCode.isBlank() && !"ALL".equalsIgnoreCase(compCode)) ? compCode.trim() : null;
        String cat = (category != null && !category.isBlank() && !"ALL".equalsIgnoreCase(category)) ? category.trim() : null;

        Intervention iv = new Intervention(cc, cat, gapType.trim().toLowerCase(), titleEn.trim(), provider.trim(), mode.trim(), durationHours);
        iv.setLink(safeLink);
        iv = interventionRepository.save(iv);

        auditService.record(me.getEmpId(), "intervention_created", "intervention", iv.getId().toString(),
                "title=" + titleEn + " gapType=" + gapType);

        redirectAttributes.addFlashAttribute("msg", "Training intervention added successfully.");
        return "redirect:/admin/interventions";
    }

    @PostMapping("/admin/interventions/{id:\\d+}/delete")
    @Transactional
    public String deleteIntervention(@PathVariable("id") Long id,
                                     Principal principal,
                                     RedirectAttributes redirectAttributes) {
        Employee me = currentUser.requireAny(principal, "framework.manage", "test.manage", "access.manage");
        interventionRepository.findById(id).ifPresent(iv -> {
            itemRepository.clearInterventionReferences(id);
            interventionRepository.delete(iv);
            auditService.record(me.getEmpId(), "intervention_deleted", "intervention", id.toString(),
                    "title=" + iv.getTitleEn());
        });
        redirectAttributes.addFlashAttribute("msg", "Intervention removed from catalogue.");
        return "redirect:/admin/interventions";
    }

    private Map<String, List<IdpResource>> loadResourcesByCompetency(List<String> compCodes) {
        Map<String, List<IdpResource>> result = new LinkedHashMap<>();
        if (compCodes == null || compCodes.isEmpty()) {
            return result;
        }
        List<IdpResource> allMatching = idpResourceRepository
                .findByCompetencyCodeInOrCompetencyCodeIsNullOrderByCompetencyCodeDescCreatedAtDesc(compCodes);
        List<IdpResource> globals = allMatching.stream()
                .filter(r -> r.getCompetencyCode() == null || r.getCompetencyCode().isBlank())
                .toList();
        Map<String, List<IdpResource>> specificMap = allMatching.stream()
                .filter(r -> r.getCompetencyCode() != null && !r.getCompetencyCode().isBlank())
                .collect(Collectors.groupingBy(IdpResource::getCompetencyCode));

        for (String code : compCodes) {
            List<IdpResource> list = new ArrayList<>();
            List<IdpResource> specific = specificMap.get(code);
            if (specific != null) {
                list.addAll(specific);
            }
            list.addAll(globals);
            result.put(code, list);
        }
        return result;
    }

    private Map<String, List<WrongQuestionView>> loadWrongQuestionsByCompetency(Long employeeId, List<String> compCodes) {
        Map<String, List<WrongQuestionView>> result = new LinkedHashMap<>();
        if (compCodes == null || compCodes.isEmpty()) {
            return result;
        }
        Set<String> targetCodes = new HashSet<>(compCodes);
        List<Attempt> attempts = attemptRepository.findByEmployeeIdOrderByStartedAtDesc(employeeId).stream()
                .filter(a -> !Attempt.STATUS_IN_PROGRESS.equalsIgnoreCase(a.getStatus())
                        && !Attempt.STATUS_VOID.equalsIgnoreCase(a.getStatus()))
                .toList();
        if (attempts.isEmpty()) {
            return result;
        }

        List<Long> attemptIds = attempts.stream().map(Attempt::getId).toList();
        Map<Long, Attempt> attemptById = attempts.stream().collect(Collectors.toMap(Attempt::getId, a -> a));

        List<AttemptItem> items = attemptItemRepository.findByAttemptIdIn(attemptIds);
        items.sort((a, b) -> {
            Attempt aa = attemptById.get(a.getAttemptId());
            Attempt bb = attemptById.get(b.getAttemptId());
            if (aa != null && bb != null && aa.getStartedAt() != null && bb.getStartedAt() != null) {
                int cmp = bb.getStartedAt().compareTo(aa.getStartedAt());
                if (cmp != 0) return cmp;
            }
            return Integer.compare(a.getPosition(), b.getPosition());
        });

        List<AttemptItem> wrongItems = new ArrayList<>();
        Set<Long> seenQuestionIds = new HashSet<>();
        for (AttemptItem item : items) {
            if (!Boolean.FALSE.equals(item.getIsCorrect())) {
                continue;
            }
            if (!targetCodes.contains(item.getCompetencyCode())) {
                continue;
            }
            if (seenQuestionIds.add(item.getQuestionId())) {
                wrongItems.add(item);
            }
        }
        if (wrongItems.isEmpty()) {
            return result;
        }

        List<Long> qIds = wrongItems.stream().map(AttemptItem::getQuestionId).distinct().toList();
        Map<Long, Question> questionMap = questionRepository.findAllById(qIds).stream()
                .collect(Collectors.toMap(Question::getId, q -> q));

        for (AttemptItem item : wrongItems) {
            Question q = questionMap.get(item.getQuestionId());
            // Only practice items are ever shown back with their answers; official exam items stay sealed.
            if (q == null || !in.mahametro.competency.questions.QuestionSeal.isPracticePool(q)) {
                continue;
            }
            List<QuestionOption> opts = optionRepository.findByQuestionIdOrderByOrdAsc(q.getId());
            QuestionView qv = new QuestionView(q, opts);
            Set<Long> selectedIds = new HashSet<>();
            if (item.getSelectedOptions() != null && !item.getSelectedOptions().isBlank()) {
                for (String token : item.getSelectedOptions().split(",")) {
                    try {
                        selectedIds.add(Long.parseLong(token.trim()));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            WrongQuestionView wqv = new WrongQuestionView(
                    item.getAttemptId(),
                    q.getCode(),
                    item.getCompetencyCode(),
                    QuestionTextRenderer.toHtml(q.getStemEn()),
                    q.getStemMr(),
                    QuestionTextRenderer.toHtml(q.getSolutionText()),
                    q.getRationaleEn(),
                    q.getRationaleMr(),
                    q.getSourceRef(),
                    item.getAnsweredText(),
                    qv.getMediaUrl(),
                    qv.getMediaKind(),
                    opts,
                    selectedIds
            );
            result.computeIfAbsent(item.getCompetencyCode(), k -> new ArrayList<>()).add(wqv);
        }
        return result;
    }

    private boolean canViewPlan(Employee viewer, Employee target) {
        if (viewer.getId().equals(target.getId())
                || accessService.hasAny(viewer.getId(), "org.view", "test.manage", "access.manage")) {
            return true;
        }
        if (accessService.hasAny(viewer.getId(), "team.view") && viewer.getEmpId().equals(target.getReportingOfficer())) {
            return true;
        }
        return target.getDepartment() != null && !target.getDepartment().isBlank()
                && accessService.can(viewer.getId(), "department.view", "DEPARTMENT", target.getDepartment());
    }
}
