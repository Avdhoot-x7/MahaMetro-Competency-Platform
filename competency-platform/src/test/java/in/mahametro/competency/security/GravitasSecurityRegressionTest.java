package in.mahametro.competency.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.AccessRequest;
import in.mahametro.competency.access.AccessRequestRepository;
import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.proctoring.ProctorEvent;
import in.mahametro.competency.proctoring.ProctorEventRepository;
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
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GravitasSecurityRegressionTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired AccessRequestRepository accessRequests;
    @Autowired MediaRepository mediaRepository;
    @Autowired ProctorEventRepository proctorEventRepository;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired AssessmentTestRepository tests;
    @Autowired AttemptRepository attempts;
    @Autowired AttemptItemRepository attemptItems;
    @Autowired SectionLockService sectionLocks;
    @Autowired PasswordEncoder passwordEncoder;

    @Value("${app.media-dir:./data/media}")
    String mediaDir;

    private Employee createUser(String prefix, String roleCode, String dept, boolean assessee) {
        String empId = prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Employee e = new Employee(empId, empId + " User");
        e.setDepartment(dept);
        e.setRoleFamilyCode("SC");
        e.setGradeCode("G1");
        e.setAssessee(assessee);
        e.setAccountCategory("superadmin".equals(roleCode)
                ? Employee.CAT_SYSTEM_ADMIN
                : (assessee ? Employee.CAT_OPERATIONAL_STAFF : Employee.CAT_GOVERNANCE_STAFF));
        e = employees.save(e);
        if (roleCode != null && !roleCode.isBlank()) {
            employeeRoles.save(new EmployeeRole(e.getId(), roleCode, "ALL", "", "test"));
        }
        return e;
    }

    @Test
    void nonAdminCannotApproveRoleRequestOrModifyPrivilegedAccounts() throws Exception {
        Employee cell = createUser("GRV-CELL", "cell", "HR", false);
        Employee staff = createUser("GRV-STF", "employee", "Operations", true);

        AccessRequest roleReq = new AccessRequest(
                AccessRequest.TYPE_ROLE_REQUEST, staff.getEmpId(), staff.getNameEn(), "Need cell access");
        roleReq.setRequestedRole("cell");
        roleReq = accessRequests.save(roleReq);

        mockMvc.perform(post("/admin/requests/" + roleReq.getId() + "/accept")
                        .with(user(cell.getEmpId())).with(csrf()))
                .andExpect(status().isForbidden());
        assertEquals(AccessRequest.STATUS_PENDING,
                accessRequests.findById(roleReq.getId()).orElseThrow().getStatus());

        mockMvc.perform(post("/admin/employees/create")
                        .with(user(cell.getEmpId())).with(csrf())
                        .param("empId", "ROGUE-ADM-1")
                        .param("nameEn", "Rogue Admin")
                        .param("accountCategory", Employee.CAT_SYSTEM_ADMIN)
                        .param("initialRole", "superadmin"))
                .andExpect(status().isForbidden());
    }

    @Test
    void mediaIdorBlocksProctorSnapshotAndDraftQuestionAssetFromUnauthorizedCandidate() throws Exception {
        Employee cand1 = createUser("MED-C1", "employee", "Operations", true);
        Employee cand2 = createUser("MED-C2", "employee", "Operations", true);
        Employee prog = createUser("MED-PR", "programmer", "IT", false);

        Path dir = Path.of(mediaDir).toAbsolutePath().normalize();
        Files.createDirectories(dir);

        String snapName = "snap-" + UUID.randomUUID() + ".png";
        Files.write(dir.resolve(snapName), new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        Media snapMedia = mediaRepository.save(new Media("image", "snap.png", snapName, "image/png", 8L, cand1.getEmpId()));

        AssessmentTest t = tests.save(new AssessmentTest("MED-T-" + System.nanoTime(), "Snap Test", "T0", 30));
        Attempt a = attempts.save(new Attempt(t.getId(), cand1.getId(), "T0", 1L, LocalDateTime.now().plusMinutes(30)));
        proctorEventRepository.save(new ProctorEvent(a.getId(), ProctorEvent.KIND_SNAPSHOT, "webcam", snapMedia.getId()));

        // Cand2 cannot view Cand1's webcam snapshot
        mockMvc.perform(get("/media/" + snapMedia.getId()).with(user(cand2.getEmpId())))
                .andExpect(status().isForbidden());

        // Draft question image is hidden from regular candidates
        String qImgName = "draftq-" + UUID.randomUUID() + ".png";
        Files.write(dir.resolve(qImgName), new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        Media qMedia = mediaRepository.save(new Media("image", "q.png", qImgName, "image/png", 8L, prog.getEmpId()));

        Question draftQ = new Question("DRF-M-" + System.nanoTime(), "C01", "Draft image q?", prog.getEmpId());
        draftQ.setStatus(Question.DRAFT);
        draftQ.setTopicNo("safety_fire");
        draftQ.setMediaRef("/media/" + qMedia.getId());
        questions.save(draftQ);

        mockMvc.perform(get("/media/" + qMedia.getId()).with(user(cand1.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/media/" + qMedia.getId()).with(user(prog.getEmpId())))
                .andExpect(status().isOk());

        Files.deleteIfExists(dir.resolve(snapName));
        Files.deleteIfExists(dir.resolve(qImgName));
    }

    @Test
    void practiceBlocksNonAssesseeAndUnissuedDraftOrExamQuestionsOnSubmit() throws Exception {
        Employee cell = createUser("PRC-CELL", "cell", "HR", false);
        Employee cand = createUser("PRC-CND", "employee", "Operations", true);

        mockMvc.perform(get("/practice").with(user(cell.getEmpId())))
                .andExpect(status().isForbidden());

        Question draftQ = new Question("PRC-DRF-" + System.nanoTime(), "C01", "Secret draft item?", "ADMIN");
        draftQ.setStatus(Question.DRAFT);
        draftQ.setTopicNo("safety_fire");
        draftQ = questions.save(draftQ);
        options.save(new QuestionOption(draftQ.getId(), 1, "Secret answer", true));

        mockMvc.perform(post("/practice/submit")
                        .with(user(cand.getEmpId())).with(csrf())
                        .param("topicNo", "safety_fire")
                        .param("questionIds", draftQ.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    String html = result.getResponse().getContentAsString();
                    assertEquals(-1, html.indexOf("Secret draft item?"));
                });
    }

    @Test
    void deliveryEnforcesShowFeedbackFalseAndManualScoringBlocksSelfAndReadOnlyRoles() throws Exception {
        Employee cand1 = createUser("DEL-C1", "employee", "Operations", true);
        Employee cand2 = createUser("DEL-C2", "employee", "Operations", true);
        Employee sup = createUser("DEL-SUP", "supervisor", "Operations", true);
        Employee mgmt = createUser("DEL-MGT", "management", "Corporate", false);
        cand1.setReportingOfficer(sup.getEmpId());
        employees.save(cand1);

        AssessmentTest t = new AssessmentTest("DEL-FB-" + System.nanoTime(), "No Feedback Test", "T0", 30);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        t.setShowFeedback(false);
        t = tests.save(t);

        Attempt scored = new Attempt(t.getId(), cand1.getId(), "T0", 1L, LocalDateTime.now().plusMinutes(30));
        scored.setStatus(Attempt.STATUS_SCORED);
        scored.setScore(BigDecimal.ONE);
        scored.setMaxScore(BigDecimal.ONE);
        scored = attempts.save(scored);

        mockMvc.perform(get("/profile").with(user(cand1.getEmpId())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/delivery/attempts/" + scored.getId() + "/review").with(user(cand1.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/delivery/attempts/" + scored.getId() + "/summary").with(user(cand2.getEmpId())))
                .andExpect(status().isForbidden());

        // Supervisor cannot self-rate, management (org.view only, no team.rate) cannot rate
        mockMvc.perform(get("/team/rate/" + sup.getId()).with(user(sup.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/team/rate/" + cand1.getId()).with(user(mgmt.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/team/rate/" + cand1.getId()).with(user(sup.getEmpId())))
                .andExpect(status().isOk());
    }

    @Test
    void singleRowReviewUsesSingleIdAndProgrammerPeerLockAndNonNumericPathsDoNotFail500() throws Exception {
        Employee sme = createUser("REV-SME", "subject_expert", "HR", false);
        Employee prog1 = createUser("LCK-P1", "programmer", "IT", false);
        Employee prog2 = createUser("LCK-P2", "programmer", "IT", false);

        Question q1 = new Question("SNG-1-" + System.nanoTime(), "C01", "First item?", prog1.getEmpId());
        q1.setTopicNo("train_ops");
        q1.setStatus(Question.SUBMITTED);
        q1 = questions.save(q1);

        Question q2 = new Question("SNG-2-" + System.nanoTime(), "C01", "Second item?", prog1.getEmpId());
        q2.setTopicNo("train_ops");
        q2.setStatus(Question.SUBMITTED);
        q2 = questions.save(q2);

        sectionLocks.claimSection(SectionLock.ROLE_APPROVER, "train_ops", sme, "Review lock");

        // Even if multiple questionIds are posted, singleId action approves ONLY q1
        mockMvc.perform(post("/questions/review/action")
                        .with(user(sme.getEmpId())).with(csrf())
                        .param("sectionKey", "train_ops")
                        .param("action", "APPROVE_SINGLE")
                        .param("singleId", q1.getId().toString())
                        .param("questionIds", q1.getId().toString(), q2.getId().toString()))
                .andExpect(status().is3xxRedirection());

        assertEquals(Question.APPROVED, questions.findById(q1.getId()).orElseThrow().getStatus());
        assertEquals(Question.SUBMITTED, questions.findById(q2.getId()).orElseThrow().getStatus());

        // Peer programmer cannot run batch actions on section locked by prog1
        sectionLocks.claimSection(SectionLock.ROLE_PROGRAMMER, "train_ops", prog1, "Authoring lock");
        Question d1 = new Question("DRF-LCK-" + System.nanoTime(), "C01", "Locked draft?", prog1.getEmpId());
        d1.setTopicNo("train_ops");
        d1.setStatus(Question.DRAFT);
        d1 = questions.save(d1);

        mockMvc.perform(post("/questions/batch-action")
                        .with(user(prog2.getEmpId())).with(csrf())
                        .param("sectionKey", "train_ops")
                        .param("action", "SUBMIT_SELECTED")
                        .param("questionIds", d1.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/questions/section/train_ops?status=ALL"));
        assertEquals(Question.DRAFT, questions.findById(d1.getId()).orElseThrow().getStatus());

        // Non-numeric path variables must resolve cleanly as 4xx (not 500)
        int resultsStatus = mockMvc.perform(get("/results/abc").with(user(sme.getEmpId())))
                .andReturn().getResponse().getStatus();
        int qStatus = mockMvc.perform(get("/questions/abc").with(user(sme.getEmpId())))
                .andReturn().getResponse().getStatus();
        assertNotEquals(500, resultsStatus);
        assertNotEquals(500, qStatus);
    }

    @Test
    void qaFixesCoverSignalMediaProctorFormattingSearchOrgCountAndPostDenyLogin() throws Exception {
        Employee cand = createUser("QA-CAND", "employee", "Operations", true);
        cand.setPasswordHash(passwordEncoder.encode("Pass@2027!"));
        employees.save(cand);

        Employee admin = createUser("QA-ADM", "superadmin", "IT", false);
        admin.setAccountCategory(Employee.CAT_SYSTEM_ADMIN);
        admin.setPasswordHash(passwordEncoder.encode("Admin@2027!"));
        employees.save(admin);

        Employee proc = createUser("QA-PROC", "proctor", "Operations", false);
        Employee mgt = createUser("QA-MGT", "management", "Corporate", false);
        Employee cell = createUser("QA-CELL", "cell", "HR", false);

        // #1: D08-0003 & D08-0005 media assets serve 200 and render in practice player
        mockMvc.perform(get("/images/signal-at-danger.svg").with(user(cand.getEmpId())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/videos/signal-aspect-clip.mp4").with(user(cand.getEmpId())))
                .andExpect(status().isOk());
        String pracHtml = mockMvc.perform(get("/practice/start")
                        .with(user(cand.getEmpId()))
                        .param("topic", "signaling_telecom"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(true, pracHtml.contains("/images/signal-at-danger.svg"));
        assertEquals(true, pracHtml.contains("/videos/signal-aspect-clip.mp4"));

        // #2: /proctor/flags shows singular "1 switch" and "Not Scored" rather than "(null%)"
        AssessmentTest t = new AssessmentTest("QA-PRC-" + System.nanoTime(), "Proctor UI Test", "T0", 30);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        t = tests.save(t);
        Attempt att = new Attempt(t.getId(), cand.getId(), "T0", 1L, LocalDateTime.now().plusMinutes(30));
        att.setStatus(Attempt.STATUS_FLAGGED);
        att.setTabSwitches(1);
        att.setFlagReason("Single switch test");
        att.setMaxScore(BigDecimal.ZERO);
        att.setScore(BigDecimal.ZERO);
        att.setPercent(null);
        att.setSubmittedAt(LocalDateTime.now());
        attempts.save(att);

        String flagsHtml = mockMvc.perform(get("/proctor/flags").with(user(proc.getEmpId())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(false, flagsHtml.contains("(null%)"));
        assertEquals(true, flagsHtml.contains("1 switch"));
        assertEquals(false, flagsHtml.contains("1 switches"));
        assertEquals(true, flagsHtml.contains("Not Scored"));

        // #5: /dashboards/org displays dynamic workforce count, not hardcoded 25,000
        String orgHtml = mockMvc.perform(get("/dashboards/org").with(user(mgt.getEmpId())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(false, orgHtml.contains("25,000 Staff"));
        assertEquals(true, orgHtml.contains("navToggleBtn"));

        // #8: /questions supports keyword text search (?q=D08-0003)
        String qBankHtml = mockMvc.perform(get("/questions")
                        .with(user(cell.getEmpId()))
                        .param("q", "D08-0003"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(true, qBankHtml.contains("D08-0003"));

        // #9: Hitting /admin/employees unauthenticated then logging in as candidate lands on / instead of 403 SavedRequest
        MvcResult unauthRes = mockMvc.perform(get("/admin/employees"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        MockHttpSession session = (MockHttpSession) unauthRes.getRequest().getSession(false);
        mockMvc.perform(post("/login")
                        .session(session)
                        .with(csrf())
                        .param("username", cand.getEmpId())
                        .param("password", "Pass@2027!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));

        // While ADMIN hitting /admin/employees unauthenticated still lands cleanly on /admin/employees
        MvcResult adminUnauth = mockMvc.perform(get("/admin/employees"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        MockHttpSession adminSession = (MockHttpSession) adminUnauth.getRequest().getSession(false);
        MvcResult adminLogin = mockMvc.perform(post("/login")
                        .session(adminSession)
                        .with(csrf())
                        .param("username", admin.getEmpId())
                        .param("password", "Admin@2027!"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertEquals(true, String.valueOf(adminLogin.getResponse().getRedirectedUrl()).contains("/admin/employees"));
    }
}
