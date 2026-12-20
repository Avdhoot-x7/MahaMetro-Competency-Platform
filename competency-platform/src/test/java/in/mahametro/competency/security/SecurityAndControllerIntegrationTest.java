package in.mahametro.competency.security;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.AccessRequest;
import in.mahametro.competency.access.AccessRequestRepository;
import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.delivery.DeliveryService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.LlmProviderService;
import in.mahametro.competency.questions.Media;
import in.mahametro.competency.questions.MediaRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.questions.SectionLock;
import in.mahametro.competency.questions.SectionLockService;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SecurityAndControllerIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired AssessmentTestRepository tests;
    @Autowired DeliveryService deliveryService;
    @Autowired AttemptRepository attempts;
    @Autowired AccessRequestRepository accessRequests;
    @Autowired LlmProviderService llmProviderService;
    @Autowired MediaRepository mediaRepository;
    @Autowired SectionLockService sectionLocks;

    @Value("${app.media-dir:./data/media}")
    String mediaDir;

    private Employee createUser(String prefix, String roleCode, String scopeType, String scopeValue, String dept) {
        String empId = prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Employee e = new Employee(empId, empId + " Name");
        e.setDepartment(dept);
        e.setRoleFamilyCode("SC");
        e.setGradeCode("G1");
        if ("superadmin".equals(roleCode)) {
            e.setAccountCategory(Employee.CAT_SYSTEM_ADMIN);
            e.setAssessee(false);
        } else if (!"employee".equals(roleCode) && !"supervisor".equals(roleCode) && !"hod".equals(roleCode)) {
            e.setAccountCategory(Employee.CAT_GOVERNANCE_STAFF);
            e.setAssessee(false);
        }
        e = employees.save(e);
        if (roleCode != null && !roleCode.isBlank()) {
            employeeRoles.save(new EmployeeRole(e.getId(), roleCode, scopeType, scopeValue, "test"));
        }
        return e;
    }

    @Test
    void unauthenticatedRequestsRedirectAndSecurityHeadersArePresent() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/admin/employees"))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/questions"))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(header().exists("Content-Security-Policy"))
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"));

        mockMvc.perform(get("/favicon.ico"))
                .andExpect(status().isNoContent());

        Employee emp = createUser("NOTFND", "employee", "ALL", "", "Operations");
        mockMvc.perform(get("/nonexistent-page-xyz").with(user(emp.getEmpId())))
                .andExpect(status().isNotFound());
    }

    @Test
    void csrfIsEnforcedOnStateChangingEndpoints() throws Exception {
        Employee emp = createUser("CSRF", "employee", "ALL", "", "Operations");
        mockMvc.perform(post("/profile/update")
                        .with(user(emp.getEmpId()))
                        .param("mobile", "9999999999"))
                .andExpect(status().isForbidden());
    }

    @Test
    void rbacMatrixBlocksUnauthorizedRolesAcrossModules() throws Exception {
        Employee candidate = createUser("CAND", "employee", "ALL", "", "Operations");
        Employee proctor = createUser("PROC", "proctor", "ALL", "", "HR");
        Employee sup = createUser("SUP", "supervisor", "ALL", "", "Operations");

        // Candidate denied admin/proctor/question/management/team endpoints, and /results redirects safely to /me
        for (String path : List.of("/admin/employees", "/admin/requests", "/admin/tests",
                "/admin/audit", "/admin/framework", "/proctor/flags",
                "/questions/studio", "/questions/review", "/scoring/manual",
                "/dashboards/department", "/dashboards/org", "/team")) {
            mockMvc.perform(get(path).with(user(candidate.getEmpId())))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/results").with(user(candidate.getEmpId())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/me"));

        // Proctor allowed /proctor/flags, denied admin & review
        mockMvc.perform(get("/proctor/flags").with(user(proctor.getEmpId())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/admin/tests").with(user(proctor.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/questions/review").with(user(proctor.getEmpId())))
                .andExpect(status().isForbidden());

        // Supervisor allowed /team, denied /admin/tests
        mockMvc.perform(get("/team").with(user(sup.getEmpId())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/admin/tests").with(user(sup.getEmpId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void scopedSmeAndProgrammerCannotTamperOutsideScopeOrEditApprovedItems() throws Exception {
        Employee programmer = createUser("PROG", "programmer", "ALL", "", "IT");
        Employee smeD07 = createUser("SME", "subject_expert", "COMPETENCY", "D07", "Safety");

        Question qC01 = new Question("SEC-C01-" + System.nanoTime(), "C01", "Approved C01 item", programmer.getEmpId());
        qC01.setTopicNo("safety_fire");
        qC01.setStatus(Question.APPROVED);
        qC01 = questions.save(qC01);
        QuestionOption o1 = options.save(new QuestionOption(qC01.getId(), 1, "Opt A", true));
        QuestionOption o2 = options.save(new QuestionOption(qC01.getId(), 2, "Opt B", false));

        // Programmer cannot open edit form or mutate an APPROVED question
        mockMvc.perform(get("/questions/" + qC01.getId() + "/edit").with(user(programmer.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/questions/" + qC01.getId() + "/edit")
                        .with(user(programmer.getEmpId())).with(csrf())
                        .param("stemEn", "Tampered stem")
                        .param("topicNo", "safety_fire")
                        .param("optId", String.valueOf(o1.getId()), String.valueOf(o2.getId()))
                        .param("optTextEn", "Opt A", "Opt B")
                        .param("correctOptIds", String.valueOf(o1.getId())))
                .andExpect(status().isForbidden());

        // SME scoped strictly to D07 cannot edit or retire C01 questions
        mockMvc.perform(get("/questions/" + qC01.getId() + "/edit").with(user(smeD07.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/questions/" + qC01.getId() + "/retire")
                        .with(user(smeD07.getEmpId())).with(csrf())
                        .param("note", "Out of scope retire"))
                .andExpect(status().isForbidden());

        assertEquals(Question.APPROVED, questions.findById(qC01.getId()).orElseThrow().getStatus());
    }

    @Test
    void idorProtectionsBlockCrossUserAttemptResultsPlansAndFlaggedReview() throws Exception {
        Employee owner = createUser("OWN", "employee", "ALL", "", "Operations");
        Employee intruder = createUser("INT", "employee", "ALL", "", "Operations");

        Question q = new Question("IDOR-Q-" + System.nanoTime(), "C01", "Test question", "ADMIN");
        q.setTopicNo("1");
        q.setStatus(Question.APPROVED);
        q = questions.save(q);
        options.save(new QuestionOption(q.getId(), 1, "Right", true));
        options.save(new QuestionOption(q.getId(), 2, "Wrong", false));

        AssessmentTest test = new AssessmentTest("IDOR-T-" + System.nanoTime(), "IDOR Test", AssessmentTest.KIND_T0, 30);
        test.setStatus(AssessmentTest.STATUS_PUBLISHED);
        test.setTargetType(AssessmentTest.TARGET_ALL);
        test.setShowFeedback(true);
        test.setItemsPerCompetency(5);
        test.setMaxItems(10);
        test = tests.save(test);

        Attempt attempt = deliveryService.startOrResumeAttempt(test.getId(), owner);

        // Intruder blocked from attempt player, summary, review, owner's results, and owner's profile
        mockMvc.perform(get("/delivery/attempts/" + attempt.getId()).with(user(intruder.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/delivery/attempts/" + attempt.getId() + "/summary").with(user(intruder.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/delivery/attempts/" + attempt.getId() + "/review").with(user(intruder.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/results/" + owner.getId()).with(user(intruder.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/profile/" + owner.getId()).with(user(intruder.getEmpId())))
                .andExpect(status().isForbidden());

        // Flagged attempt owner cannot bypass review lock even if showFeedback=true
        attempt.setStatus(Attempt.STATUS_FLAGGED);
        attempts.save(attempt);
        mockMvc.perform(get("/delivery/attempts/" + attempt.getId() + "/review").with(user(owner.getEmpId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void ssrfAndSharedKeyExfiltrationAreBlocked() throws Exception {
        Employee programmer = createUser("SSRF-P", "programmer", "ALL", "", "IT");
        llmProviderService.saveProviderConfig("SHARED_CELL", "claude",
                "claude-sonnet-4-20250514", "https://api.anthropic.com/v1/messages", "sk-ant-shared-secret-9999");

        // SSRF / metadata URL blocked on save & test
        assertThrows(IllegalArgumentException.class, () ->
                llmProviderService.saveProviderConfig(programmer.getEmpId(), "claude",
                        "claude-sonnet-4-20250514", "http://169.254.169.254/latest/meta-data", "sk-test"));
        assertThrows(IllegalArgumentException.class, () ->
                llmProviderService.saveProviderConfig(programmer.getEmpId(), "custom",
                        "llama3", "http://127.0.0.1:8080/actuator", "token"));
        assertThrows(IllegalArgumentException.class, () ->
                llmProviderService.saveProviderConfig(programmer.getEmpId(), "openai",
                        "gpt-4o", "https://attacker.example.com/v1/chat/completions", "token"));

        mockMvc.perform(post("/questions/api-keys/test")
                        .with(user(programmer.getEmpId())).with(csrf())
                        .param("provider", "claude")
                        .param("customEndpoint", "http://169.254.169.254/latest/meta-data"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"ok\":false")));

        llmProviderService.deleteConfig("SHARED_CELL", "claude");
    }

    @Test
    void mediaUploadBlocksSvgAndSpoofedPayloadsAndHardensDownloadHeaders() throws Exception {
        Employee prog = createUser("MED-P", "programmer", "ALL", "", "IT");

        MockMultipartFile svg = new MockMultipartFile(
                "file", "evil.svg", "image/svg+xml",
                "<svg onload=\"alert(1)\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/questions/media/upload")
                        .file(svg).with(user(prog.getEmpId())).with(csrf()))
                .andExpect(status().isBadRequest());

        MockMultipartFile fakePng = new MockMultipartFile(
                "file", "fake.png", "image/png",
                "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/questions/media/upload")
                        .file(fakePng).with(user(prog.getEmpId())).with(csrf()))
                .andExpect(status().isBadRequest());

        // Legacy stored SVG record is forcibly downgraded when served
        Path dir = Path.of(mediaDir).toAbsolutePath().normalize();
        Files.createDirectories(dir);
        String legacyName = "legacy-" + UUID.randomUUID() + ".svg";
        Files.writeString(dir.resolve(legacyName), "<svg></svg>");
        Media legacySvg = mediaRepository.save(new Media("image", "bad\"name.svg", legacyName, "image/svg+xml", 11L, prog.getEmpId()));

        mockMvc.perform(get("/media/" + legacySvg.getId()).with(user(prog.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Type", "application/octet-stream"))
                .andExpect(header().string("Content-Disposition", containsString("attachment;")));
        Files.deleteIfExists(dir.resolve(legacyName));
    }

    @Test
    void reviewSectionEscapesRawHtmlScriptAndOpenRedirectsAndGetAnalysisAreHardened() throws Exception {
        Employee prog = createUser("XSS-P", "programmer", "ALL", "", "IT");
        Employee cell = createUser("XSS-C", "cell", "ALL", "", "HR");

        Question xssQ = new Question("XSS-Q-" + System.nanoTime(), "C01",
                "Fault <script>alert('xss')</script> on train panel?", prog.getEmpId());
        xssQ.setTopicNo("safety_fire");
        xssQ.setStatus(Question.SUBMITTED);
        xssQ = questions.save(xssQ);

        sectionLocks.claimSection(SectionLock.ROLE_APPROVER, "safety_fire", cell, "Review test");

        // Stored XSS script tag must be escaped in review_section.html
        mockMvc.perform(get("/questions/review/section/safety_fire")
                        .with(user(cell.getEmpId()))
                        .param("tab", "non_approved")
                        .param("subStatus", "SUBMITTED"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;script&gt;alert")))
                .andExpect(content().string(not(containsString("<script>alert('xss')</script>"))));

        // Backslash open redirect rejected cleanly
        mockMvc.perform(post("/questions/" + xssQ.getId() + "/approve")
                        .with(user(cell.getEmpId())).with(csrf())
                        .param("note", "OK")
                        .param("returnTo", "/\\evil.example.com"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/questions/pending"));

        // GET /questions/analysis does not mutate status or statsN
        Question approved = new Question("ANA-Q-" + System.nanoTime(), "C01", "Safe stem?", prog.getEmpId());
        approved.setTopicNo("safety_fire");
        approved.setStatus(Question.APPROVED);
        approved = questions.save(approved);

        mockMvc.perform(get("/questions/analysis").with(user(cell.getEmpId())))
                .andExpect(status().isOk());
        assertEquals(Question.APPROVED, questions.findById(approved.getId()).orElseThrow().getStatus());
        assertEquals(0, questions.findById(approved.getId()).orElseThrow().getStatsN());
    }

    @Test
    void accessRequestBlocksExistingUserOverwriteAndPrivilegeEscalation() throws Exception {
        Employee existing = createUser("EX-USR", "employee", "ALL", "", "Operations");
        Employee admin = createUser("REQ-ADM", "superadmin", "ALL", "", "IT");

        AccessRequest spoofReq = accessRequests.save(
                new AccessRequest(AccessRequest.TYPE_NEW_ACCOUNT, existing.getEmpId(), "Attacker Takeover", "Urgent reset"));
        mockMvc.perform(post("/admin/requests/" + spoofReq.getId() + "/accept")
                        .with(user(admin.getEmpId())).with(csrf())
                        .param("tempPassword", "Hacked@123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/requests"));

        // Existing user was NOT overwritten and request remains PENDING
        Employee intact = employees.findByEmpId(existing.getEmpId()).orElseThrow();
        assertTrue(intact.getNameEn().startsWith(existing.getEmpId()));
        assertEquals(AccessRequest.STATUS_PENDING, accessRequests.findById(spoofReq.getId()).orElseThrow().getStatus());

        // Self-service /requests/submit rejects system_admin role escalation & invalid types
        long before = accessRequests.count();
        mockMvc.perform(post("/requests/submit")
                        .with(user(existing.getEmpId())).with(csrf())
                        .param("requestType", "ROLE_REQUEST")
                        .param("requestedRole", "system_admin")
                        .param("reason", "Escalation test"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/profile"));
        assertEquals(before, accessRequests.count());
    }
}
