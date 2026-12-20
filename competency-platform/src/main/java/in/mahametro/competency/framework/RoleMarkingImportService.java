package in.mahametro.competency.framework;

import in.mahametro.competency.employees.RoleFamily;
import in.mahametro.competency.employees.RoleFamilyRepository;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads the "Role marking" sheet of MahaMetro_SubCompetency_Role_Marking.xlsx and stores each marked
 * cell as a pending sub-competency role profile. Blank cells mean "not yet decided" and are skipped;
 * 0 means "decided: not required". Blue competency rows (codes without a dot) are derived, so ignored.
 * Values above the sub-competency's max DoD are kept but warned about (FR-28: confirm by practical).
 */
@Service
public class RoleMarkingImportService {

    static final String SHEET = "Role marking";
    private static final int MAX_ERRORS = 200;

    private final SubCompetencyRepository subCompetencies;
    private final RoleFamilyRepository roleFamilies;
    private final RoleProfileSubRepository profiles;

    public RoleMarkingImportService(SubCompetencyRepository subCompetencies,
                                    RoleFamilyRepository roleFamilies,
                                    RoleProfileSubRepository profiles) {
        this.subCompetencies = subCompetencies;
        this.roleFamilies = roleFamilies;
        this.profiles = profiles;
    }

    @Transactional
    public RoleMarkingImportReport importWorkbook(InputStream in, String empId, boolean dryRun) throws IOException {
        String batch = "RM-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        RoleMarkingImportReport report = new RoleMarkingImportReport(batch, dryRun);
        Map<String, SubCompetency> subMap = new HashMap<>();
        subCompetencies.findAll().forEach(s -> subMap.put(s.getCode(), s));

        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheet(SHEET);
            if (sheet == null) {
                report.error("The workbook has no sheet named \"" + SHEET + "\". Use the role-marking template.");
                return report;
            }
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) {
                report.error("The \"" + SHEET + "\" sheet is empty.");
                return report;
            }

            Set<String> knownFamilies = roleFamilies.findAll().stream()
                    .map(RoleFamily::getCode).collect(Collectors.toSet());
            Map<Integer, String> familyCols = new LinkedHashMap<>();
            int codeCol = -1;
            for (Cell cell : header) {
                String h = fmt.formatCellValue(cell).trim();
                if (h.equalsIgnoreCase("Code")) {
                    codeCol = cell.getColumnIndex();
                } else if (knownFamilies.contains(h.toUpperCase(Locale.ROOT))) {
                    familyCols.put(cell.getColumnIndex(), h.toUpperCase(Locale.ROOT));
                }
            }
            if (codeCol < 0 || familyCols.isEmpty()) {
                report.error("Header row must contain a \"Code\" column and at least one role-family code column.");
                return report;
            }

            Map<String, RoleProfileSub> existing = new HashMap<>();
            for (String fam : familyCols.values()) {
                profiles.findByRoleFamilyCode(fam).forEach(p -> existing.put(fam + "|" + p.getSubCompetencyCode(), p));
            }

            for (int r = header.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                String code = fmt.formatCellValue(row.getCell(codeCol)).trim().toUpperCase(Locale.ROOT);
                if (code.isEmpty() || !code.contains(".")) {
                    continue; // name row, blank row or derived competency row
                }
                SubCompetency sub = subMap.get(code);
                if (sub == null) {
                    addError(report, "Row " + (r + 1) + ": unknown sub-competency code " + code + ".");
                    continue;
                }
                report.subRowRead();
                for (Map.Entry<Integer, String> col : familyCols.entrySet()) {
                    Cell cell = row.getCell(col.getKey());
                    Integer level = readLevel(cell, fmt);
                    if (level == null) {
                        continue; // blank: not marked yet
                    }
                    String fam = col.getValue();
                    if (level < 0 || level > 5) {
                        addError(report, "Row " + (r + 1) + " " + code + " / " + fam + ": level must be 0 to 5.");
                        continue;
                    }
                    boolean overMax = level > sub.getMaxDod();
                    RoleProfileSub p = existing.get(fam + "|" + code);
                    boolean changed;
                    if (p == null) {
                        p = new RoleProfileSub(fam, code, level);
                        p.propose(level, empId, "role_marking_xlsx", batch);
                        changed = true;
                    } else {
                        changed = p.propose(level, empId, "role_marking_xlsx", batch);
                    }
                    if (changed && !dryRun) {
                        profiles.save(p);
                    }
                    report.countMarked(fam, level, changed, overMax);
                }
            }
        } catch (org.apache.poi.EmptyFileException | org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException e) {
            report.error("The file is not an Excel workbook (.xlsx).");
            return report;
        }

        report.getFamilies().forEach((fam, c) -> {
            if (c.getOverMaxDod() > 0) {
                report.warn(fam + ": " + c.getOverMaxDod()
                        + " level(s) above the sub-competency's max DoD; confirm these by practical or supervisor assessment (FR-28).");
            }
        });
        if (report.getSubRowsRead() > 0 && report.getSubRowsRead() < subMap.size()) {
            report.warn("Only " + report.getSubRowsRead() + " of " + subMap.size() + " sub-competency rows were found in the sheet.");
        }
        return report;
    }

    private static Integer readLevel(Cell cell, DataFormatter fmt) {
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        if (type == CellType.NUMERIC) {
            double v = cell.getNumericCellValue();
            return v == Math.rint(v) ? (int) v : -1;
        }
        String s = fmt.formatCellValue(cell).trim();
        if (s.isEmpty()) {
            return null;
        }
        // Accept "4" or "4 = Advanced" style drop-down text.
        String digits = s.split("[^0-9]", 2)[0];
        try {
            return digits.isEmpty() ? -1 : Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static void addError(RoleMarkingImportReport report, String msg) {
        if (report.getErrors().size() < MAX_ERRORS) {
            report.error(msg);
        }
    }
}
