package in.mahametro.competency.framework;

import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.RoleFamily;
import in.mahametro.competency.employees.RoleFamilyRepository;
import java.io.IOException;
import java.io.InputStream;
import java.security.Principal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Sub-competency master (SRS v4 MD-03, Appendix A): browse and edit the 260 sub-competencies,
 * their reference and misconception libraries and topic tree, and load SME role marking from Excel.
 */
@Controller
@RequestMapping("/admin/framework")
public class SubCompetencyAdminController {

    private static final long MAX_UPLOAD_BYTES = 10L * 1024 * 1024;

    private final SubCompetencyRepository subCompetencies;
    private final CompetencyRepository competencies;
    private final CompetencyTopicRepository topics;
    private final RoleFamilyRepository roleFamilies;
    private final RoleProfileSubRepository profiles;
    private final RoleMarkingImportService importer;
    private final AuditService audit;
    private final CurrentUser currentUser;

    public SubCompetencyAdminController(SubCompetencyRepository subCompetencies,
                                        CompetencyRepository competencies,
                                        CompetencyTopicRepository topics,
                                        RoleFamilyRepository roleFamilies,
                                        RoleProfileSubRepository profiles,
                                        RoleMarkingImportService importer,
                                        AuditService audit,
                                        CurrentUser currentUser) {
        this.subCompetencies = subCompetencies;
        this.competencies = competencies;
        this.topics = topics;
        this.roleFamilies = roleFamilies;
        this.profiles = profiles;
        this.importer = importer;
        this.audit = audit;
        this.currentUser = currentUser;
    }

    // ---- Sub-competency master -------------------------------------------------------------

    @GetMapping("/sub-competencies")
    public String list(@RequestParam(value = "competency", required = false) String competency,
                       @RequestParam(value = "category", required = false) String category,
                       @RequestParam(value = "safety", required = false, defaultValue = "false") boolean safetyOnly,
                       Principal principal, Model model) {
        currentUser.requireAny(principal, "framework.manage", "access.manage");
        Map<String, Competency> compMap = new LinkedHashMap<>();
        competencies.findAllByOrderByCodeAsc().forEach(c -> compMap.put(c.getCode(), c));

        List<SubCompetency> all = subCompetencies.findAllByOrderByCompetencyCodeAscSeqAsc();
        List<SubCompetency> rows = all.stream()
                .filter(s -> blank(competency) || s.getCompetencyCode().equalsIgnoreCase(competency))
                .filter(s -> blank(category) || (compMap.containsKey(s.getCompetencyCode())
                        && compMap.get(s.getCompetencyCode()).getCategory().equalsIgnoreCase(category)))
                .filter(s -> !safetyOnly || s.isSafetyCritical())
                .toList();

        Map<String, Long> topicCounts = new HashMap<>();
        topics.findAll().forEach(t -> {
            if (!t.isSubTopic()) {
                topicCounts.merge(t.getSubCompetencyCode(), 1L, Long::sum);
            }
        });

        model.addAttribute("rows", rows);
        model.addAttribute("compMap", compMap);
        model.addAttribute("topicCounts", topicCounts);
        model.addAttribute("competencyFilter", competency);
        model.addAttribute("categoryFilter", category);
        model.addAttribute("safetyOnly", safetyOnly);
        model.addAttribute("totalCount", all.size());
        model.addAttribute("safetyCount", all.stream().filter(SubCompetency::isSafetyCritical).count());
        model.addAttribute("proposedCount", all.stream().filter(SubCompetency::isProposed).count());
        model.addAttribute("missingMrCount", all.stream().filter(s -> s.getNameMr().isBlank()).count());
        model.addAttribute("libraryReadyCount", all.stream()
                .filter(s -> s.getReferenceCount() > 0 && s.getMisconceptionCount() >= 10).count());
        model.addAttribute("activeTab", "framework");
        return "admin/sub_competencies";
    }

    @GetMapping("/sub-competencies/{code}")
    public String view(@PathVariable("code") String code, Principal principal, Model model) {
        currentUser.requireAny(principal, "framework.manage", "access.manage");
        SubCompetency sub = find(code);
        List<CompetencyTopic> tree = topics.findBySubCompetencyCodeOrderByCodeAsc(sub.getCode());
        List<CompetencyTopic> topLevel = new ArrayList<>();
        Map<Long, List<CompetencyTopic>> children = new HashMap<>();
        for (CompetencyTopic t : tree) {
            if (t.isSubTopic()) {
                children.computeIfAbsent(t.getParentId(), k -> new ArrayList<>()).add(t);
            } else {
                topLevel.add(t);
            }
        }
        Map<String, RoleFamily> familyMap = new HashMap<>();
        roleFamilies.findAll().forEach(f -> familyMap.put(f.getCode(), f));
        List<RoleProfileSub> marking = profiles.findAll().stream()
                .filter(p -> p.getSubCompetencyCode().equals(sub.getCode()))
                .sorted((a, b) -> a.getRoleFamilyCode().compareTo(b.getRoleFamilyCode()))
                .toList();

        model.addAttribute("sub", sub);
        model.addAttribute("competency", competencies.findById(sub.getCompetencyCode()).orElse(null));
        model.addAttribute("topics", topLevel);
        model.addAttribute("children", children);
        model.addAttribute("marking", marking);
        model.addAttribute("familyMap", familyMap);
        model.addAttribute("siblings", subCompetencies.findByCompetencyCodeOrderBySeqAsc(sub.getCompetencyCode()));
        model.addAttribute("activeTab", "framework");
        return "admin/sub_competency";
    }

    @PostMapping("/sub-competencies/{code}")
    @Transactional
    public String update(@PathVariable("code") String code,
                         @RequestParam("nameEn") String nameEn,
                         @RequestParam(value = "nameMr", required = false, defaultValue = "") String nameMr,
                         @RequestParam("maxDod") int maxDod,
                         @RequestParam(value = "safetyCritical", required = false, defaultValue = "false") boolean safetyCritical,
                         @RequestParam(value = "highDodTask", required = false, defaultValue = "") String highDodTask,
                         @RequestParam(value = "referenceDocs", required = false, defaultValue = "") String referenceDocs,
                         @RequestParam(value = "misconceptions", required = false, defaultValue = "") String misconceptions,
                         Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "framework.manage", "access.manage");
        SubCompetency sub = find(code);
        if (nameEn.isBlank()) {
            redirect.addFlashAttribute("errorMsg", "English name is required.");
            return "redirect:/admin/framework/sub-competencies/" + sub.getCode();
        }
        if (maxDod < 1 || maxDod > 5) {
            redirect.addFlashAttribute("errorMsg", "Max DoD must be between 1 and 5.");
            return "redirect:/admin/framework/sub-competencies/" + sub.getCode();
        }
        List<String> changes = new ArrayList<>();
        if (!Objects.equals(sub.getNameEn(), nameEn.trim())) changes.add("nameEn");
        if (!Objects.equals(sub.getNameMr(), nameMr.trim())) changes.add("nameMr");
        if (sub.getMaxDod() != maxDod) changes.add("maxDod " + sub.getMaxDod() + "->" + maxDod);
        if (sub.isSafetyCritical() != safetyCritical) changes.add("safetyCritical " + sub.isSafetyCritical() + "->" + safetyCritical);
        if (!Objects.equals(sub.getHighDodTask(), highDodTask.trim())) changes.add("highDodTask");
        if (!Objects.equals(sub.getReferenceDocs(), normalise(referenceDocs))) changes.add("referenceDocs");
        if (!Objects.equals(sub.getMisconceptions(), normalise(misconceptions))) changes.add("misconceptions");
        if (changes.isEmpty()) {
            redirect.addFlashAttribute("successMsg", "No changes to save.");
            return "redirect:/admin/framework/sub-competencies/" + sub.getCode();
        }
        sub.setNameEn(nameEn.trim());
        sub.setNameMr(nameMr.trim());
        sub.setMaxDod(maxDod);
        sub.setSafetyCritical(safetyCritical);
        sub.setHighDodTask(highDodTask.trim());
        sub.setReferenceDocs(normalise(referenceDocs));
        sub.setMisconceptions(normalise(misconceptions));
        sub.touch(actor.getEmpId());
        subCompetencies.save(sub);
        audit.record(actor.getEmpId(), "sub_competency_updated", "sub_competency", sub.getCode(),
                "v" + sub.getVersionNo() + ": " + String.join(", ", changes));
        redirect.addFlashAttribute("successMsg", "Saved " + sub.getCode() + " (version " + sub.getVersionNo() + ").");
        return "redirect:/admin/framework/sub-competencies/" + sub.getCode();
    }

    @PostMapping("/sub-competencies/{code}/topics")
    @Transactional
    public String addTopic(@PathVariable("code") String code,
                           @RequestParam("nameEn") String nameEn,
                           @RequestParam(value = "nameMr", required = false, defaultValue = "") String nameMr,
                           @RequestParam(value = "parentId", required = false) Long parentId,
                           Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "framework.manage", "access.manage");
        SubCompetency sub = find(code);
        if (nameEn.isBlank()) {
            redirect.addFlashAttribute("errorMsg", "Topic name is required.");
            return "redirect:/admin/framework/sub-competencies/" + sub.getCode();
        }
        String topicCode;
        if (parentId == null) {
            topicCode = sub.getCode() + "." + (topics.countBySubCompetencyCodeAndParentIdIsNull(sub.getCode()) + 1);
        } else {
            CompetencyTopic parent = topics.findById(parentId)
                    .filter(t -> t.getSubCompetencyCode().equals(sub.getCode()) && !t.isSubTopic())
                    .orElseThrow(() -> new IllegalArgumentException("Parent topic not found in " + sub.getCode()));
            topicCode = parent.getCode() + "." + (topics.countByParentId(parentId) + 1);
        }
        while (topics.existsByCode(topicCode)) {
            topicCode = topicCode + "a";
        }
        CompetencyTopic t = new CompetencyTopic(sub.getCode(), parentId, topicCode, nameEn.trim());
        t.setNameMr(nameMr.trim());
        topics.save(t);
        audit.record(actor.getEmpId(), parentId == null ? "topic_created" : "sub_topic_created",
                "competency_topic", topicCode, nameEn.trim());
        redirect.addFlashAttribute("successMsg", "Added " + (parentId == null ? "topic " : "sub-topic ") + topicCode + ".");
        return "redirect:/admin/framework/sub-competencies/" + sub.getCode();
    }

    @PostMapping("/topics/{id:\\d+}/toggle")
    @Transactional
    public String toggleTopic(@PathVariable("id") Long id, Principal principal, RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "framework.manage", "access.manage");
        CompetencyTopic t = topics.findById(id).orElseThrow(() -> new IllegalArgumentException("Topic not found: " + id));
        t.setActive(!t.isActive());
        topics.save(t);
        audit.record(actor.getEmpId(), t.isActive() ? "topic_activated" : "topic_deactivated",
                "competency_topic", t.getCode(), t.getNameEn());
        redirect.addFlashAttribute("successMsg", (t.isActive() ? "Activated " : "Deactivated ") + t.getCode() + ".");
        return "redirect:/admin/framework/sub-competencies/" + t.getSubCompetencyCode();
    }

    // ---- Role marking (sub-competency role profiles) ---------------------------------------

    @GetMapping("/role-marking")
    public String roleMarking(@RequestParam(value = "family", required = false) String family,
                              Principal principal, Model model) {
        currentUser.requireAny(principal, "framework.manage", "access.manage", "role_profile.approve");
        List<RoleFamily> families = roleFamilies.findAll(Sort.by("code"));
        Map<String, long[]> familyStats = new LinkedHashMap<>(); // marked, required, pending
        for (RoleFamily f : families) {
            familyStats.put(f.getCode(), new long[3]);
        }
        profiles.findAll().forEach(p -> {
            long[] s = familyStats.computeIfAbsent(p.getRoleFamilyCode(), k -> new long[3]);
            s[0]++;
            if (p.getRequiredLevel() >= 1) s[1]++;
            if (p.isPending()) s[2]++;
        });
        String selected = blank(family) ? null : family.toUpperCase(Locale.ROOT);
        if (selected != null) {
            Map<String, RoleProfileSub> byCode = new HashMap<>();
            profiles.findByRoleFamilyCode(selected).forEach(p -> byCode.put(p.getSubCompetencyCode(), p));
            model.addAttribute("subs", subCompetencies.findAllByOrderByCompetencyCodeAscSeqAsc());
            model.addAttribute("markMap", byCode);
        }
        model.addAttribute("families", families);
        model.addAttribute("familyStats", familyStats);
        model.addAttribute("selectedFamily", selected);
        model.addAttribute("subTotal", subCompetencies.count());
        model.addAttribute("pendingTotal", profiles.countByApprovalStatus(RoleProfileSub.STATUS_PENDING_HOD));
        model.addAttribute("activeTab", "framework");
        return "admin/role_marking";
    }

    @PostMapping("/role-marking/import")
    public String importMarking(@RequestParam("file") MultipartFile file,
                                @RequestParam(value = "dryRun", required = false, defaultValue = "false") boolean dryRun,
                                Principal principal, Model model, RedirectAttributes redirect) throws IOException {
        Employee actor = currentUser.requireAny(principal, "framework.manage", "access.manage");
        if (file == null || file.isEmpty()) {
            redirect.addFlashAttribute("errorMsg", "Choose the role-marking .xlsx file to upload.");
            return "redirect:/admin/framework/role-marking";
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            redirect.addFlashAttribute("errorMsg", "The file is larger than 10 MB.");
            return "redirect:/admin/framework/role-marking";
        }
        RoleMarkingImportReport report;
        try (InputStream in = file.getInputStream()) {
            report = importer.importWorkbook(in, actor.getEmpId(), dryRun);
        }
        if (!dryRun && report.getTotalChanged() > 0) {
            audit.record(actor.getEmpId(), "role_marking_imported", "role_profile_sub", report.getBatch(),
                    "changed=" + report.getTotalChanged() + " marked=" + report.getTotalMarked()
                            + " families=" + String.join(",", report.getFamilies().keySet()));
        }
        redirect.addFlashAttribute("report", report);
        return "redirect:/admin/framework/role-marking";
    }

    @PostMapping("/role-marking/approve")
    @Transactional
    public String approveFamily(@RequestParam("family") String family, Principal principal, RedirectAttributes redirect) {
        Employee hod = currentUser.requireAny(principal, "role_profile.approve", "access.manage");
        String fam = family.toUpperCase(Locale.ROOT);
        List<RoleProfileSub> pending = profiles.findByRoleFamilyCodeAndApprovalStatus(fam, RoleProfileSub.STATUS_PENDING_HOD);
        if (pending.isEmpty()) {
            redirect.addFlashAttribute("successMsg", "Nothing pending for " + fam + ".");
            return "redirect:/admin/framework/role-marking?family=" + fam;
        }
        pending.forEach(p -> p.approve(hod.getEmpId()));
        profiles.saveAll(pending);
        audit.record(hod.getEmpId(), "role_marking_approved", "role_profile_sub", fam,
                "approved=" + pending.size());
        redirect.addFlashAttribute("successMsg", "Approved " + pending.size() + " sub-competency levels for " + fam + ".");
        return "redirect:/admin/framework/role-marking?family=" + fam;
    }

    private SubCompetency find(String code) {
        return subCompetencies.findById(code.toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new IllegalArgumentException("Sub-competency not found: " + code));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** Trims each line and drops blank ones, so library counts are stable. */
    private static String normalise(String text) {
        if (text == null) {
            return "";
        }
        return String.join("\n", text.replace("\r", "").lines().map(String::trim).filter(l -> !l.isEmpty()).toList());
    }
}
