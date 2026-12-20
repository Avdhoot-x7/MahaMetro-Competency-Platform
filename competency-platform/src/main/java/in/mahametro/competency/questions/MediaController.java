package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.proctoring.ProctorEvent;
import in.mahametro.competency.proctoring.ProctorEventRepository;
import java.io.IOException;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Serves media files with strict proctor-snapshot & unpublished-item authorization,
 * and allows authorized staff to upload question/solution media.
 */
@Controller
public class MediaController {

    private final MediaService mediaService;
    private final CurrentUser currentUser;
    private final AccessService accessService;
    private final ProctorEventRepository proctorEventRepository;
    private final AttemptRepository attemptRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final EmployeeRepository employeeRepository;
    private final QuestionRepository questionRepository;
    private in.mahametro.competency.core.AuditService auditService;

    @org.springframework.beans.factory.annotation.Autowired
    public void setAuditService(in.mahametro.competency.core.AuditService auditService) {
        this.auditService = auditService;
    }

    public MediaController(MediaService mediaService, CurrentUser currentUser, AccessService accessService,
                           ProctorEventRepository proctorEventRepository, AttemptRepository attemptRepository,
                           AttemptItemRepository attemptItemRepository, EmployeeRepository employeeRepository,
                           QuestionRepository questionRepository) {
        this.mediaService = mediaService;
        this.currentUser = currentUser;
        this.accessService = accessService;
        this.proctorEventRepository = proctorEventRepository;
        this.attemptRepository = attemptRepository;
        this.attemptItemRepository = attemptItemRepository;
        this.employeeRepository = employeeRepository;
        this.questionRepository = questionRepository;
    }

    /**
     * Serves media file by ID, enforcing ownership/role clearance for proctor snapshots
     * and non-approved question media.
     */
    @GetMapping("/media/{id:\\d+}")
    public ResponseEntity<Resource> getMedia(@PathVariable("id") Long id, Principal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login required to access media.");
        }
        Employee viewer = currentUser.get(principal);
        Media media = mediaService.findById(id);
        if (media == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found.");
        }

        // Block unauthorized viewing of candidate webcam proctoring snapshots
        Optional<ProctorEvent> proctorEv = proctorEventRepository.findFirstByMediaId(id);
        if (proctorEv.isPresent()) {
            boolean allowed = accessService.hasAny(viewer.getId(), "test.manage", "access.manage");
            if (!allowed && accessService.hasAny(viewer.getId(), "test.proctor")) {
                Attempt att = attemptRepository.findById(proctorEv.get().getAttemptId()).orElse(null);
                Employee cand = att != null ? employeeRepository.findById(att.getEmployeeId()).orElse(null) : null;
                allowed = cand != null && (cand.getLocation() == null || cand.getLocation().isBlank()
                        || accessService.can(viewer.getId(), "test.proctor", "LOCATION", cand.getLocation())
                        || accessService.can(viewer.getId(), "test.proctor", "ALL", ""));
            }
            if (!allowed) {
                throw new AccessDeniedException("You do not have clearance to inspect proctoring snapshots.");
            }
        } else {
            Optional<AttemptItem> responseItem = attemptItemRepository.findFirstByResponseMediaId(id);
            if (responseItem.isPresent()) {
                Attempt att = attemptRepository.findById(responseItem.get().getAttemptId()).orElse(null);
                boolean ownerOrGrader = (att != null && att.getEmployeeId().equals(viewer.getId()))
                        || accessService.hasAny(viewer.getId(), "scoring.manual", "test.manage", "access.manage");
                if (!ownerOrGrader) {
                    throw new AccessDeniedException("You do not have permission to access another candidate's audio response.");
                }
            }
            // If media is linked solely to unpublished questions, restrict to authoring/review/admin roles
            String refUrl = "/media/" + id;
            List<Question> refs = questionRepository.findByMediaRefOrSolutionMedia(refUrl, refUrl);
            List<Question> sealedRefs = refs.stream().filter(QuestionSeal::sealed).toList();
            if (!sealedRefs.isEmpty()) {
                // Media of a sealed exam item is served only to a candidate whose live paper contains it.
                boolean inLivePaper = attemptItemRepository.existsInOpenAttemptOf(viewer.getId(),
                        sealedRefs.stream().map(Question::getId).toList());
                if (!inLivePaper) {
                    if (auditService != null) auditService.record(viewer.getEmpId(), "sealed_media_denied", "media", id.toString(), "");
                    throw new AccessDeniedException("This media belongs to a sealed exam item.");
                }
            } else if (!refs.isEmpty()) {
                boolean anyApproved = refs.stream().anyMatch(q -> Question.APPROVED.equalsIgnoreCase(q.getStatus()));
                if (!anyApproved && !viewer.getEmpId().equalsIgnoreCase(media.getOwnerEmpId())
                        && !accessService.hasAny(viewer.getId(), "question.write", "question.approve", "question.manage", "access.manage")) {
                    throw new AccessDeniedException("This media belongs to an unpublished question item.");
                }
            }
        }
        Resource resource = mediaService.loadAsResource(media);
        if (resource == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found on storage.");
        }

        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(media.getMime());
        } catch (Exception e) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }

        boolean safeInlineMedia = isSafeInlineMediaType(media.getMime());
        if (!safeInlineMedia) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        String safeName = sanitizeFilename(media.getFilename());
        String disposition = safeInlineMedia ? "inline" : "attachment";

        return ResponseEntity.ok()
                .contentType(mediaType)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=86400")
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition + "; filename=\"" + safeName + "\"")
                .body(resource);
    }

    private boolean isSafeInlineMediaType(String mime) {
        if (mime == null) return false;
        String norm = mime.split(";")[0].trim().toLowerCase(java.util.Locale.ROOT);
        if (norm.contains("svg") || norm.contains("html") || norm.contains("xml")) {
            return false;
        }
        return norm.startsWith("image/") || norm.startsWith("audio/") || norm.startsWith("video/");
    }

    private String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank()) return "media";
        return filename.replaceAll("[^a-zA-Z0-9._ -]", "_");
    }

    /**
     * Uploads a media file. Requires question.write or question.manage permission.
     */
    @PostMapping("/questions/media/upload")
    @ResponseBody
    public ResponseEntity<?> uploadMedia(@RequestParam("file") MultipartFile file, Principal principal) {
        Employee actor = currentUser.requireAny(principal, "question.write", "question.manage");
        try {
            Media media = mediaService.store(actor, file);
            return ResponseEntity.ok(Map.of(
                    "id", media.getId(),
                    "url", "/media/" + media.getId(),
                    "filename", media.getFilename(),
                    "kind", media.getKind(),
                    "fileSize", media.getFileSize()
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "Failed to save uploaded media file."));
        }
    }
}
