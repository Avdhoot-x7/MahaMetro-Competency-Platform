package in.mahametro.competency.core;

import in.mahametro.competency.access.CurrentUser;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Filterable, paginated system audit log viewer & CSV exporter for Administrators and Auditors.
 */
@Controller
@RequestMapping("/admin/audit")
public class AuditAdminController {

    private final AuditLogRepository auditLogs;
    private final CurrentUser currentUser;
    private final AuditChainVerifier verifier;
    private final AuditService audit;

    public AuditAdminController(AuditLogRepository auditLogs, CurrentUser currentUser,
                                AuditChainVerifier verifier, AuditService audit) {
        this.auditLogs = auditLogs;
        this.currentUser = currentUser;
        this.verifier = verifier;
        this.audit = audit;
    }

    /**
     * Re-checks every fingerprint in the audit trail and says in plain words whether any line
     * was changed, deleted or slipped in outside the application. The check itself is recorded.
     */
    @GetMapping("/verify")
    public String verifyChain(Principal principal, Model model) {
        currentUser.requireAny(principal, "audit.view", "access.manage");
        AuditChainVerifier.Result result = verifier.verify();
        audit.record(principal.getName(), "audit_chain_verified", "audit_log", null,
                (result.intact() ? "intact" : "BROKEN") + ", lines checked " + result.checked());
        model.addAttribute("result", result);
        return "admin/audit_verify";
    }

    @GetMapping
    public String viewLogs(@RequestParam(value = "q", defaultValue = "") String q,
                           @RequestParam(value = "action", defaultValue = "") String action,
                           @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                           @RequestParam(value = "page", defaultValue = "0") int page,
                           Principal principal,
                           Model model) {
        currentUser.requireAny(principal, "audit.view", "access.manage");
        PageRequest pageable = PageRequest.of(Math.max(0, page), 40);
        String trimmed = q.trim();
        String trimmedAction = action.trim();
        LocalDateTime fromAt = from != null ? from.atStartOfDay() : null;
        LocalDateTime toAt = to != null ? to.atTime(23, 59, 59) : null;
        Page<AuditLog> result = auditLogs.searchFiltered(trimmed, trimmedAction, fromAt, toAt, pageable);

        model.addAttribute("logs", result);
        model.addAttribute("q", trimmed);
        model.addAttribute("action", trimmedAction);
        model.addAttribute("from", from != null ? from.toString() : "");
        model.addAttribute("to", to != null ? to.toString() : "");
        return "admin/audit";
    }

    @GetMapping("/export")
    public void exportCsv(@RequestParam(value = "q", defaultValue = "") String q,
                          @RequestParam(value = "action", defaultValue = "") String action,
                          @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                          @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                          Principal principal, HttpServletResponse response) throws IOException {
        currentUser.requireAny(principal, "audit.view", "access.manage");
        response.setContentType("text/csv; charset=UTF-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Content-Disposition", "attachment; filename=\"mahametro-audit-log.csv\"");

        String trimmed = q.trim();
        String trimmedAction = action.trim();
        LocalDateTime fromAt = from != null ? from.atStartOfDay() : null;
        LocalDateTime toAt = to != null ? to.atTime(23, 59, 59) : null;
        PageRequest pageable = PageRequest.of(0, 2000);
        List<AuditLog> all = auditLogs.searchFiltered(trimmed, trimmedAction, fromAt, toAt, pageable).getContent();
        PrintWriter writer = response.getWriter();
        writer.write('\uFEFF'); // UTF-8 BOM for Excel
        writer.println("Timestamp,Actor,Action,Entity,EntityId,Detail");
        for (AuditLog log : all) {
            writer.printf("%s,%s,%s,%s,%s,%s%n",
                    csvSafe(String.valueOf(log.getAt())),
                    csvSafe(log.getActor()),
                    csvSafe(log.getAction()),
                    csvSafe(log.getEntity()),
                    csvSafe(log.getEntityId()),
                    csvSafe(log.getDetail()));
        }
        writer.flush();
    }

    private String csvSafe(String v) {
        if (v == null) return "\"\"";
        String clean = v.replace("\r", " ").replace("\n", " ");
        if (clean.startsWith("=") || clean.startsWith("+") || clean.startsWith("-") || clean.startsWith("@")) {
            clean = "'" + clean;
        }
        return "\"" + clean.replace("\"", "\"\"") + "\"";
    }
}
