package in.mahametro.competency.framework;

import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.RoleFamily;
import in.mahametro.competency.employees.RoleFamilyRepository;
import in.mahametro.competency.reporting.ReportingService;
import java.math.BigDecimal;
import java.security.Principal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * UI editor for Competencies, Role-Family Base Levels, and Grade Cut Scores.
 */
@Controller
@RequestMapping("/admin/framework")
public class FrameworkAdminController {

    private final CompetencyRepository competencyRepository;
    private final RoleFamilyRepository roleFamilyRepository;
    private final RoleProfileRepository roleProfileRepository;
    private final CutScoreRepository cutScoreRepository;
    private final ReportingService reportingService;
    private final AuditService audit;
    private final CurrentUser currentUser;

    public FrameworkAdminController(CompetencyRepository competencyRepository,
                                    RoleFamilyRepository roleFamilyRepository,
                                    RoleProfileRepository roleProfileRepository,
                                    CutScoreRepository cutScoreRepository,
                                    ReportingService reportingService,
                                    AuditService audit,
                                    CurrentUser currentUser) {
        this.competencyRepository = competencyRepository;
        this.roleFamilyRepository = roleFamilyRepository;
        this.roleProfileRepository = roleProfileRepository;
        this.cutScoreRepository = cutScoreRepository;
        this.reportingService = reportingService;
        this.audit = audit;
        this.currentUser = currentUser;
    }

    @GetMapping
    public String viewFramework(@RequestParam(value = "family", required = false, defaultValue = "TO") String family,
                                Principal principal,
                                Model model) {
        currentUser.requireAny(principal, "framework.manage", "access.manage");

        List<Competency> competencies = competencyRepository.findAllByOrderByCodeAsc();
        List<RoleFamily> families = roleFamilyRepository.findAll();
        List<CutScore> cutScores = cutScoreRepository.findAllByOrderByLevelNoAsc();

        List<RoleProfile> rpList = roleProfileRepository.findByRoleFamilyCode(family);
        Map<String, RoleProfile> profileMap = new HashMap<>();
        for (RoleProfile rp : rpList) {
            profileMap.put(rp.getCompetencyCode(), rp);
        }

        model.addAttribute("competencies", competencies);
        model.addAttribute("families", families);
        model.addAttribute("selectedFamily", family);
        model.addAttribute("profileMap", profileMap);
        model.addAttribute("cutScores", cutScores);
        model.addAttribute("pendingApprovalsCount",
                roleProfileRepository.findByApprovalStatusOrderByRoleFamilyCodeAscCompetencyCodeAsc(RoleProfile.STATUS_PENDING_HOD).size());
        return "admin/framework";
    }

    @PostMapping("/competency")
    @Transactional
    public String updateCompetency(@RequestParam("code") String code,
                                   @RequestParam("nameEn") String nameEn,
                                   @RequestParam(value = "nameMr", required = false, defaultValue = "") String nameMr,
                                   @RequestParam("category") String category,
                                   @RequestParam(value = "safetyCritical", required = false, defaultValue = "false") boolean safetyCritical,
                                   @RequestParam(value = "descriptionEn", required = false) String descriptionEn,
                                   @RequestParam(value = "family", required = false, defaultValue = "TO") String family,
                                   Principal principal,
                                   RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "framework.manage", "access.manage");
        Competency comp = competencyRepository.findById(code)
                .orElseThrow(() -> new IllegalArgumentException("Competency not found: " + code));

        boolean safetyChanged = comp.isSafetyCritical() != safetyCritical;
        comp.setNameEn(nameEn.trim());
        comp.setNameMr(nameMr.trim());
        comp.setCategory(category.trim());
        comp.setSafetyCritical(safetyCritical);
        if (descriptionEn != null) {
            comp.setDescriptionEn(descriptionEn.trim());
        }
        competencyRepository.save(comp);
        if (safetyChanged) {
            reportingService.refreshAllSummaries();
        }

        audit.record(actor.getEmpId(), "competency_updated", "competency", code, nameEn.trim());
        redirect.addFlashAttribute("successMsg", "Updated competency " + code + ".");
        return "redirect:/admin/framework?family=" + family;
    }

    @PostMapping("/role-profile")
    @Transactional
    public String updateRoleProfile(@RequestParam("roleFamilyCode") String roleFamilyCode,
                                    @RequestParam("competencyCode") String competencyCode,
                                    @RequestParam("baseLevel") int baseLevel,
                                    Principal principal,
                                    RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "framework.manage", "access.manage");
        int boundedLevel = Math.max(1, Math.min(5, baseLevel));

        RoleProfile rp = roleProfileRepository.findByRoleFamilyCode(roleFamilyCode).stream()
                .filter(item -> item.getCompetencyCode().equals(competencyCode))
                .findFirst()
                .orElseGet(() -> new RoleProfile(roleFamilyCode, competencyCode, boundedLevel));

        // The HoD sign-off queue was removed: a change by the Cell applies at once (valid for 1 year).
        rp.propose(boundedLevel, actor.getEmpId());
        rp.approve(actor.getEmpId());
        roleProfileRepository.save(rp);
        reportingService.refreshAllSummaries();

        audit.record(actor.getEmpId(), "role_profile_updated", "role_profile",
                roleFamilyCode + ":" + competencyCode, "baseLevel=" + boundedLevel);
        redirect.addFlashAttribute("successMsg",
                "Required level for " + roleFamilyCode + " / " + competencyCode + " is now L" + boundedLevel + ".");
        return "redirect:/admin/framework?family=" + roleFamilyCode;
    }

    @GetMapping("/approvals")
    public String approvalQueue(Principal principal, Model model) {
        currentUser.requireAny(principal, "role_profile.approve", "access.manage");
        if (true) {
            return "redirect:/results-release";   // HoD sign-off and re-certification queues removed
        }
        List<RoleProfile> pending = roleProfileRepository
                .findByApprovalStatusOrderByRoleFamilyCodeAscCompetencyCodeAsc(RoleProfile.STATUS_PENDING_HOD);
        List<RoleProfile> allProfiles = roleProfileRepository.findAll();
        List<RoleProfile> expiring = allProfiles.stream()
                .filter(rp -> rp.getExpiresAt() == null || rp.isExpiredOrExpiringSoon())
                .limit(100)
                .toList();

        Map<String, Competency> compMap = new HashMap<>();
        competencyRepository.findAllByOrderByCodeAsc().forEach(c -> compMap.put(c.getCode(), c));
        Map<String, RoleFamily> familyMap = new HashMap<>();
        roleFamilyRepository.findAll().forEach(f -> familyMap.put(f.getCode(), f));

        model.addAttribute("pendingProfiles", pending);
        model.addAttribute("expiringProfiles", expiring);
        model.addAttribute("compMap", compMap);
        model.addAttribute("familyMap", familyMap);
        model.addAttribute("activeTab", "approvals");
        return "admin/framework_approvals";
    }

    @PostMapping("/approvals/{id:\\d+}/approve")
    @Transactional
    public String approveRoleProfile(@org.springframework.web.bind.annotation.PathVariable("id") Long id,
                                     Principal principal,
                                     RedirectAttributes redirect) {
        Employee hod = currentUser.requireAny(principal, "role_profile.approve", "access.manage");
        RoleProfile rp = roleProfileRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Role profile not found: " + id));
        rp.approve(hod.getEmpId());
        roleProfileRepository.save(rp);
        reportingService.refreshAllSummaries();

        audit.record(hod.getEmpId(), "role_profile_approved", "role_profile",
                rp.getRoleFamilyCode() + ":" + rp.getCompetencyCode(),
                "approvedLevel=" + rp.getBaseLevel() + " expiresAt=" + rp.getExpiresAt());
        redirect.addFlashAttribute("successMsg",
                "Approved " + rp.getRoleFamilyCode() + " / " + rp.getCompetencyCode()
                        + " at L" + rp.getBaseLevel() + " (valid for 1 year).");
        return "redirect:/admin/framework/approvals";
    }

    @PostMapping("/approvals/{id:\\d+}/reject")
    @Transactional
    public String rejectRoleProfile(@org.springframework.web.bind.annotation.PathVariable("id") Long id,
                                    Principal principal,
                                    RedirectAttributes redirect) {
        Employee hod = currentUser.requireAny(principal, "role_profile.approve", "access.manage");
        RoleProfile rp = roleProfileRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Role profile not found: " + id));
        rp.rejectProposal();
        roleProfileRepository.save(rp);
        audit.record(hod.getEmpId(), "role_profile_rejected", "role_profile",
                rp.getRoleFamilyCode() + ":" + rp.getCompetencyCode(), "reverted to L" + rp.getBaseLevel());
        redirect.addFlashAttribute("successMsg",
                "Rejected proposed level change for " + rp.getRoleFamilyCode() + " / " + rp.getCompetencyCode() + ".");
        return "redirect:/admin/framework/approvals";
    }

    @PostMapping("/cut-scores")
    @Transactional
    public String updateCutScore(@RequestParam("levelNo") Integer levelNo,
                                 @RequestParam("minScore") BigDecimal minScore,
                                 @RequestParam("labelEn") String labelEn,
                                 @RequestParam(value = "family", required = false, defaultValue = "TO") String family,
                                 Principal principal,
                                 RedirectAttributes redirect) {
        Employee actor = currentUser.requireAny(principal, "framework.manage", "access.manage");
        if (minScore == null || minScore.compareTo(BigDecimal.ZERO) < 0 || minScore.compareTo(BigDecimal.valueOf(100)) > 0) {
            redirect.addFlashAttribute("errorMsg", "Cut score percentage must be between 0 and 100.");
            return "redirect:/admin/framework?family=" + family;
        }
        CutScore cs = cutScoreRepository.findById(levelNo)
                .orElseThrow(() -> new IllegalArgumentException("Cut score level not found: " + levelNo));
        cs.setMinScore(minScore);
        cs.setLabelEn(labelEn.trim());
        cutScoreRepository.save(cs);
        reportingService.refreshAllSummaries();

        audit.record(actor.getEmpId(), "cut_score_updated", "cut_score", levelNo, "min=" + minScore + "%");
        redirect.addFlashAttribute("successMsg", "Updated Cut Score Level " + levelNo + " (" + minScore + "%).");
        return "redirect:/admin/framework?family=" + family;
    }
}
