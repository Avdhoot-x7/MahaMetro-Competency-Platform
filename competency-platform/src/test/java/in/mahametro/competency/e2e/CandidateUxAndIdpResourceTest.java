package in.mahametro.competency.e2e;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.access.EmployeeRole;
import in.mahametro.competency.access.EmployeeRoleRepository;
import in.mahametro.competency.delivery.Attempt;
import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.AttemptItemRepository;
import in.mahametro.competency.delivery.AttemptRepository;
import in.mahametro.competency.development.DevelopmentPlan;
import in.mahametro.competency.development.DevelopmentPlanRepository;
import in.mahametro.competency.development.IdpResource;
import in.mahametro.competency.development.IdpResourceRepository;
import in.mahametro.competency.development.PrescriptionService;
import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.scoring.CompetencyScore;
import in.mahametro.competency.scoring.CompetencyScoreRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CandidateUxAndIdpResourceTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired EmployeeRoleRepository employeeRoles;
    @Autowired AssessmentTestRepository tests;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired AttemptRepository attempts;
    @Autowired AttemptItemRepository attemptItems;
    @Autowired CompetencyScoreRepository scoreRepo;
    @Autowired PrescriptionService prescriptionService;
    @Autowired DevelopmentPlanRepository planRepository;
    @Autowired IdpResourceRepository idpResourceRepository;

    private Employee createUser(String prefix, String roleCode, boolean assessee) {
        String empId = prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Employee e = new Employee(empId, "Candidate " + empId);
        e.setDesignation("Station Controller");
        e.setDepartment("Operations");
        e.setRoleFamilyCode("SC");
        e.setGradeCode("G1");
        e.setSector("Orange Line");
        e.setLocation("Nagpur");
        e.setAssessee(assessee);
        e.setAccountCategory(assessee ? Employee.CAT_OPERATIONAL_STAFF : Employee.CAT_GOVERNANCE_STAFF);
        e = employees.save(e);
        employeeRoles.save(new EmployeeRole(e.getId(), roleCode, "ALL", "", "test"));
        return e;
    }

    @Test
    void programmerAndCellCanAuthorIdpResourceAndProposedCandidateIdpShowsItWithWrongQuestions() throws Exception {
        Employee programmer = createUser("UX-PROG", "programmer", false);
        Employee cand = createUser("UX-CAND", "employee", true);

        // Give candidate a failing score on C01 and an unanswered/wrong AttemptItem so wrong ledger renders
        scoreRepo.save(new CompetencyScore(cand.getId(), "C01", "T0", "test", 40.0, "test"));
        DevelopmentPlan plan = prescriptionService.generatePlan(cand, "T0");
        assertEquals(DevelopmentPlan.STATUS_PROPOSED, plan.getStatus());

        Question q = new Question("Q-IDP-" + UUID.randomUUID().toString().substring(0, 5), "C01",
                "Which extinguisher is used for live electrical fires?", "AUTHOR");
        q.setQtype("mcq");
        q.setStatus(Question.APPROVED);
        q.setRationaleEn("Use CO2 extinguisher for energized electrical equipment.");
        q.setTopicNo("safety_fire");
        q = questions.save(q);
        QuestionOption wrongOpt = options.save(new QuestionOption(q.getId(), 1, "Water Jet", "", false, ""));
        options.save(new QuestionOption(q.getId(), 2, "CO2 Extinguisher", "", true, ""));

        AssessmentTest t = new AssessmentTest("T-IDP-" + UUID.randomUUID().toString().substring(0, 4), "Baseline Test", "T0", 30);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        t = tests.save(t);

        Attempt att = new Attempt(t.getId(), cand.getId(), "T0", 42L, LocalDateTime.now().plusMinutes(30));
        att.setStatus(Attempt.STATUS_SCORED);
        att.setSubmittedAt(LocalDateTime.now());
        att.setScore(BigDecimal.ZERO);
        att.setMaxScore(BigDecimal.ONE);
        att.setPercent(BigDecimal.ZERO);
        att = attempts.save(att);

        AttemptItem ai = new AttemptItem(att.getId(), q.getId(), 1, "C01", "safety_fire", "mcq", BigDecimal.ONE, "");
        ai.setSelectedOptions(wrongOpt.getId().toString());
        ai.setIsCorrect(Boolean.FALSE);
        ai.setAwardedScore(BigDecimal.ZERO);
        attemptItems.save(ai);

        // Programmer studio renders IDP resource authoring panel
        mockMvc.perform(get("/questions/studio").with(user(programmer.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("IDP Study Materials")));

        // Upload PDF + guidance text + course URL as Programmer
        byte[] pdfBytes = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
        MockMultipartFile pdfFile = new MockMultipartFile("file", "fire-manual.pdf", "application/pdf", pdfBytes);

        mockMvc.perform(multipart("/questions/idp-resources")
                        .file(pdfFile)
                        .with(user(programmer.getEmpId())).with(csrf())
                        .param("competencyCode", "C01")
                        .param("title", "Author-Curated CO2 Fire Guide")
                        .param("guidanceText", "Read Section 3.4 before retest.")
                        .param("courseUrl", "https://example.org/fire-course")
                        .param("bookRef", "Maha Metro Safety Handbook Ch 3"))
                .andExpect(status().is3xxRedirection());

        List<IdpResource> savedList = idpResourceRepository
                .findByCompetencyCodeOrCompetencyCodeIsNullOrderByCompetencyCodeDescCreatedAtDesc("C01");
        assertTrue(savedList.stream().anyMatch(r -> "Author-Curated CO2 Fire Guide".equals(r.getTitle())));
        IdpResource uploaded = savedList.stream()
                .filter(r -> "Author-Curated CO2 Fire Guide".equals(r.getTitle()))
                .findFirst().orElseThrow();

        // Candidate lands on /plans (Topic Selector Dropdown mode) even though plan is STILL 'proposed'
        mockMvc.perform(get("/plans").with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"idp-table\"")))
                .andExpect(content().string(containsString("/plans/training/C01")))
                .andExpect(content().string(containsString("Start training")));

        // "Start training" opens the topic's training page: files, links and the practice test
        mockMvc.perform(get("/plans/training/C01").with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Author-Curated CO2 Fire Guide")))
                .andExpect(content().string(containsString("/plans/training/C01/file/" + uploaded.getId())))
                .andExpect(content().string(containsString("Training score")));
        mockMvc.perform(get("/plans/training/C01/file/" + uploaded.getId()).with(user(cand.getEmpId())))
                .andExpect(status().is3xxRedirection());

        // Candidate opens /plans/{id}?comp=C01 and sees authored resource, course URL, PDF download, and wrong question
        mockMvc.perform(get("/plans/" + plan.getId()).param("comp", "C01").with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Author-Curated CO2 Fire Guide")))
                .andExpect(content().string(containsString("Read Section 3.4 before retest.")))
                .andExpect(content().string(containsString("https://example.org/fire-course")))
                .andExpect(content().string(containsString("fire-manual.pdf")))
                // The wrong question came from a sealed official paper, so its wording and answer stay hidden.
                .andExpect(content().string(not(containsString("Which extinguisher is used for live electrical fires?"))))
                .andExpect(content().string(not(containsString("Use CO2 extinguisher for energized electrical equipment."))));

        // Candidate can download/view the uploaded PDF safely
        mockMvc.perform(get("/idp-resources/" + uploaded.getId() + "/file").with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("application/pdf")));
    }

    @Test
    void candidateSummaryHidesRapidGuessingAndBehaviourProfileAndReviewHasFilters() throws Exception {
        Employee cand = createUser("UX-SUM", "employee", true);

        Question q = new Question("Q-SUM-" + UUID.randomUUID().toString().substring(0, 5), "C01",
                "Signal aspect question", "AUTHOR");
        q.setQtype("mcq");
        q.setStatus(Question.APPROVED);
        q.setTopicNo("signaling_telecom");
        q = questions.save(q);
        QuestionOption okOpt = options.save(new QuestionOption(q.getId(), 1, "Red means Stop", "", true, ""));

        AssessmentTest t = new AssessmentTest("T-SUM-" + UUID.randomUUID().toString().substring(0, 4), "Safety Assessment", "T1", 45);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        t.setShowFeedback(true);
        t.setTargetType(AssessmentTest.TARGET_ROLE_FAMILY);
        t.setTargetValue("SC");
        t = tests.save(t);

        Attempt flagged = new Attempt(t.getId(), cand.getId(), "T1", 10L, LocalDateTime.now().plusMinutes(45));
        flagged.setStatus(Attempt.STATUS_FLAGGED);
        flagged.setFlagReason("Rapid guessing detected: >10% items answered below reading threshold");
        flagged.setSubmittedAt(LocalDateTime.now());
        flagged = attempts.save(flagged);

        mockMvc.perform(get("/delivery/attempts/" + flagged.getId() + "/summary").with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Result pending")))
                .andExpect(content().string(containsString("out of 45 minutes")))
                .andExpect(content().string(not(containsString("Rapid guessing"))))
                .andExpect(content().string(not(containsString("rapid guessing"))))
                .andExpect(content().string(not(containsString("Test-Taking Behaviour Profile"))))
                .andExpect(content().string(not(containsString("My Competency Heat Map"))))
                .andExpect(content().string(not(containsString("Focus Departures"))));

        // Scored attempt review page contains All / Correct Only / Wrong Only filters
        Attempt scored = new Attempt(t.getId(), cand.getId(), "T1", 11L, LocalDateTime.now().plusMinutes(45));
        scored.setStatus(Attempt.STATUS_SCORED);
        scored.setSubmittedAt(LocalDateTime.now());
        scored.setScore(BigDecimal.ONE);
        scored.setMaxScore(BigDecimal.ONE);
        scored.setPercent(new BigDecimal("100.00"));
        scored = attempts.save(scored);
        AttemptItem item = new AttemptItem(scored.getId(), q.getId(), 1, "C01", "signaling_telecom", "mcq", BigDecimal.ONE, "");
        item.setSelectedOptions(okOpt.getId().toString());
        item.setIsCorrect(Boolean.TRUE);
        attemptItems.save(item);

        // Official (T1) paper: sealed items, so the worked-solution review is not available to anyone.
        mockMvc.perform(get("/delivery/attempts/" + scored.getId() + "/review").with(user(cand.getEmpId())))
                .andExpect(status().isForbidden());

        // Verify Home, Practice, Assessments (/delivery), and /me clean UI
        mockMvc.perform(get("/practice").with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("prac-stack"))) // one row per competency
                .andExpect(content().string(not(containsString("Formative Practice Drills"))));

        mockMvc.perform(get("/delivery").with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"test-list\"")))
                .andExpect(content().string(containsString("Back to Home")))
                .andExpect(content().string(not(containsString("· T1"))));

        mockMvc.perform(get("/me").with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"result-row")))
                .andExpect(content().string(containsString("Readiness")))
                .andExpect(content().string(containsString("Safety topics")))
                .andExpect(content().string(not(containsString("BLOCKED FROM INDEPENDENT SAFETY DUTY"))))
                .andExpect(content().string(not(containsString("Prescriptive Individual Development Plan"))));

        // Verify AssessmentTest display helpers strip internal T0/T1/T2/T3 labels cleanly
        AssessmentTest labeled = new AssessmentTest("OPS-T1-REASSESS-2027", "Operations Protocol Re-Assessment (T1)", "T1", 30);
        labeled.setTitleMr("परिचालन चाचणी (T1)");
        assertEquals("OPS-REASSESS-2027", labeled.getDisplayCode());
        assertEquals("Operations Protocol Re-Assessment", labeled.getDisplayTitleEn());
        assertEquals("परिचालन चाचणी", labeled.getDisplayTitleMr());

        // Verify Practice submit result page includes All / Correct Only / Wrong Only filters
        mockMvc.perform(post("/practice/submit")
                        .with(user(cand.getEmpId())).with(csrf())
                        .param("topicNo", "signaling_telecom")
                        .param("questionIds", q.getId().toString())
                        .param("answer_" + q.getId(), okOpt.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-review-filter=\"all\"")))
                .andExpect(content().string(containsString("data-review-filter=\"correct\"")))
                .andExpect(content().string(containsString("data-review-filter=\"wrong\"")))
                .andExpect(content().string(containsString("/js/review.js")));
    }
}
