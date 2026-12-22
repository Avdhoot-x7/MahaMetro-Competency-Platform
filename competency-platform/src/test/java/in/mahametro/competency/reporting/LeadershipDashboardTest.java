package in.mahametro.competency.reporting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Phase 6: monthly score history and the charts on the supervisor, HoD and executive homes. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class LeadershipDashboardTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository roles;
    @Autowired ProfileSummaryRepository summaries;
    @Autowired ScoreSnapshotService snapshots;
    @Autowired JdbcTemplate jdbc;

    private Employee supervisorWithTeam(String tag) {
        Employee sup = new Employee("LD-SUP-" + tag, "Lead Supervisor");
        sup.setAssessee(false);
        sup = employees.save(sup);
        roles.save(new EmployeeRole(sup.getId(), "supervisor", "ALL", "", "test"));
        String[] ready = {"Green", "Amber", "Red"};
        double[] idx = {88.0, 64.0, 41.0};
        for (int i = 0; i < 3; i++) {
            Employee m = new Employee("LD-M" + i + "-" + tag, "Member " + i);
            m.setReportingOfficer(sup.getEmpId());
            m.setRoleFamilyCode("SC");
            m.setDepartment("LD-Dept-" + tag);
            m = employees.save(m);
            summaries.save(new ProfileSummary(m.getId(), ready[i], idx[i], 5, i, 0));
        }
        return sup;
    }

    @Test
    void historyIsRecordedPerMonthAndAveragedForATeam() {
        String tag = String.valueOf(System.nanoTime());
        Employee sup = supervisorWithTeam(tag);
        summaries.flush();
        assertTrue(snapshots.captureMonth(LocalDate.now()) >= 3);

        // Pretend last month the team averaged lower.
        LocalDate last = ScoreSnapshotService.monthOf(LocalDate.now()).minusMonths(1);
        jdbc.update("INSERT INTO score_snapshot (employee_id, snapshot_month, index_pct, readiness, department, reporting_officer, captured_at) "
                + "SELECT employee_id, ?, index_pct - 10, readiness, department, reporting_officer, captured_at FROM score_snapshot "
                + "WHERE reporting_officer = ? AND snapshot_month = ?", Date.valueOf(last), sup.getEmpId(),
                Date.valueOf(ScoreSnapshotService.monthOf(LocalDate.now())));

        List<ScoreSnapshotService.MonthPoint> trend = snapshots.trendForReportingOfficer(sup.getEmpId(), 12);
        assertEquals(2, trend.size());
        assertEquals(64.3, trend.get(1).avgIndex(), 0.05);
        assertEquals(1, trend.get(1).red());
        assertEquals(54.3, trend.get(0).avgIndex(), 0.05);

        ChartModels.TrendChart chart = ChartModels.trend(trend);
        assertTrue(chart.isDrawable());
        assertEquals(10.0, chart.getChange(), 0.05);
    }

    @Test
    void statusBarSharesAddUpAndSkipEmptyGroups() {
        ChartModels.StatusBar bar = ChartModels.statusBar(1, 0, 3, 0);
        assertEquals(2, bar.segments().size());
        assertEquals(25.0, bar.segments().get(0).pct(), 0.01);
        assertEquals("Green", bar.segments().get(1).label());
        assertTrue(ChartModels.statusBar(0, 0, 0, 0).isEmpty());
    }

    @Test
    void supervisorHomeShowsChartsAndPlainWords() throws Exception {
        String tag = String.valueOf(System.nanoTime());
        Employee sup = supervisorWithTeam(tag);
        summaries.flush();
        snapshots.captureMonth(LocalDate.now());
        jdbc.update("INSERT INTO score_snapshot (employee_id, snapshot_month, index_pct, readiness, department, reporting_officer, captured_at) "
                + "SELECT employee_id, ?, index_pct - 5, readiness, department, reporting_officer, captured_at FROM score_snapshot "
                + "WHERE reporting_officer = ?", Date.valueOf(ScoreSnapshotService.monthOf(LocalDate.now()).minusMonths(2)), sup.getEmpId());

        String html = mockMvc.perform(get("/").with(user(sup.getEmpId())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        if (System.getenv("DUMP_HTML") != null) java.nio.file.Files.writeString(java.nio.file.Path.of(System.getenv("DUMP_HTML")), html);
        assertTrue(html.contains("In plain words"), "highlights");
        assertTrue(html.contains("3 of 3 people in your team have been assessed"), html.contains("chart-grid") ? "sentence" : "no charts");
        // Interactive dashboard (drawn by insights.js from the JSON block)
        assertTrue(html.contains("data-insights"), "interactive dashboard present");
        assertTrue(html.contains("\"readiness\":{\"Green\""), "readiness data");
        assertTrue(html.contains("\"trend\":[{"), "trend data");
        assertTrue(html.contains("up 5 points since"), "trend sentence");
        assertTrue(html.contains("Lowest score: Member 2"));
        assertFalse(html.contains("Exception"));
    }
}
