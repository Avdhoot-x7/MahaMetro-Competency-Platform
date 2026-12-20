package in.mahametro.competency.questions;

import in.mahametro.competency.framework.SubCompetency;
import in.mahametro.competency.framework.SubCompetencyRepository;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

/**
 * Excel template per unit (SRS GEN-09 to GEN-12). A unit is a sub-competency. The template has drop-downs for
 * the format, DoD (up to the unit's maximum) and content category, and a hidden sheet with the template version
 * and unit code, so an import can check it is the right file. The bank export (GEN-12) uses the same layout,
 * with the item code filled in; sealed exam items are listed by code only, never with their wording.
 */
@Service
public class UnitTemplateService {

    /** Column headings of the unit template. The importer recognises them by their leading words. */
    public static final String[] HEADINGS = {
        "Sr. No", "Item code", "Sub-competency", "DoD", "Content category", "Question Type", "Answer Type",
        "Topic Number", "Question (Text Only)", "Marathi stem",
        "Correct Answer 1", "Correct Answer 2", "Correct Answer 3", "Correct Answer 4",
        "Wrong Answer 1", "Wrong Answer 2", "Wrong Answer 3", "Wrong Answer 4", "Wrong Answer 5",
        "Correct Answer MR 1", "Correct Answer MR 2", "Correct Answer MR 3", "Correct Answer MR 4",
        "Wrong Answer MR 1", "Wrong Answer MR 2", "Wrong Answer MR 3", "Wrong Answer MR 4", "Wrong Answer MR 5",
        "Misconception 1", "Misconception 2", "Misconception 3", "Misconception 4", "Misconception 5",
        "Source ref", "Rationale EN", "Rationale MR", "Time in seconds", "Difficulty Level", "Variation Number",
        "Contributor's Registered mailId", "Status"};

    private static final int MAX_ROWS = 500;
    private static final List<String> FORMATS = List.of("single", "multi");

    private final SubCompetencyRepository subCompetencies;
    private final QuestionRepository questions;
    private final QuestionOptionRepository options;

    public UnitTemplateService(SubCompetencyRepository subCompetencies, QuestionRepository questions,
                               QuestionOptionRepository options) {
        this.subCompetencies = subCompetencies;
        this.questions = questions;
        this.options = options;
    }

    public SubCompetency unit(String code) {
        return subCompetencies.findById(code == null ? "" : code.trim())
                .orElseThrow(() -> new IllegalArgumentException("No such sub-competency " + code + "."));
    }

    /** An empty template for the unit. */
    public byte[] template(String subCode) throws IOException {
        return build(unit(subCode), List.of());
    }

    /** The unit's bank items in the template layout (GEN-12). */
    public byte[] export(String subCode) throws IOException {
        SubCompetency sub = unit(subCode);
        List<Question> items = questions.findByCompetencyCodeOrderByIdAsc(sub.getCompetencyCode()).stream()
                .filter(q -> sub.getCode().equals(q.getSubCompetencyCode()))
                .toList();
        return build(sub, items);
    }

    private byte[] build(SubCompetency sub, List<Question> items) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Items " + sub.getCode());
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            Row header = sheet.createRow(0);
            for (int i = 0; i < HEADINGS.length; i++) {
                var cell = header.createCell(i);
                cell.setCellValue(HEADINGS[i]);
                cell.setCellStyle(head);
                sheet.setColumnWidth(i, (i == col("Question (Text Only)") ? 48 : 20) * 256);
            }
            sheet.createFreezePane(0, 1);

            // Lists for the drop-downs, on a hidden sheet.
            Sheet lists = wb.createSheet("_lists");
            List<String> categories = new ArrayList<>(QuestionTaggingService.CONTENT_CATEGORIES.keySet());
            int rows = Math.max(Math.max(FORMATS.size(), categories.size()), sub.getMaxDod());
            for (int r = 0; r < rows; r++) {
                Row row = lists.createRow(r);
                if (r < FORMATS.size()) row.createCell(0).setCellValue(FORMATS.get(r));
                if (r < sub.getMaxDod()) row.createCell(1).setCellValue(r + 1);
                if (r < categories.size()) row.createCell(2).setCellValue(categories.get(r));
            }
            wb.setSheetHidden(wb.getSheetIndex(lists), true);
            DataValidationHelper dv = sheet.getDataValidationHelper();
            addList(sheet, dv, "_lists!$A$1:$A$" + FORMATS.size(), col("Question Type"));
            addList(sheet, dv, "_lists!$B$1:$B$" + sub.getMaxDod(), col("DoD"));
            addList(sheet, dv, "_lists!$C$1:$C$" + categories.size(), col("Content category"));

            // GEN-09: hidden version and unit code.
            Sheet meta = wb.createSheet(QuestionImportService.META_SHEET);
            String[][] metaRows = {
                {"template_version", QuestionImportService.TEMPLATE_VERSION},
                {"unit_code", sub.getCode()},
                {"competency_code", sub.getCompetencyCode()},
                {"max_dod", String.valueOf(sub.getMaxDod())}};
            for (int r = 0; r < metaRows.length; r++) {
                Row row = meta.createRow(r);
                row.createCell(0).setCellValue(metaRows[r][0]);
                row.createCell(1).setCellValue(metaRows[r][1]);
            }
            wb.setSheetHidden(wb.getSheetIndex(meta), true);

            int r = 1;
            for (Question q : items) {
                Row row = sheet.createRow(r);
                set(row, "Sr. No", String.valueOf(r));
                set(row, "Item code", q.getDisplayCode());
                set(row, "Sub-competency", q.getSubCompetencyCode());
                set(row, "DoD", q.getDod() == null ? "" : String.valueOf(q.getDod()));
                set(row, "Content category", q.getContentCategory());
                set(row, "Question Type", q.getQtype());
                set(row, "Topic Number", q.getTopicNo());
                set(row, "Status", q.getLifecycleStage());
                if (QuestionSeal.sealed(q)) {
                    set(row, "Question (Text Only)", QuestionSeal.SEALED_PLACEHOLDER);
                } else {
                    fillContent(row, q);
                }
                r++;
            }
            if (items.isEmpty()) {
                Row row = sheet.createRow(1);
                set(row, "Sr. No", "1");
                set(row, "Sub-competency", sub.getCode());
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private void fillContent(Row row, Question q) {
        set(row, "Answer Type", q.getAnswerType());
        set(row, "Question (Text Only)", q.getStemEn());
        set(row, "Marathi stem", q.getStemMr());
        set(row, "Source ref", q.getSourceRef());
        set(row, "Rationale EN", q.getRationaleEn());
        set(row, "Rationale MR", q.getRationaleMr());
        set(row, "Time in seconds", String.valueOf(q.getTimeSeconds()));
        set(row, "Difficulty Level", q.getDifficulty());
        set(row, "Variation Number", String.valueOf(q.getVariationNo()));
        int c = 0;
        int w = 0;
        for (QuestionOption o : options.findByQuestionIdOrderByOrdAsc(q.getId())) {
            if (o.isCorrect() && c < 4) {
                c++;
                set(row, "Correct Answer " + c, o.getTextEn());
                set(row, "Correct Answer MR " + c, o.getTextMr());
            } else if (!o.isCorrect() && w < 5) {
                w++;
                set(row, "Wrong Answer " + w, o.getTextEn());
                set(row, "Wrong Answer MR " + w, o.getTextMr());
                set(row, "Misconception " + w, o.getMisconception());
            }
        }
    }

    private static void addList(Sheet sheet, DataValidationHelper dv, String range, int column) {
        DataValidationConstraint constraint = dv.createFormulaListConstraint(range);
        DataValidation validation = dv.createValidation(constraint, new CellRangeAddressList(1, MAX_ROWS, column, column));
        validation.setShowErrorBox(true);
        sheet.addValidationData(validation);
    }

    private static void set(Row row, String heading, String value) {
        if (value == null || value.isEmpty()) return;
        row.createCell(col(heading)).setCellValue(value.length() > 32000 ? value.substring(0, 32000) : value);
    }

    static int col(String heading) {
        for (int i = 0; i < HEADINGS.length; i++) {
            if (HEADINGS[i].equals(heading)) return i;
        }
        throw new IllegalArgumentException(heading);
    }

    public static String fileName(SubCompetency sub, boolean export) {
        return (export ? "bank-" : "template-") + sub.getCode().toLowerCase(Locale.ROOT).replace('.', '-') + ".xlsx";
    }
}
