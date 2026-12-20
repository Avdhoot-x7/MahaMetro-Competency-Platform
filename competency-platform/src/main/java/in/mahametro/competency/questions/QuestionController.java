package in.mahametro.competency.questions;

import in.mahametro.competency.access.AccessService;
import in.mahametro.competency.access.CurrentUser;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.CompetencyRepository;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.Principal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Question bank screens: list, Excel upload for programmers, approval queue for subject experts. */
@Controller
@RequestMapping("/questions")
public class QuestionController {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final QuestionRepository questions;
    private final QuestionOptionRepository options;
    private final QuestionHistoryRepository history;
    private final CompetencyRepository competencies;
    private final QuestionImportService importer;
    private final QuestionWorkflowService workflow;
    private final SectionLockService sectionLocks;
    private final MediaRepository mediaRepository;
    private final CurrentUser currentUser;
    private final AccessService access;
    private final AiQuestionGeneratorService generator;
    private final ItemAnalysisService itemAnalysisService;

    private in.mahametro.competency.framework.HierarchyService hierarchy;

    @org.springframework.beans.factory.annotation.Autowired
    public void setHierarchy(in.mahametro.competency.framework.HierarchyService hierarchy) {
        this.hierarchy = hierarchy;
    }

    public QuestionController(QuestionRepository questions, QuestionOptionRepository options,
            QuestionHistoryRepository history, CompetencyRepository competencies, QuestionImportService importer,
            QuestionWorkflowService workflow, SectionLockService sectionLocks, MediaRepository mediaRepository,
            CurrentUser currentUser, AccessService access, AiQuestionGeneratorService generator,
            ItemAnalysisService itemAnalysisService) {
        this.questions = questions;
        this.options = options;
        this.history = history;
        this.competencies = competencies;
        this.importer = importer;
        this.workflow = workflow;
        this.sectionLocks = sectionLocks;
        this.mediaRepository = mediaRepository;
        this.currentUser = currentUser;
        this.access = access;
        this.generator = generator;
        this.itemAnalysisService = itemAnalysisService;
    }

    @GetMapping("/generate")
    public String showGenerator(Principal principal, Model model) {
        currentUser.requireAny(principal, "question.write", "question.manage");
        model.addAttribute("competencies", competencies.findAllByOrderByCodeAsc());
        return "questions/generate";
    }

    @PostMapping("/generate")
    public String runGenerator(@RequestParam("competencyCode") String competencyCode,
                               @RequestParam(name = "targetLevel", defaultValue = "3") int targetLevel,
                               @RequestParam(name = "qtype", defaultValue = "single") String qtype,
                               @RequestParam(name = "nItems", defaultValue = "5") int nItems,
                               @RequestParam("sourceRef") String sourceRef,
                               @RequestParam("referenceText") String referenceText,
                               @RequestParam(name = "misconceptions", defaultValue = "") String misconceptionsText,
                               Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage");
        AiQuestionGeneratorService.GenerationRequest req = new AiQuestionGeneratorService.GenerationRequest();
        req.competencyCode = competencyCode;
        req.targetLevel = targetLevel;
        req.qtype = qtype;
        req.nItems = nItems;
        req.sourceRef = sourceRef;
        req.referenceText = referenceText;
        req.authorEmpId = me.getEmpId();
        if (targetLevel <= 1) { req.bloom = "Remember"; req.difficultyBand = "easy"; }
        else if (targetLevel == 2) { req.bloom = "Understand"; req.difficultyBand = "easy"; }
        else if (targetLevel == 3) { req.bloom = "Apply"; req.difficultyBand = "medium"; }
        else { req.bloom = "Analyse"; req.difficultyBand = "hard"; }

        if (misconceptionsText != null && !misconceptionsText.isBlank()) {
            req.misconceptions = java.util.Arrays.stream(misconceptionsText.split("\n"))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
        }

        AiQuestionGeneratorService.GeneratedBatchResult batch = generator.generateBatch(req);
        model.addAttribute("batchResult", batch);
        model.addAttribute("competencies", competencies.findAllByOrderByCodeAsc());
        model.addAttribute("message", "Generated " + batch.generatedCount + " items (" + batch.passedCount + " clean, " + batch.warnedCount + " with warnings, " + batch.blockedCount + " blocked by QC).");
        return "questions/generate";
    }

    @GetMapping
    public String list(@RequestParam(name = "status", defaultValue = "") String status,
            @RequestParam(name = "topicNo", defaultValue = "") String topicNo,
            @RequestParam(name = "q", defaultValue = "") String q,
            @RequestParam(name = "size", defaultValue = "50") int size,
            @RequestParam(name = "page", defaultValue = "0") int page, Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.approve", "question.manage", "access.manage");
        int pageSize = Math.max(20, Math.min(200, size));
        Pageable pageable = PageRequest.of(Math.max(page, 0), pageSize, Sort.by(Sort.Direction.DESC, "id"));
        Page<Question> result;
        boolean hasStatus = status != null && !status.isBlank();
        boolean hasTopic = topicNo != null && !topicNo.isBlank();
        String trimmedQ = q != null ? q.trim() : "";
        boolean hasQ = !trimmedQ.isEmpty();

        if (hasQ) {
            List<String> filterStatuses;
            boolean filterByStatus = hasStatus;
            if (hasStatus && "NON_APPROVED".equalsIgnoreCase(status)) {
                filterStatuses = List.of(Question.DRAFT, Question.SUBMITTED, Question.CHANGES_REQUESTED, Question.REJECTED);
            } else if (hasStatus) {
                filterStatuses = List.of(status.trim());
            } else {
                filterStatuses = List.of("__NONE__");
            }
            result = questions.searchBank(
                    hasTopic ? topicNo.trim() : "",
                    filterByStatus,
                    filterStatuses,
                    trimmedQ.toLowerCase(java.util.Locale.ROOT),
                    pageable);
        } else if (hasStatus && "NON_APPROVED".equalsIgnoreCase(status)) {
            List<String> nonApp = List.of(Question.DRAFT, Question.SUBMITTED, Question.CHANGES_REQUESTED, Question.REJECTED);
            result = hasTopic ? questions.findByTopicNoAndStatusIn(topicNo, nonApp, pageable)
                    : questions.findByStatusIn(nonApp, pageable);
        } else if (hasStatus) {
            result = hasTopic ? questions.findByTopicNoAndStatus(topicNo, status, pageable)
                    : questions.findByStatus(status, pageable);
        } else {
            result = hasTopic ? questions.findByTopicNo(topicNo, pageable)
                    : questions.findAll(pageable);
        }

        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");
        boolean isProgrammer = access.hasAny(me.getId(), "question.write");
        Map<String, SectionLock> progLocks = sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER);
        Set<Long> editableIds = new HashSet<>();
        for (Question item : result.getContent()) {
            if (isCellOrAdmin || workflow.canSmeApprove(me, item.getCompetencyCode())) {
                editableIds.add(item.getId());
            } else if (isProgrammer
                    && (Question.DRAFT.equalsIgnoreCase(item.getStatus()) || Question.CHANGES_REQUESTED.equalsIgnoreCase(item.getStatus()))) {
                SectionLock lk = progLocks.get(item.getTopicNo());
                boolean isAuthor = item.getAuthorEmpId() != null && item.getAuthorEmpId().equalsIgnoreCase(me.getEmpId());
                boolean holdsLock = lk != null && lk.getLockedByEmpId().equalsIgnoreCase(me.getEmpId());
                boolean peerLocked = lk != null && !holdsLock;
                if ((isAuthor && !peerLocked) || holdsLock) {
                    editableIds.add(item.getId());
                }
            }
        }

        model.addAttribute("result", result);
        model.addAttribute("editableIds", editableIds);
        model.addAttribute("status", status);
        model.addAttribute("topicNo", topicNo);
        model.addAttribute("q", trimmedQ);
        model.addAttribute("pageSize", pageSize);
        model.addAttribute("draftCount", questions.countByStatus(Question.DRAFT));
        model.addAttribute("waiting", questions.countByStatus(Question.SUBMITTED));
        model.addAttribute("changesRequestedCount", questions.countByStatus(Question.CHANGES_REQUESTED));
        model.addAttribute("inBank", questions.countByStatus(Question.APPROVED));
        model.addAttribute("rejectedCount", questions.countByStatus(Question.REJECTED));
        model.addAttribute("sections", sectionLocks.getAllSections());
        model.addAttribute("canUpload", access.hasAny(me.getId(), "question.write", "question.manage", "access.manage"));
        model.addAttribute("canApprove", access.hasAny(me.getId(), "question.approve", "question.manage", "access.manage"));
        return "questions/list";
    }

    @GetMapping("/{id:\\d+}")
    public String view(@PathVariable("id") Long id, Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.approve", "question.manage", "access.manage");
        Question q = questions.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Question not found: " + id));
        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");
        boolean canEdit = isCellOrAdmin || workflow.canSmeApprove(me, q.getCompetencyCode());
        if (!canEdit && access.hasAny(me.getId(), "question.write")
                && (Question.DRAFT.equalsIgnoreCase(q.getStatus()) || Question.CHANGES_REQUESTED.equalsIgnoreCase(q.getStatus()))) {
            SectionLock lk = sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER).get(q.getTopicNo());
            boolean isAuthor = q.getAuthorEmpId() != null && q.getAuthorEmpId().equalsIgnoreCase(me.getEmpId());
            boolean holdsLock = lk != null && lk.getLockedByEmpId().equalsIgnoreCase(me.getEmpId());
            canEdit = (isAuthor && lk == null) || holdsLock;
        }
        QuestionView qv = toView(q);
        model.addAttribute("view", qv);
        model.addAttribute("v", qv);
        model.addAttribute("canEditQuestion", canEdit);
        model.addAttribute("history", history.findByQuestionIdOrderByIdAsc(id));
        return "questions/view";
    }

    @GetMapping("/upload")
    public String uploadForm(Principal principal, Model model) {
        currentUser.requireAny(principal, "question.write", "question.manage");
        model.addAttribute("competencies", competencies.findAll(Sort.by("code")));
        return "questions/upload";
    }

    @PostMapping("/upload")
    public String upload(@RequestParam("competencyCode") String competencyCode,
            @RequestParam(value = "pool", required = false, defaultValue = "exam") String pool,
            @RequestParam("file") MultipartFile file, Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage");
        ImportReport report;
        try (InputStream in = file.getInputStream()) {
            report = importer.importFile(me, competencyCode, pool, in);
        } catch (IOException e) {
            report = new ImportReport();
            report.error(0, "The file could not be opened.");
        }
        model.addAttribute("report", report);
        model.addAttribute("competencies", competencies.findAll(Sort.by("code")));
        model.addAttribute("chosen", competencyCode);
        return "questions/upload";
    }

    @GetMapping("/template.xlsx")
    public ResponseEntity<byte[]> template(Principal principal) throws IOException {
        currentUser.requireAny(principal, "question.write", "question.manage");
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.CellStyle head = workbook.createCellStyle();
            org.apache.poi.ss.usermodel.Font bold = workbook.createFont();
            bold.setBold(true);
            head.setFont(bold);
            org.apache.poi.ss.usermodel.CellStyle required = workbook.createCellStyle();
            required.cloneStyleFrom(head);
            required.setFillForegroundColor(org.apache.poi.ss.usermodel.IndexedColors.LIGHT_YELLOW.getIndex());
            required.setFillPattern(org.apache.poi.ss.usermodel.FillPatternType.SOLID_FOREGROUND);

            // Sheet 1: the questions. Yellow headings must be filled.
            Sheet sheet = workbook.createSheet("Questions");
            Row header = sheet.createRow(0);
            for (int i = 0; i < QuestionImportService.HEADINGS.length; i++) {
                org.apache.poi.ss.usermodel.Cell c = header.createCell(i);
                c.setCellValue(QuestionImportService.HEADINGS[i]);
                c.setCellStyle("YES".equals(QuestionImportService.HELP[i][0]) ? required : head);
                sheet.setColumnWidth(i, 24 * 256);
            }
            sheet.createFreezePane(0, 1);
            // Drop-down for Exam / Practice in column B.
            org.apache.poi.ss.usermodel.DataValidationHelper dv = sheet.getDataValidationHelper();
            sheet.addValidationData(dv.createValidation(dv.createExplicitListConstraint(new String[]{"Exam", "Practice"}),
                    new org.apache.poi.ss.util.CellRangeAddressList(1, 5000, 1, 1)));
            sheet.addValidationData(dv.createValidation(dv.createExplicitListConstraint(new String[]{"1", "2", "3", "4", "5"}),
                    new org.apache.poi.ss.util.CellRangeAddressList(1, 5000, 25, 25)));

            // Sheet 2: what each column means.
            Sheet help = workbook.createSheet("How to fill");
            Row hh = help.createRow(0);
            String[] titles = {"Column", "Required?", "What to write"};
            for (int i = 0; i < titles.length; i++) {
                hh.createCell(i).setCellValue(titles[i]);
                hh.getCell(i).setCellStyle(head);
            }
            for (int i = 0; i < QuestionImportService.HEADINGS.length; i++) {
                Row r = help.createRow(i + 1);
                r.createCell(0).setCellValue(QuestionImportService.HEADINGS[i]);
                r.createCell(1).setCellValue(QuestionImportService.HELP[i][0]);
                r.createCell(2).setCellValue(QuestionImportService.HELP[i][1]);
            }
            Row note = help.createRow(QuestionImportService.HEADINGS.length + 2);
            note.createCell(0).setCellValue("Rules");
            note.createCell(2).setCellValue("One question per row. Keep the heading row as it is. Choose the competency on the upload page. "
                    + "Each row is checked for quality and duplicates; rows with a problem are listed after upload and the rest are added.");
            help.setColumnWidth(0, 32 * 256);
            help.setColumnWidth(1, 14 * 256);
            help.setColumnWidth(2, 110 * 256);

            // Sheet 3: the codes to use.
            Sheet codes = workbook.createSheet("Codes");
            Row ch = codes.createRow(0);
            String[] cTitles = {"Level", "Code", "Name"};
            for (int i = 0; i < cTitles.length; i++) {
                ch.createCell(i).setCellValue(cTitles[i]);
                ch.getCell(i).setCellStyle(head);
            }
            int rn = 1;
            for (Map<String, Object> c : hierarchy.tree()) {
                rn = codeRow(codes, rn, "Competency", c, "");
            }
            codes.setColumnWidth(0, 16 * 256);
            codes.setColumnWidth(1, 18 * 256);
            codes.setColumnWidth(2, 80 * 256);

            workbook.write(out);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"question-upload-template.xlsx\"")
                    .contentType(MediaType.parseMediaType(XLSX))
                    .body(out.toByteArray());
        }
    }

    @SuppressWarnings("unchecked")
    private static int codeRow(Sheet sheet, int rn, String level, Map<String, Object> node, String indent) {
        Row r = sheet.createRow(rn++);
        r.createCell(0).setCellValue(level);
        r.createCell(1).setCellValue(String.valueOf(node.get("code")));
        r.createCell(2).setCellValue(indent + node.get("name"));
        String next = switch (level) {
            case "Competency" -> "Sub-competency";
            case "Sub-competency" -> "Topic";
            default -> "Sub-topic";
        };
        for (Map<String, Object> child : (List<Map<String, Object>>) node.get("children")) {
            rn = codeRow(sheet, rn, next, child, indent + "    ");
        }
        return rn;
    }

    /** Questions waiting for this subject expert or Assessment Cell, 25 at a time, oldest first. */
    @GetMapping("/pending")
    public String pending(Principal principal, Model model) {
        Employee me = currentUser.requireAny(principal, "question.approve", "question.manage", "access.manage");
        boolean isCellOrAdmin = access.hasAny(me.getId(), "question.manage", "access.manage");
        Map<String, SectionLock> reviewLocks = sectionLocks.getLocksByKind(SectionLock.ROLE_APPROVER);
        List<QuestionView> views = new ArrayList<>();
        Pageable oldestFirst = PageRequest.of(0, 500, Sort.by("id"));
        for (Question question : questions.findByStatus(Question.SUBMITTED, oldestFirst).getContent()) {
            if (views.size() >= 25) {
                break;
            }
            SectionLock lock = reviewLocks.get(question.getTopicNo());
            boolean peerLocked = lock != null && !lock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId()) && !isCellOrAdmin;
            if (peerLocked) {
                continue;
            }
            boolean notOwnAuthor = !question.getAuthorEmpId().equalsIgnoreCase(me.getEmpId()) || isCellOrAdmin;
            if (notOwnAuthor && workflow.canSmeApprove(me, question.getCompetencyCode())) {
                views.add(toView(question));
            }
        }
        model.addAttribute("items", views);
        return "questions/pending";
    }

    @PostMapping("/{id:\\d+}/approve")
    public String approve(@PathVariable("id") Long id,
            @RequestParam(name = "note", defaultValue = "") String note,
            @RequestParam(name = "returnTo", defaultValue = "/questions/pending") String returnTo,
            Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.approve", "question.manage", "access.manage");
        try {
            checkApproverLock(me, id);
            Question question = workflow.approve(me, id, note);
            String done = Question.APPROVED.equals(question.getStatus())
                    ? question.getCode() + " approved and added to the bank."
                    : question.getCode() + " signed; it moves to the next review stage.";
            redirect.addFlashAttribute("message", done);
            redirect.addFlashAttribute("successMsg", done);
        } catch (WorkflowException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            redirect.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:" + safeReturnTo(returnTo, "/questions/pending");
    }

    @PostMapping("/{id:\\d+}/reject")
    public String reject(@PathVariable("id") Long id,
            @RequestParam(name = "note", defaultValue = "") String note,
            @RequestParam(name = "returnTo", defaultValue = "/questions/pending") String returnTo,
            Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.approve", "question.manage", "access.manage");
        try {
            checkApproverLock(me, id);
            Question question = workflow.reject(me, id, note);
            redirect.addFlashAttribute("message", question.getCode() + " rejected.");
            redirect.addFlashAttribute("successMsg", question.getCode() + " rejected.");
        } catch (WorkflowException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            redirect.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:" + safeReturnTo(returnTo, "/questions/pending");
    }

    private String safeReturnTo(String returnTo, String fallback) {
        if (returnTo == null || returnTo.isBlank()
                || !returnTo.startsWith("/") || returnTo.startsWith("//") || returnTo.startsWith("/\\")
                || returnTo.contains("://") || returnTo.contains("\r") || returnTo.contains("\n")) {
            return fallback;
        }
        return returnTo;
    }

    @PostMapping("/{id:\\d+}/send-back")
    public String sendBackFromView(@PathVariable("id") Long id,
            @RequestParam(name = "comment", defaultValue = "") String comment,
            Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.approve", "question.manage", "access.manage");
        try {
            checkApproverLock(me, id);
            Question question = workflow.sendBack(me, id, comment);
            redirect.addFlashAttribute("successMsg", question.getCode() + " sent back to programmer with comments.");
        } catch (WorkflowException e) {
            redirect.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/questions/" + id;
    }

    @PostMapping("/{id:\\d+}/submit")
    public String submitFromView(@PathVariable("id") Long id,
            @RequestParam(name = "note", defaultValue = "") String note,
            Principal principal, RedirectAttributes redirect) {
        Employee me = currentUser.requireAny(principal, "question.write", "question.manage", "access.manage");
        try {
            if (!access.hasAny(me.getId(), "question.manage", "access.manage")) {
                Question q = questions.findById(id).orElseThrow(() -> new WorkflowException("No such question"));
                SectionLock lk = sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER).get(q.getTopicNo());
                if (lk != null && !lk.getLockedByEmpId().equalsIgnoreCase(me.getEmpId())) {
                    throw new WorkflowException("Section '" + q.getTopicNo() + "' is currently claimed by Programmer " + lk.getLockedByName() + ".");
                }
                boolean isAuthor = q.getAuthorEmpId() != null && q.getAuthorEmpId().equalsIgnoreCase(me.getEmpId());
                boolean holdsLock = lk != null && lk.getLockedByEmpId().equalsIgnoreCase(me.getEmpId());
                if (!isAuthor && !holdsLock) {
                    throw new WorkflowException("Claim this section or author the draft to submit it for approval.");
                }
            }
            Question question = workflow.submitForApproval(me, id, note);
            redirect.addFlashAttribute("successMsg", question.getCode() + " submitted to SME review queue.");
        } catch (WorkflowException e) {
            redirect.addFlashAttribute("errorMsg", e.getMessage());
        }
        return "redirect:/questions/" + id;
    }

    @GetMapping("/analysis")
    public String showItemAnalysis(Principal principal, Model model) {
        currentUser.requireAny(principal, "question.write", "question.approve", "question.manage", "access.manage");
        List<ItemAnalysisService.ItemAnalysisResult> results = itemAnalysisService.previewAllItemAnalysis();
        model.addAttribute("results", results);
        long flaggedCount = results.stream().filter(r -> r.getFlags() != null && !r.getFlags().isEmpty() && !r.getFlags().get(0).contains("No test attempts")).count();
        model.addAttribute("flaggedCount", flaggedCount);
        return "questions/analysis";
    }

    @PostMapping("/analysis/run")
    public String runItemAnalysisBatch(Principal principal, RedirectAttributes redirect) {
        currentUser.requireAny(principal, "question.write", "question.approve", "question.manage", "access.manage");
        List<ItemAnalysisService.ItemAnalysisResult> results = itemAnalysisService.runAllItemAnalysis();
        redirect.addFlashAttribute("message", "Item Analysis completed successfully for " + results.size() + " items.");
        return "redirect:/questions/analysis";
    }

    private void checkApproverLock(Employee me, Long questionId) {
        if (access.hasAny(me.getId(), "question.manage", "access.manage")) {
            return;
        }
        Question q = questions.findById(questionId).orElseThrow(() -> new WorkflowException("No such question"));
        SectionLock lock = sectionLocks.getLocksByKind(SectionLock.ROLE_APPROVER).get(q.getTopicNo());
        if (lock != null && !lock.getLockedByEmpId().equalsIgnoreCase(me.getEmpId())) {
            throw new WorkflowException("Section '" + q.getTopicNo() + "' is currently claimed by Approver " + lock.getLockedByName() + ".");
        }
    }

    private QuestionView toView(Question question) {
        String kindOverride = null;
        String ref = question.getMediaRef();
        if (ref != null && ref.trim().matches("^(/media/)?\\d+$")) {
            try {
                long mid = Long.parseLong(ref.trim().replace("/media/", ""));
                Media m = mediaRepository.findById(mid).orElse(null);
                if (m != null && m.getKind() != null && !m.getKind().isBlank()) {
                    kindOverride = m.getKind();
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return new QuestionView(question, options.findByQuestionIdOrderByOrdAsc(question.getId()), kindOverride);
    }
}
