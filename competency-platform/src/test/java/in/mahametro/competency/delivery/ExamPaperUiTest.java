package in.mahametro.competency.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionOptionRepository;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Phase 5: the official exam paper shows who is sitting it, a clear question map, and language choices. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ExamPaperUiTest {

    @Autowired MockMvc mockMvc;
    @Autowired EmployeeRepository employees;
    @Autowired AssessmentTestRepository tests;
    @Autowired QuestionRepository questions;
    @Autowired QuestionOptionRepository options;
    @Autowired DeliveryService deliveryService;
    @Autowired AttemptRepository attempts;

    private Attempt startOfficial(Employee cand) {
        AssessmentTest t = new AssessmentTest("UI-" + System.nanoTime(), "Paper UI test", AssessmentTest.KIND_T0, 30);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        t.setTargetType(AssessmentTest.TARGET_ALL);
        t.setItemsPerCompetency(3);
        t.setMaxItems(3);
        t = tests.save(t);
        for (int i = 0; i < 3; i++) {
            Question q = new Question("UI-Q-" + i + "-" + System.nanoTime(), "C01", "Paper question " + i, "AUTHOR");
            q.setTopicNo("UI-" + i + "-" + System.nanoTime());
            q.setStemMr("मराठी प्रश्न " + i);
            q.setStatus(Question.APPROVED);
            q = questions.save(q);
            options.save(new QuestionOption(q.getId(), 0, "Right", true));
            options.save(new QuestionOption(q.getId(), 1, "Wrong", false));
        }
        return deliveryService.startOrResumeAttempt(t.getId(), cand);
    }

    @Test
    void officialPaperShowsCandidateWatermarkMapAndLanguageChoices() throws Exception {
        Employee cand = employees.save(new Employee("UI-C-" + System.nanoTime(), "Paper Candidate"));
        Attempt a = startOfficial(cand);

        String html = mockMvc.perform(get("/delivery/attempts/" + a.getId()).with(user(cand.getEmpId())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("class=\"watermark\""), "watermark missing");
        assertTrue(html.contains(cand.getEmpId() + " · Paper Candidate"), "watermark must name the candidate");
        assertTrue(html.contains("Paper Candidate"), "candidate name in header");
        assertTrue(html.contains("Seen, not answered"), "palette legend");
        assertTrue(html.contains("data-lang-choice=\"BOTH\""), "language choice");
        assertTrue(html.contains("reviewUnansweredList"), "review-before-submit list");
        assertTrue(html.contains("official"), "official papers block text selection");
    }

    @Test
    void candidateCanChooseBothLanguagesSideBySide() throws Exception {
        Employee cand = employees.save(new Employee("UI-L-" + System.nanoTime(), "Lang Candidate"));
        Attempt a = startOfficial(cand);

        mockMvc.perform(post("/delivery/attempts/" + a.getId() + "/lang").with(user(cand.getEmpId())).with(csrf())
                        .param("lang", "BOTH"))
                .andExpect(status().isOk());
        assertEquals("BOTH", attempts.findById(a.getId()).orElseThrow().getDisplayLang());

        String html = mockMvc.perform(get("/delivery/attempts/" + a.getId()).with(user(cand.getEmpId())))
                .andReturn().getResponse().getContentAsString();
        assertTrue(html.contains("lang-both"));
        assertFalse(html.contains("lang-en\""));
    }
}
