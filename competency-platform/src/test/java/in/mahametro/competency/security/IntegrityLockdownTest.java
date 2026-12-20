package in.mahametro.competency.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.delivery.DeliveryService;
import in.mahametro.competency.delivery.ExpiredAttemptSweeper;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.io.ByteArrayInputStream;
import java.time.LocalDateTime;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Phase 1 integrity rules: personal passwords, no-back navigation on the server, expiry sweep, tab limit. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class IntegrityLockdownTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired AssessmentTestRepository tests;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired DeliveryService deliveryService;
    @Autowired AttemptRepository attempts;
    @Autowired AttemptItemRepository attemptItems;
    @Autowired ExpiredAttemptSweeper sweeper;

    private Employee admin() {
        Employee a = new Employee("LCK-ADM-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), "Lock Admin");
        a.setAccountCategory(Employee.CAT_SYSTEM_ADMIN);
        a.setAssessee(false);
        a = employees.save(a);
        employeeRoles.save(new EmployeeRole(a.getId(), "superadmin", "ALL", "", "test"));
        return a;
    }

    @Test
    void adminCreatedAccountGetsPersonalPasswordAndMustChangeIt() throws Exception {
        Employee admin = admin();
        String newId = "LCK-NEW-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        mockMvc.perform(post("/admin/employees/create").with(user(admin.getEmpId())).with(csrf())
                        .param("empId", newId).param("nameEn", "New Person"))
                .andExpect(status().is3xxRedirection());
        Employee created = employees.findByEmpId(newId).orElseThrow();
        assertTrue(created.isMustChangePassword());
        assertNotNull(created.getPasswordHash());
        assertFalse(passwordEncoder.matches("Metro@2026", created.getPasswordHash()));
    }

    @Test
    void adminCreateRejectsWeakChosenPassword() throws Exception {
        Employee admin = admin();
        String newId = "LCK-WEAK-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        mockMvc.perform(post("/admin/employees/create").with(user(admin.getEmpId())).with(csrf())
                        .param("empId", newId).param("nameEn", "Weak Person").param("tempPassword", "abc123"))
                .andExpect(status().is3xxRedirection());
        assertTrue(employees.findByEmpId(newId).isEmpty());
    }

    @Test
    void firstSignInSlipsGiveEachAccountItsOwnPassword() throws Exception {
        Employee admin = admin();
        String dept = "SlipDept" + UUID.randomUUID().toString().substring(0, 4);
        Employee a = new Employee("LCK-SLIP-A-" + dept, "Slip A");
        a.setDepartment(dept);
        a = employees.save(a);
        Employee b = new Employee("LCK-SLIP-B-" + dept, "Slip B");
        b.setDepartment(dept);
        b = employees.save(b);

        byte[] xlsx = mockMvc.perform(post("/admin/employees/issue-credentials").with(user(admin.getEmpId())).with(csrf())
                        .param("department", dept))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        String pwdA;
        String pwdB;
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = wb.getSheetAt(0);
            assertEquals(3, sheet.getPhysicalNumberOfRows());
            pwdA = sheet.getRow(1).getCell(4).getStringCellValue();
            pwdB = sheet.getRow(2).getCell(4).getStringCellValue();
        }
        assertNotEquals(pwdA, pwdB);
        Employee savedA = employees.findById(a.getId()).orElseThrow();
        assertTrue(passwordEncoder.matches(pwdA, savedA.getPasswordHash()));
        assertTrue(savedA.isMustChangePassword());
        assertTrue(passwordEncoder.matches(pwdB, employees.findById(b.getId()).orElseThrow().getPasswordHash()));
    }

    @Test
    void noBackTestFreezesEarlierAnswersOnTheServer() {
        Employee cand = employees.save(new Employee("LCK-CAND-" + System.nanoTime(), "No Back Candidate"));
        AssessmentTest t = new AssessmentTest("LCK-T-" + System.nanoTime(), "No back test", AssessmentTest.KIND_T0, 30);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        t.setTargetType(AssessmentTest.TARGET_ALL);
        t.setAllowBack(false);
        t.setItemsPerCompetency(10);
        t.setMaxItems(10);
        t = tests.save(t);
        for (int i = 0; i < 3; i++) {
            Question q = new Question("LCK-Q-" + i + "-" + System.nanoTime(), "C01", "Question " + i, "AUTHOR");
            q.setTopicNo("LCK-" + i + "-" + System.nanoTime());
            q.setStatus(Question.APPROVED);
            q = questions.save(q);
            options.save(new QuestionOption(q.getId(), 0, "Right", true));
            options.save(new QuestionOption(q.getId(), 1, "Wrong", false));
        }

        Attempt attempt = deliveryService.startOrResumeAttempt(t.getId(), cand);
        int total = deliveryService.getItems(attempt.getId()).size();
        assertTrue(total >= 2);

        // Second start for the same person resumes the same attempt instead of opening a new one.
        assertEquals(attempt.getId(), deliveryService.startOrResumeAttempt(t.getId(), cand).getId());

        assertEquals(2, deliveryService.resolveNavigation(attempt, 2, total));
        Attempt reloaded = attempts.findById(attempt.getId()).orElseThrow();
        assertEquals(2, reloaded.getFurthestPos());
        // Asking for question 1 again is refused: the server keeps the candidate on question 2.
        assertEquals(2, deliveryService.resolveNavigation(reloaded, 1, total));

        deliveryService.recordAnswer(attempt.getId(), cand, 1, "999", "", 5);
        String saved = attemptItems.findByAttemptIdOrderByPositionAsc(attempt.getId()).get(0).getSelectedOptions();
        assertTrue(saved == null || saved.isBlank());
    }

    @Test
    void sweeperSubmitsAttemptsWhoseTimeRanOut() {
        Employee cand = employees.save(new Employee("LCK-SWP-" + System.nanoTime(), "Sweep Candidate"));
        AssessmentTest t = new AssessmentTest("LCK-S-" + System.nanoTime(), "Sweep test", AssessmentTest.KIND_T0, 30);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        t.setTargetType(AssessmentTest.TARGET_ALL);
        t = tests.save(t);
        Attempt a = attempts.save(new Attempt(t.getId(), cand.getId(), "T0", 1L, LocalDateTime.now().minusMinutes(10)));

        int submitted = sweeper.sweep(LocalDateTime.now());

        assertTrue(submitted >= 1);
        assertFalse(attempts.findById(a.getId()).orElseThrow().isInProgress());
    }
}
