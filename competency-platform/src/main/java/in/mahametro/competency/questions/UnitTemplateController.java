package in.mahametro.competency.questions;

import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.SubCompetency;
import java.io.IOException;
import java.security.Principal;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

/** Downloads of the unit template and the unit's bank export (SRS GEN-09, GEN-12). Uploads use /questions/upload. */
@Controller
public class UnitTemplateController {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final UnitTemplateService units;
    private final CurrentUser currentUser;
    private final AuditService audit;

    public UnitTemplateController(UnitTemplateService units, CurrentUser currentUser, AuditService audit) {
        this.units = units;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    @GetMapping("/questions/unit-template/{code}")
    public ResponseEntity<byte[]> template(@PathVariable("code") String code, Principal principal) throws IOException {
        currentUser.requireAny(principal, "question.write", "question.manage", "framework.manage");
        SubCompetency sub = find(code);
        return file(units.template(sub.getCode()), UnitTemplateService.fileName(sub, false));
    }

    @GetMapping("/questions/unit-export/{code}")
    public ResponseEntity<byte[]> export(@PathVariable("code") String code, Principal principal) throws IOException {
        Employee me = currentUser.requireAny(principal, "question.manage", "framework.manage", "access.manage");
        SubCompetency sub = find(code);
        byte[] body = units.export(sub.getCode());
        audit.record(me.getEmpId(), "bank_exported", "sub_competency", sub.getCode(), "unit template export");
        return file(body, UnitTemplateService.fileName(sub, true));
    }

    private SubCompetency find(String code) {
        try {
            return units.unit(code);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage());
        }
    }

    private static ResponseEntity<byte[]> file(byte[] body, String name) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType(XLSX))
                .body(body);
    }
}
