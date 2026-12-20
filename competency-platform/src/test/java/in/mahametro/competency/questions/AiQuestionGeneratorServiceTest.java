package in.mahametro.competency.questions;

import static org.junit.jupiter.api.Assertions.*;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AiQuestionGeneratorServiceTest {

    @Autowired AiQuestionGeneratorService generator;
    @Autowired EmployeeRepository employees;
    @Autowired QuestionRepository questions;

    @Test
    void nonRailDomainCompetenciesAvoidRailBoilerplateAndSupportTrueFalseAndPassageSets() {
        String authorId = "AI-TEST-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        employees.save(new Employee(authorId, "AI Test Author"));

        AiQuestionGeneratorService.StudioRequest req = new AiQuestionGeneratorService.StudioRequest();
        req.provider = "builtin";
        req.department = "Finance & HR";
        req.sectionKey = "general";
        req.competencyCode = "D19";
        req.targetLevel = 3;
        req.timeSeconds = 75;
        req.qtype = "truefalse";
        req.nItems = 2;
        req.confusionLevel = "HIGH";
        req.sourceRef = "Finance Delegation Manual Sec 5";
        req.referenceText = "Purchase proposals above 50 lakh INR require Internal Finance vetting before tender issue. Three-bid evaluation is mandatory.";
        req.authorEmpId = authorId;
        req.saveAsDraft = true;
        req.previewApproved = true;

        AiQuestionGeneratorService.GeneratedBatchResult res = generator.generateBatchFromStudio(req);
        assertEquals(2, res.generatedCount);
        assertEquals(0, res.blockedCount, "Valid D19 truefalse items must not be blocked: " + res.batchLogs);
        assertEquals(2, res.questionIds.size());
        for (Long qid : res.questionIds) {
            Question q = questions.findById(qid).orElseThrow();
            assertEquals("D19", q.getCompetencyCode());
            assertTrue(q.getCode().startsWith("D19-"));
            assertEquals("truefalse", q.getQtype());
            assertFalse(q.getStemEn().contains("station A and B"), "Non-rail competency must not receive rail boilerplate");
            assertFalse(q.getStemMr().contains("मुलांनो"));
            assertFalse(q.getStemMr().contains("**"));
        }

        // Passage linked set on IT competency D29
        AiQuestionGeneratorService.StudioRequest psgReq = new AiQuestionGeneratorService.StudioRequest();
        psgReq.provider = "builtin";
        psgReq.department = "IT";
        psgReq.sectionKey = "general";
        psgReq.competencyCode = "D29";
        psgReq.targetLevel = 4;
        psgReq.timeSeconds = 110;
        psgReq.qtype = "passage";
        psgReq.nItems = 2;
        psgReq.sourceRef = "IT Security Policy Cl 8";
        psgReq.referenceText = "Multi-factor authentication is mandatory for SCADA administrative access. Session idle timeout must not exceed 15 minutes.";
        psgReq.authorEmpId = authorId;
        psgReq.saveAsDraft = true;
        psgReq.previewApproved = true;

        AiQuestionGeneratorService.GeneratedBatchResult psgRes = generator.generateBatchFromStudio(psgReq);
        assertEquals(2, psgRes.generatedCount);
        assertEquals(0, psgRes.blockedCount, "Valid D29 passage items must not be blocked: " + psgRes.batchLogs);
        assertEquals(2, psgRes.questionIds.size());
        List<Question> psgQs = psgRes.questionIds.stream().map(id -> questions.findById(id).orElseThrow()).toList();
        assertNotNull(psgQs.get(0).getPassageId());
        assertEquals(psgQs.get(0).getPassageId(), psgQs.get(1).getPassageId());
        assertEquals(1, psgQs.get(0).getPassageOrder());
        assertEquals(2, psgQs.get(1).getPassageOrder());
    }
}
