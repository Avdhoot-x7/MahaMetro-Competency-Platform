package in.mahametro.competency.e2e;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class EndToEndWebFlowsTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired AssessmentTestRepository tests;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired AttemptRepository attempts;

    private Employee createUser(String prefix, String roleCode, String dept, boolean assessee) {
        String empId = prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Employee e = new Employee(empId, empId + " Staff");
        e.setDepartment(dept);
        e.setRoleFamilyCode("SC");
        e.setGradeCode("G1");
        e.setSector("Orange Line");
        e.setAssessee(assessee);
        e.setAccountCategory(assessee ? Employee.CAT_OPERATIONAL_STAFF : Employee.CAT_GOVERNANCE_STAFF);
        e = employees.save(e);
        employeeRoles.save(new EmployeeRole(e.getId(), roleCode, "ALL", "", "test"));
        return e;
    }

    @Test
    void employeeAndTestEditPreserveSectorAndScheduleWindows() throws Exception {
        Employee cell = createUser("E2E-C", "superadmin", "HR", false); // staff records are no longer the Cell's job
        Employee staff = createUser("E2E-S", "employee", "Operations", true);

        // Update employee preserving/setting sector (previously wiped because employee.html omitted sector)
        mockMvc.perform(get("/admin/employees/" + staff.getId()).with(user(cell.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"sector\"")));

        mockMvc.perform(post("/admin/employees/" + staff.getId() + "/update")
                        .with(user(cell.getEmpId())).with(csrf())
                        .param("nameEn", staff.getNameEn())
                        .param("department", "Operations")
                        .param("sector", "Aqua Line")
                        .param("roleFamilyCode", "SC")
                        .param("gradeCode", "G1")
                        .param("accountCategory", Employee.CAT_OPERATIONAL_STAFF)
                        .param("assessee", "true"))
                .andExpect(status().is3xxRedirection());
        assertEquals("Aqua Line", employees.findById(staff.getId()).orElseThrow().getSector());

        // Create test with schedule window, then verify edit form renders startAt/endAt and preserves them
        mockMvc.perform(post("/admin/tests")
                        .with(user(cell.getEmpId())).with(csrf())
                        .param("code", "E2E-TST-" + System.nanoTime())
                        .param("titleEn", "E2E Scheduled Test")
                        .param("kind", "T0")
                        .param("durationMinutes", "45")
                        .param("startAt", "2026-01-10T09:00")
                        .param("endAt", "2027-12-31T18:00")
                        .param("allowBack", "true"))
                .andExpect(status().is3xxRedirection());

        AssessmentTest savedTest = tests.findAll().stream()
                .filter(t -> "E2E Scheduled Test".equals(t.getTitleEn()))
                .findFirst().orElseThrow();
        assertNotNull(savedTest.getStartAt());
        assertNotNull(savedTest.getEndAt());

        mockMvc.perform(get("/admin/tests/" + savedTest.getId() + "/edit").with(user(cell.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"startAt\"")))
                .andExpect(content().string(containsString("2026-01-10T09:00")));

        mockMvc.perform(post("/admin/tests/" + savedTest.getId() + "/edit")
                        .with(user(cell.getEmpId())).with(csrf())
                        .param("titleEn", "E2E Scheduled Test Updated")
                        .param("kind", "T0")
                        .param("durationMinutes", "50")
                        .param("startAt", "2026-01-10T09:00")
                        .param("endAt", "2027-12-31T18:00"))
                .andExpect(status().is3xxRedirection());

        AssessmentTest updatedTest = tests.findById(savedTest.getId()).orElseThrow();
        assertEquals(LocalDateTime.of(2026, 1, 10, 9, 0), updatedTest.getStartAt());
        assertEquals(LocalDateTime.of(2027, 12, 31, 18, 0), updatedTest.getEndAt());
    }

    @Test
    void fullCandidateAssessmentAndIdpLifecycleWorksEndToEnd() throws Exception {
        Employee candidate = createUser("CAND-E2E", "employee", "Operations", true);

        Question q = new Question("E2E-Q-" + System.nanoTime(), "C01", "Fire panel emergency first step?", "AUTHOR");
        q.setTopicNo("safety_fire");
        q.setStatus(Question.APPROVED);
        q = questions.save(q);
        QuestionOption correctOpt = options.save(new QuestionOption(q.getId(), 1, "Raise alarm and inform SC", true));
        options.save(new QuestionOption(q.getId(), 2, "Ignore panel", false));

        AssessmentTest test = new AssessmentTest("E2E-DEL-" + System.nanoTime(), "Live E2E Baseline", AssessmentTest.KIND_T0, 30);
        test.setStatus(AssessmentTest.STATUS_PUBLISHED);
        test.setTargetType(AssessmentTest.TARGET_ALL);
        test.setItemsPerCompetency(5);
        test.setMaxItems(10);
        test.setShowFeedback(true);
        test = tests.save(test);

        mockMvc.perform(get("/").with(user(candidate.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Live E2E Baseline")));

        MvcResult startRes = mockMvc.perform(post("/delivery/tests/" + test.getId() + "/start")
                        .with(user(candidate.getEmpId())).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/delivery/attempts/*"))
                .andReturn();

        String attemptUrl = startRes.getResponse().getRedirectedUrl();
        Long attemptId = Long.parseLong(attemptUrl.substring(attemptUrl.lastIndexOf('/') + 1));

        // Simulate realistic test duration (4 minutes elapsed) so behavioral speed-anomaly guard isn't triggered by 0ms test speed
        Attempt started = attempts.findById(attemptId).orElseThrow();
        started.setStartedAt(LocalDateTime.now().minusMinutes(4));
        attempts.save(started);

        mockMvc.perform(get("/delivery/attempts/" + attemptId).with(user(candidate.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("examTimer")));

        mockMvc.perform(post("/delivery/attempts/" + attemptId + "/answer")
                        .with(user(candidate.getEmpId())).with(csrf())
                        .param("position", "1")
                        .param("selectedOptions", String.valueOf(correctOpt.getId()))
                        .param("answeredText", "")
                        .param("timeSpentSeconds", "15"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/delivery/attempts/" + attemptId + "/submit-async")
                        .with(user(candidate.getEmpId())).with(csrf())
                        .param("position", "1")
                        .param("selectedOptions", String.valueOf(correctOpt.getId()))
                        .param("answeredText", "")
                        .param("timeSpentSeconds", "5"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/summary")));

        Attempt finished = attempts.findById(attemptId).orElseThrow();
        assertEquals(Attempt.STATUS_SCORED, finished.getStatus());

        mockMvc.perform(get("/delivery/attempts/" + attemptId + "/summary").with(user(candidate.getEmpId())))
                .andExpect(status().isOk());
        // Official papers are built from sealed items: no worked-solution review afterwards.
        mockMvc.perform(get("/delivery/attempts/" + attemptId + "/review").with(user(candidate.getEmpId())))
                .andExpect(status().isForbidden());

        // Results profile renders cleanly with id="idp-section" and without raw &middot; text
        mockMvc.perform(get("/me").with(user(candidate.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("yrs &middot;"))));
        mockMvc.perform(get("/plans").with(user(candidate.getEmpId())))
                .andExpect(status().isOk());
    }

    @Test
    void practiceDrillNeverShowsUnapprovedQuestionsAndScoresProperly() throws Exception {
        Employee candidate = createUser("PRAC-E2E", "employee", "Operations", true);

        // Unapproved SUBMITTED question in empty topic must NOT leak into practice
        String isolatedTopic = "isolated_topic_" + UUID.randomUUID().toString().substring(0, 5);
        Question unapproved = new Question("PRAC-UNAPP-" + System.nanoTime(), "C01", "SECRET_UNAPPROVED_ITEM", "PROG");
        unapproved.setTopicNo(isolatedTopic);
        unapproved.setStatus(Question.SUBMITTED);
        questions.save(unapproved);

        mockMvc.perform(get("/practice/start")
                        .with(user(candidate.getEmpId()))
                        .param("topic", isolatedTopic))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("SECRET_UNAPPROVED_ITEM"))))
                .andExpect(content().string(containsString("No approved practice questions found")));

        // Approved item in safety_fire renders & scores accurately
        Question pracQ = new Question("PRAC-APP-" + System.nanoTime(), "C01", "Safe evacuation first call?", "SME");
        pracQ.setTopicNo("safety_fire");
        pracQ.setQtype("sjt");
        pracQ.setPool("practice");
        pracQ.setStatus(Question.APPROVED);
        pracQ = questions.save(pracQ);
        QuestionOption optRight = options.save(new QuestionOption(pracQ.getId(), 1, "Alert OCC immediately", true));
        options.save(new QuestionOption(pracQ.getId(), 2, "Wait 10 minutes", false));

        mockMvc.perform(post("/practice/submit")
                        .with(user(candidate.getEmpId())).with(csrf())
                        .param("topicNo", "safety_fire")
                        .param("questionIds", String.valueOf(pracQ.getId()))
                        .param("answer_" + pracQ.getId(), String.valueOf(optRight.getId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("100.0%")));
    }

    @Test
    void sectionBatchAndReviewPreventCrossSectionTamperingAndWorkCleanly() throws Exception {
        Employee prog = createUser("BAT-P", "programmer", "IT", false);
        Employee cell = createUser("BAT-C", "cell", "HR", false);

        Question draftInSafety = new Question("BAT-1-" + System.nanoTime(), "C01", "Safety draft?", prog.getEmpId());
        draftInSafety.setTopicNo("safety_fire");
        draftInSafety.setStatus(Question.DRAFT);
        draftInSafety = questions.save(draftInSafety);

        Question draftInOps = new Question("BAT-2-" + System.nanoTime(), "D01", "Ops draft?", prog.getEmpId());
        draftInOps.setTopicNo("train_ops");
        draftInOps.setStatus(Question.DRAFT);
        draftInOps = questions.save(draftInOps);

        // Batch submit claiming sectionKey=safety_fire only submits safety_fire draft, ignores cross-section train_ops ID
        mockMvc.perform(post("/questions/batch-action")
                        .with(user(prog.getEmpId())).with(csrf())
                        .param("sectionKey", "safety_fire")
                        .param("action", "SUBMIT_SELECTED")
                        .param("questionIds", String.valueOf(draftInSafety.getId()), String.valueOf(draftInOps.getId())))
                .andExpect(status().is3xxRedirection());

        assertEquals(Question.SUBMITTED, questions.findById(draftInSafety.getId()).orElseThrow().getStatus());
        assertEquals(Question.DRAFT, questions.findById(draftInOps.getId()).orElseThrow().getStatus());

        // SME / Cell approves via review section
        mockMvc.perform(post("/questions/review/action")
                        .with(user(cell.getEmpId())).with(csrf())
                        .param("sectionKey", "safety_fire")
                        .param("action", "APPROVE_SINGLE")
                        .param("singleId", String.valueOf(draftInSafety.getId()))
                        .param("comment", "Verified E2E"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/questions/review/section/safety_fire?tab=non_approved&subStatus=ALL"));

        assertEquals(Question.APPROVED, questions.findById(draftInSafety.getId()).orElseThrow().getStatus());
    }

    @Test
    void reportingDashboardsAndExcelExportWorkForPrivilegedRoles() throws Exception {
        Employee cell = createUser("REP-C", "cell", "HR", false);

        mockMvc.perform(get("/dashboards/org").with(user(cell.getEmpId())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/dashboards/department").with(user(cell.getEmpId())).param("dept", "Operations"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/results").with(user(cell.getEmpId())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/results/export").with(user(cell.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString(".xlsx")));
    }
}
