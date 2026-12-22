package in.mahametro.competency.development;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.questions.Media;
import in.mahametro.competency.questions.MediaService;
import java.io.IOException;
import java.security.Principal;
import java.util.List;
import java.util.Locale;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Authoring workspace & file delivery for Programmer / Assessment Cell IDP Learning Resources
 * (study guidance text, course URLs, book/SOP references, and PDF books or media uploads).
 */
@Controller
public class IdpResourceController {

    private final IdpResourceRepository idpResources;
    private final CompetencyRepository competencies;
    private final MediaService mediaService;
    private final CurrentUser currentUser;
    private final AccessService accessService;
    private final AuditService auditService;

    public IdpResourceController(IdpResourceRepository idpResources,
                                 CompetencyRepository competencies,
                                 MediaService mediaService,
                                 CurrentUser currentUser,
                                 AccessService accessService,
                                 AuditService auditService) {
        this.idpResources = idpResources;
        this.competencies = competencies;
        this.mediaService = mediaService;
        this.currentUser = currentUser;
        this.accessService = accessService;
        this.auditService = auditService;
    }

    @GetMapping({"/questions/idp-resources", "/cell/questions/idp-resources"})
    public String listAndAuthor(@RequestParam(value = "competencyCode", required = false) String competencyCode,
                                Principal principal,
                                jakarta.servlet.http.HttpServletRequest request,
                                Model model) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        boolean isCell = request.getRequestURI().contains("/cell/");
        boolean isCellOrAdmin = accessService.hasAny(me.getId(), "question.manage", "access.manage");

        List<IdpResource> all = idpResources.findAllByOrderByCompetencyCodeAscCreatedAtDesc();
        List<IdpResource> filtered = (competencyCode != null && !competencyCode.isBlank())
                ? all.stream().filter(r -> competencyCode.equalsIgnoreCase(r.getCompetencyCode())).toList()
                : all;

        model.addAttribute("activeTab", isCell ? "cell_studio" : "studio");
        model.addAttribute("resources", filtered);
        model.addAttribute("allCount", all.size());
        model.addAttribute("competencies", competencies.findAllByOrderByCodeAsc());
        model.addAttribute("selectedCompetency", competencyCode != null ? competencyCode : "");
        model.addAttribute("isCellOrAdmin", isCellOrAdmin);
        model.addAttribute("currentEmpId", me.getEmpId());
        model.addAttribute("studioBackUrl", isCell ? "/cell/questions/studio" : "/questions/studio");
        model.addAttribute("postPath", isCell ? "/cell/questions/idp-resources" : "/questions/idp-resources");
        return "questions/idp_resources";
    }

    @PostMapping({"/questions/idp-resources", "/cell/questions/idp-resources"})
    public String createResource(@RequestParam(value = "competencyCode", required = false) String competencyCode,
                                 @RequestParam("title") String title,
                                 @RequestParam(value = "guidanceText", defaultValue = "") String guidanceText,
                                 @RequestParam(value = "courseUrl", defaultValue = "") String courseUrl,
                                 @RequestParam(value = "bookRef", defaultValue = "") String bookRef,
                                 @RequestParam(value = "file", required = false) MultipartFile file,
                                 @RequestParam(value = "returnTo", required = false) String returnTo,
                                 Principal principal,
                                 RedirectAttributes redirectAttributes) {
        Employee actor = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        String redirectTarget = resolveSafeRedirect(returnTo);

        String cleanTitle = title == null ? "" : title.trim();
        if (cleanTitle.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMsg", "Resource title is required.");
            return "redirect:" + redirectTarget;
        }

        String cleanUrl = courseUrl == null ? "" : courseUrl.trim();
        if (!cleanUrl.isEmpty()
                && !cleanUrl.startsWith("http://")
                && !cleanUrl.startsWith("https://")
                && !cleanUrl.startsWith("/")) {
            redirectAttributes.addFlashAttribute("errorMsg",
                    "Course / resource link must start with https://, http://, or / (or be left blank).");
            return "redirect:" + redirectTarget;
        }

        String comp = (competencyCode == null || competencyCode.isBlank() || "ALL".equalsIgnoreCase(competencyCode))
                ? null : competencyCode.trim();
        if (comp != null && !competencies.existsById(comp)) {
            redirectAttributes.addFlashAttribute("errorMsg", "Unknown competency code: " + comp);
            return "redirect:" + redirectTarget;
        }

        IdpResource resource = new IdpResource(
                comp,
                cleanTitle,
                guidanceText == null ? "" : guidanceText.trim(),
                cleanUrl,
                bookRef == null ? "" : bookRef.trim(),
                actor.getEmpId());

        if (file != null && !file.isEmpty()) {
            try {
                Media media = mediaService.storeStudyDocumentOrMedia(actor, file);
                resource.setMediaId(media.getId());
                resource.setMediaFilename(media.getFilename());
                resource.setMediaKind(media.getKind());
            } catch (IllegalArgumentException ex) {
                redirectAttributes.addFlashAttribute("errorMsg", ex.getMessage());
                return "redirect:" + redirectTarget;
            } catch (IOException ex) {
                redirectAttributes.addFlashAttribute("errorMsg", "Failed to store uploaded book/media file.");
                return "redirect:" + redirectTarget;
            }
        }

        IdpResource saved = idpResources.save(resource);
        auditService.record(actor.getEmpId(), "idp_resource_created", "idp_resource",
                saved.getId().toString(),
                "comp=" + (comp != null ? comp : "ALL") + " title=" + cleanTitle);
        redirectAttributes.addFlashAttribute("successMsg",
                "IDP learning resource \"" + cleanTitle + "\" published for candidates.");
        return "redirect:" + redirectTarget;
    }

    @PostMapping({"/questions/idp-resources/{id:\\d+}/delete", "/cell/questions/idp-resources/{id:\\d+}/delete"})
    public String deleteResource(@PathVariable("id") Long id,
                                 @RequestParam(value = "returnTo", required = false) String returnTo,
                                 Principal principal,
                                 RedirectAttributes redirectAttributes) {
        Employee actor = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        boolean isManager = accessService.hasAny(actor.getId(), "question.manage", "access.manage");
        String redirectTarget = resolveSafeRedirect(returnTo);

        idpResources.findById(id).ifPresent(res -> {
            if (!isManager && !actor.getEmpId().equalsIgnoreCase(res.getCreatedBy())) {
                throw new AccessDeniedException("Only the creator or Assessment Cell can delete this IDP resource.");
            }
            idpResources.delete(res);
            auditService.record(actor.getEmpId(), "idp_resource_deleted", "idp_resource", id.toString(), res.getTitle());
        });
        redirectAttributes.addFlashAttribute("successMsg", "IDP resource removed.");
        return "redirect:" + redirectTarget;
    }

    @GetMapping("/idp-resources/{id:\\d+}/file")
    public ResponseEntity<Resource> downloadAttachment(@PathVariable("id") Long id,
                                                       @org.springframework.web.bind.annotation.RequestParam(value = "download", defaultValue = "false") boolean download,
                                                       Principal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login required.");
        }
        currentUser.get(principal);
        IdpResource res = idpResources.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "IDP resource not found."));
        if (res.getMediaId() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No file attached to this resource.");
        }
        Media media = mediaService.findById(res.getMediaId());
        if (media == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attached file metadata missing.");
        }
        Resource fileRes = mediaService.loadAsResource(media);
        if (fileRes == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attached file missing on disk.");
        }

        String normMime = media.getMime() == null ? "" : media.getMime().split(";")[0].trim().toLowerCase(Locale.ROOT);
        boolean safeInline = "application/pdf".equals(normMime)
                || normMime.startsWith("image/")
                || normMime.startsWith("audio/")
                || normMime.startsWith("video/");
        MediaType contentType;
        if (safeInline) {
            try {
                contentType = MediaType.parseMediaType(normMime);
            } catch (Exception e) {
                contentType = MediaType.APPLICATION_OCTET_STREAM;
                safeInline = false;
            }
        } else {
            contentType = MediaType.APPLICATION_OCTET_STREAM;
        }
        String safeName = media.getFilename() == null || media.getFilename().isBlank()
                ? "study-material"
                : media.getFilename().replaceAll("[^a-zA-Z0-9._ -]", "_");
        String disposition = safeInline && !download ? "inline" : "attachment";

        return ResponseEntity.ok()
                .contentType(contentType)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=86400")
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition + "; filename=\"" + safeName + "\"")
                .body(fileRes);
    }

    private String resolveSafeRedirect(String returnTo) {
        if (returnTo != null && (returnTo.startsWith("/questions/") || returnTo.startsWith("/cell/questions/"))) {
            return returnTo;
        }
        return "/questions/idp-resources";
    }
}
