package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.framework.CompetencyRepository;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads questions from the Excel template and puts them in the flow as SUBMITTED.
 * Good rows are added; a row with a problem is skipped and listed in the report.
 */
@Service
public class QuestionImportService {

    /** Column headings of the upload template, in order. */
    public static final String[] HEADINGS = {
        "Sr. No", "Question Type", "Answer Type", "Topic Number", "Question (Text Only)",
        "Correct Answer 1", "Correct Answer 2", "Correct Answer 3", "Correct Answer 4",
        "Wrong Answer 1", "Wrong Answer 2", "Wrong Answer 3", "Time in seconds", "Difficulty Level",
        "Question (Image/ Audio/ Video)", "Contributor's Registered mailId", "Solution (Text Only)",
        "Solution (Image/ Audio/ Video)", "Variation Number"};

    /** Short keys the headings are recognised by, after removing spaces, punctuation and capitals. */
    private static final String[] KEYS = {
        "srno", "questiontype", "answertype", "topicnumber", "questiontext",
        "correctanswer1", "correctanswer2", "correctanswer3", "correctanswer4",
        "wronganswer1", "wronganswer2", "wronganswer3", "timeinseconds", "difficultylevel",
        "questionimage", "contributor", "solutiontext", "solutionimage", "variationnumber",
        "marathistem", "sourceref", "rationaleen", "rationalemr",
        "correctanswermr1", "correctanswermr2", "correctanswermr3", "correctanswermr4",
        "wronganswermr1", "wronganswermr2", "wronganswermr3",
        "misconception1", "misconception2", "misconception3",
        // Unit template (SRS GEN-09 to GEN-11): structure columns and a pool of up to 5 wrong answers.
        "wronganswer4", "wronganswer5", "wronganswermr4", "wronganswermr5", "misconception4", "misconception5",
        "subcompetency", "dod", "contentcategory", "itemcode"};

    /** Hidden sheet of a unit template: template version and unit code (GEN-09). */
    public static final String META_SHEET = "_meta";
    public static final String TEMPLATE_VERSION = "UT-1";

    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final CompetencyRepository competencies;
    private final EmployeeRepository employees;
    private final AccessService access;
    private final QuestionWorkflowService workflow;
    private final QuestionQualityValidator validator;
    private final DataFormatter formatter = new DataFormatter();
    private QuestionTaggingService tagging;
    private in.mahametro.competency.framework.SubCompetencyRepository subCompetencies;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setUnitSupport(QuestionTaggingService tagging,
                               in.mahametro.competency.framework.SubCompetencyRepository subCompetencies) {
        this.tagging = tagging;
        this.subCompetencies = subCompetencies;
    }

    public QuestionImportService(QuestionRepository questions, QuestionOptionRepository options,
            CompetencyRepository competencies, EmployeeRepository employees, AccessService access,
            QuestionWorkflowService workflow, QuestionQualityValidator validator) {
        this.questions = questions;
        this.options = options;
        this.competencies = competencies;
        this.employees = employees;
        this.access = access;
        this.workflow = workflow;
        this.validator = validator;
    }

    @Transactional
    public ImportReport importFile(Employee uploader, String competencyCode, InputStream file) {
        return importFile(uploader, competencyCode, QuestionSeal.POOL_EXAM, file);
    }

    /**
     * Imports questions into one pool. "practice" items are shown with answers in practice drills and are never
     * used in an official paper; "exam" items are sealed once approved.
     */
    public ImportReport importFile(Employee uploader, String competencyCode, String pool, InputStream file) {
        String targetPool = QuestionSeal.normalisePool(pool);
        ImportReport report = new ImportReport();
        if (competencyCode == null || !competencies.existsById(competencyCode)) {
            report.error(0, "Choose a competency for these questions.");
            return report;
        }
        boolean canUpload = access.hasAny(uploader.getId(), "question.manage", "access.manage")
                || access.can(uploader.getId(), "question.write", QuestionWorkflowService.SCOPE_COMPETENCY, competencyCode);
        if (!canUpload) {
            report.error(0, "You are not allowed to upload questions for " + competencyCode + ".");
            return report;
        }
        String batch = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now())
                + "-" + uploader.getEmpId();
        if (batch.length() > 40) {
            batch = batch.substring(0, 40);
        }
        Workbook workbook;
        try {
            ZipSecureFile.setMinInflateRatio(0.01);
            ZipSecureFile.setMaxEntrySize(50L * 1024L * 1024L);
            workbook = WorkbookFactory.create(file);
        } catch (Exception e) {
            report.error(0, "The file could not be read. Upload an Excel .xlsx file made from the template.");
            return report;
        }
        try (Workbook wb = workbook) {
            // GEN-09: a unit template carries its version and unit code on a hidden sheet.
            String unitCode = null;
            Sheet meta = wb.getSheet(META_SHEET);
            if (meta != null) {
                String version = cellText(meta, 0, 1);
                unitCode = cellText(meta, 1, 1);
                if (!TEMPLATE_VERSION.equals(version)) {
                    report.error(0, "This template is version '" + version + "'; download the current template ("
                            + TEMPLATE_VERSION + ") and copy the rows into it.");
                    return report;
                }
                if (!unitCode.isEmpty()) {
                    var sub = subCompetencies == null ? null : subCompetencies.findById(unitCode).orElse(null);
                    if (sub == null) {
                        report.error(0, "The template is for unit " + unitCode + ", which is not in the framework.");
                        return report;
                    }
                    if (!sub.getCompetencyCode().equalsIgnoreCase(competencyCode)) {
                        report.error(0, "The template is for unit " + unitCode + " of competency "
                                + sub.getCompetencyCode() + ", not " + competencyCode + ".");
                        return report;
                    }
                } else {
                    unitCode = null;
                }
            }
            Sheet sheet = wb.getSheetAt(0);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            Map<String, Integer> columns = header == null ? new HashMap<>() : readHeader(header);
            if (!columns.containsKey("questiontext") || !columns.containsKey("topicnumber")
                    || !columns.containsKey("correctanswer1")) {
                report.error(0, "The first row must hold the column headings of the template.");
                return report;
            }
            Set<String> seen = new HashSet<>();
            for (int r = header.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row != null) {
                    importRow(row, r + 1, columns, competencyCode, targetPool, uploader, batch, seen, report, unitCode);
                }
            }
        } catch (java.io.IOException e) {
            report.error(0, "The file could not be closed properly.");
        }
        return report;
    }

    private void importRow(Row row, int line, Map<String, Integer> columns, String competencyCode, String pool,
            Employee uploader, String batch, Set<String> seen, ImportReport report, String unitCode) {
        String text = get(row, columns, "questiontext");
        List<String> correct = values(row, columns, "correctanswer1", "correctanswer2", "correctanswer3",
                "correctanswer4");
        List<String> wrong = values(row, columns, "wronganswer1", "wronganswer2", "wronganswer3", "wronganswer4",
                "wronganswer5");
        if (text.isEmpty() && correct.isEmpty() && wrong.isEmpty()) {
            return; // empty row
        }
        if (!get(row, columns, "itemcode").isEmpty()) {
            report.error(line, "this row is a bank item (" + get(row, columns, "itemcode") + "). Exported rows are "
                    + "for reading; to change an item, edit it in the bank, or clear the Item code to add a new one.");
            return;
        }
        // Structure columns (unit template). The unit's code is used when the row leaves it empty.
        String subCode = get(row, columns, "subcompetency");
        if (subCode.isEmpty() && unitCode != null) subCode = unitCode;
        Integer dodValue = get(row, columns, "dod").isEmpty() ? null : number(get(row, columns, "dod"), 0);
        String category = get(row, columns, "contentcategory");
        if (unitCode != null && !subCode.equalsIgnoreCase(unitCode)) {
            report.error(line, "sub-competency " + subCode + " is not the unit of this template (" + unitCode + ").");
            return;
        }
        if (dodValue != null && (dodValue < 1 || dodValue > 5)) {
            report.error(line, "DoD must be 1 to 5.");
            return;
        }
        if (!subCode.isEmpty()) {
            var sub = subCompetencies == null ? null : subCompetencies.findById(subCode).orElse(null);
            if (sub == null || !sub.getCompetencyCode().equalsIgnoreCase(competencyCode)) {
                report.error(line, "sub-competency " + subCode + " does not belong to " + competencyCode + ".");
                return;
            }
            int effective = dodValue != null ? dodValue : number(get(row, columns, "difficultylevel"), 1);
            if (effective > sub.getMaxDod()) {
                report.error(line, "DoD " + effective + " is above the maximum DoD " + sub.getMaxDod() + " of " + subCode + ".");
                return;
            }
        }
        if (!category.isEmpty() && !QuestionTaggingService.CONTENT_CATEGORIES.containsKey(category.toLowerCase(java.util.Locale.ROOT))) {
            report.error(line, "unknown content category '" + category + "'.");
            return;
        }
        String topic = get(row, columns, "topicnumber");
        int variation = Math.max(1, number(get(row, columns, "variationnumber"), 1));
        String solution = get(row, columns, "solutiontext");
        if (text.isEmpty()) {
            report.error(line, "the question text is empty.");
            return;
        }
        if (text.length() > 4000 || solution.length() > 4000) {
            report.error(line, "the question or solution text is longer than 4000 characters.");
            return;
        }
        if (topic.isEmpty() || topic.length() > 60) {
            report.error(line, "the topic number is missing or too long (max 60 chars).");
            return;
        }
        if (correct.isEmpty()) {
            report.error(line, "there is no correct answer.");
            return;
        }
        if (correct.size() + wrong.size() < 2) {
            report.error(line, "a question needs at least two answer choices.");
            return;
        }
        for (String choice : correct) {
            if (choice.length() > 2000) {
                report.error(line, "an answer is longer than 2000 characters.");
                return;
            }
        }
        for (String choice : wrong) {
            if (choice.length() > 2000) {
                report.error(line, "an answer is longer than 2000 characters.");
                return;
            }
        }
        if (!seen.add(topic + "|" + variation)) {
            report.error(line, "topic " + topic + " variation " + variation + " appears twice in this file.");
            return;
        }
        if (questions.existsByCompetencyCodeAndTopicNoAndVariationNoAndStatusNot(competencyCode, topic,
                variation, Question.REJECTED)) {
            report.error(line, "topic " + topic + " variation " + variation + " is already in the bank.");
            return;
        }
        Employee author = uploader;
        String email = get(row, columns, "contributor");
        if (!email.isEmpty()) {
            Optional<Employee> contributor = employees.findFirstByEmailIgnoreCase(email);
            if (contributor.isEmpty()) {
                report.error(line, "no employee is registered with the e-mail " + email + ".");
                return;
            }
            author = contributor.get();
        }

        Question question = new Question("TMP-" + UUID.randomUUID().toString().replace("-", ""),
                competencyCode, text, author.getEmpId());
        question.setTopicNo(topic);
        question.setPool(pool);
        question.setVariationNo(variation);
        question.setQuestionType(limit(get(row, columns, "questiontype"), 40));
        question.setAnswerType(limit(get(row, columns, "answertype"), 40));
        question.setQtype(correct.size() > 1 ? "multi" : "single");
        int seconds = number(get(row, columns, "timeinseconds"), 60);
        question.setTimeSeconds(seconds > 0 ? seconds : 60);
        String difficulty = limit(get(row, columns, "difficultylevel"), 20);
        question.setDifficulty(difficulty);
        int level = number(difficulty, 0);
        if (level >= 1 && level <= 5) {
            question.setTargetLevel(level);
        }
        question.setMediaRef(limit(get(row, columns, "questionimage"), 500));
        question.setSolutionText(solution);
        question.setSolutionMedia(limit(get(row, columns, "solutionimage"), 500));
        question.setStemMr(limit(get(row, columns, "marathistem"), 4000));
        question.setSourceRef(limit(get(row, columns, "sourceref"), 500));
        String ratEn = get(row, columns, "rationaleen");
        question.setRationaleEn(limit(ratEn.isEmpty() ? solution : ratEn, 4000));
        question.setRationaleMr(limit(get(row, columns, "rationalemr"), 4000));
        question.setUploadBatch(batch);
        // GEN-05: the same stem and key as an existing item, or very alike to an Active item of the unit, is refused.
        if (!subCode.isEmpty()) question.setSubCompetencyCode(subCode);
        List<QuestionOption> probe = new ArrayList<>();
        for (String choice : correct) probe.add(new QuestionOption(null, 0, choice, "", true, ""));
        for (String choice : wrong) probe.add(new QuestionOption(null, 0, choice, "", false, ""));
        Optional<String> duplicate = validator.findGenerationDuplicate(question, probe);
        if (duplicate.isPresent()) {
            report.error(line, "duplicate: " + duplicate.get() + ".");
            return;
        }
        question = questions.save(question);
        question.setCode(competencyCode + "-" + String.format("%06d", question.getId()));
        if (tagging != null && (!subCode.isEmpty() || dodValue != null || !category.isEmpty())) {
            String tagError = tagging.apply(question, subCode.isEmpty() ? null : subCode, null, null, dodValue,
                    category.isEmpty() ? null : category, uploader.getEmpId());
            if (tagError != null) {
                questions.delete(question);
                report.error(line, tagError);
                return;
            }
        }
        Optional<Question> first = questions.findFirstByCompetencyCodeAndTopicNoOrderByIdAsc(competencyCode, topic);
        if (first.isPresent() && !first.get().getId().equals(question.getId())) {
            question.setParentId(first.get().familyId());
        }

        int ord = 0;
        List<QuestionOption> savedOpts = new ArrayList<>();
        for (int i = 0; i < correct.size(); i++) {
            String choice = correct.get(i);
            String mr = get(row, columns, "correctanswermr" + (i + 1));
            savedOpts.add(options.save(new QuestionOption(question.getId(), ord++, choice, mr, true, "")));
        }
        for (int i = 0; i < wrong.size(); i++) {
            String choice = wrong.get(i);
            String mr = get(row, columns, "wronganswermr" + (i + 1));
            String misc = get(row, columns, "misconception" + (i + 1));
            savedOpts.add(options.save(new QuestionOption(question.getId(), ord++, choice, mr, false, misc)));
        }

        List<QuestionQualityValidator.RuleViolation> violations = validator.validate(question, savedOpts);
        boolean hasBlock = violations.stream().anyMatch(QuestionQualityValidator.RuleViolation::isBlock);
        if (!violations.isEmpty()) {
            question.setQcWarnings(limit(violations.stream()
                    .map(QuestionQualityValidator.RuleViolation::toString)
                    .collect(java.util.stream.Collectors.joining("; ")), 1000));
        }
        if (hasBlock) {
            question.setStatus(Question.DRAFT);
        } else {
            question.setStatus(Question.SUBMITTED);
        }
        question = questions.save(question);
        workflow.recordSubmitted(question, uploader,
                (hasBlock ? "imported as DRAFT (QC blocked from review) in " : "uploaded in ") + batch);
        report.added();
    }

    private String cellText(Sheet sheet, int r, int c) {
        Row row = sheet.getRow(r);
        Cell cell = row == null ? null : row.getCell(c);
        return cell == null ? "" : formatter.formatCellValue(cell).trim();
    }

    private Map<String, Integer> readHeader(Row header) {
        Map<String, Integer> columns = new HashMap<>();
        for (Cell cell : header) {
            String heading = formatter.formatCellValue(cell).toLowerCase().replaceAll("[^a-z0-9]", "");
            for (String key : KEYS) {
                if (heading.startsWith(key) && !columns.containsKey(key)) {
                    columns.put(key, cell.getColumnIndex());
                    break;
                }
            }
        }
        return columns;
    }

    private String get(Row row, Map<String, Integer> columns, String key) {
        Integer index = columns.get(key);
        if (index == null) {
            return "";
        }
        Cell cell = row.getCell(index);
        return cell == null ? "" : formatter.formatCellValue(cell).trim();
    }

    private List<String> values(Row row, Map<String, Integer> columns, String... keys) {
        List<String> found = new ArrayList<>();
        for (String key : keys) {
            String value = get(row, columns, key);
            if (!value.isEmpty()) {
                found.add(value);
            }
        }
        return found;
    }

    private static int number(String text, int fallback) {
        try {
            return (int) Math.round(Double.parseDouble(text.trim()));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String limit(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }
}
