package in.mahametro.competency.certificates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.core.AuditChainVerifier;
import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Phase 7: tamper-evident audit trail and verifiable certificates. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ApprovalPackTest {

    @Autowired MockMvc mockMvc;
    @Autowired AuditService audit;
    @Autowired AuditChainVerifier verifier;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository roles;
    @Autowired AssessmentTestRepository tests;
    @Autowired AttemptRepository attempts;
    @Autowired CertificateService certificates;
    @Autowired jakarta.persistence.EntityManager em;

    // ---- audit chain ----

    @Test
    void untouchedAuditTrailIsReportedIntact() {
        audit.record("APK-ACTOR", "apk_one", "thing", 1L, "first");
        audit.record("APK-ACTOR", "apk_two", "thing", 2L, "second");
        AuditChainVerifier.Result r = verifier.verify();
        assertTrue(r.intact(), r.message());
        assertTrue(r.checked() >= 2);
    }

    @Test
    void editingAnAuditLineInTheDatabaseIsDetected() {
        audit.record("APK-ACTOR", "apk_edit", "thing", 1L, "original detail");
        audit.record("APK-ACTOR", "apk_after", "thing", 2L, "after");
        Long id = jdbc.queryForObject("SELECT MAX(id) FROM audit_log WHERE action = 'apk_edit'", Long.class);
        jdbc.update("UPDATE audit_log SET detail = 'quietly changed' WHERE id = ?", id);
        em.flush();
        em.clear(); // a real check runs in its own transaction and reads straight from the database
        AuditChainVerifier.Result r = verifier.verify();
        assertFalse(r.intact());
        assertEquals(id, r.brokenAtId());
    }

    @Test
    void deletingAnAuditLineIsDetected() {
        audit.record("APK-ACTOR", "apk_del1", "thing", 1L, "a");
        audit.record("APK-ACTOR", "apk_del2", "thing", 2L, "b");
        audit.record("APK-ACTOR", "apk_del3", "thing", 3L, "c");
        jdbc.update("DELETE FROM audit_log WHERE action = 'apk_del2'");
        assertFalse(verifier.verify().intact());
    }

    @Test
    void deletingTheNewestAuditLineIsDetected() {
        audit.record("APK-ACTOR", "apk_last", "thing", 1L, "newest");
        jdbc.update("DELETE FROM audit_log WHERE action = 'apk_last'");
        assertFalse(verifier.verify().intact());
    }

    @Test
    void auditorsCanRunTheCheckButCandidatesCannot() throws Exception {
        Employee auditor = employees.save(new Employee("APK-AUD-" + System.nanoTime(), "Auditor"));
        auditor.setAssessee(false);
        auditor = employees.save(auditor);
        roles.save(new EmployeeRole(auditor.getId(), "cell", "ALL", "", "test"));
        Employee plain = employees.save(new Employee("APK-PLN-" + System.nanoTime(), "Plain"));
        mockMvc.perform(get("/admin/audit/verify").with(user(auditor.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Intact.")));
        mockMvc.perform(get("/admin/audit/verify").with(user(plain.getEmpId())))
                .andExpect(status().isForbidden());
    }

    // ---- certificates ----

    private Attempt scoredAttempt(Employee e, boolean practice, String status) {
        AssessmentTest t = new AssessmentTest("APK-T-" + System.nanoTime(), "Signalling Level 1", practice ? AssessmentTest.KIND_PRACTICE : "T1", 30);
        t = tests.save(t);
        Attempt a = new Attempt(t.getId(), e.getId(), t.getKind(), 1L, LocalDateTime.now().plusMinutes(30));
        a.setStatus(status);
        a.setPercent(new BigDecimal("82.50"));
        a.setSubmittedAt(LocalDateTime.now());
        return attempts.save(a);
    }

    @Test
    void scoredOfficialAttemptGetsOneCertificateThatVerifiesPublicly() throws Exception {
        Employee e = employees.save(new Employee("APK-C-" + System.nanoTime(), "Certified Person"));
        Attempt a = scoredAttempt(e, false, Attempt.STATUS_SCORED);

        Certificate c1 = certificates.issueOrGet(a.getId(), e.getEmpId());
        Certificate c2 = certificates.issueOrGet(a.getId(), e.getEmpId());
        assertEquals(c1.getCode(), c2.getCode());
        assertEquals(12, c1.getCode().length());
        for (char ch : c1.getCode().toCharArray()) assertTrue(CertificateService.ALPHABET.indexOf(ch) >= 0);

        String shown = CertificateService.display(c1.getCode());
        CertificateService.Verification v = certificates.verify(shown.toLowerCase());
        assertTrue(v.found() && v.valid());
        assertEquals("82.5%", v.percent());

        // Public page works without logging in.
        mockMvc.perform(get("/verify/" + shown))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Certified Person")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Valid.")));
        mockMvc.perform(get("/verify").param("code", "AAAA-BBBB-CCCC"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Not found.")));
    }

    @Test
    void candidateDownloadsAPdfButNobodyElseWithoutExamRights() throws Exception {
        Employee e = employees.save(new Employee("APK-D-" + System.nanoTime(), "Downloader"));
        Employee other = employees.save(new Employee("APK-O-" + System.nanoTime(), "Other"));
        Attempt a = scoredAttempt(e, false, Attempt.STATUS_SCORED);

        byte[] pdf = mockMvc.perform(get("/delivery/attempts/" + a.getId() + "/certificate").with(user(e.getEmpId())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertEquals("%PDF", new String(pdf, 0, 4));
        mockMvc.perform(get("/delivery/attempts/" + a.getId() + "/certificate").with(user(other.getEmpId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void practiceOrUnscoredAttemptsGetNoCertificate() {
        Employee e = employees.save(new Employee("APK-P-" + System.nanoTime(), "Practiser"));
        Attempt practice = scoredAttempt(e, true, Attempt.STATUS_SCORED);
        Attempt flagged = scoredAttempt(e, false, Attempt.STATUS_FLAGGED);
        assertThrows(IllegalStateException.class, () -> certificates.issueOrGet(practice.getId(), e.getEmpId()));
        assertThrows(IllegalStateException.class, () -> certificates.issueOrGet(flagged.getId(), e.getEmpId()));
    }

    @Test
    void certificateStopsVerifyingWhenTheResultIsVoided() {
        Employee e = employees.save(new Employee("APK-V-" + System.nanoTime(), "Voided"));
        Attempt a = scoredAttempt(e, false, Attempt.STATUS_SCORED);
        Certificate c = certificates.issueOrGet(a.getId(), e.getEmpId());
        a.setStatus(Attempt.STATUS_VOID);
        attempts.saveAndFlush(a);
        CertificateService.Verification v = certificates.verify(c.getCode());
        assertTrue(v.found());
        assertFalse(v.valid());
        assertNotNull(v.reason());
    }

    @Test
    void nonLatinNamesDoNotBreakThePdf() {
        assertEquals("A?B", CertificateService.winAnsi("A\u0930B"));
        assertEquals("Ram", CertificateService.winAnsi("Ram"));
    }
}
