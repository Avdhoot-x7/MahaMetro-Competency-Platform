package in.mahametro.competency.questions;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.framework.SubCompetency;
import in.mahametro.competency.framework.SubCompetencyRepository;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Phase 3: review routes, the review desk, generation inputs, duplicates, unit templates and the report. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.review.multi-stage=true")
@Transactional
class ReviewPipelinePhase3Test {

    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired QuestionWorkflowService workflow;
    @Autowired ReviewRoutes routes;
    @Autowired ReviewFeedbackService feedback;
    @Autowired QuestionQualityValidator validator;
    @Autowired AiQuestionGeneratorService generator;
    @Autowired QuestionImportService importer;
    @Autowired UnitTemplateService unitTemplates;
    @Autowired SubCompetencyRepository subs;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired MockMvc mockMvc;

    private Employee sme1;
    private Employee sme2;
    private Employee linguist;
    private Employee cell;

    private Employee person(String prefix, String role, String scopeType, String scopeValue) {
        Employee e = new Employee(prefix + "-" + UUID.randomUUID().toString().substring(0, 6), prefix + " User");
        e.setDepartment("Operations");
        e.setAssessee(false);
        e.setAccountCategory(Employee.CAT_GOVERNANCE_STAFF);
        e = employees.save(e);
        employeeRoles.save(new EmployeeRole(e.getId(), role, scopeType, scopeValue, "test"));
        return e;
    }

    @BeforeEach
    void people() {
        sme1 = person("SMEA", "subject_expert", "COMPETENCY", "D07");
        employeeRoles.save(new EmployeeRole(sme1.getId(), "subject_expert", "COMPETENCY", "B01", "test"));
        sme2 = person("SMEB", "subject_expert", "COMPETENCY", "D07");
        employeeRoles.save(new EmployeeRole(sme2.getId(), "subject_expert", "COMPETENCY", "B01", "test"));
        linguist = person("LANG", "language_editor", "ALL", "");
        cell = person("CELL", "cell", "ALL", "");
    }

    private Question submitted(String competency, String sub, String pool, String stem) {
        Question q = new Question("TMP-" + UUID.randomUUID().toString().substring(0, 8), competency, stem, "AUTHOR");
        q.setSubCompetencyCode(sub);
        q.setDod(3);
        q.setPool(pool);
        q.setStatus(Question.SUBMITTED);
        q = questions.save(q);
        options.save(new QuestionOption(q.getId(), 0, "Stop and report the fault", "", true, ""));
        options.save(new QuestionOption(q.getId(), 1, "Continue to the next station", "", false, "Speed over safety"));
        return q;
    }

    @Test
    void safetyCriticalExamItemNeedsTwoSmesLanguageAndCell() {
        Question q = submitted("D07", "D07.3", "exam", "Brake pressure falls at the depot exit; what does the operator do?");
        assertTrue(routes.isSafetyCritical(q));
        assertEquals(ReviewRoutes.STAGE_SME, routes.stage(q));

        q = workflow.approve(sme1, q.getId(), "key checked");
        assertEquals(Question.SUBMITTED, q.getStatus());
        assertEquals(ReviewRoutes.STAGE_SECOND, routes.stage(q));
        assertEquals("Second SME review (safety-critical)", routes.stageLabel(q));

        Long id = q.getId();
        assertThrows(WorkflowException.class, () -> workflow.approve(sme1, id, "again"), "the same SME cannot sign twice");

        q = workflow.approve(sme2, id, "independent check");
        assertEquals(ReviewRoutes.STAGE_LANGUAGE, routes.stage(q));
        assertThrows(WorkflowException.class, () -> workflow.approve(sme2, id, "not a linguist"));

        q = workflow.approve(linguist, id, "Marathi fine");
        assertEquals(ReviewRoutes.STAGE_CELL, routes.stage(q));
        assertThrows(WorkflowException.class, () -> workflow.approve(linguist, id, "not the Cell"));

        q = workflow.approve(cell, id, "final");
        assertEquals(Question.APPROVED, q.getStatus());
        assertNull(routes.stage(q));
        assertEquals(sme1.getEmpId(), q.getSme1EmpId());
        assertEquals(sme2.getEmpId(), q.getSme2EmpId());
        assertEquals(linguist.getEmpId(), q.getLanguageEmpId());
    }

    @Test
    void practiceItemNeedsOneSmeAndTheLanguageEditor() {
        Question q = submitted("B01", "B01.2", "practice", "Two seniors give you conflicting instructions at handover.");
        assertEquals(1, routes.reviewersRequired(q));
        q = workflow.approve(sme1, q.getId(), "");
        assertEquals(ReviewRoutes.STAGE_LANGUAGE, routes.stage(q));
        q = workflow.approve(linguist, q.getId(), "");
        assertEquals(Question.APPROVED, q.getStatus(), "practice items skip Cell approval (the Cell samples 10%)");
    }

    @Test
    void sendingBackClearsEverySignOff() {
        Question q = submitted("B01", "B01.2", "exam", "A colleague misses the shift briefing; what do you share?");
        q = workflow.approve(sme1, q.getId(), "");
        q = workflow.approve(sme2, q.getId(), "");
        assertNotNull(q.getSme2EmpId());
        q = workflow.languageSendBack(linguist, q.getId(), "Marathi option 2 does not match");
        assertEquals(Question.CHANGES_REQUESTED, q.getStatus());
        assertNull(q.getSme1EmpId());
        assertNull(q.getSme2EmpId());
    }

    @Test
    void reviewDeskShowsSourceAndRecordsReasonCodes() throws Exception {
        Question q = submitted("D07", "D07.3", "exam", "The brake test at the depot exit shows 4.5 bar. What now?");
        q.setSourceExcerpt("If the brake pressure falls below 5 bar, the train must not leave the depot.");
        questions.save(q);

        mockMvc.perform(get("/questions/review-desk").with(user(sme1.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("SME review")));
        mockMvc.perform(get("/questions/review-desk/" + q.getId()).with(user(sme1.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("must not leave the depot")))
                .andExpect(content().string(containsString("Wrong options are not real mistakes")));

        mockMvc.perform(post("/questions/review-desk/" + q.getId()).with(user(sme1.getEmpId())).with(csrf())
                        .param("decision", "REJECT"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("errorMsg", containsString("Choose a reason")));
        assertEquals(Question.SUBMITTED, questions.findById(q.getId()).orElseThrow().getStatus());

        mockMvc.perform(post("/questions/review-desk/" + q.getId()).with(user(sme1.getEmpId())).with(csrf())
                        .param("decision", "REJECT").param("reasonCode", "WEAK_DISTRACTOR")
                        .param("comment", "Option B is never chosen by real staff"))
                .andExpect(status().is3xxRedirection());
        assertEquals(Question.REJECTED, questions.findById(q.getId()).orElseThrow().getStatus());
        List<QuestionReviewNote> notes = feedback.history(q.getId());
        assertEquals(1, notes.size());
        assertEquals("WEAK_DISTRACTOR", notes.get(0).getReasonCode());

        String prompt = feedback.promptFeedback("D07", "D07.3");
        assertTrue(prompt.contains("Wrong options are not real mistakes (R3) (1)"), prompt);
        assertTrue(prompt.contains("never chosen by real staff"), prompt);
    }

    @Test
    void staffCannotOpenTheReviewDesk() throws Exception {
        Employee staff = new Employee("STAFF-" + UUID.randomUUID().toString().substring(0, 6), "Staff");
        staff.setDepartment("Operations");
        staff = employees.save(staff);
        mockMvc.perform(get("/questions/review-desk").with(user(staff.getEmpId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void subCompetencyDrivesGenerationInputs() {
        SubCompetency sub = subs.findById("D07.1").orElseThrow(); // max DoD 3
        sub.setMisconceptions("Brake isolation is safe while moving\nEmergency brake resets itself");
        sub.setReferenceDocs("RS Manual ch. 4 Brakes\nSOP-RS-12");
        subs.save(sub);

        AiQuestionGeneratorService.StudioRequest req = new AiQuestionGeneratorService.StudioRequest();
        req.competencyCode = "C01";
        req.subCompetencyCode = "D07.1";
        req.targetLevel = 5;
        List<String> logs = new ArrayList<>();
        assertNull(generator.applySubCompetencyInputs(req, logs));
        assertEquals("D07", req.competencyCode);
        assertEquals(3, req.targetLevel, "capped at the unit's max DoD");
        assertEquals(List.of("Brake isolation is safe while moving", "Emergency brake resets itself"), req.misconceptions);
        assertTrue(req.referenceText.contains("SOP-RS-12"));
        assertEquals("RS Manual ch. 4 Brakes", req.sourceRef);

        AiQuestionGeneratorService.StudioRequest bad = new AiQuestionGeneratorService.StudioRequest();
        bad.subCompetencyCode = "Z99.9";
        assertNotNull(generator.applySubCompetencyInputs(bad, new ArrayList<>()));
    }

    @Test
    void duplicatesOfBankItemsAreRefused() {
        Question active = new Question("DUP-" + UUID.randomUUID().toString().substring(0, 6), "B01",
                "During an evacuation your team is two people short; who do you send to the platform first?", "AUTHOR");
        active.setSubCompetencyCode("B01.5");
        active.setStatus(Question.APPROVED);
        active = questions.save(active);
        options.save(new QuestionOption(active.getId(), 0, "The trained fire warden", "", true, ""));

        Question same = new Question("NEW-1", "B01", active.getStemEn(), "AUTHOR");
        assertTrue(validator.findGenerationDuplicate(same,
                List.of(new QuestionOption(null, 0, "The trained fire warden", "", true, ""))).isPresent());

        Question alike = new Question("NEW-2", "B01",
                "During an evacuation your team is two people short; who do you send to the platform first today?", "AUTHOR");
        alike.setSubCompetencyCode("B01.5");
        assertTrue(validator.findGenerationDuplicate(alike, List.of()).orElse("").contains("alike to Active item"));

        alike.setSubCompetencyCode("B01.1");
        assertTrue(validator.findGenerationDuplicate(alike, List.of()).isEmpty(), "another unit is not compared");
    }

    @Test
    void unitTemplateRoundTripTagsRowsAndChecksTheUnit() throws Exception {
        byte[] template = unitTemplates.template("B01.2");
        byte[] filled;
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(template))) {
            Sheet meta = wb.getSheet(QuestionImportService.META_SHEET);
            assertEquals(QuestionImportService.TEMPLATE_VERSION, meta.getRow(0).getCell(1).getStringCellValue());
            assertEquals("B01.2", meta.getRow(1).getCell(1).getStringCellValue());
            assertTrue(wb.isSheetHidden(wb.getSheetIndex(meta)));
            assertTrue(wb.getSheetAt(0).getDataValidations().size() >= 3, "drop-downs for format, DoD and category");

            Sheet sheet = wb.getSheetAt(0);
            fill(sheet.getRow(1) == null ? sheet.createRow(1) : sheet.getRow(1), "B1-T1", "4",
                    "The OCC and the station controller give you conflicting priorities during a delay; what first?");
            fill(sheet.createRow(2), "B1-T2", "5",
                    "A maintenance team asks for a block while the station needs the line; how do you sequence it?");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            filled = out.toByteArray();
        }

        ImportReport wrongComp = importer.importFile(cell, "D07", "exam", new ByteArrayInputStream(filled));
        assertEquals(0, wrongComp.getCreated());
        assertTrue(wrongComp.getErrors().get(0).contains("unit B01.2"), wrongComp.getErrors().toString());

        ImportReport report = importer.importFile(cell, "B01", "exam", new ByteArrayInputStream(filled));
        assertEquals(1, report.getCreated(), report.getErrors().toString());
        assertTrue(report.getErrors().get(0).contains("above the maximum DoD 4"), report.getErrors().toString());
        Question imported = questions.findByCompetencyCodeOrderByIdAsc("B01").stream()
                .filter(x -> x.getTopicNo().equals("B1-T1")).findFirst().orElseThrow();
        assertEquals("B01.2", imported.getSubCompetencyCode());
        assertEquals(4, imported.getDod());
        assertTrue(imported.getCode().matches("B01\\.2-4-\\d{4}"), imported.getCode());
        assertEquals(6, options.findByQuestionIdOrderByOrdAsc(imported.getId()).size(), "1 correct + 5 wrong");
        assertTrue(Question.SUBMITTED.equals(imported.getStatus()) || Question.DRAFT.equals(imported.getStatus()),
                "accepted rows go to review only");

        ImportReport again = importer.importFile(cell, "B01", "exam", new ByteArrayInputStream(filled));
        assertTrue(again.getErrors().stream().anyMatch(e -> e.contains("already in the bank") || e.contains("duplicate")),
                again.getErrors().toString());

        byte[] export = unitTemplates.export("B01.2");
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(export))) {
            Row row = wb.getSheetAt(0).getRow(1);
            assertEquals(imported.getDisplayCode(), row.getCell(UnitTemplateService.col("Item code")).getStringCellValue());
        }
        ImportReport reimport = importer.importFile(cell, "B01", "exam", new ByteArrayInputStream(export));
        assertEquals(0, reimport.getCreated());
        assertTrue(reimport.getErrors().get(0).contains("bank item"), reimport.getErrors().toString());
    }

    private static void fill(Row row, String topic, String dod, String stem) {
        set(row, "Sr. No", "1");
        set(row, "Sub-competency", "B01.2");
        set(row, "DoD", dod);
        set(row, "Content category", "sjt");
        set(row, "Question Type", "single");
        set(row, "Topic Number", topic);
        set(row, "Question (Text Only)", stem);
        set(row, "Correct Answer 1", "Follow the OCC instruction and inform the station controller");
        set(row, "Wrong Answer 1", "Follow whoever called last");
        set(row, "Wrong Answer 2", "Wait until both agree before acting");
        set(row, "Wrong Answer 3", "Ask the passengers to decide");
        set(row, "Wrong Answer 4", "Do both at the same time");
        set(row, "Wrong Answer 5", "Leave the post to sort it out in person");
        set(row, "Source ref", "SOP-OCC-3");
    }

    private static void set(Row row, String heading, String value) {
        row.createCell(UnitTemplateService.col(heading)).setCellValue(value);
    }

    @Test
    void productionReportShowsTheWeekAndCapacity() throws Exception {
        submitted("D07", "D07.3", "exam", "Report item stem for the production report check one.");
        mockMvc.perform(get("/questions/production-report").with(user(cell.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Weekly production report")))
                .andExpect(content().string(containsString("SME review")))
                .andExpect(content().string(containsString("D07.3")));
        mockMvc.perform(get("/questions/unit-template/B01.2").with(user(cell.getEmpId())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/questions/unit-template/Z99.9").with(user(cell.getEmpId())))
                .andExpect(status().isNotFound());
    }
}
