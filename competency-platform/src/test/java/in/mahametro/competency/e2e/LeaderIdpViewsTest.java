package in.mahametro.competency.e2e;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.development.PrescriptionService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.scoring.CompetencyScore;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Supervisor / HoD / executive IDP pages: own plan, team list without repeats, and no empty My Results page. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class LeaderIdpViewsTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired CompetencyScoreRepository scores;
    @Autowired PrescriptionService prescriptions;

    private Employee person(String prefix, String role, boolean assessee, String reportsTo) {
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
        employeeRoles.save(new EmployeeRole(e.getId(), role, "ALL", "", "test"));
        return e;
    }

    @Test
    void supervisorSeesOwnPlanUnderMyIdpAndEachTeamMemberOnce() throws Exception {
        Employee sup = person("LD-SUP", "supervisor", true, null);
        Employee member = person("LD-EMP", "employee", true, sup.getEmpId());
        scores.save(new CompetencyScore(member.getId(), "C01", "T0", "test", 40.0, "test"));
        prescriptions.generatePlan(member, "T0");
        prescriptions.generatePlan(member, "T0"); // an older and a newer plan
        scores.save(new CompetencyScore(sup.getId(), "C01", "T0", "test", 30.0, "test"));
        prescriptions.generatePlan(sup, "T0");

        String team = mockMvc.perform(get("/plans").param("view", "team").with(user(sup.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Team IDPs")))
                .andExpect(content().string(containsString("idpSearch")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(1, team.split("data-name=\"Person " + member.getEmpId(), -1).length - 1, "one row per person");
        assertEquals(0, team.split("data-name=\"Person " + sup.getEmpId(), -1).length - 1, "own plan is not in the team list");

        mockMvc.perform(get("/plans").param("view", "mine").with(user(sup.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("My development plan")))
                .andExpect(content().string(containsString("/plans/training/C01")));

        mockMvc.perform(get("/plans/training/C01").with(user(sup.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/plans?view=mine")));
    }

    @Test
    void executiveWithoutTestsIsSentHomeFromMyResultsAndSeesNoTabs() throws Exception {
        Employee exec = person("LD-MGT", "management", false, null);
        mockMvc.perform(get("/me").with(user(exec.getEmpId())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));
        mockMvc.perform(get("/plans").with(user(exec.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("My IDP</a>"))));
    }
}
