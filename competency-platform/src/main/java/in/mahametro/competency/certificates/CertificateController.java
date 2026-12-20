package in.mahametro.competency.certificates;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import java.io.IOException;
import java.security.Principal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Certificate download (candidate and exam staff) and the public verification page. */
@Controller
public class CertificateController {

    private final CertificateService certificates;
    private final AttemptRepository attempts;
    private final CurrentUser currentUser;
    private final AccessService accessService;
    private final String publicBaseUrl;

    public CertificateController(CertificateService certificates, AttemptRepository attempts, CurrentUser currentUser,
                                 AccessService accessService, @Value("${app.public-base-url:}") String publicBaseUrl) {
        this.certificates = certificates;
        this.attempts = attempts;
        this.currentUser = currentUser;
        this.accessService = accessService;
        this.publicBaseUrl = publicBaseUrl == null ? "" : publicBaseUrl.replaceAll("/+$", "");
    }

    @GetMapping("/delivery/attempts/{id:\\d+}/certificate")
    public ResponseEntity<byte[]> download(@PathVariable("id") Long attemptId, Principal principal) throws IOException {
        Employee me = currentUser.get(principal);
        Attempt attempt = attempts.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));
        boolean staff = me.isSystemAdmin() || accessService.hasAny(me.getId(), "test.proctor", "access.manage", "test.manage");
        if (!attempt.getEmployeeId().equals(me.getId()) && !staff) {
            throw new AccessDeniedException("You can only download your own certificate.");
        }
        Certificate cert = certificates.issueOrGet(attemptId, me.getEmpId());
        byte[] pdf = certificates.renderPdf(cert, verifyUrl(cert.getCode()));
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"certificate-" + cert.getCode() + ".pdf\"")
                .body(pdf);
    }

    /** Public: anyone (for example another department or an inspector) can type a code here. */
    @GetMapping("/verify")
    public String verifyForm(@RequestParam(value = "code", required = false) String code, Model model) {
        if (code != null && !code.isBlank()) {
            model.addAttribute("result", certificates.verify(code));
        }
        model.addAttribute("code", code == null ? "" : code);
        return "verify";
    }

    @GetMapping("/verify/{code}")
    public String verifyCode(@PathVariable("code") String code, Model model) {
        model.addAttribute("result", certificates.verify(code));
        model.addAttribute("code", code);
        return "verify";
    }

    private String verifyUrl(String code) {
        String base = publicBaseUrl.isEmpty()
                ? ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString()
                : publicBaseUrl;
        return base + "/verify/" + CertificateService.display(code);
    }
}
