package in.mahametro.competency.questions;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.core.NumberingService;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.DeliveryService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.framework.SubCompetency;
import in.mahametro.competency.framework.SubCompetencyRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Phase 2: item codes, question set numbers, instances, tagging and the near-duplicate check. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ItemModelPhase2Test {

    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired QuestionTaggingService tagging;
    @Autowired QuestionQualityValidator validator;
    @Autowired SubCompetencyRepository subs;
    @Autowired NumberingService numbering;
    @Autowired DeliveryService delivery;
    @Autowired AttemptItemRepository attemptItems;
    @Autowired AssessmentTestRepository tests;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired MockMvc mockMvc;

    private Question draft(String competency, String stem) {
        Question q = new Question("TMP-" + UUID.randomUUID().toString().substring(0, 8), competency, stem, "AUTHOR");
        q.setStatus(Question.DRAFT);
        return questions.save(q);
    }

    @Test
    void numberingNeverRepeats() {
        String key = "TEST:" + UUID.randomUUID();
        assertEquals(1, numbering.next(key));
        assertEquals(2, numbering.next(key));
        assertEquals(3, numbering.next(key));
    }

    @Test
    void taggingGivesAnSrsItemCodeAndRespectsMaxDod() {
        Question q = draft("D07", "A train reports a brake fault while approaching a station platform.");
        assertNull(tagging.apply(q, "D07.3", null, null, 4, "equipment", "TESTER"));
        assertTrue(q.getCode().matches("D07\\.3-4-\\d{4}"), q.getCode());
        assertTrue(q.hasStructuredCode());
        assertEquals(4, q.getDod());
        assertEquals(4, q.getTargetLevel());
        assertEquals("equipment", q.getContentCategory());

        // Changing the DoD before approval gives a matching code.
        assertNull(tagging.apply(q, "D07.3", null, null, 3, "equipment", "TESTER"));
        assertTrue(q.getCode().startsWith("D07.3-3-"), q.getCode());

        // After approval the code stays fixed.
        q.setStatus(Question.APPROVED);
        String approvedCode = q.getCode();
        assertNull(tagging.apply(q, "D07.3", null, null, 2, "equipment", "TESTER"));
        assertEquals(approvedCode, q.getCode());
        assertEquals("D07.3-3-0001".length(), approvedCode.length());

        // A sub-competency of another competency is refused.
        assertNotNull(tagging.apply(q, "D08.1", null, null, 2, null, "TESTER"));

        // A DoD above the sub-competency's maximum is refused (FR-28).
        SubCompetency capped = subs.findAll().stream().filter(s -> s.getMaxDod() == 2).findFirst().orElseThrow();
        Question low = draft(capped.getCompetencyCode(), "Some situation for a capped sub-competency.");
        String error = tagging.apply(low, capped.getCode(), null, null, 3, null, "TESTER");
        assertNotNull(error);
        assertTrue(error.contains("maximum DoD 2"), error);
        assertNull(low.getSubCompetencyCode(), "nothing changes when a check fails");
    }

    @Test
    void lifecycleReadsInSrsWords() {
        Question q = draft("C01", "Stem");
        assertEquals("Draft", q.getLifecycleStage());
        q.setOrigin("ai_draft");
        assertEquals("AI draft", q.getLifecycleStage());
        q.setStatus(Question.SUBMITTED);
        assertEquals("SME review", q.getLifecycleStage());
        q.setStatus(Question.APPROVED);
        assertEquals("Active", q.getLifecycleStage());
        q.setStatus(Question.CHANGES_REQUESTED);
        assertEquals("Under revision", q.getLifecycleStage());
        q.setVersionNo(3);
        assertEquals(q.getCode() + "v3", q.getDisplayCode());
    }

    @Test
    void nearDuplicateStemsAreFlaggedButVariationsAreNot() {
        String stem = "During peak hours a passenger falls on the track at platform two while a train approaches the station";
        Question first = draft("C01", stem);
        first.setStatus(Question.APPROVED);
        questions.save(first);

        Question copy = new Question("TMP-COPY", "C01", stem + ".", "AUTHOR");
        List<QuestionQualityValidator.RuleViolation> v = validator.validate(copy, List.of());
        assertTrue(v.stream().anyMatch(x -> "DUP".equals(x.getRuleId()) && x.isWarn()), v.toString());

        Question variation = new Question("TMP-VAR", "C01", stem + ".", "AUTHOR");
        variation.setParentId(first.getId());
        assertFalse(validator.validate(variation, List.of()).stream().anyMatch(x -> "DUP".equals(x.getRuleId())));

        Question different = new Question("TMP-DIFF", "C01",
                "The station lift stops between floors with two passengers inside and the alarm sounding", "AUTHOR");
        assertFalse(validator.validate(different, List.of()).stream().anyMatch(x -> "DUP".equals(x.getRuleId())));
    }

    @Test
    void singleItemWithFourOptionsGetsPoolWarning() {
        Question q = draft("C01", "Stem");
        q.setQtype("single");
        List<QuestionOption> four = List.of(
                new QuestionOption(1L, q.getId(), 1, "A", "", true, ""),
                new QuestionOption(2L, q.getId(), 2, "B", "", false, "m"),
                new QuestionOption(3L, q.getId(), 3, "C", "", false, "m"),
                new QuestionOption(4L, q.getId(), 4, "D", "", false, "m"));
        assertTrue(validator.validate(q, four).stream()
                .anyMatch(x -> "R4".equals(x.getRuleId()) && x.isWarn() && x.getMessage().contains("D1")));
    }

    @Test
    void officialPaperGetsQuestionSetNumberInstancesAndFourOfSixOptions() {
        Employee candidate = new Employee("CAND-P2-" + UUID.randomUUID().toString().substring(0, 6), "Phase Two Candidate");
        candidate.setDepartment("Operations");
        candidate.setRoleFamilyCode("SC");
        candidate = employees.save(candidate);

        AssessmentTest test = new AssessmentTest("T-P2-" + UUID.randomUUID().toString().substring(0, 6), "Phase 2 paper",
                AssessmentTest.KIND_T0, 60);
        test.setStatus(AssessmentTest.STATUS_PUBLISHED);
        test.setTargetType(AssessmentTest.TARGET_ALL);
        test.setItemsPerCompetency(500);
        test.setMaxItems(5000);
        test = tests.save(test);

        Question q = new Question("TMP-POOL-" + UUID.randomUUID().toString().substring(0, 6), "B01",
                "Pool item stem for the phase two paper", "AUTHOR");
        q.setStatus(Question.APPROVED);
        q.setTargetLevel(3);
        q = questions.save(q);
        options.save(new QuestionOption(q.getId(), 1, "Right answer", "", true, ""));
        for (int i = 2; i <= 6; i++) {
            options.save(new QuestionOption(q.getId(), i, "Wrong answer " + i, "", false, "m"));
        }

        Attempt attempt = delivery.startOrResumeAttempt(test.getId(), candidate);
        assertNotNull(attempt.getQuestionSetNo());
        assertTrue(attempt.getQuestionSetNo().matches("SC-F-\\d{4}H[12]-\\d{6}"), attempt.getQuestionSetNo());

        List<AttemptItem> items = attemptItems.findByAttemptIdOrderByPositionAsc(attempt.getId());
        assertFalse(items.isEmpty());
        for (AttemptItem item : items) {
            assertNotNull(item.getInstanceCode());
            assertTrue(item.getInstanceCode().endsWith(String.format("-I%06d", item.getId())), item.getInstanceCode());
        }
        Long poolId = q.getId();
        AttemptItem poolItem = items.stream().filter(i -> poolId.equals(i.getQuestionId())).findFirst().orElseThrow();
        String[] shown = poolItem.getShuffledOptionIds().split(",");
        assertEquals(4, shown.length);
        Long correctId = options.findByQuestionIdOrderByOrdAsc(poolId).get(0).getId();
        assertTrue(List.of(shown).contains(String.valueOf(correctId)));
    }

    @Test
    void cellCanTagItemsInBulkAndSeeStructureInTheEditor() throws Exception {
        Employee cell = new Employee("CELL-" + UUID.randomUUID().toString().substring(0, 6), "Cell User");
        cell.setDepartment("Operations");
        cell.setAssessee(false);
        cell.setAccountCategory(Employee.CAT_GOVERNANCE_STAFF);
        cell = employees.save(cell);
        employeeRoles.save(new EmployeeRole(cell.getId(), "cell", "ALL", "", "test"));

        Question q = draft("D07", "A brake fault is reported by the train operator near the depot entry signal.");

        mockMvc.perform(get("/questions/tagging").param("competency", "D07").with(user(cell.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(q.getCode())))
                .andExpect(content().string(containsString("D07.3")));

        mockMvc.perform(post("/questions/tagging").with(user(cell.getEmpId())).with(csrf())
                        .param("competency", "D07")
                        .param("qid", String.valueOf(q.getId()))
                        .param("sub", "D07.3")
                        .param("dod", "4")
                        .param("cat", "equipment"))
                .andExpect(status().is3xxRedirection());
        Question tagged = questions.findById(q.getId()).orElseThrow();
        assertEquals("D07.3", tagged.getSubCompetencyCode());
        assertTrue(tagged.getCode().startsWith("D07.3-4-"), tagged.getCode());

        mockMvc.perform(get("/questions/" + q.getId() + "/edit").with(user(cell.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Competency structure")))
                .andExpect(content().string(containsString("New option")));
    }

    @Test
    void ordinaryStaffCannotOpenTheTaggingPage() throws Exception {
        Employee staff = new Employee("STAFF-" + UUID.randomUUID().toString().substring(0, 6), "Staff");
        staff.setDepartment("Operations");
        staff = employees.save(staff);
        mockMvc.perform(get("/questions/tagging").with(user(staff.getEmpId())))
                .andExpect(status().isForbidden());
    }
}
