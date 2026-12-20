package in.mahametro.competency.questions;

import in.mahametro.competency.core.AuditService;
import in.mahametro.competency.employees.Employee;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Parses uploaded SOP manuals (PDF, DOCX, XLSX/XLS/CSV, TXT/MD) or pasted excerpts into
 * searchable KnowledgeResource records scoped by department, section, and competency.
 */
@Service
public class ResourceLibraryService {

    private static final long MAX_UPLOAD_BYTES = 25L * 1024L * 1024L;
    private static final int MAX_PDF_PAGES = 300;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".pdf", ".docx", ".xlsx", ".xls", ".csv", ".txt", ".md"
    );

    private final KnowledgeResourceRepository resources;
    private final AuditService audit;

    public ResourceLibraryService(KnowledgeResourceRepository resources, AuditService audit) {
        this.resources = resources;
        this.audit = audit;
    }

    @Transactional
    public KnowledgeResource storeUpload(Employee uploader,
                                         String title,
                                         String department,
                                         String sectionKey,
                                         String competencyCode,
                                         String sourceRef,
                                         MultipartFile file,
                                         String pastedText) throws IOException {
        String extracted = "";
        String fileName = "";
        String fileType = "PASTE";

        if (file != null && !file.isEmpty()) {
            if (file.getSize() > MAX_UPLOAD_BYTES) {
                throw new IllegalArgumentException("Uploaded reference file exceeds maximum allowed size (25 MB).");
            }
            fileName = file.getOriginalFilename() != null ? file.getOriginalFilename().trim() : "";
            String lower = fileName.toLowerCase(Locale.ROOT);
            String ext = extractExtension(lower);
            if (!ALLOWED_EXTENSIONS.contains(ext)) {
                throw new IllegalArgumentException(
                        "Unsupported file type '" + ext + "'. Allowed extensions: .pdf, .docx, .xlsx, .xls, .csv, .txt, .md");
            }

            byte[] bytes = file.getBytes();
            if (bytes.length > MAX_UPLOAD_BYTES) {
                throw new IllegalArgumentException("Uploaded reference file exceeds maximum allowed size (25 MB).");
            }

            switch (ext) {
                case ".pdf" -> {
                    if (!hasPdfMagic(bytes)) {
                        throw new IllegalArgumentException("File does not have a valid PDF signature (%PDF-).");
                    }
                    fileType = "PDF";
                    extracted = extractPdf(bytes);
                }
                case ".docx" -> {
                    if (!hasZipMagic(bytes)) {
                        throw new IllegalArgumentException("DOCX file does not have a valid ZIP/OOXML signature.");
                    }
                    fileType = "DOCX";
                    ZipSecureFile.setMinInflateRatio(0.01);
                    ZipSecureFile.setMaxEntrySize(50L * 1024L * 1024L);
                    try (InputStream in = new ByteArrayInputStream(bytes)) {
                        extracted = extractDocx(in);
                    }
                }
                case ".xlsx", ".xls" -> {
                    boolean zipOk = ".xlsx".equals(ext) && hasZipMagic(bytes);
                    boolean oleOk = ".xls".equals(ext) && hasOle2Magic(bytes);
                    if (!zipOk && !oleOk) {
                        throw new IllegalArgumentException("Spreadsheet file does not match valid .xlsx/.xls signature.");
                    }
                    fileType = "XLSX";
                    ZipSecureFile.setMinInflateRatio(0.01);
                    ZipSecureFile.setMaxEntrySize(50L * 1024L * 1024L);
                    try (InputStream in = new ByteArrayInputStream(bytes)) {
                        extracted = extractSpreadsheet(in);
                    }
                }
                case ".csv", ".txt", ".md" -> {
                    if (containsBinaryControlBytes(bytes)) {
                        throw new IllegalArgumentException("Text/CSV file appears to contain binary executable content.");
                    }
                    fileType = ".csv".equals(ext) ? "CSV" : "TXT";
                    extracted = new String(bytes, StandardCharsets.UTF_8);
                }
                default -> throw new IllegalArgumentException("Unsupported file type.");
            }
        }

        if (pastedText != null && !pastedText.isBlank()) {
            extracted = extracted.isBlank()
                    ? pastedText.trim()
                    : extracted + "\n\n--- Additional Notes ---\n" + pastedText.trim();
        }

        String normalized = extracted.replaceAll("\\r\\n?", "\n").trim();
        if (normalized.isBlank()) {
            throw new IllegalArgumentException("No readable text could be extracted from the uploaded file or pasted input.");
        }
        if (normalized.length() > 120000) {
            normalized = normalized.substring(0, 120000);
        }

        String effectiveTitle = (title != null && !title.isBlank())
                ? title.trim()
                : (!fileName.isBlank() ? fileName : "SOP Reference (" + sectionKey + ")");

        KnowledgeResource res = new KnowledgeResource(
                truncate(effectiveTitle, 250),
                truncate(department, 120),
                truncate(sectionKey, 60),
                truncate(competencyCode, 16),
                truncate(sourceRef, 300),
                truncate(fileName, 250),
                truncate(fileType, 20),
                normalized,
                truncate(uploader.getEmpId(), 40)
        );
        res = resources.save(res);
        audit.record(uploader.getEmpId(), "resource_uploaded", "knowledge_resource", res.getId(),
                fileType + " " + sectionKey + " (" + res.getCharCount() + " chars)");
        return res;
    }

    public List<KnowledgeResource> listAll() {
        return resources.findAllByOrderByCreatedAtDesc();
    }

    public KnowledgeResource findById(Long id) {
        return resources.findById(id).orElse(null);
    }

    @Transactional
    public void deleteResource(Long id, Employee actor) {
        resources.findById(id).ifPresent(res -> {
            resources.delete(res);
            audit.record(actor.getEmpId(), "resource_deleted", "knowledge_resource", id, res.getTitle());
        });
    }

    private static String extractExtension(String lowerName) {
        int dot = lowerName.lastIndexOf('.');
        return dot >= 0 ? lowerName.substring(dot) : "";
    }

    private static boolean hasPdfMagic(byte[] bytes) {
        return bytes.length >= 5
                && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-';
    }

    private static boolean hasZipMagic(byte[] bytes) {
        return bytes.length >= 4
                && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 0x03 && bytes[3] == 0x04;
    }

    private static boolean hasOle2Magic(byte[] bytes) {
        return bytes.length >= 4
                && (bytes[0] & 0xFF) == 0xD0 && (bytes[1] & 0xFF) == 0xCF
                && (bytes[2] & 0xFF) == 0x11 && (bytes[3] & 0xFF) == 0xE0;
    }

    private static boolean containsBinaryControlBytes(byte[] bytes) {
        int checkLen = Math.min(bytes.length, 4096);
        for (int i = 0; i < checkLen; i++) {
            int b = bytes[i] & 0xFF;
            if (b == 0x00 || (b < 0x20 && b != '\t' && b != '\n' && b != '\r')) {
                return true;
            }
        }
        return false;
    }

    private String truncate(String val, int max) {
        if (val == null) return "";
        String t = val.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private String extractPdf(byte[] bytes) throws IOException {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(1);
            stripper.setEndPage(Math.min(Math.max(1, doc.getNumberOfPages()), MAX_PDF_PAGES));
            return stripper.getText(doc);
        }
    }

    private String extractDocx(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (XWPFDocument doc = new XWPFDocument(in)) {
            for (XWPFParagraph p : doc.getParagraphs()) {
                if (p.getText() != null && !p.getText().isBlank()) {
                    sb.append(p.getText().trim()).append('\n');
                }
            }
            for (XWPFTable table : doc.getTables()) {
                for (XWPFTableRow row : table.getRows()) {
                    List<XWPFTableCell> cells = row.getTableCells();
                    for (int i = 0; i < cells.size(); i++) {
                        if (i > 0) sb.append(" | ");
                        sb.append(cells.get(i).getText().trim());
                    }
                    sb.append('\n');
                }
            }
        }
        return sb.toString();
    }

    private String extractSpreadsheet(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        DataFormatter fmt = new DataFormatter();
        try (Workbook wb = WorkbookFactory.create(in)) {
            for (int s = 0; s < wb.getNumberOfSheets(); s++) {
                Sheet sheet = wb.getSheetAt(s);
                sb.append("## Sheet: ").append(sheet.getSheetName()).append('\n');
                for (Row row : sheet) {
                    StringBuilder line = new StringBuilder();
                    for (Cell cell : row) {
                        String val = fmt.formatCellValue(cell).trim();
                        if (!val.isEmpty()) {
                            if (line.length() > 0) line.append(" | ");
                            line.append(val);
                        }
                    }
                    if (line.length() > 0) {
                        sb.append(line).append('\n');
                    }
                }
            }
        }
        return sb.toString();
    }
}
