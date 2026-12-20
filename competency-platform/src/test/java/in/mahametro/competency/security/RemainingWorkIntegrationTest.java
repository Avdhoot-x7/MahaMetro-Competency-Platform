package in.mahametro.competency.security;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.framework.RoleProfile;
import in.mahametro.competency.framework.RoleProfileRepository;
import in.mahametro.competency.questions.ResourceLibraryService;
import in.mahametro.competency.reporting.ProfileSummary;
import in.mahametro.competency.reporting.ProfileSummaryRepository;
import in.mahametro.competency.reporting.ReportingService;
import in.mahametro.competency.scoring.CompetencyScore;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class RemainingWorkIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired CompetencyScoreRepository scoreRepository;
    @Autowired ProfileSummaryRepository summaryRepository;
    @Autowired ReportingService reportingService;
    @Autowired RoleProfileRepository roleProfileRepository;
    @Autowired ResourceLibraryService resourceLibraryService;
    @Autowired PasswordEncoder passwordEncoder;

    private Employee createUser(String prefix, String roleCode, String dept, boolean assessee, String rawPassword) {
        String empId = prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Employee e = new Employee(empId, empId + " User");
        e.setDepartment(dept);
        e.setRoleFamilyCode("SC");
        e.setGradeCode("G1");
        e.setAssessee(assessee);
        e.setAccountCategory("superadmin".equals(roleCode)
                ? Employee.CAT_SYSTEM_ADMIN
                : (assessee ? Employee.CAT_OPERATIONAL_STAFF : Employee.CAT_GOVERNANCE_STAFF));
        if (rawPassword != null) {
            e.setPasswordHash(passwordEncoder.encode(rawPassword));
        }
        e = employees.save(e);
        if (roleCode != null && !roleCode.isBlank()) {
            String scopeType = "hod".equals(roleCode) ? "DEPARTMENT" : "ALL";
            String scopeVal = "hod".equals(roleCode) ? dept : "";
            employeeRoles.save(new EmployeeRole(e.getId(), roleCode, scopeType, scopeVal, "test"));
        }
        return e;
    }

    @Test
    void moderationHoldDiscrepancyFlagAndReleaseWorkflow() throws Exception {
        Employee sup = createUser("MOD-SUP", "supervisor", "Operations", true, null);
        Employee hod = createUser("MOD-HOD", "hod", "Operations", false, null);
        Employee emp = createUser("MOD-EMP", "employee", "Operations", true, null);
        emp.setReportingOfficer(sup.getEmpId());
        emp = employees.save(emp);

        // Objective CBT L4 (82%) already scored
        CompetencyScore cbt = new CompetencyScore(emp.getId(), "C01", "T0", "knowledge", 82.0, "SYSTEM");
        cbt.setModerationStatus(CompetencyScore.MOD_RELEASED);
        scoreRepository.save(cbt);

        // Supervisor submits L1 (gap of 3 levels > 1 -> flagged as discrepancy + held MOD_PENDING)
        mockMvc.perform(post("/team/rate/" + emp.getId())
                        .with(user(sup.getEmpId())).with(csrf())
                        .param("competencyCode", "C01")
                        .param("method", "rating")
                        .param("cycle", "T0")
                        .param("ratingLevel", "1"))
                .andExpect(status().is3xxRedirection());

        CompetencyScore supScore = scoreRepository.findByEmployeeIdAndCompetencyCodeAndCycleOrderByIdAsc(
                emp.getId(), "C01", "T0").stream()
                .filter(s -> "rating".equalsIgnoreCase(s.getMethod()))
                .findFirst().orElseThrow();
        assertEquals(CompetencyScore.MOD_PENDING, supScore.getModerationStatus());
        assertEquals(1, supScore.getRatingLevel());
        assertEquals(0, java.math.BigDecimal.valueOf(25.0).compareTo(supScore.getScore()));
        assertTrue(supScore.isDiscrepancyFlagged(), ">1 level divergence vs CBT must flag discrepancy");

        // Regular employee cannot access /moderation; HoD can release it
        mockMvc.perform(get("/moderation").with(user(emp.getEmpId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/moderation").with(user(hod.getEmpId())))
                .andExpect(status().is3xxRedirection()); // now opens "Publish Results"
        mockMvc.perform(get("/moderation").param("showAll", "true").with(user(hod.getEmpId())))
                .andExpect(status().isOk());

        mockMvc.perform(post("/moderation/release/" + supScore.getId())
                        .with(user(hod.getEmpId())).with(csrf())
                        .param("note", "Verified practical logbook"))
                .andExpect(status().is3xxRedirection());

        CompetencyScore released = scoreRepository.findById(supScore.getId()).orElseThrow();
        assertEquals(CompetencyScore.MOD_RELEASED, released.getModerationStatus());
    }

    @Test
    void safetyDutyBlockPreventsPrematureClosureAndLiftsAfterPassing() throws Exception {
        Employee hod = createUser("SGB-HOD", "hod", "Operations", false, null);
        Employee emp = createUser("SGB-EMP", "employee", "Operations", true, null);

        // Seed safety-critical fail on C01 (required L4 for SC, 40% -> L2)
        CompetencyScore lowSafety = new CompetencyScore(emp.getId(), "C01", "T0", "knowledge", 40.0, "SYSTEM");
        scoreRepository.save(lowSafety);
        ProfileSummary blockedSummary = reportingService.refreshSummary(emp.getId());
        assertTrue(blockedSummary.isSafetyDutyBlocked());

        // Candidate home displays plain-language safety training banner
        mockMvc.perform(get("/").with(user(emp.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Safety Refresher Training Required")));

        // Closure refused while open safety gate remains
        mockMvc.perform(post("/results/" + emp.getId() + "/close-safety-gate")
                        .with(user(hod.getEmpId())).with(csrf())
                        .param("closureNotes", "Attempt early lift"))
                .andExpect(status().is3xxRedirection());
        assertTrue(summaryRepository.findById(emp.getId()).orElseThrow().isSafetyDutyBlocked());

        // Remediate C01 via EVENT pass (90% -> L5)
        scoreRepository.save(new CompetencyScore(emp.getId(), "C01", "EVENT", "knowledge", 90.0, "SYSTEM"));
        mockMvc.perform(post("/results/" + emp.getId() + "/close-safety-gate")
                        .with(user(hod.getEmpId())).with(csrf())
                        .param("closureNotes", "Passed EVENT CBT & checkride"))
                .andExpect(status().is3xxRedirection());

        ProfileSummary lifted = summaryRepository.findById(emp.getId()).orElseThrow();
        assertFalse(lifted.isSafetyDutyBlocked());
        assertNotNull(lifted.getSafetyGateClosedAt());
        assertEquals(hod.getEmpId(), lifted.getSafetyGateClosedBy());
    }

    @Test
    void hodRoleProfileApprovalWorkflowAndAccessControl() throws Exception {
        Employee cell = createUser("RPF-CELL", "cell", "HR", false, null);
        Employee hod = createUser("RPF-HOD", "hod", "Operations", false, null);
        Employee emp = createUser("RPF-EMP", "employee", "Operations", true, null);

        RoleProfile rp = roleProfileRepository.findByRoleFamilyCode("SC").stream().findFirst().orElseThrow();
        int origLevel = rp.getBaseLevel();
        int proposedLevel = origLevel >= 5 ? 4 : origLevel + 1;

        // The HoD sign-off queue was removed: a Cell change to a role profile applies straight away.
        mockMvc.perform(post("/admin/framework/role-profile")
                        .with(user(cell.getEmpId())).with(csrf())
                        .param("roleFamilyCode", rp.getRoleFamilyCode())
                        .param("competencyCode", rp.getCompetencyCode())
                        .param("baseLevel", String.valueOf(proposedLevel)))
                .andExpect(status().is3xxRedirection());

        // A regular employee cannot change it
        mockMvc.perform(post("/admin/framework/role-profile")
                        .with(user(emp.getEmpId())).with(csrf())
                        .param("roleFamilyCode", rp.getRoleFamilyCode())
                        .param("competencyCode", rp.getCompetencyCode())
                        .param("baseLevel", String.valueOf(origLevel)))
                .andExpect(status().isForbidden());

        // The old approvals page now leads to "Publish Results"
        mockMvc.perform(get("/admin/framework/approvals").with(user(hod.getEmpId())))
                .andExpect(status().is3xxRedirection());

        RoleProfile approved = roleProfileRepository.findById(rp.getId()).orElseThrow();
        assertEquals(RoleProfile.STATUS_APPROVED, approved.getApprovalStatus());
        assertEquals(proposedLevel, approved.getBaseLevel());
        assertNotNull(approved.getExpiresAt());
    }

    @Test
    void strictCspHeadersAndActuatorLockdownEnforced() throws Exception {
        Employee emp = createUser("HDR-EMP", "employee", "Operations", true, null);
        Employee admin = createUser("HDR-ADM", "superadmin", "IT", false, null);

        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("script-src 'self' 'unsafe-inline'"))))
                .andExpect(header().exists("Referrer-Policy"))
                .andExpect(header().exists("Permissions-Policy"));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/actuator/info").with(user(emp.getEmpId()).roles("EMPLOYEE")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/info").with(user(admin.getEmpId()).roles("SUPERADMIN")))
                .andExpect(status().isOk());
    }

    @Test
    void resourceUploadRejectsDisallowedExtensionAndSpoofedPdfMagicBytes() {
        Employee prog = createUser("UPL-PRG", "programmer", "IT", false, null);

        MockMultipartFile exeFile = new MockMultipartFile(
                "file", "payload.exe", "application/octet-stream", "MZfake".getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () ->
                resourceLibraryService.storeUpload(prog, "Bad Exe", "IT", "general", "D29", "REF", exeFile, ""));

        MockMultipartFile spoofedPdf = new MockMultipartFile(
                "file", "sop_fake.pdf", "application/pdf", "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () ->
                resourceLibraryService.storeUpload(prog, "Fake PDF", "Operations", "train_ops", "D01", "SOP-1", spoofedPdf, ""));
    }

    @Test
    void forcedPasswordRotationRedirectsUntilStrongPasswordSet() throws Exception {
        Employee emp = createUser("PWD-EMP", "employee", "Operations", true, "Temp@123456");
        emp.setMustChangePassword(true);
        employees.save(emp);

        mockMvc.perform(get("/").with(user(emp.getEmpId())))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/profile?forcePasswordChange=1"));

        // Weak password rejected, flag remains true
        mockMvc.perform(post("/profile/change-password")
                        .with(user(emp.getEmpId())).with(csrf())
                        .param("currentPassword", "Temp@123456")
                        .param("newPassword", "weak")
                        .param("confirmPassword", "weak"))
                .andExpect(status().is3xxRedirection());
        assertTrue(employees.findByEmpId(emp.getEmpId()).orElseThrow().isMustChangePassword());

        // Strong password clears flag
        mockMvc.perform(post("/profile/change-password")
                        .with(user(emp.getEmpId())).with(csrf())
                        .param("currentPassword", "Temp@123456")
                        .param("newPassword", "MetroStrong@2027")
                        .param("confirmPassword", "MetroStrong@2027"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/profile?pwdChanged=1"));
        assertFalse(employees.findByEmpId(emp.getEmpId()).orElseThrow().isMustChangePassword());
    }

    @Test
    void employeeImportMultipartDryRunAndCommitPlusOrgSevenKpisRender() throws Exception {
        Employee admin = createUser("IMP-ADM", "superadmin", "IT", false, null);
        String newEmpId = "CSV-" + UUID.randomUUID().toString().substring(0, 5).toUpperCase();
        String csv = "emp_id,name,department,designation,role_family,grade,location\n"
                + newEmpId + ",Imported Staff,Operations,Station Controller,SC,G1,Nagpur\n";
        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "staff.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/admin/employees/import")
                        .file(csvFile)
                        .param("dryRun", "true")
                        .with(user(admin.getEmpId())).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/employees/import"));
        assertTrue(employees.findByEmpId(newEmpId).isEmpty(), "Dry run must not persist row");

        MockMultipartFile commitCsv = new MockMultipartFile(
                "file", "staff.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/admin/employees/import")
                        .file(commitCsv)
                        .param("dryRun", "false")
                        .with(user(admin.getEmpId())).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/employees/import"));
        assertTrue(employees.findByEmpId(newEmpId).isPresent(), "Commit import must create employee");

        // Verify /dashboards/org renders 7 Steering Committee KPIs
        mockMvc.perform(get("/dashboards/org").with(user(admin.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Steering Committee Benchmark KPIs (7 Targets)")))
                .andExpect(content().string(containsString("Assessor Consistency")));
    }
}
