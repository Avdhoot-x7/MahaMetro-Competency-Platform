package in.mahametro.competency.questions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

/** Excel upload by a programmer, then approval by a subject expert. */
@SpringBootTest
@ActiveProfiles("test")
class QuestionWorkflowTests {

    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired QuestionImportService importer;
    @Autowired QuestionWorkflowService workflow;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;

    private Employee person(String empId, String role, String scopeType, String scopeValue) {
        Employee employee = employees.save(new Employee(empId, empId));
        employeeRoles.save(new EmployeeRole(employee.getId(), role, scopeType, scopeValue, "test"));
        return employee;
    }

    /** Column number of a heading in the upload template, so the tests follow the template's layout. */
    private static int c(String heading) {
        for (int i = 0; i < QuestionImportService.HEADINGS.length; i++) {
            if (QuestionImportService.HEADINGS[i].equals(heading)) return i;
        }
        throw new IllegalArgumentException("No heading " + heading);
    }

    /** Builds an upload file: each row is topic, variation, question text, correct answers, wrong answers. */
    private ByteArrayInputStream workbook(String[][] rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet();
            Row header = sheet.createRow(0);
            for (int i = 0; i < QuestionImportService.HEADINGS.length; i++) {
                header.createCell(i).setCellValue(QuestionImportService.HEADINGS[i]);
            }
            int ext = QuestionImportService.HEADINGS.length;
            header.createCell(ext + 1).setCellValue("Source Ref");
            header.createCell(ext + 2).setCellValue("Rationale EN");
            header.createCell(ext + 3).setCellValue("Rationale MR");
            for (int i = 1; i <= 4; i++) header.createCell(ext + 3 + i).setCellValue("Correct Answer MR " + i);
            for (int i = 1; i <= 3; i++) header.createCell(ext + 7 + i).setCellValue("Wrong Answer MR " + i);
            for (int i = 1; i <= 3; i++) header.createCell(ext + 10 + i).setCellValue("Misconception " + i);

            for (int r = 0; r < rows.length; r++) {
                Row row = sheet.createRow(r + 1);
                row.createCell(0).setCellValue(r + 1);
                row.createCell(c("Used For (Exam / Practice)")).setCellValue("Exam");
                row.createCell(c("Topic Number")).setCellValue(rows[r][0]);
                row.createCell(c("Variation Number")).setCellValue(rows[r][1]);
                row.createCell(c("Question (Text Only)")).setCellValue(rows[r][2]);
                String[] correct = rows[r][3].isEmpty() ? new String[0] : rows[r][3].split(";");
                for (int i = 0; i < correct.length; i++) {
                    row.createCell(c("Correct Answer " + (i + 1))).setCellValue(correct[i]);
                    row.createCell(ext + 4 + i).setCellValue("मराठी अचूक पर्याय " + (i + 1));
                }
                String[] wrong = rows[r][4].isEmpty() ? new String[0] : rows[r][4].split(";");
                for (int i = 0; i < wrong.length; i++) {
                    row.createCell(c("Wrong Answer " + (i + 1))).setCellValue(wrong[i]);
                    row.createCell(ext + 8 + i).setCellValue("मराठी चुकीचा पर्याय " + (i + 1));
                    row.createCell(ext + 11 + i).setCellValue("Operational misconception " + (i + 1));
                }
                row.createCell(c("Time in seconds")).setCellValue(45);
                row.createCell(c("DoD")).setCellValue(3);
                row.createCell(c("Solution (Text Only)")).setCellValue("Because.");
                row.createCell(c("Marathi Stem")).setCellValue("मेट्रो कामकाजादरम्यान योग्य लाईन कोणती?");
                row.createCell(ext + 1).setCellValue("CoE Metro SOP Cl. 1.1");
                row.createCell(ext + 2).setCellValue("Matches standard operating rulebook procedure.");
                row.createCell(ext + 3).setCellValue("नियमावलीनुसार अचूक पर्याय निवडला आहे.");
            }
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    private ByteArrayInputStream incompleteWorkbook(String topic, String variation, String stem) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet();
            Row header = sheet.createRow(0);
            for (int i = 0; i < QuestionImportService.HEADINGS.length; i++) {
                header.createCell(i).setCellValue(QuestionImportService.HEADINGS[i]);
            }
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue(1);
            row.createCell(c("Used For (Exam / Practice)")).setCellValue("Exam");
            row.createCell(c("Topic Number")).setCellValue(topic);
            row.createCell(c("Variation Number")).setCellValue(variation);
            row.createCell(c("Question (Text Only)")).setCellValue(stem);
            row.createCell(c("Correct Answer 1")).setCellValue("Only one option");
            row.createCell(c("Wrong Answer 1")).setCellValue("Distractor missing misconception and MR");
            wb.write(out);
            return new ByteArrayInputStream(out.toByteArray());
        }
    }

    private List<Question> inCompetencyByAuthor(String code, String authorEmpId) {
        List<Question> found = new ArrayList<>();
        for (Question q : questions.findAll(PageRequest.of(0, 500, Sort.by("id"))).getContent()) {
            if (q.getCompetencyCode().equals(code) && authorEmpId.equals(q.getAuthorEmpId())) {
                found.add(q);
            }
        }
        return found;
    }

    @Test
    void uploadThenSubjectExpertApproves() throws Exception {
        Employee programmer = person("P-1", "programmer", "ALL", "");
        Employee expert = person("E-1", "subject_expert", "COMPETENCY", "C02");
        Employee otherExpert = person("E-2", "subject_expert", "COMPETENCY", "C03");

        ImportReport report = importer.importFile(programmer, "C02", workbook(new String[][] {
            {"1", "1", "Which line? <svg width=\"10\" height=\"10\"><rect width=\"10\" height=\"10\"/></svg>", "Aqua", "Red;Blue;Green"},
            {"1", "2", "Which lines?", "Aqua;Orange", "Red;Blue;Green"},
            {"2", "1", "No correct answer here", "", "Red;Blue"},
            {"1", "2", "Same topic and variation again", "Aqua", "Red"}}));

        assertEquals(2, report.getCreated());
        assertEquals(2, report.getErrors().size());
        List<Question> added = inCompetencyByAuthor("C02", "P-1");
        assertEquals(2, added.size());
        Question first = added.get(0);
        Question second = added.get(1);
        assertEquals(Question.SUBMITTED, first.getStatus());
        assertEquals("single", first.getQtype());
        assertEquals("multi", second.getQtype());
        assertEquals(45, first.getTimeSeconds());
        assertEquals(3, first.getTargetLevel());
        assertNull(first.getParentId());
        assertEquals(first.getId(), second.getParentId());
        assertEquals(4, options.findByQuestionIdOrderByOrdAsc(first.getId()).size());
        assertTrue(first.getCode().startsWith("C02-"));

        assertThrows(WorkflowException.class, () -> workflow.approve(otherExpert, first.getId(), ""));
        Question approved = workflow.approve(expert, first.getId(), "fine");
        assertEquals(Question.APPROVED, approved.getStatus());
        assertEquals("E-1", approved.getApproverEmpId());
        assertThrows(WorkflowException.class, () -> workflow.reject(expert, first.getId(), "too late"));
        assertEquals(Question.REJECTED, workflow.reject(expert, second.getId(), "unclear").getStatus());
    }

    @Test
    void nobodyApprovesTheirOwnQuestionAndUploadNeedsTheRole() throws Exception {
        Employee both = person("PE-1", "programmer", "ALL", "");
        employeeRoles.save(new EmployeeRole(both.getId(), "subject_expert", "ALL", "", "test"));
        Employee outsider = person("X-1", "supervisor", "ALL", "");
        String[][] rows = {{"7", "1", "Own question", "Yes", "No"}};

        assertEquals(0, importer.importFile(outsider, "C04", workbook(rows)).getCreated());
        assertEquals(1, importer.importFile(both, "C04", workbook(rows)).getCreated());
        Question own = inCompetencyByAuthor("C04", "PE-1").get(0);
        assertThrows(WorkflowException.class, () -> workflow.approve(both, own.getId(), ""));
    }

    @Test
    void incompleteExcelRowIsHeldAsDraftWithQcWarnings() throws Exception {
        Employee programmer = person("P-INC", "programmer", "ALL", "");
        ImportReport report = importer.importFile(programmer, "C03", incompleteWorkbook("99", "1", "Incomplete upload row?"));
        assertEquals(1, report.getCreated());
        Question saved = inCompetencyByAuthor("C03", "P-INC").get(0);
        assertEquals(Question.DRAFT, saved.getStatus());
        assertTrue(saved.getQcWarnings().contains("[block]"));
    }
}
