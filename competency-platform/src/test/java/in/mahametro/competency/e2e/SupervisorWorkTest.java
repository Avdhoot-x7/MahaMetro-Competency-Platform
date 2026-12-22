package in.mahametro.competency.e2e;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.development.LeaderWorkService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.scoring.CompetencyScore;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import in.mahametro.competency.scoring.ResultReleaseSweeper;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import in.mahametro.competency.tests.RetestScheduler;
import in.mahametro.competency.tests.TestService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Supervisor and HoD work: rate practical rules, HoD approval, removed pages, results release and automatic retests. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SupervisorWorkTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired CompetencyScoreRepository scores;
    @Autowired AssessmentTestRepository tests;
    @Autowired AttemptRepository attempts;
    @Autowired RetestScheduler retests;
    @Autowired ResultReleaseSweeper releaser;
    @Autowired TestService testService;
    @Autowired LeaderWorkService leaderWork;

    private Employee person(String prefix, String role, String scopeType, String scopeVal, boolean assessee, String reportsTo) {
        String empId = prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Employee e = new Employee(empId, "Person " + empId);
        e.setDesignation("Station Controller");
        e.setDepartment("Operations");
        e.setRoleFamilyCode("SC");
        e.setGradeCode("G1");
        e.setAssessee(assessee);
        if (reportsTo != null) e.setReportingOfficer(reportsTo);
        e.setAccountCategory(assessee ? Employee.CAT_OPERATIONAL_STAFF : Employee.CAT_GOVERNANCE_STAFF);
        e = employees.save(e);
        employeeRoles.save(new EmployeeRole(e.getId(), role, scopeType, scopeVal, "test"));
        return e;
    }

    private AssessmentTest closedTest(String code, LocalDateTime start, LocalDateTime end) {
        AssessmentTest t = new AssessmentTest(code + "-" + UUID.randomUUID().toString().substring(0, 5).toUpperCase(),
                "Safety basics", AssessmentTest.KIND_T0, 30);
        t.setPassPercent(60);
        t.setMaxItems(10);
        t.setStartAt(start);
        t.setEndAt(end);
        t.setTargetType(AssessmentTest.TARGET_ALL);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        return tests.save(t);
    }

    private Attempt sat(AssessmentTest t, Employee e, double percent, LocalDateTime when) {
        Attempt a = new Attempt(t.getId(), e.getId(), t.getKind(), 1L, when.plusMinutes(30));
        a.setStatus(Attempt.STATUS_SCORED);
        a.setPercent(BigDecimal.valueOf(percent));
        a.setSubmittedAt(when);
        return attempts.save(a);
    }

    @Test
    void untestedPersonCannotBeRatedAndTestedPersonGetsNoticeThenHodApproves() throws Exception {
        Employee hod = person("SW-HOD", "hod", "DEPARTMENT", "Operations", false, null);
        Employee sup = person("SW-SUP", "supervisor", "ALL", "", true, hod.getEmpId());
        Employee fresh = person("SW-NEW", "employee", "ALL", "", true, sup.getEmpId());
        Employee tested = person("SW-TST", "employee", "ALL", "", true, sup.getEmpId());
        scores.save(new CompetencyScore(tested.getId(), "C01", "T0", "knowledge", 70.0, "SYSTEM"));

        // No test yet: page says so and saving is refused.
        mockMvc.perform(get("/team/rate/" + fresh.getId()).with(user(sup.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("has not taken any test yet")))
                .andExpect(content().string(containsString("How the rating counts (L1 to L5)")));
        mockMvc.perform(post("/team/rate/" + fresh.getId()).with(user(sup.getEmpId())).with(csrf())
                        .param("competencyCode", "C01").param("method", "practical").param("score", "80"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("errorMsg", containsString("cannot be rated")));
        assertTrue(scores.findByEmployeeId(fresh.getId()).isEmpty());

        // Tested: saved, pending HoD approval, with the "You rated" notice.
        mockMvc.perform(post("/team/rate/" + tested.getId()).with(user(sup.getEmpId())).with(csrf())
                        .param("competencyCode", "C01").param("method", "practical").param("score", "80"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("ratedNotice", "You rated 80% to " + tested.getNameEn() + " on C01."));
        CompetencyScore rating = scores.findByEmployeeId(tested.getId()).stream()
                .filter(s -> "practical".equals(s.getMethod())).findFirst().orElseThrow();
        assertEquals(CompetencyScore.MOD_PENDING, rating.getModerationStatus());

        // My Team: Rate practical section, grey button for the untested person.
        mockMvc.perform(get("/team").with(user(sup.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"ratePractical\"")))
                .andExpect(content().string(containsString("Cannot rate yet")));

        // HoD sees it as pending HoD approval with a timer, and approves it.
        mockMvc.perform(get("/results-release").with(user(hod.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Approve ratings")))
                .andExpect(content().string(containsString("pending HoD approval")))
                .andExpect(content().string(containsString("days left")));
        mockMvc.perform(post("/results-release/approve/" + rating.getId()).with(user(hod.getEmpId())).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertEquals(CompetencyScore.MOD_RELEASED, scores.findById(rating.getId()).orElseThrow().getModerationStatus());
    }

    @Test
    void supervisorHomeShowsBehindGoalAndBotAndOldPagesAreGone() throws Exception {
        Employee sup = person("SH-SUP", "supervisor", "ALL", "", true, null);
        Employee member = person("SH-EMP", "employee", "ALL", "", true, sup.getEmpId());
        scores.save(new CompetencyScore(member.getId(), "C01", "T0", "knowledge", 40.0, "SYSTEM"));

        mockMvc.perform(get("/").with(user(sup.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Behind the goal")))
                .andExpect(content().string(containsString("Rate 1 practical")))
                .andExpect(content().string(containsString("/team#ratePractical")))
                .andExpect(content().string(not(containsString("Score My Team"))))
                .andExpect(content().string(not(containsString("Confirm Team IDPs"))));
        mockMvc.perform(get("/team/scoring").with(user(sup.getEmpId())))
                .andExpect(redirectedUrl("/team#ratePractical"));
        mockMvc.perform(get("/plans").param("view", "team").with(user(sup.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("status=proposed"))));
    }

    @Test
    void failedTestGetsRetestFourteenDaysAfterEndWithSameWindowOnlyForThoseWhoFailed() {
        LocalDateTime end = LocalDateTime.now().minusHours(2).withNano(0);
        LocalDateTime start = end.minusDays(3);
        AssessmentTest original = closedTest("RT", start, end);
        Employee failed = person("RT-F", "employee", "ALL", "", true, null);
        Employee passed = person("RT-P", "employee", "ALL", "", true, null);
        sat(original, failed, 40, start.plusHours(1));
        sat(original, passed, 85, start.plusHours(2));

        assertEquals(1, retests.run(LocalDateTime.now()));
        assertEquals(0, retests.run(LocalDateTime.now()), "made only once");
        List<AssessmentTest> made = tests.findByRetestOfTestId(original.getId());
        assertEquals(1, made.size());
        AssessmentTest r = made.get(0);
        assertEquals(end.plusDays(14), r.getStartAt());
        assertEquals(Duration.ofDays(3), Duration.between(r.getStartAt(), r.getEndAt()));
        assertEquals(original.getPassPercent(), r.getPassPercent());
        assertEquals(original.getDurationMinutes(), r.getDurationMinutes());
        assertEquals(AssessmentTest.KIND_T1, r.getKind());
        assertTrue(r.getTitleEn().contains("Retest"));
        assertTrue(testService.isTargeted(r, failed));
        assertFalse(testService.isTargeted(r, passed));

        // Status in team lists: failed and the retest is not open yet = Under IDP.
        LeaderWorkService.MemberWatch w = leaderWork.watch(List.of(failed)).get(0);
        assertEquals("Under IDP", w.status());
        assertNotNull(w.retestOpensAt());
    }

    @Test
    void testResultsAreHeldUntilTheWindowClosesThenReleased() {
        Employee e = person("RL-E", "employee", "ALL", "", true, null);
        AssessmentTest open = closedTest("RL", LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(2));
        AssessmentTest ended = closedTest("RL", LocalDateTime.now().minusDays(5), LocalDateTime.now().minusDays(1));
        Attempt a1 = sat(open, e, 70, LocalDateTime.now().minusHours(3));
        Attempt a2 = sat(ended, e, 70, LocalDateTime.now().minusDays(2));
        CompetencyScore held = new CompetencyScore(e.getId(), "C01", "T0", "knowledge", 70.0, "auto_test_" + a1.getId());
        held.setModerationStatus(CompetencyScore.MOD_PENDING);
        CompetencyScore due = new CompetencyScore(e.getId(), "C02", "T0", "knowledge", 70.0, "auto_test_" + a2.getId());
        due.setModerationStatus(CompetencyScore.MOD_PENDING);
        held = scores.save(held);
        due = scores.save(due);

        releaser.release(LocalDateTime.now());

        assertEquals(CompetencyScore.MOD_PENDING, scores.findById(held.getId()).orElseThrow().getModerationStatus());
        assertEquals(CompetencyScore.MOD_RELEASED, scores.findById(due.getId()).orElseThrow().getModerationStatus());
    }
}
