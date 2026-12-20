package in.mahametro.competency.framework;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.employees.RoleFamilyRepository;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Phase 1: sub-competency structure (SRS v4 Appendix A) and role-marking import. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SubCompetencyPhase1Test {

    @Autowired SubCompetencyRepository subs;
    @Autowired CompetencyRepository competencies;
    @Autowired RoleFamilyRepository families;
    @Autowired RoleProfileSubRepository profiles;
    @Autowired RoleMarkingImportService importer;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired MockMvc mockMvc;

    @Test
    void appendixAIsSeeded() {
        assertEquals(260, subs.count());
        assertEquals(85, subs.findAll().stream().filter(SubCompetency::isSafetyCritical).count());
        assertEquals(40, subs.findAll().stream().filter(SubCompetency::isProposed).count());
        // Only six sub-competencies stop at DoD 2 (Appendix A).
        assertEquals(6, subs.findAll().stream().filter(s -> s.getMaxDod() == 2).count());
        assertTrue(subs.findAll().stream().allMatch(s -> s.getMaxDod() >= 2 && s.getMaxDod() <= 5));

        SubCompetency brakes = subs.findById("D07.3").orElseThrow();
        assertEquals("D07", brakes.getCompetencyCode());
        assertEquals(5, brakes.getMaxDod());
        assertTrue(brakes.isSafetyCritical());
        assertTrue(brakes.getHighDodTask().contains("brake fault"));
        assertEquals("", subs.findById("C02.1").orElseThrow().getHighDodTask());

        assertEquals(5, subs.findByCompetencyCodeOrderBySeqAsc("B01").size());
        assertTrue(competencies.findById("D32").orElseThrow().isProposed());
        assertTrue(competencies.findById("D32").orElseThrow().isSafetyCritical());
        assertFalse(competencies.findById("D07").orElseThrow().isProposed());
        assertTrue(families.findById("PTC").orElseThrow().isProposed());
        assertEquals("Projects – Design & Planning", families.findById("PJ").orElseThrow().getNameEn());
    }

    @Test
    void importStoresPendingLevelsSkipsBlanksAndWarnsAboveMaxDod() throws IOException {
        byte[] xlsx = workbook(new Object[][] {
                {"Code", "Competency / sub-competency", "Category", "Safety-critical", "Max DoD", "IT", "SC"},
                {"", "Role family name →", "", "", "", "IT & Digital", "Station Operations"},
                {"C02", "Metro System Awareness", "Core", "", "", 3, null},       // derived row: ignored
                {"C02.1", "Network", "Core", "", 2, 3, 1},                        // IT above max DoD 2
                {"C02.2", "Organisation", "Core", "", 2, 0, null},                // SC blank: not marked
                {"D99.9", "Unknown", "Domain", "", 3, 2, 2},                      // rejected
                {"C02.3", "Subsystems", "Core", "", 3, "7", 2},                   // IT invalid level
        });

        RoleMarkingImportReport dry = importer.importWorkbook(new ByteArrayInputStream(xlsx), "T-1", true);
        assertEquals(0, profiles.findByRoleFamilyCode("IT").size(), "check-only run saves nothing");
        assertEquals(4, dry.getTotalChanged());

        RoleMarkingImportReport report = importer.importWorkbook(new ByteArrayInputStream(xlsx), "T-1", false);
        assertEquals(3, report.getSubRowsRead());
        assertEquals(2, report.getFamilies().get("IT").getMarked());
        assertEquals(1, report.getFamilies().get("IT").getRequired());
        assertEquals(1, report.getFamilies().get("IT").getOverMaxDod());
        assertEquals(2, report.getFamilies().get("SC").getMarked());
        assertEquals(2, report.getErrors().size());
        assertTrue(report.getWarnings().stream().anyMatch(w -> w.contains("max DoD")));

        RoleProfileSub it = profiles.findByRoleFamilyCodeAndSubCompetencyCode("IT", "C02.1").orElseThrow();
        assertEquals(3, it.getRequiredLevel());
        assertTrue(it.isPending());
        assertEquals(0, profiles.findByRoleFamilyCodeAndSubCompetencyCode("IT", "C02.2").orElseThrow().getRequiredLevel());
        assertTrue(profiles.findByRoleFamilyCodeAndSubCompetencyCode("SC", "C02.2").isEmpty());

        // Re-importing the same values changes nothing and keeps the version.
        RoleMarkingImportReport again = importer.importWorkbook(new ByteArrayInputStream(xlsx), "T-1", false);
        assertEquals(0, again.getTotalChanged());
        assertEquals(1, profiles.findByRoleFamilyCodeAndSubCompetencyCode("IT", "C02.1").orElseThrow().getVersionNo());
    }

    @Test
    void wrongWorkbookIsRejectedWithMessage() throws IOException {
        byte[] xlsx;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.createSheet("Other");
            wb.write(out);
            xlsx = out.toByteArray();
        }
        RoleMarkingImportReport report = importer.importWorkbook(new ByteArrayInputStream(xlsx), "T-1", false);
        assertTrue(report.isFatal());
        assertTrue(report.getErrors().get(0).contains("Role marking"));
    }

    @Test
    void cellCanEditSubCompetencyAndHodCanApproveMarking() throws Exception {
        Employee cell = createUser("CELL", "cell", "Operations");
        Employee hod = createUser("HOD", "hod", "Operations");

        mockMvc.perform(get("/admin/framework/sub-competencies").with(user(cell.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("D07.3")))
                .andExpect(content().string(containsString("Brake and pneumatic systems")));
        mockMvc.perform(get("/admin/framework/sub-competencies/D07.3").with(user(cell.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Misconception library")));

        mockMvc.perform(post("/admin/framework/sub-competencies/D07.3").with(user(cell.getEmpId())).with(csrf())
                        .param("nameEn", "Brake and pneumatic systems")
                        .param("nameMr", "ब्रेक व न्यूमॅटिक प्रणाली")
                        .param("maxDod", "5")
                        .param("safetyCritical", "true")
                        .param("highDodTask", "Diagnosing a brake fault from symptoms and pressure readings")
                        .param("referenceDocs", "OEM brake manual 4.2\n\n  SOP RS-11  ")
                        .param("misconceptions", "Isolates brake without informing OCC\nReads BC pressure as MR pressure"))
                .andExpect(status().is3xxRedirection());
        SubCompetency saved = subs.findById("D07.3").orElseThrow();
        assertEquals(2, saved.getReferenceCount());
        assertEquals("OEM brake manual 4.2\nSOP RS-11", saved.getReferenceDocs());
        assertEquals(2, saved.getMisconceptionCount());
        assertEquals(2, saved.getVersionNo());

        mockMvc.perform(post("/admin/framework/sub-competencies/D07.3/topics").with(user(cell.getEmpId())).with(csrf())
                        .param("nameEn", "Brake cylinder pressure"))
                .andExpect(status().is3xxRedirection());

        byte[] xlsx = workbook(new Object[][] {
                {"Code", "Competency / sub-competency", "Category", "Safety-critical", "Max DoD", "TO"},
                {"D07.3", "Brakes", "Domain", "Yes", 5, 3},
        });
        mockMvc.perform(multipart("/admin/framework/role-marking/import")
                        .file(new MockMultipartFile("file", "marking.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx))
                        .with(user(cell.getEmpId())).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertTrue(profiles.findByRoleFamilyCodeAndSubCompetencyCode("TO", "D07.3").orElseThrow().isPending());

        mockMvc.perform(get("/admin/framework/role-marking").param("family", "TO").with(user(cell.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Pending HoD")));

        mockMvc.perform(post("/admin/framework/role-marking/approve").param("family", "TO")
                        .with(user(hod.getEmpId())).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertFalse(profiles.findByRoleFamilyCodeAndSubCompetencyCode("TO", "D07.3").orElseThrow().isPending());
    }

    @Test
    void ordinaryStaffCannotEditSubCompetencies() throws Exception {
        Employee staff = createUser("EMP", null, "Operations");
        mockMvc.perform(post("/admin/framework/sub-competencies/D07.3").with(user(staff.getEmpId())).with(csrf())
                        .param("nameEn", "Hacked").param("maxDod", "1"))
                .andExpect(status().is4xxClientError());
        assertEquals("Brake and pneumatic systems", subs.findById("D07.3").orElseThrow().getNameEn());
    }

    private Employee createUser(String prefix, String roleCode, String dept) {
        String empId = prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Employee e = new Employee(empId, empId + " User");
        e.setDepartment(dept);
        e.setRoleFamilyCode("SC");
        e.setGradeCode("G1");
        e.setAssessee(roleCode == null);
        e.setAccountCategory(roleCode == null ? Employee.CAT_OPERATIONAL_STAFF : Employee.CAT_GOVERNANCE_STAFF);
        e = employees.save(e);
        if (roleCode != null) {
            String scopeType = "hod".equals(roleCode) ? "DEPARTMENT" : "ALL";
            employeeRoles.save(new EmployeeRole(e.getId(), roleCode, scopeType, "hod".equals(roleCode) ? dept : "", "test"));
        }
        return e;
    }

    private static byte[] workbook(Object[][] rows) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(RoleMarkingImportService.SHEET);
            for (int r = 0; r < rows.length; r++) {
                Row row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    Object v = rows[r][c];
                    if (v instanceof Number n) {
                        row.createCell(c).setCellValue(n.doubleValue());
                    } else if (v != null) {
                        row.createCell(c).setCellValue(v.toString());
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
