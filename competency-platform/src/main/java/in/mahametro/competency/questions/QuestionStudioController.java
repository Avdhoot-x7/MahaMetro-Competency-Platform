package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.core.RateLimiterService;
import in.mahametro.competency.development.IdpResourceRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.framework.CompetencyRepository;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Unified AI BYOK Authoring Studio, Resource Library, Weakness Remediation Loop,
 * Concurrent Programmer Section Claiming, and 200-Row Section Bank Workspace.
 * Accessible by Programmers (question.write) and Assessment Cell / Admin (question.manage / access.manage).
 */
@Controller
public class QuestionStudioController {

    public static final List<String> NON_APPROVED_STATUSES = List.of(
            Question.DRAFT, Question.SUBMITTED, Question.CHANGES_REQUESTED, Question.REJECTED);

    public record SectionStatusCard(
            SectionLockService.SectionDefinition section,
            SectionLock activeLock,
            boolean lockedByMe,
            boolean lockedByOther,
            long drafts,
            long submitted,
            long changesRequested,
            long approved,
            long rejected,
            long total
    ) {}

    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final CompetencyRepository competencies;
    private final EmployeeRepository employees;
    private final SectionLockService sectionLocks;
    private final LlmProviderService llm;
    private final ResourceLibraryService resourceService;
    private final WeaknessLoopService weaknessLoop;
    private final AiQuestionGeneratorService generator;
    private final QuestionWorkflowService workflow;
    private final IdpResourceRepository idpResources;
    private final AccessService access;
    private final AuditService audit;
    private final CurrentUser currentUser;
    private final RateLimiterService rateLimiter;

    public QuestionStudioController(QuestionRepository questions,
                                    QuestionOptionRepository options,
                                    CompetencyRepository competencies,
                                    EmployeeRepository employees,
                                    SectionLockService sectionLocks,
                                    LlmProviderService llm,
                                    ResourceLibraryService resourceService,
                                    WeaknessLoopService weaknessLoop,
                                    AiQuestionGeneratorService generator,
                                    QuestionWorkflowService workflow,
                                    IdpResourceRepository idpResources,
                                    AccessService access,
                                    AuditService audit,
                                    CurrentUser currentUser,
                                    RateLimiterService rateLimiter) {
        this.questions = questions;
        this.options = options;
        this.competencies = competencies;
        this.employees = employees;
        this.sectionLocks = sectionLocks;
        this.llm = llm;
        this.resourceService = resourceService;
        this.weaknessLoop = weaknessLoop;
        this.generator = generator;
        this.workflow = workflow;
        this.idpResources = idpResources;
        this.access = access;
        this.audit = audit;
        this.currentUser = currentUser;
        this.rateLimiter = rateLimiter;
    }

    // -------------------------------------------------------------------------
    // 1. Concurrent Programmer Section Workspace
    // -------------------------------------------------------------------------

    @GetMapping("/questions/workspace")
    public String workspace(Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");

        Map<String, SectionLock> lockMap = sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER);
        Optional<SectionLock> myLock = sectionLocks.getActiveLockForUser(SectionLock.ROLE_PROGRAMMER, me.getEmpId());

        List<SectionStatusCard> availableSections = new ArrayList<>();
        List<SectionStatusCard> lockedByOthers = new ArrayList<>();

        for (SectionLockService.SectionDefinition sec : sectionLocks.getAllSections()) {
            SectionLock lock = lockMap.get(sec.key());
            boolean mine = lock != null && lock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId());
            boolean other = lock != null && !mine;

            long drafts = questions.countByTopicNoAndStatus(sec.key(), Question.DRAFT);
            long submitted = questions.countByTopicNoAndStatus(sec.key(), Question.SUBMITTED);
            long changesReq = questions.countByTopicNoAndStatus(sec.key(), Question.CHANGES_REQUESTED);
            long approved = questions.countByTopicNoAndStatus(sec.key(), Question.APPROVED);
            long rejected = questions.countByTopicNoAndStatus(sec.key(), Question.REJECTED);
            long total = drafts + submitted + changesReq + approved + rejected;

            SectionStatusCard card = new SectionStatusCard(sec, lock, mine, other,
                    drafts, submitted, changesReq, approved, rejected, total);
            if (other) {
                lockedByOthers.add(card);
            } else {
                availableSections.add(card);
            }
        }

        model.addAttribute("activeTab", "workspace");
        model.addAttribute("employee", me);
        model.addAttribute("isCellOrAdmin", isCellOrAdmin);
        model.addAttribute("myLock", myLock.orElse(null));
        model.addAttribute("availableSections", availableSections);
        model.addAttribute("lockedByOthers", lockedByOthers);
        model.addAttribute("sectionMap", sectionLocks.getSectionMap());

        // Aggregate Programmer counters (clickable on UI)
        model.addAttribute("draftCount", questions.countByStatus(Question.DRAFT));
        model.addAttribute("submittedCount", questions.countByStatus(Question.SUBMITTED));
        model.addAttribute("changesRequestedCount", questions.countByStatus(Question.CHANGES_REQUESTED));
        model.addAttribute("approvedCount", questions.countByStatus(Question.APPROVED));
        model.addAttribute("rejectedCount", questions.countByStatus(Question.REJECTED));

        model.addAttribute("resources", resourceService.listAll());
        model.addAttribute("weaknessPatterns", weaknessLoop.analyseWeaknesses(null, null));
        model.addAttribute("competencies", competencies.findAllByOrderByCodeAsc());
        model.addAttribute("departments", employees.findDistinctAssesseeDepartments());
        return "questions/workspace";
    }

    @PostMapping("/questions/workspace/claim")
    public String claimSection(@RequestParam("sectionKey") String sectionKey,
                               @RequestParam(value = "next", defaultValue = "studio") String next,
                               Principal principal,
                               RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        try {
            sectionLocks.claimSection(SectionLock.ROLE_PROGRAMMER, sectionKey, me, "Programmer authoring session");
            SectionLockService.SectionDefinition sec = sectionLocks.getSectionMap().get(sectionKey);
            String title = sec != null ? sec.titleEn() : sectionKey;
            redirect.addFlashAttribute("successMsg", "Section claimed: " + title + " (hidden from other programmers while active).");
            if ("section".equalsIgnoreCase(next)) {
                return "redirect:/questions/section/" + url(sectionKey);
            }
            String compParam = sec != null ? "&competencyCode=" + url(sec.defaultCompetency()) : "";
            return "redirect:/questions/studio?sectionKey=" + url(sectionKey) + compParam;
        } catch (WorkflowException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
            return "redirect:/questions/workspace";
        }
    }

    @PostMapping("/questions/workspace/release")
    public String releaseSection(@RequestParam("sectionKey") String sectionKey,
                                 @RequestParam(value = "returnTo", defaultValue = "/questions/workspace") String returnTo,
                                 Principal principal,
                                 RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        boolean overrideAllowed = access.hasAny(me.getId(), "question.manage", "access.manage");
        try {
            sectionLocks.releaseSection(SectionLock.ROLE_PROGRAMMER, sectionKey, me, overrideAllowed);
            redirect.addFlashAttribute("successMsg", "Released authoring lock for section '" + sectionKey + "'. It is now available to pick.");
        } catch (WorkflowException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
        }
        return "redirect:" + safeReturnTo(returnTo, "/questions/workspace");
    }

    // -------------------------------------------------------------------------
    // 2. Unified AI BYOK Studio (Programmer Studio & Dedicated Cell Studio)
    // -------------------------------------------------------------------------

    @GetMapping({"/questions/studio", "/cell/questions/studio"})
    public String studio(@RequestParam(value = "sectionKey", required = false) String sectionKey,
                         @RequestParam(value = "competencyCode", required = false) String competencyCode,
                         @RequestParam(value = "department", required = false) String department,
                         @RequestParam(value = "resourceId", required = false) Long resourceId,
                         @RequestParam(value = "provider", required = false) String provider,
                         @RequestParam(value = "weaknessTarget", required = false) String weaknessTarget,
                         @RequestParam(value = "scenarioPrompt", required = false) String scenarioPrompt,
                         @RequestParam(value = "extraPrompt", required = false) String extraPrompt,
                         @RequestParam(value = "oneClick", required = false) Boolean oneClick,
                         Principal principal,
                         jakarta.servlet.http.HttpServletRequest request,
                         Model model) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        boolean isCellStudio = request.getRequestURI().contains("/cell/questions/studio");
        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");
        if (isCellStudio && !isCellOrAdmin) {
            throw new org.springframework.security.access.AccessDeniedException("Assessment Cell permission required.");
        }

        Optional<SectionLock> myLock = sectionLocks.getActiveLockForUser(SectionLock.ROLE_PROGRAMMER, me.getEmpId());
        Map<String, SectionLock> lockMap = sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER);

        // Concurrent rule: Programmers see only unclaimed or self-claimed sections in selector; Cell sees all
        List<SectionLockService.SectionDefinition> selectableSections = new ArrayList<>();
        for (SectionLockService.SectionDefinition sec : sectionLocks.getAllSections()) {
            SectionLock lock = lockMap.get(sec.key());
            boolean lockedByOther = lock != null && !lock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId());
            if (!lockedByOther || isCellStudio || isCellOrAdmin) {
                selectableSections.add(sec);
            }
        }

        String effectiveSection = sectionKey;
        if ((effectiveSection == null || effectiveSection.isBlank()) && myLock.isPresent()) {
            effectiveSection = myLock.get().getSectionKey();
        }
        if ((effectiveSection == null || effectiveSection.isBlank()) && !selectableSections.isEmpty()) {
            effectiveSection = selectableSections.get(0).key();
        }
        SectionLockService.SectionDefinition activeSecDef = sectionLocks.getSectionMap().get(effectiveSection);
        String effectiveComp = (competencyCode != null && !competencyCode.isBlank())
                ? competencyCode
                : (activeSecDef != null ? activeSecDef.defaultCompetency() : "C01");
        String effectiveDept = (department != null && !department.isBlank()) ? department : "Operations";

        // Load BYOK keys (personal + shared Cell keys)
        List<AiProviderConfig> myKeys = llm.listConfigsForOwner(me.getEmpId());
        List<AiProviderConfig> sharedKeys = llm.listConfigsForOwner("SHARED_CELL");
        Map<String, AiProviderConfig> effectiveKeyMap = new LinkedHashMap<>();
        for (AiProviderConfig c : sharedKeys) {
            effectiveKeyMap.put(c.getProvider(), c);
        }
        for (AiProviderConfig c : myKeys) {
            effectiveKeyMap.put(c.getProvider(), c); // personal key overrides shared hint
        }

        String effectiveProvider = (provider != null && !provider.isBlank()) ? provider : "builtin";
        if (provider == null && !effectiveKeyMap.isEmpty()) {
            effectiveProvider = effectiveKeyMap.values().iterator().next().getProvider();
        }

        List<KnowledgeResource> allResources = resourceService.listAll();
        KnowledgeResource selectedResource = null;
        if (resourceId != null) {
            selectedResource = resourceService.findById(resourceId);
            if (selectedResource != null && (sectionKey == null || sectionKey.isBlank()) && !selectedResource.getSectionKey().isBlank()) {
                effectiveSection = selectedResource.getSectionKey();
            }
            if (selectedResource != null && (competencyCode == null || competencyCode.isBlank()) && !selectedResource.getCompetencyCode().isBlank()) {
                effectiveComp = selectedResource.getCompetencyCode();
            }
        }

        List<WeaknessLoopService.WeaknessPattern> weaknessPatterns = weaknessLoop.analyseWeaknesses(
                effectiveDept, effectiveSection);
        List<WeaknessLoopService.WeaknessPattern> allWeaknesses = weaknessLoop.analyseWeaknesses(null, null);

        model.addAttribute("activeTab", isCellStudio ? "cell_studio" : "studio");
        model.addAttribute("isCellStudio", isCellStudio);
        model.addAttribute("isCellOrAdmin", isCellOrAdmin);
        model.addAttribute("studioPath", isCellStudio ? "/cell/questions/studio" : "/questions/studio");
        model.addAttribute("employee", me);
        model.addAttribute("providers", llm.getProviders());
        model.addAttribute("canStructure", access.hasAny(me.getId(), "access.manage", "question.manage", "framework.manage"));
        model.addAttribute("myKeys", myKeys);
        model.addAttribute("sharedKeys", sharedKeys);
        model.addAttribute("effectiveKeyMap", effectiveKeyMap);
        model.addAttribute("selectedProvider", effectiveProvider);

        model.addAttribute("selectableSections", selectableSections);
        model.addAttribute("allSections", sectionLocks.getAllSections());
        model.addAttribute("sectionMap", sectionLocks.getSectionMap());
        model.addAttribute("lockMap", lockMap);
        model.addAttribute("myLock", myLock.orElse(null));
        model.addAttribute("selectedSection", effectiveSection);
        model.addAttribute("selectedCompetency", effectiveComp);
        model.addAttribute("selectedDepartment", effectiveDept);
        model.addAttribute("selectedResourceId", resourceId);
        model.addAttribute("selectedResource", selectedResource);
        model.addAttribute("scenarioPrompt", scenarioPrompt != null ? scenarioPrompt : "");
        model.addAttribute("extraPrompt", extraPrompt != null ? extraPrompt : "");
        model.addAttribute("weaknessTarget", weaknessTarget != null ? weaknessTarget : "");
        model.addAttribute("oneClick", Boolean.TRUE.equals(oneClick));

        model.addAttribute("competencies", competencies.findAllByOrderByCodeAsc());
        model.addAttribute("departments", employees.findDistinctAssesseeDepartments());
        model.addAttribute("resources", allResources);
        model.addAttribute("idpResources", idpResources.findAllByOrderByCompetencyCodeAscCreatedAtDesc());
        model.addAttribute("idpResourcesPath", isCellStudio ? "/cell/questions/idp-resources" : "/questions/idp-resources");
        model.addAttribute("weaknessPatterns", weaknessPatterns);
        model.addAttribute("allWeaknesses", allWeaknesses);
        model.addAttribute("recentCycles", weaknessLoop.getRecentCycles());
        if (subCompetencyRepository != null) {
            model.addAttribute("subCompetenciesByCompetency", subCompetencyRepository.findAllByOrderByCompetencyCodeAscSeqAsc().stream()
                    .collect(java.util.stream.Collectors.groupingBy(in.mahametro.competency.framework.SubCompetency::getCompetencyCode,
                            java.util.LinkedHashMap::new, java.util.stream.Collectors.toList())));
        } else {
            model.addAttribute("subCompetenciesByCompetency", java.util.Map.of());
        }
        return "questions/studio";
    }

    // -------------------------------------------------------------------------
    // 3. BYOK Key Save / Delete / Live Connection Test
    // -------------------------------------------------------------------------

    @PostMapping("/questions/api-keys/save")
    public String saveApiKey(@RequestParam("provider") String provider,
                             @RequestParam(value = "modelName", defaultValue = "") String modelName,
                             @RequestParam(value = "apiEndpoint", defaultValue = "") String apiEndpoint,
                             @RequestParam(value = "apiKey", defaultValue = "") String apiKey,
                             @RequestParam(value = "scope", defaultValue = "personal") String scope,
                             @RequestParam(value = "returnTo", defaultValue = "/questions/studio") String returnTo,
                             Principal principal,
                             RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        boolean canShare = access.hasAny(me.getId(), "question.manage", "access.manage");
        String owner = ("shared".equalsIgnoreCase(scope) && canShare) ? "SHARED_CELL" : me.getEmpId();

        LlmProviderService.ProviderSpec spec = llm.findProvider(provider);
        try {
            AiProviderConfig cfg = llm.saveProviderConfig(owner, spec.id(), modelName, apiEndpoint, apiKey);
            redirect.addFlashAttribute("successMsg",
                    "Saved " + spec.displayName() + " (" + cfg.getModelName() + ") for "
                            + ("SHARED_CELL".equals(owner) ? "Shared Assessment Cell & Programmers" : me.getEmpId()) + ".");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("errorMsg", ex.getMessage());
        }
        return "redirect:" + safeReturnTo(returnTo, "/questions/studio") + "?provider=" + url(spec.id());
    }

    @PostMapping("/questions/api-keys/delete")
    public String deleteApiKey(@RequestParam("provider") String provider,
                               @RequestParam(value = "scope", defaultValue = "personal") String scope,
                               @RequestParam(value = "returnTo", defaultValue = "/questions/studio") String returnTo,
                               Principal principal,
                               RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        boolean canShare = access.hasAny(me.getId(), "question.manage", "access.manage");
        String owner = ("shared".equalsIgnoreCase(scope) && canShare) ? "SHARED_CELL" : me.getEmpId();
        llm.deleteConfig(owner, provider);
        redirect.addFlashAttribute("successMsg", "Removed saved key configuration for provider '" + provider + "'.");
        return "redirect:" + safeReturnTo(returnTo, "/questions/studio");
    }

    @PostMapping("/questions/api-keys/test")
    @ResponseBody
    public LlmProviderService.ConnectionCheckResult testApiKey(
            @RequestParam("provider") String provider,
            @RequestParam(value = "apiKey", defaultValue = "") String apiKey,
            @RequestParam(value = "modelName", defaultValue = "") String modelName,
            @RequestParam(value = "customEndpoint", defaultValue = "") String customEndpoint,
            Principal principal) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        if (!rateLimiter.allow("ai-studio:" + me.getEmpId(), 30, 300L)) {
            return new LlmProviderService.ConnectionCheckResult(
                    false, provider, modelName, 0L,
                    "Rate limit exceeded (max 30 AI/BYOK requests per 5 minutes). Please wait and try again.");
        }
        return llm.testConnection(me.getEmpId(), provider, apiKey, modelName, customEndpoint);
    }

    // -------------------------------------------------------------------------
    // 4. Resource Library Upload & Direct 1-Click Generation
    // -------------------------------------------------------------------------

    @PostMapping("/questions/resources/upload")
    public String uploadResource(@RequestParam(value = "title", defaultValue = "") String title,
                                 @RequestParam(value = "department", defaultValue = "Operations") String department,
                                 @RequestParam(value = "sectionKey", defaultValue = "train_ops") String sectionKey,
                                 @RequestParam(value = "competencyCode", defaultValue = "C01") String competencyCode,
                                 @RequestParam(value = "sourceRef", defaultValue = "") String sourceRef,
                                 @RequestParam(value = "file", required = false) MultipartFile file,
                                 @RequestParam(value = "pastedText", defaultValue = "") String pastedText,
                                 @RequestParam(value = "quickAction", defaultValue = "save_only") String quickAction,
                                 @RequestParam(value = "returnTo", defaultValue = "/questions/studio") String returnTo,
                                 Principal principal,
                                 RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        try {
            KnowledgeResource res = resourceService.storeUpload(
                    me, title, department, sectionKey, competencyCode, sourceRef, file, pastedText);
            String targetStudio = safeReturnTo(returnTo, "/questions/studio");
            if ("generate".equalsIgnoreCase(quickAction)) {
                return oneClickFromSavedResource(res, me, targetStudio, redirect);
            }
            redirect.addFlashAttribute("successMsg",
                    "Uploaded resource '" + res.getTitle() + "' (" + res.getCharCount() + " chars, " + res.getFileType() + ").");
            return "redirect:" + targetStudio
                    + "?resourceId=" + res.getId()
                    + "&sectionKey=" + url(res.getSectionKey())
                    + "&competencyCode=" + url(res.getCompetencyCode())
                    + "&department=" + url(res.getDepartment());
        } catch (Exception ex) {
            redirect.addFlashAttribute("errorMsg", "Resource upload failed: " + ex.getMessage());
            return "redirect:" + safeReturnTo(returnTo, "/questions/studio");
        }
    }

    @PostMapping("/questions/resources/{id:\\d+}/quick-generate")
    public String quickGenerateFromResource(@PathVariable("id") Long id,
                                            @RequestParam(value = "provider", defaultValue = "builtin") String provider,
                                            @RequestParam(value = "nItems", defaultValue = "5") int nItems,
                                            @RequestParam(value = "targetLevel", defaultValue = "4") int targetLevel,
                                            @RequestParam(value = "returnTo", defaultValue = "/questions/studio") String returnTo,
                                            Principal principal,
                                            RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        KnowledgeResource res = resourceService.findById(id);
        if (res == null) {
            redirect.addFlashAttribute("errorMsg", "Resource #" + id + " was not found.");
            return "redirect:" + safeReturnTo(returnTo, "/questions/studio");
        }
        String targetSec = res.getSectionKey().isBlank() ? "train_ops" : res.getSectionKey();
        if (!ensureProgrammerCanEditSection(me, targetSec, true, redirect)) {
            return "redirect:" + safeReturnTo(returnTo, "/questions/studio");
        }
        AiQuestionGeneratorService.StudioRequest req = new AiQuestionGeneratorService.StudioRequest();
        req.provider = provider;
        req.department = res.getDepartment().isBlank() ? "Operations" : res.getDepartment();
        req.sectionKey = targetSec;
        req.competencyCode = res.getCompetencyCode().isBlank() ? "C01" : res.getCompetencyCode();
        req.targetLevel = Math.max(1, Math.min(5, targetLevel));
        req.timeSeconds = req.targetLevel >= 4 ? 110 : 75;
        req.qtype = "mixed";
        req.nItems = Math.max(1, Math.min(20, nItems));
        req.confusionLevel = "HIGH";
        req.resourceId = res.getId();
        req.sourceRef = res.getSourceRef().isBlank() ? res.getTitle() : res.getSourceRef();
        req.includeWeaknessLoop = true;
        req.saveAsDraft = true;
        req.previewApproved = true;
        req.authorEmpId = me.getEmpId();

        return executeBatchGeneration(req, me, safeReturnTo(returnTo, "/questions/studio"), redirect);
    }

    private String oneClickFromSavedResource(KnowledgeResource res, Employee me, String targetStudio, RedirectAttributes redirect) {
        String targetSec = res.getSectionKey().isBlank() ? "train_ops" : res.getSectionKey();
        if (!ensureProgrammerCanEditSection(me, targetSec, true, redirect)) {
            return "redirect:" + targetStudio;
        }
        AiQuestionGeneratorService.StudioRequest req = new AiQuestionGeneratorService.StudioRequest();
        req.provider = "builtin";
        req.department = res.getDepartment().isBlank() ? "Operations" : res.getDepartment();
        req.sectionKey = targetSec;
        req.competencyCode = res.getCompetencyCode().isBlank() ? "C01" : res.getCompetencyCode();
        req.targetLevel = 4;
        req.timeSeconds = 110;
        req.qtype = "mixed";
        req.nItems = 5;
        req.confusionLevel = "HIGH";
        req.resourceId = res.getId();
        req.sourceRef = res.getTitle();
        req.includeWeaknessLoop = true;
        req.saveAsDraft = true;
        req.previewApproved = true;
        req.authorEmpId = me.getEmpId();
        return executeBatchGeneration(req, me, targetStudio, redirect);
    }

    @PostMapping("/questions/resources/{id:\\d+}/delete")
    public String deleteResource(@PathVariable("id") Long id,
                                 @RequestParam(value = "returnTo", defaultValue = "/questions/studio") String returnTo,
                                 Principal principal,
                                 RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");
        KnowledgeResource res = resourceService.findById(id);
        if (res != null && !isCellOrAdmin && !me.getEmpId().equalsIgnoreCase(res.getUploadedBy())) {
            throw new AccessDeniedException("Only the uploader or Assessment Cell may delete resource #" + id + ".");
        }
        resourceService.deleteResource(id, me);
        redirect.addFlashAttribute("successMsg", "Removed resource #" + id + ".");
        return "redirect:" + safeReturnTo(returnTo, "/questions/studio");
    }

    // -------------------------------------------------------------------------
    // 5. Weakness Loop Explorer
    // -------------------------------------------------------------------------

    @GetMapping({"/questions/weaknesses", "/cell/questions/weaknesses"})
    public String weaknesses(@RequestParam(value = "department", defaultValue = "") String department,
                             @RequestParam(value = "sectionKey", defaultValue = "") String sectionKey,
                             Principal principal,
                             jakarta.servlet.http.HttpServletRequest request,
                             Model model) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.approve", "question.manage", "access.manage");
        boolean isCell = access.hasAny(me.getId(), "question.manage", "access.manage");
        if (request.getRequestURI().contains("/cell/") && !isCell) {
            throw new AccessDeniedException("Assessment Cell permission required.");
        }
        List<WeaknessLoopService.WeaknessPattern> patterns = weaknessLoop.analyseWeaknesses(department, sectionKey);
        model.addAttribute("activeTab", isCell && request.getRequestURI().contains("/cell/") ? "cell_studio" : "weaknesses");
        model.addAttribute("isCell", isCell);
        model.addAttribute("studioBase", isCell ? "/cell/questions/studio" : "/questions/studio");
        model.addAttribute("patterns", patterns);
        model.addAttribute("recentCycles", weaknessLoop.getRecentCycles());
        model.addAttribute("sections", sectionLocks.getAllSections());
        model.addAttribute("sectionMap", sectionLocks.getSectionMap());
        model.addAttribute("departments", employees.findDistinctAssesseeDepartments());
        model.addAttribute("filterDepartment", department);
        model.addAttribute("filterSection", sectionKey);
        return "questions/weaknesses";
    }

    // -------------------------------------------------------------------------
    // 6. Preview & Refine Loop + Batch Generation to Draft / Section Bank
    // -------------------------------------------------------------------------

    @PostMapping("/questions/studio/preview")
    @ResponseBody
    public Map<String, Object> previewBatch(
            @RequestParam(value = "provider", defaultValue = "builtin") String provider,
            @RequestParam(value = "apiKey", defaultValue = "") String apiKey,
            @RequestParam(value = "modelName", defaultValue = "") String modelName,
            @RequestParam(value = "customEndpoint", defaultValue = "") String customEndpoint,
            @RequestParam(value = "department", defaultValue = "Operations") String department,
            @RequestParam(value = "sectionKey", defaultValue = "train_ops") String sectionKey,
            @RequestParam(value = "competencyCode", defaultValue = "C01") String competencyCode,
            @RequestParam(value = "subCompetencyCode", defaultValue = "") String subCompetencyCode,
            @RequestParam(value = "pool", defaultValue = "") String pool,
            @RequestParam(value = "aiTime", defaultValue = "false") boolean aiTime,
            @RequestParam(value = "topicId", required = false) Long topicId,
            @RequestParam(value = "subTopicId", required = false) Long subTopicId,
            @RequestParam(value = "targetLevel", defaultValue = "4") int targetLevel,
            @RequestParam(value = "timeSeconds", defaultValue = "90") int timeSeconds,
            @RequestParam(value = "qtype", defaultValue = "single") String qtype,
            @RequestParam(value = "roleFamilies", defaultValue = "ALL") String roleFamilies,
            @RequestParam(value = "marks", defaultValue = "1.0") double marks,
            @RequestParam(value = "partialCredit", defaultValue = "false") boolean partialCredit,
            @RequestParam(value = "confusionLevel", defaultValue = "HIGH") String confusionLevel,
            @RequestParam(value = "sourceRef", defaultValue = "") String sourceRef,
            @RequestParam(value = "resourceId", required = false) Long resourceId,
            @RequestParam(value = "referenceText", defaultValue = "") String referenceText,
            @RequestParam(value = "scenarioPrompt", defaultValue = "") String scenarioPrompt,
            @RequestParam(value = "extraPrompt", defaultValue = "") String extraPrompt,
            @RequestParam(value = "refinementFeedback", defaultValue = "") String refinementFeedback,
            @RequestParam(value = "includeWeaknessLoop", defaultValue = "false") boolean includeWeaknessLoop,
            @RequestParam(value = "useMix", defaultValue = "false") boolean useMix,
            @RequestParam(value = "mixEasy", defaultValue = "20") int mixEasy,
            @RequestParam(value = "mixMedium", defaultValue = "50") int mixMedium,
            @RequestParam(value = "mixHard", defaultValue = "30") int mixHard,
            Principal principal) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        if (!rateLimiter.allow("ai-studio:" + me.getEmpId(), 30, 300L)) {
            return Map.of("ok", false, "error", "Rate limit exceeded (max 30 AI requests per 5 minutes). Please wait and try again.");
        }
        AiQuestionGeneratorService.StudioRequest req = buildStudioRequest(
                me, provider, apiKey, modelName, customEndpoint, department, sectionKey, competencyCode,
                targetLevel, timeSeconds, qtype, 5, confusionLevel, sourceRef, resourceId, referenceText,
                scenarioPrompt, extraPrompt, refinementFeedback, includeWeaknessLoop, true, false);
        req.roleFamilies = roleFamilies;
        req.subCompetencyCode = subCompetencyCode.isBlank() ? null : subCompetencyCode.trim();
        req.pool = QuestionSeal.normalisePool(pool);
        req.aiTime = aiTime;
        req.topicId = req.subCompetencyCode == null ? null : topicId;
        req.subTopicId = req.topicId == null ? null : subTopicId;
        req.marks = marks;
        req.partialCredit = partialCredit;
        String mixError = applyMix(req, useMix, mixEasy, mixMedium, mixHard);
        if (mixError != null) {
            return Map.of("ok", false, "error", mixError);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            List<AiQuestionGeneratorService.PreviewDraft> previews = generator.previewQuestions(req);
            out.put("ok", true);
            out.put("provider", llm.findProvider(provider).displayName());
            out.put("model", llm.resolveEffectiveModel(me.getEmpId(), provider, modelName));
            out.put("weaknessApplied", includeWeaknessLoop);
            out.put("previews", previews);
        } catch (Exception ex) {
            out.put("ok", false);
            out.put("error", ex.getMessage());
        }
        return out;
    }

    private in.mahametro.competency.framework.SubCompetencyRepository subCompetencyRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSubCompetencyRepository(in.mahametro.competency.framework.SubCompetencyRepository subCompetencyRepository) {
        this.subCompetencyRepository = subCompetencyRepository;
    }

    @PostMapping("/questions/studio/generate")
    public String generateBatch(
            @RequestParam(value = "provider", defaultValue = "builtin") String provider,
            @RequestParam(value = "apiKey", defaultValue = "") String apiKey,
            @RequestParam(value = "modelName", defaultValue = "") String modelName,
            @RequestParam(value = "customEndpoint", defaultValue = "") String customEndpoint,
            @RequestParam(value = "department", defaultValue = "Operations") String department,
            @RequestParam(value = "sectionKey", defaultValue = "train_ops") String sectionKey,
            @RequestParam(value = "competencyCode", defaultValue = "C01") String competencyCode,
            @RequestParam(value = "subCompetencyCode", defaultValue = "") String subCompetencyCode,
            @RequestParam(value = "pool", defaultValue = "") String pool,
            @RequestParam(value = "aiTime", defaultValue = "false") boolean aiTime,
            @RequestParam(value = "topicId", required = false) Long topicId,
            @RequestParam(value = "subTopicId", required = false) Long subTopicId,
            @RequestParam(value = "targetLevel", defaultValue = "4") int targetLevel,
            @RequestParam(value = "timeSeconds", defaultValue = "90") int timeSeconds,
            @RequestParam(value = "qtype", defaultValue = "single") String qtype,
            @RequestParam(value = "nItems", defaultValue = "5") int nItems,
            @RequestParam(value = "roleFamilies", defaultValue = "ALL") String roleFamilies,
            @RequestParam(value = "marks", defaultValue = "1.0") double marks,
            @RequestParam(value = "partialCredit", defaultValue = "false") boolean partialCredit,
            @RequestParam(value = "confusionLevel", defaultValue = "HIGH") String confusionLevel,
            @RequestParam(value = "sourceRef", defaultValue = "") String sourceRef,
            @RequestParam(value = "resourceId", required = false) Long resourceId,
            @RequestParam(value = "referenceText", defaultValue = "") String referenceText,
            @RequestParam(value = "scenarioPrompt", defaultValue = "") String scenarioPrompt,
            @RequestParam(value = "extraPrompt", defaultValue = "") String extraPrompt,
            @RequestParam(value = "refinementFeedback", defaultValue = "") String refinementFeedback,
            @RequestParam(value = "includeWeaknessLoop", defaultValue = "false") boolean includeWeaknessLoop,
            @RequestParam(value = "useMix", defaultValue = "false") boolean useMix,
            @RequestParam(value = "mixEasy", defaultValue = "20") int mixEasy,
            @RequestParam(value = "mixMedium", defaultValue = "50") int mixMedium,
            @RequestParam(value = "mixHard", defaultValue = "30") int mixHard,
            @RequestParam(value = "saveAsDraft", defaultValue = "true") boolean saveAsDraft,
            @RequestParam(value = "previewApproved", defaultValue = "false") boolean previewApproved,
            @RequestParam(value = "bypassPreview", defaultValue = "false") boolean bypassPreview,
            @RequestParam(value = "returnTo", defaultValue = "/questions/studio") String returnTo,
            Principal principal,
            RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        String safeBack = safeReturnTo(returnTo, "/questions/studio");

        if (!rateLimiter.allow("ai-studio:" + me.getEmpId(), 30, 300L)) {
            redirect.addFlashAttribute("errorMsg", "Rate limit exceeded (max 30 AI generation requests per 5 minutes). Please wait before generating another batch.");
            return "redirect:" + safeBack + "?sectionKey=" + url(sectionKey) + "&provider=" + url(provider);
        }

        if (pool == null || pool.isBlank()) {
            redirect.addFlashAttribute("errorMsg", "Choose whether these questions are for the Exam or for Practice.");
            return "redirect:" + safeBack + "?sectionKey=" + url(sectionKey) + "&provider=" + url(provider);
        }
        if (!previewApproved && !bypassPreview) {
            redirect.addFlashAttribute("errorMsg", "Please run Step 1 Preview first (or explicitly tick Bypass Preview) before generating a batch.");
            return "redirect:" + safeBack + "?sectionKey=" + url(sectionKey) + "&provider=" + url(provider);
        }

        if (!ensureProgrammerCanEditSection(me, sectionKey, true, redirect)) {
            return "redirect:" + safeBack;
        }

        AiQuestionGeneratorService.StudioRequest req = buildStudioRequest(
                me, provider, apiKey, modelName, customEndpoint, department, sectionKey, competencyCode,
                targetLevel, timeSeconds, qtype, nItems, confusionLevel, sourceRef, resourceId, referenceText,
                scenarioPrompt, extraPrompt, refinementFeedback, includeWeaknessLoop, saveAsDraft, previewApproved || bypassPreview);
        req.roleFamilies = roleFamilies;
        req.subCompetencyCode = subCompetencyCode.isBlank() ? null : subCompetencyCode.trim();
        req.pool = QuestionSeal.normalisePool(pool);
        req.aiTime = aiTime;
        req.topicId = req.subCompetencyCode == null ? null : topicId;
        req.subTopicId = req.topicId == null ? null : subTopicId;
        req.marks = marks;
        req.partialCredit = partialCredit;
        String mixError = applyMix(req, useMix, mixEasy, mixMedium, mixHard);
        if (mixError == null && (nItems < 1 || nItems > AiQuestionGeneratorService.MAX_BATCH)) {
            mixError = "Number of questions must be between 1 and " + AiQuestionGeneratorService.MAX_BATCH + ".";
        }
        if (mixError != null) {
            redirect.addFlashAttribute("errorMsg", mixError);
            return "redirect:" + safeBack + "?sectionKey=" + url(sectionKey) + "&provider=" + url(provider);
        }

        return executeBatchGeneration(req, me, safeBack, redirect);
    }

    /** Difficulty mix: percentages must be 0-100 and add up to 100. Returns an error, or null. */
    static String applyMix(AiQuestionGeneratorService.StudioRequest req, boolean useMix, int easy, int medium, int hard) {
        req.useMix = useMix;
        if (!useMix) return null;
        if (easy < 0 || medium < 0 || hard < 0 || easy > 100 || medium > 100 || hard > 100) {
            return "Difficulty mix percentages must be between 0 and 100.";
        }
        if (easy + medium + hard != 100) {
            return "Difficulty mix must add up to 100% (now " + (easy + medium + hard) + "%).";
        }
        req.mixEasy = easy;
        req.mixMedium = medium;
        req.mixHard = hard;
        return null;
    }

    private boolean ensureProgrammerCanEditSection(Employee me, String sectionKey, boolean claimIfFree, RedirectAttributes redirect) {
        if (access.hasAny(me.getId(), "question.manage", "access.manage")) {
            return true;
        }
        SectionLock existingLock = sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER).get(sectionKey);
        if (existingLock != null && !existingLock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId())) {
            redirect.addFlashAttribute("errorMsg",
                    "Section '" + sectionKey + "' is currently claimed by " + existingLock.getLockedByName() + ".");
            return false;
        }
        if (existingLock == null && claimIfFree) {
            try {
                sectionLocks.claimSection(SectionLock.ROLE_PROGRAMMER, sectionKey, me, "Auto-claimed on Studio action");
            } catch (WorkflowException ex) {
                redirect.addFlashAttribute("errorMsg", ex.getMessage());
                return false;
            }
        }
        return true;
    }

    private String executeBatchGeneration(AiQuestionGeneratorService.StudioRequest req,
                                          Employee me,
                                          String studioReturnUrl,
                                          RedirectAttributes redirect) {
        AiQuestionGeneratorService.GeneratedBatchResult result = generator.generateBatchFromStudio(req);
        if (result.items.isEmpty()) {
            String errSummary = !result.batchLogs.isEmpty()
                    ? String.join(" | ", result.batchLogs.stream().limit(3).toList())
                    : "No questions could be saved from this batch (blocked by quality validation).";
            redirect.addFlashAttribute("errorMsg", errSummary);
            return "redirect:" + studioReturnUrl + "?sectionKey=" + url(req.sectionKey) + "&provider=" + url(req.provider);
        }
        String statusTarget = req.saveAsDraft ? Question.DRAFT : Question.SUBMITTED;
        String msg = "Saved " + result.items.size() + " high-rigor bilingual questions in batch " + result.batchId
                + " as '" + (req.saveAsDraft ? "DRAFT (Not Sent for Approval)" : "SUBMITTED for SME Review") + "'.";
        if (result.blockedCount > 0) {
            msg += " (" + result.blockedCount + " item(s) skipped by QC checks.)";
        }
        redirect.addFlashAttribute("successMsg", msg);
        return "redirect:/questions/section/" + url(req.sectionKey)
                + "?status=" + url(statusTarget)
                + "&batchId=" + url(result.batchId);
    }

    // -------------------------------------------------------------------------
    // 7. Section-Wise 200-Item Question Browser & Batch Draft Control
    // -------------------------------------------------------------------------

    @GetMapping("/questions/section/{sectionKey}")
    public String sectionQuestions(@PathVariable("sectionKey") String sectionKey,
                                   @RequestParam(value = "status", defaultValue = "ALL") String status,
                                   @RequestParam(value = "q", defaultValue = "") String keyword,
                                   @RequestParam(value = "batchId", defaultValue = "") String batchId,
                                   @RequestParam(value = "size", defaultValue = "200") int size,
                                   Principal principal,
                                   Model model) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.approve", "question.manage", "access.manage");
        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");
        boolean isProgrammer = access.hasAny(me.getId(), "question.write");
        boolean isSmeForAny = access.hasAny(me.getId(), "question.approve");

        int pageLimit = Math.max(20, Math.min(200, size));
        List<Question> allInSection = questions.findByTopicNoOrderByIdDesc(sectionKey);

        long drafts = allInSection.stream().filter(q -> Question.DRAFT.equalsIgnoreCase(q.getStatus())).count();
        long submitted = allInSection.stream().filter(q -> Question.SUBMITTED.equalsIgnoreCase(q.getStatus())).count();
        long changesReq = allInSection.stream().filter(q -> Question.CHANGES_REQUESTED.equalsIgnoreCase(q.getStatus())).count();
        long approved = allInSection.stream().filter(q -> Question.APPROVED.equalsIgnoreCase(q.getStatus())).count();
        long rejected = allInSection.stream().filter(q -> Question.REJECTED.equalsIgnoreCase(q.getStatus())).count();

        String stNorm = status == null ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        String kwLower = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);

        List<Question> filtered = allInSection.stream()
                .filter(q -> {
                    if ("ALL".equals(stNorm)) return true;
                    if ("NON_APPROVED".equals(stNorm)) return !Question.APPROVED.equalsIgnoreCase(q.getStatus()) && !Question.RETIRED.equalsIgnoreCase(q.getStatus());
                    return stNorm.equalsIgnoreCase(q.getStatus());
                })
                .filter(q -> kwLower.isEmpty()
                        || q.getCode().toLowerCase(Locale.ROOT).contains(kwLower)
                        || q.getCompetencyCode().toLowerCase(Locale.ROOT).contains(kwLower)
                        || (!QuestionSeal.sealed(q) && q.getStemEn().toLowerCase(Locale.ROOT).contains(kwLower))
                        || q.getDepartment().toLowerCase(Locale.ROOT).contains(kwLower)
                        || q.getGenBatchId().toLowerCase(Locale.ROOT).contains(kwLower))
                .limit(pageLimit)
                .toList();

        SectionLock lock = sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER).get(sectionKey);
        boolean lockedByMe = lock != null && lock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId());
        boolean lockedByOtherProg = lock != null && !lockedByMe;
        boolean canBatchEditSection = isCellOrAdmin || (isProgrammer && !lockedByOtherProg);

        Set<Long> editableIds = new java.util.HashSet<>();
        for (Question q : filtered) {
            if (isCellOrAdmin || (isSmeForAny && workflow.canSmeApprove(me, q.getCompetencyCode()))) {
                editableIds.add(q.getId());
            } else if (isProgrammer && !lockedByOtherProg
                    && (Question.DRAFT.equalsIgnoreCase(q.getStatus()) || Question.CHANGES_REQUESTED.equalsIgnoreCase(q.getStatus()))) {
                boolean isAuthor = q.getAuthorEmpId() != null && q.getAuthorEmpId().equalsIgnoreCase(me.getEmpId());
                if (isAuthor || lockedByMe) {
                    editableIds.add(q.getId());
                }
            }
        }

        SectionLockService.SectionDefinition secDef = sectionLocks.getSectionMap()
                .getOrDefault(sectionKey, new SectionLockService.SectionDefinition(sectionKey, sectionKey, "", "C01"));

        model.addAttribute("activeTab", "workspace");
        model.addAttribute("section", secDef);
        model.addAttribute("sectionLock", lock);
        model.addAttribute("lockedByMe", lockedByMe);
        model.addAttribute("lockedByOtherProg", lockedByOtherProg);
        model.addAttribute("canBatchEditSection", canBatchEditSection);
        model.addAttribute("editableIds", editableIds);
        model.addAttribute("isCellOrAdmin", isCellOrAdmin);
        model.addAttribute("items", filtered);
        model.addAttribute("totalInSection", allInSection.size());
        model.addAttribute("draftCount", drafts);
        model.addAttribute("submittedCount", submitted);
        model.addAttribute("changesRequestedCount", changesReq);
        model.addAttribute("approvedCount", approved);
        model.addAttribute("rejectedCount", rejected);
        model.addAttribute("status", stNorm);
        model.addAttribute("keyword", keyword);
        model.addAttribute("batchId", batchId);
        model.addAttribute("pageLimit", pageLimit);
        return "questions/section_list";
    }

    @PostMapping("/questions/batch-action")
    @Transactional
    public String sectionBatchAction(@RequestParam("sectionKey") String sectionKey,
                                     @RequestParam("action") String action,
                                     @RequestParam(value = "questionIds", required = false) List<Long> questionIds,
                                     @RequestParam(value = "visibleIds", required = false) List<Long> visibleIds,
                                     @RequestParam(value = "note", defaultValue = "") String note,
                                     @RequestParam(value = "statusFilter", defaultValue = "ALL") String statusFilter,
                                     Principal principal,
                                     RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        if (!ensureProgrammerCanEditSection(me, sectionKey, false, redirect)) {
            return "redirect:/questions/section/" + url(sectionKey) + "?status=" + url(statusFilter);
        }
        List<Long> selected = questionIds != null ? questionIds : List.of();
        int done = 0;
        List<String> errors = new ArrayList<>();

        if ("SAVE_PROGRESS".equalsIgnoreCase(action)) {
            Set<Long> selectedSet = Set.copyOf(selected);
            if (visibleIds != null && !visibleIds.isEmpty()) {
                for (Question q : questions.findAllById(visibleIds)) {
                    if (!sectionKey.equalsIgnoreCase(q.getTopicNo())) {
                        continue;
                    }
                    boolean checked = selectedSet.contains(q.getId());
                    if (q.isDraftChecked() != checked) {
                        q.setDraftChecked(checked);
                        questions.save(q);
                    }
                    if (checked) done++;
                }
            }
            redirect.addFlashAttribute("successMsg", "Saved draft selection progress (" + done + " items marked).");
        } else if ("SUBMIT_SELECTED".equalsIgnoreCase(action)) {
            if (selected.isEmpty()) {
                redirect.addFlashAttribute("errorMsg", "Select at least one Draft or Sent-Back question to submit for approval.");
            } else {
                for (Long qid : selected) {
                    try {
                        verifySectionOwnership(qid, sectionKey);
                        workflow.submitForApproval(me, qid, note);
                        done++;
                    } catch (WorkflowException ex) {
                        errors.add(ex.getMessage());
                    }
                }
                if (done > 0) {
                    redirect.addFlashAttribute("successMsg", "Sent " + done + " question(s) to SME Approval queue.");
                }
                if (!errors.isEmpty()) {
                    redirect.addFlashAttribute("errorMsg", String.join(" | ", errors.stream().distinct().limit(3).toList()));
                }
            }
        } else if ("SUBMIT_ALL_DRAFTS".equalsIgnoreCase(action)) {
            for (Question q : questions.findByTopicNoAndStatusInOrderByIdDesc(
                    sectionKey, List.of(Question.DRAFT, Question.CHANGES_REQUESTED))) {
                try {
                    workflow.submitForApproval(me, q.getId(), note);
                    done++;
                } catch (WorkflowException ex) {
                    errors.add(ex.getMessage());
                }
            }
            if (done > 0) {
                redirect.addFlashAttribute("successMsg", "Submitted " + done + " draft/revised question(s) in section '" + sectionKey + "' for approval.");
            } else if (errors.isEmpty()) {
                redirect.addFlashAttribute("errorMsg", "No Draft or Sent-Back questions found in section '" + sectionKey + "'.");
            }
            if (!errors.isEmpty()) {
                redirect.addFlashAttribute("errorMsg", String.join(" | ", errors.stream().distinct().limit(3).toList()));
            }
        } else if ("DISCARD_SELECTED".equalsIgnoreCase(action)) {
            if (selected.isEmpty()) {
                redirect.addFlashAttribute("errorMsg", "Select at least one Draft question to unsave/discard.");
            } else {
                for (Long qid : selected) {
                    try {
                        verifySectionOwnership(qid, sectionKey);
                        workflow.discardDraft(me, qid);
                        done++;
                    } catch (WorkflowException ex) {
                        errors.add(ex.getMessage());
                    }
                }
                if (done > 0) {
                    redirect.addFlashAttribute("successMsg", "Removed " + done + " unsent draft(s) from the bank.");
                }
                if (!errors.isEmpty()) {
                    redirect.addFlashAttribute("errorMsg", String.join(" | ", errors.stream().distinct().limit(3).toList()));
                }
            }
        }
        return "redirect:/questions/section/" + url(sectionKey) + "?status=" + url(statusFilter);
    }

    private void verifySectionOwnership(Long qid, String sectionKey) {
        Question q = questions.findById(qid).orElseThrow(() -> new WorkflowException("Question not found: " + qid));
        if (sectionKey == null || !sectionKey.equalsIgnoreCase(q.getTopicNo())) {
            throw new WorkflowException("Question " + q.getCode() + " does not belong to section '" + sectionKey + "'.");
        }
    }

    private AiQuestionGeneratorService.StudioRequest buildStudioRequest(
            Employee me, String provider, String apiKey, String modelName, String customEndpoint,
            String department, String sectionKey, String competencyCode, int targetLevel, int timeSeconds,
            String qtype, int nItems, String confusionLevel, String sourceRef, Long resourceId,
            String referenceText, String scenarioPrompt, String extraPrompt, String refinementFeedback,
            boolean includeWeaknessLoop, boolean saveAsDraft, boolean previewApproved) {
        AiQuestionGeneratorService.StudioRequest req = new AiQuestionGeneratorService.StudioRequest();
        req.provider = provider;
        req.apiKey = apiKey;
        req.modelName = modelName;
        req.customEndpoint = customEndpoint;
        req.department = department;
        req.sectionKey = sectionKey;
        req.competencyCode = competencyCode;
        req.targetLevel = Math.max(1, Math.min(5, targetLevel));
        req.timeSeconds = Math.max(20, Math.min(600, timeSeconds));
        req.qtype = qtype;
        req.nItems = Math.max(1, Math.min(AiQuestionGeneratorService.MAX_BATCH, nItems));
        req.confusionLevel = confusionLevel;
        req.sourceRef = sourceRef;
        req.resourceId = resourceId;
        req.referenceText = referenceText;
        req.scenarioPrompt = scenarioPrompt;
        req.extraPrompt = extraPrompt;
        req.refinementFeedback = refinementFeedback;
        req.includeWeaknessLoop = includeWeaknessLoop;
        req.saveAsDraft = saveAsDraft;
        req.previewApproved = previewApproved;
        req.authorEmpId = me.getEmpId();
        return req;
    }

    private String safeReturnTo(String returnTo, String fallback) {
        if (returnTo == null || returnTo.isBlank()
                || !returnTo.startsWith("/") || returnTo.startsWith("//") || returnTo.startsWith("/\\")
                || returnTo.contains("://") || returnTo.contains("\r") || returnTo.contains("\n")) {
            return fallback;
        }
        int q = returnTo.indexOf('?');
        return q >= 0 ? returnTo.substring(0, q) : returnTo;
    }

    private String url(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
