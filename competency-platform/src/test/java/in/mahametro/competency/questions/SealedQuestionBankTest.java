package in.mahametro.competency.questions;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.core.ContentCipher;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Phase 2: exam items are sealed after approval, encrypted at rest, and never mixed with practice. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SealedQuestionBankTest {

    @Autowired MockMvc mockMvc;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired JdbcTemplate jdbc;
    @Autowired QuestionContentEncryptor encryptor;

    private Employee superAdmin() {
        Employee a = new Employee("SEAL-ADM-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), "Seal Admin");
        a.setAccountCategory(Employee.CAT_SYSTEM_ADMIN);
        a.setAssessee(false);
        a = employees.save(a);
        employeeRoles.save(new EmployeeRole(a.getId(), "superadmin", "ALL", "", "test"));
        return a;
    }

    private Question approved(String stem, String pool) {
        Question q = new Question("SEAL-" + UUID.randomUUID().toString().substring(0, 8), "C01", stem, "AUTHOR");
        q.setTopicNo("safety_fire");
        q.setPool(pool);
        q.setStatus(Question.APPROVED);
        q = questions.save(q);
        options.save(new QuestionOption(q.getId(), 0, "SEALED_OPTION_TEXT_" + q.getId(), true));
        return q;
    }

    @Test
    void questionTextIsEncryptedInTheDatabaseButReadableInTheApp() {
        assertTrue(ContentCipher.isEnabled());
        Question q = approved("PLAIN_STEM_VISIBLE_ONLY_IN_APP", "exam");
        questions.flush();
        String raw = jdbc.queryForObject("SELECT stem_en FROM question WHERE id = ?", String.class, q.getId());
        assertTrue(raw.startsWith(ContentCipher.PREFIX));
        assertFalse(raw.contains("PLAIN_STEM"));
        String rawOpt = jdbc.queryForObject("SELECT text_en FROM question_option WHERE question_id = ?", String.class, q.getId());
        assertTrue(rawOpt.startsWith(ContentCipher.PREFIX));
        questions.flush();
        assertEquals("PLAIN_STEM_VISIBLE_ONLY_IN_APP", ContentCipher.decrypt(raw));
    }

    @Test
    void startUpEncryptorSealsRowsWrittenInPlainText() {
        Question q = approved("will be overwritten", "exam");
        questions.flush();
        jdbc.update("UPDATE question SET stem_en = ? WHERE id = ?", "LEGACY_PLAIN_TEXT", q.getId());
        assertTrue(encryptor.encryptAll() >= 1);
        String raw = jdbc.queryForObject("SELECT stem_en FROM question WHERE id = ?", String.class, q.getId());
        assertTrue(raw.startsWith(ContentCipher.PREFIX));
        assertEquals("LEGACY_PLAIN_TEXT", ContentCipher.decrypt(raw));
    }

    @Test
    void evenTheSuperAdminCannotReadOrEditASealedItem() throws Exception {
        Employee admin = superAdmin();
        Question q = approved("TOP_SECRET_EXAM_WORDING", "exam");
        questions.flush();

        mockMvc.perform(get("/questions/" + q.getId()).with(user(admin.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Sealed exam item")))
                .andExpect(content().string(not(containsString("TOP_SECRET_EXAM_WORDING"))))
                .andExpect(content().string(not(containsString("SEALED_OPTION_TEXT_"))));

        mockMvc.perform(get("/questions/" + q.getId() + "/edit").with(user(admin.getEmpId())))
                .andExpect(status().isForbidden());

        // Searching the bank by words cannot be used to probe sealed wording either.
        mockMvc.perform(get("/questions").param("q", "top_secret_exam").with(user(admin.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(q.getCode()))));
    }

    @Test
    void practiceDrillsNeverServeExamItems() throws Exception {
        Employee cand = employees.save(new Employee("SEAL-CAND-" + System.nanoTime(), "Seal Candidate"));
        approved("EXAM_ONLY_ITEM_TEXT", "exam");
        approved("PRACTICE_ITEM_TEXT", "practice");
        questions.flush();

        mockMvc.perform(get("/practice/start").param("topic", "safety_fire").param("limit", "100")
                        .with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("EXAM_ONLY_ITEM_TEXT"))));
    }

    @Test
    void poolIsAlwaysExactlyOneOfExamOrPractice() {
        Question q = new Question("SEAL-POOL", "C01", "x", "A");
        q.setPool("both");
        assertEquals("exam", q.getPool());
        q.setPool("practice");
        assertEquals("practice", q.getPool());
        assertTrue(QuestionSeal.isPracticePool(q));
        q.setStatus(Question.APPROVED);
        assertFalse(QuestionSeal.sealed(q));
        q.setPool("exam");
        assertTrue(QuestionSeal.sealed(q));
    }
}
