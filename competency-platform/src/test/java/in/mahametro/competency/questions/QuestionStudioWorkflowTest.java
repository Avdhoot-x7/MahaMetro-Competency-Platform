package in.mahametro.competency.questions;

import static org.junit.jupiter.api.Assertions.*;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class QuestionStudioWorkflowTest {

    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired LlmProviderService llm;
    @Autowired AiProviderConfigRepository providerConfigs;
    @Autowired ResourceLibraryService resourceService;
    @Autowired SectionLockService sectionLocks;
    @Autowired WeaknessLoopService weaknessLoop;
    @Autowired AiQuestionGeneratorService generator;
    @Autowired QuestionWorkflowService workflow;
    @Autowired QuestionRepository questions;

    private Employee staff(String empId, String roleCode) {
        return employees.findByEmpId(empId).orElseGet(() -> {
            Employee e = employees.save(new Employee(empId, empId + " Test"));
            employeeRoles.save(new EmployeeRole(e.getId(), roleCode, "ALL", "", "test"));
            return e;
        });
    }

    @Test
    void byokKeyEncryptionMasksSecretAndTestsBuiltinOffline() {
        AiProviderConfig saved = llm.saveProviderConfig("TEST-PROG", "claude",
                "claude-sonnet-4-20250514", "", "sk-ant-api03-secret-token-7890");
        assertNotNull(saved.getId());
        assertFalse(saved.getEncryptedKey().contains("secret-token-7890"), "Plaintext key must never be stored");
        assertEquals("sk-...7890", saved.getKeyHint());

        LlmProviderService.ConnectionCheckResult builtin = llm.testConnection("TEST-PROG", "builtin", "", "", "");
        assertTrue(builtin.ok());

        llm.deleteConfig("TEST-PROG", "claude");
        assertTrue(providerConfigs.findByOwnerEmpIdAndProvider("TEST-PROG", "claude").isEmpty());
    }

    @Test
    void resourceUploadExtractsDocxAndTxtCleanly() throws Exception {
        Employee prog = staff("STUDIO-P1", "programmer");

        byte[] docxBytes;
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("25kV Overhead Catenary neutral section passing protocol requires VCB open before dead zone.");
            doc.write(bos);
            docxBytes = bos.toByteArray();
        }
        MockMultipartFile file = new MockMultipartFile(
                "file", "catenary_sop.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", docxBytes);

        KnowledgeResource res = resourceService.storeUpload(
                prog, "Catenary Neutral SOP", "Operations", "rolling_stock", "D03", "SOP-ELEC-09", file, "");
        assertNotNull(res.getId());
        assertEquals("DOCX", res.getFileType());
        assertTrue(res.getExtractedText().contains("25kV Overhead Catenary"));

        MockMultipartFile txtFile = new MockMultipartFile(
                "file", "spad_rules.txt", "text/plain",
                "SPAD zero tolerance rule: Stop immediately and contact OCC before movement.".getBytes(StandardCharsets.UTF_8));
        KnowledgeResource txtRes = resourceService.storeUpload(
                prog, "SPAD Zero Tolerance", "Operations", "train_ops", "D04", "SOP-SPAD-01", txtFile, "");
        assertEquals("TXT", txtRes.getFileType());
        assertTrue(txtRes.getCharCount() > 20);
    }

    @Test
    void concurrentSectionLocksAreExclusiveAndReleaseCleanly() {
        Employee p1 = staff("LOCK-P1", "programmer");
        Employee p2 = staff("LOCK-P2", "programmer");
        Employee cell = staff("LOCK-CELL", "cell");

        sectionLocks.claimSection(SectionLock.ROLE_PROGRAMMER, "train_ops", p1, "Working on Train Ops");
        assertThrows(WorkflowException.class,
                () -> sectionLocks.claimSection(SectionLock.ROLE_PROGRAMMER, "train_ops", p2, "Should fail"));

        // Claiming a second section automatically releases the previous lock ("one at a time")
        sectionLocks.claimSection(SectionLock.ROLE_PROGRAMMER, "rolling_stock", p1, "Switched section");
        assertFalse(sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER).containsKey("train_ops"));
        assertEquals("LOCK-P1", sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER).get("rolling_stock").getLockedByEmpId());

        // Non-owner cannot release another user's lock
        assertThrows(WorkflowException.class,
                () -> sectionLocks.releaseSection(SectionLock.ROLE_PROGRAMMER, "rolling_stock", p2, false));

        // Cell override succeeds
        sectionLocks.releaseSection(SectionLock.ROLE_PROGRAMMER, "rolling_stock", cell, true);
        assertFalse(sectionLocks.getLocksByKind(SectionLock.ROLE_PROGRAMMER).containsKey("rolling_stock"));
    }

    @Test
    void studioPreviewDraftSendBackResubmitApproveRecallRoundTrip() throws Exception {
        Employee prog = staff("FLOW-PROG", "programmer");
        Employee sme = staff("FLOW-SME", "subject_expert");

        AiQuestionGeneratorService.StudioRequest req = new AiQuestionGeneratorService.StudioRequest();
        req.provider = "builtin";
        req.department = "Operations";
        req.sectionKey = "signaling_telecom";
        req.competencyCode = "D05";
        req.targetLevel = 4;
        req.timeSeconds = 115;
        req.qtype = "single";
        req.nItems = 2;
        req.confusionLevel = "HIGH";
        req.scenarioPrompt = "Axle counter reset during peak headway with turnout failure at Sitabuldi junction.";
        req.extraPrompt = "Include near-miss interlocking verification distractors.";
        req.includeWeaknessLoop = true;
        req.saveAsDraft = true;
        req.authorEmpId = prog.getEmpId();

        List<AiQuestionGeneratorService.PreviewDraft> previews = generator.previewQuestions(req);
        assertEquals(2, previews.size());
        for (AiQuestionGeneratorService.PreviewDraft p : previews) {
            assertEquals(4, p.targetLevel());
            assertEquals(115, p.timeSeconds());
            assertFalse(p.stemMr().contains("मुलांनो"));
            assertFalse(p.stemMr().contains("**"));
            assertFalse(p.rationaleMr().contains("पायरी"));
        }

        AiQuestionGeneratorService.GeneratedBatchResult batch = generator.generateBatchFromStudio(req);
        assertEquals(2, batch.generatedCount);
        Long q1Id = batch.questionIds.get(0);
        Long q2Id = batch.questionIds.get(1);

        Question q1 = questions.findById(q1Id).orElseThrow();
        assertEquals(Question.DRAFT, q1.getStatus());

        // Submit q1 -> SME sends back with comment -> Programmer fixes/resubmits -> SME approves -> Recalls to DRAFT
        workflow.submitForApproval(prog, q1Id, "Ready for SME check");
        assertEquals(Question.SUBMITTED, questions.findById(q1Id).orElseThrow().getStatus());

        assertThrows(WorkflowException.class, () -> workflow.sendBack(sme, q1Id, "   "));
        workflow.sendBack(sme, q1Id, "Clarify axle counter supervisor key handover sequence.");
        Question sentBack = questions.findById(q1Id).orElseThrow();
        assertEquals(Question.CHANGES_REQUESTED, sentBack.getStatus());
        assertTrue(sentBack.getReviewComment().contains("axle counter"));

        workflow.submitForApproval(prog, q1Id, "Added supervisor key sequence");
        workflow.approve(sme, q1Id, "Verified against Signaling SOP");
        assertEquals(Question.APPROVED, questions.findById(q1Id).orElseThrow().getStatus());

        // An approved exam item is sealed: it cannot be recalled to draft (and so read again).
        assertThrows(WorkflowException.class,
                () -> workflow.moveToNonApproved(sme, q1Id, Question.DRAFT, "Updating curve speed table"));
        assertEquals(Question.APPROVED, questions.findById(q1Id).orElseThrow().getStatus());

        // A practice item is not sealed and can still be recalled for editing.
        Question practice = questions.findById(q1Id).orElseThrow();
        practice.setPool("practice");
        questions.save(practice);
        workflow.moveToNonApproved(sme, q1Id, Question.DRAFT, "Updating curve speed table");
        assertEquals(Question.DRAFT, questions.findById(q1Id).orElseThrow().getStatus());

        // Programmer unsaves / discards q2 while still DRAFT
        workflow.discardDraft(prog, q2Id);
        assertTrue(questions.findById(q2Id).isEmpty());
    }
}
