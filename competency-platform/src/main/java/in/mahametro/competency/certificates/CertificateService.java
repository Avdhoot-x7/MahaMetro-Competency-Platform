package in.mahametro.competency.certificates;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues a "Certificate of Assessment" for a scored official test and lets anyone check it by its code.
 *
 * Rules:
 * - Only official tests (not practice) that are fully SCORED get a certificate.
 * - The code is random (SecureRandom), 12 characters, with look-alike letters (0/O, 1/I/L) left out.
 * - One certificate per attempt; asking again returns the same code.
 * - If the attempt is later voided or flagged, or the certificate is revoked, /verify says it is NOT valid.
 */
@Service
public class CertificateService {

    /** What the public verify page shows. Only facts printed on the certificate itself are shown. */
    public record Verification(boolean found, boolean valid, String reason, String code, String name, String empId,
                               String testTitle, String level, String percent, LocalDateTime takenAt, LocalDateTime issuedAt) {
        static Verification notFound() {
            return new Verification(false, false, "No certificate has this code.", null, null, null, null, null, null, null, null);
        }
    }

    static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final CertificateRepository certificates;
    private final AttemptRepository attempts;
    private final AssessmentTestRepository tests;
    private final EmployeeRepository employees;
    private final AuditService audit;
    private final SecureRandom random = new SecureRandom();

    public CertificateService(CertificateRepository certificates, AttemptRepository attempts,
                              AssessmentTestRepository tests, EmployeeRepository employees, AuditService audit) {
        this.certificates = certificates;
        this.attempts = attempts;
        this.tests = tests;
        this.employees = employees;
        this.audit = audit;
    }

    /** True when this attempt may carry a certificate. */
    public boolean isEligible(Attempt attempt, AssessmentTest test) {
        return attempt != null && test != null && !test.isPractice()
                && Attempt.STATUS_SCORED.equalsIgnoreCase(attempt.getStatus())
                && attempt.getPercent() != null;
    }

    /** Returns the attempt's certificate, creating it the first time. Throws if the attempt is not eligible. */
    @Transactional
    public Certificate issueOrGet(Long attemptId, String actor) {
        Attempt attempt = attempts.findById(attemptId)
                .orElseThrow(() -> new IllegalArgumentException("Attempt not found: " + attemptId));
        AssessmentTest test = tests.findById(attempt.getTestId()).orElse(null);
        if (!isEligible(attempt, test)) {
            throw new IllegalStateException("A certificate is only issued for a fully scored official test.");
        }
        Optional<Certificate> existing = certificates.findByAttemptId(attemptId);
        if (existing.isPresent()) return existing.get();
        String code;
        do {
            code = newCode();
        } while (certificates.existsById(code));
        Certificate cert = certificates.save(new Certificate(code, attemptId, attempt.getEmployeeId(), LocalDateTime.now()));
        audit.record(actor, "certificate_issued", "attempt", attemptId, "code " + code);
        return cert;
    }

    /** Looks up a code typed by anyone. Case and dashes do not matter. */
    @Transactional(readOnly = true)
    public Verification verify(String rawCode) {
        String code = normalise(rawCode);
        if (code == null) return Verification.notFound();
        Certificate cert = certificates.findById(code).orElse(null);
        if (cert == null) return Verification.notFound();
        Attempt attempt = attempts.findById(cert.getAttemptId()).orElse(null);
        AssessmentTest test = attempt == null ? null : tests.findById(attempt.getTestId()).orElse(null);
        Employee emp = employees.findById(cert.getEmployeeId()).orElse(null);
        boolean valid = !cert.isRevoked() && isEligible(attempt, test);
        String reason = valid ? "This certificate is genuine and valid."
                : cert.isRevoked() ? "This certificate has been withdrawn."
                : "The result behind this certificate was cancelled after review.";
        return new Verification(true, valid, reason, display(code),
                emp != null ? emp.getNameEn() : "", emp != null ? emp.getEmpId() : "",
                test != null ? test.getTitleEn() : "", test != null ? test.getKind() : "",
                attempt != null && attempt.getPercent() != null ? attempt.getPercent().setScale(1, RoundingMode.HALF_UP) + "%" : "",
                attempt != null ? attempt.getSubmittedAt() : null, cert.getIssuedAt());
    }

    /** Draws a one-page A4 landscape certificate. verifyUrl is printed so anyone can check it. */
    public byte[] renderPdf(Certificate cert, String verifyUrl) throws IOException {
        Verification v = verify(cert.getCode());
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDRectangle a4 = new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth());
            PDPage page = new PDPage(a4);
            doc.addPage(page);
            PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            float w = a4.getWidth();
            float h = a4.getHeight();
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setStrokingColor(0.15f, 0.30f, 0.55f);
                cs.setLineWidth(3f);
                cs.addRect(24, 24, w - 48, h - 48);
                cs.stroke();
                cs.setLineWidth(0.8f);
                cs.addRect(32, 32, w - 64, h - 64);
                cs.stroke();

                centre(cs, bold, 14, w, h - 80, "MAHARASHTRA METRO RAIL CORPORATION LIMITED");
                centre(cs, bold, 30, w, h - 135, "Certificate of Assessment");
                centre(cs, regular, 13, w, h - 180, "This is to certify that");
                centre(cs, bold, 24, w, h - 220, v.name());
                centre(cs, regular, 12, w, h - 242, "Employee ID " + v.empId());
                centre(cs, regular, 13, w, h - 280, "has completed the proctored official assessment");
                centre(cs, bold, 16, w, h - 306, v.testTitle() + (v.level() == null || v.level().isBlank() ? "" : "  (" + v.level() + ")"));
                centre(cs, regular, 13, w, h - 336, "with a score of " + v.percent()
                        + (v.takenAt() != null ? " on " + DATE.format(v.takenAt()) : "") + ".");

                cs.setStrokingColor(0.7f, 0.7f, 0.7f);
                cs.moveTo(80, 120);
                cs.lineTo(w - 80, 120);
                cs.stroke();
                text(cs, bold, 11, 80, 100, "Verification code: " + v.code());
                text(cs, regular, 10, 80, 84, "Check this certificate at: " + verifyUrl);
                text(cs, regular, 10, 80, 68, "Issued " + DATE.format(cert.getIssuedAt())
                        + ". This certificate is valid only if the page above says so.");
            }
            doc.getDocumentInformation().setTitle("Certificate of Assessment " + v.code());
            doc.save(out);
            return out.toByteArray();
        }
    }

    String newCode() {
        StringBuilder sb = new StringBuilder(12);
        for (int i = 0; i < 12; i++) sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return sb.toString();
    }

    /** Stored codes have no dashes; printed ones are grouped as XXXX-XXXX-XXXX. */
    static String display(String code) {
        return code.length() == 12 ? code.substring(0, 4) + "-" + code.substring(4, 8) + "-" + code.substring(8) : code;
    }

    static String normalise(String raw) {
        if (raw == null) return null;
        String c = raw.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        return c.length() == 12 ? c : null;
    }

    private static void centre(PDPageContentStream cs, PDType1Font font, float size, float pageWidth, float y, String s) throws IOException {
        String safe = winAnsi(s);
        float tw = font.getStringWidth(safe) / 1000 * size;
        text(cs, font, size, (pageWidth - tw) / 2, y, safe);
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(winAnsi(s));
        cs.endText();
    }

    /** The built-in PDF fonts only cover Latin letters; anything else is replaced so the PDF never fails to draw. */
    static String winAnsi(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toCharArray()) {
            sb.append(ch >= 32 && ch < 127 || ch >= 160 && ch <= 255 ? ch : '?');
        }
        return new String(sb.toString().getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.ISO_8859_1);
    }
}
