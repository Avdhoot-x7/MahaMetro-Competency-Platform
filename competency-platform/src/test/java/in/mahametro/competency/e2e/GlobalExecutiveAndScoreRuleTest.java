package in.mahametro.competency.e2e;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.scoring.CompetencyScore;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import in.mahametro.competency.scoring.ProfileService;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** The 60/20/20 score rule (hidden except for supervisors), outside rating, Global Executive home and admin spaceship. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class GlobalExecutiveAndScoreRuleTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired CompetencyScoreRepository scores;
    @Autowired ProfileService profiles;

    private Employee person(String prefix, String dept, String role, String scopeType, String scopeVal, boolean assessee, String reportsTo) {
        String empId = prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Employee e = new Employee(empId, "Person " + empId);
        e.setDesignation("Station Controller");
        e.setDepartment(dept);
        e.setRoleFamilyCode(assessee ? "SC" : null);
        e.setGradeCode("G1");
        e.setAssessee(assessee);
        if (reportsTo != null) e.setReportingOfficer(reportsTo);
        e.setAccountCategory(assessee ? Employee.CAT_OPERATIONAL_STAFF : Employee.CAT_GOVERNANCE_STAFF);
        e = employees.save(e);
        if (role != null) employeeRoles.save(new EmployeeRole(e.getId(), role, scopeType, scopeVal, "test"));
        return e;
    }

    @Test
    void profileScoreUsesSixtyTwentyTwentyAndOutsideRatingDefaultsToFull() {
        Employee p = person("SR", "Operations", null, null, null, true, null);
        scores.save(new CompetencyScore(p.getId(), "C01", "T0", "knowledge", 80.0, "test"));
        assertEquals(80.0, rowScore(p, "C01"), "test only: the test mark");

        scores.save(new CompetencyScore(p.getId(), "C01", "T0", "practical", 40.0, "test"));
        assertEquals(76.0, rowScore(p, "C01"), "80x0.6 + 40x0.2 + 100x0.2");

        p.setExternalPracticalRating(BigDecimal.valueOf(50));
        employees.save(p);
        assertEquals(66.0, rowScore(p, "C01"), "outside rating 50 received");
    }

    private Double rowScore(Employee p, String code) {
        return profiles.build(p).getRows().stream().filter(r -> code.equals(r.getCode())).findFirst().orElseThrow().getScore();
    }

    @Test
    void ruleNoteOnlyOnSupervisorRatingPageAndOutsideRatingOnProfile() throws Exception {
        Employee sup = person("SUP", "Operations", "supervisor", "ALL", "", false, null);
        Employee member = person("MEM", "Operations", null, null, null, true, sup.getEmpId());
        scores.save(new CompetencyScore(member.getId(), "C01", "T0", "knowledge", 70.0, "test"));

        mockMvc.perform(get("/team/rate/" + member.getId()).with(user(sup.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("score-note")))
                .andExpect(content().string(containsString("test mark &times; 60%")));

        // The person's own profile shows the outside rating value but never the rule
        mockMvc.perform(get("/me").with(user(member.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Outside practical")))
                .andExpect(content().string(containsString("100 / 100")))
                .andExpect(content().string(not(containsString("60%"))));
    }

    @Test
    void globalExecutiveSeesAllDepartmentsAndEveryHod() throws Exception {
        Employee hodOps = person("HOD", "Operations", "hod", "DEPARTMENT", "Operations", false, null);
        Employee hodFin = person("HOD", "Finance", "hod", "DEPARTMENT", "Finance", false, null);
        person("FIN", "Finance", null, null, null, true, hodFin.getEmpId());
        Employee gex1 = person("GEX", "Corporate", "global_executive", "ALL", "", false, null);
        Employee gex2 = person("GEX", "Corporate", "global_executive", "ALL", "", false, null);

        for (Employee g : new Employee[] {gex1, gex2}) {
            String html = mockMvc.perform(get("/").with(user(g.getEmpId())))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertTrue(html.contains("Global Executive"), "global home");
            assertTrue(html.contains("My team: Heads of Department"), "HoD list");
            assertTrue(html.contains(hodOps.getNameEn()) && html.contains(hodFin.getNameEn()), "every HoD listed");
            assertTrue(html.contains("data-insights"), "interactive dashboard");
            assertTrue(!html.contains(">Approve Ratings<"), "global executive does not approve ratings");
        }
        mockMvc.perform(get("/dashboards/department").param("dept", "Finance").with(user(gex1.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-insights")));
        mockMvc.perform(get("/dashboards/org").with(user(gex1.getEmpId())))
                .andExpect(status().isOk());
    }

    @Test
    void adminHomeShowsShipAndCanAddMoreThanOneGlobalExecutive() throws Exception {
        Employee a = person("ADM", "IT", "superadmin", "ALL", "", false, null);
        a.setAccountCategory(Employee.CAT_SYSTEM_ADMIN);
        employees.save(a);
        Employee x = person("X", "Corporate", null, null, null, false, null);
        Employee y = person("Y", "Corporate", null, null, null, false, null);

        mockMvc.perform(post("/admin/employees/global-executives/add").param("empId", x.getEmpId()).with(user(a.getEmpId())).with(csrf()));
        mockMvc.perform(post("/admin/employees/global-executives/add").param("empId", y.getEmpId()).with(user(a.getEmpId())).with(csrf()));
        assertTrue(employeeRoles.findByEmployeeId(x.getId()).stream().anyMatch(r -> "global_executive".equals(r.getRoleCode())));
        assertTrue(employeeRoles.findByEmployeeId(y.getId()).stream().anyMatch(r -> "global_executive".equals(r.getRoleCode())));

        mockMvc.perform(get("/").with(user(a.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("exec-ship")))
                .andExpect(content().string(containsString(x.getNameEn())))
                .andExpect(content().string(containsString(y.getNameEn())));
    }
}
