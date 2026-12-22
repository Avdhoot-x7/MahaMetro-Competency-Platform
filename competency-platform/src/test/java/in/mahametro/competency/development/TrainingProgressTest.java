package in.mahametro.competency.development;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionRepository;
import in.mahametro.competency.tests.AssessmentTest;
import in.mahametro.competency.tests.AssessmentTestRepository;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** IDP training score: average of the available parts (files, links, practice), reset by a new test on the topic. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TrainingProgressTest {

    @Autowired TrainingProgressService training;
    @Autowired EmployeeRepository employees;
    @Autowired IdpResourceRepository resources;
    @Autowired QuestionRepository questions;
    @Autowired AssessmentTestRepository tests;
    @Autowired JdbcTemplate jdbc;

    private Employee person() {
        return employees.save(new Employee("TRN-" + System.nanoTime(), "Trainee"));
    }

    /** A real topic with no practice questions, so only the study material counts. */
    private String topicWithoutPractice() {
        return jdbc.queryForObject("SELECT c.code FROM competency c WHERE NOT EXISTS (SELECT 1 FROM question q WHERE q.competency_code = c.code "
                + "AND q.pool = 'practice' AND q.status = 'APPROVED') ORDER BY c.code DESC LIMIT 1", String.class);
    }

    private IdpResource file(String code) {
        IdpResource r = resources.save(new IdpResource(code, "Manual", "", "", "", "TEST"));
        r.setMediaId(1L); // the file itself is not needed for the score
        return r;
    }

    private IdpResource link(String code) {
        return resources.save(new IdpResource(code, "Video", "", "https://example.org/v", "", "TEST"));
    }

    @Test
    void onlyAvailablePartsCount() {
        Employee me = person();
        String code = topicWithoutPractice();
        IdpResource f1 = file(code), f2 = file(code);
        Map<String, List<IdpResource>> res = Map.of(code, List.of(f1, f2));

        TrainingProgressService.Progress p = training.progress(me, List.of(code), res).get(code);
        assertEquals(0, p.score());
        assertFalse(p.links().available());
        assertFalse(p.practice().available());

        training.record(me.getId(), code, TrainingProgressService.SRC_FILE, f1.getId(), null);
        training.record(me.getId(), code, TrainingProgressService.SRC_FILE, f1.getId(), null); // twice counts once
        p = training.progress(me, List.of(code), res).get(code);
        assertEquals(50, p.score());
        assertFalse(p.done());

        training.record(me.getId(), code, TrainingProgressService.SRC_FILE, f2.getId(), null);
        p = training.progress(me, List.of(code), res).get(code);
        assertEquals(100, p.score());
        assertTrue(p.done());
    }

    @Test
    void nothingAvailableMeansNoScore() {
        Employee me = person();
        String code = topicWithoutPractice();
        TrainingProgressService.Progress p = training.progress(me, List.of(code), Map.of()).get(code);
        assertNull(p.score());
        assertFalse(p.done());
    }

    @Test
    void practiceAndLinksAverageAndNewTestResets() {
        Employee me = person();
        String code = "C01";
        Question q = new Question("TRN-Q-" + System.nanoTime(), code, "Practice question", "AUTHOR");
        q.setTopicNo("TRN-" + System.nanoTime());
        q.setStatus(Question.APPROVED);
        q.setPool("practice");
        questions.save(q);
        IdpResource l = link(code);
        Map<String, List<IdpResource>> res = Map.of(code, List.of(l));

        // A new test on C01, set up now: training before it no longer counts.
        AssessmentTest t = new AssessmentTest("TRN-T-" + System.nanoTime(), "New C01 test", AssessmentTest.KIND_T1, 30);
        t.setStatus(AssessmentTest.STATUS_PUBLISHED);
        t.setTargetType(AssessmentTest.TARGET_ALL);
        t.setScopeTokens("C:" + code);
        tests.save(t);
        jdbc.update("INSERT INTO training_event (employee_id, competency_code, source, ref_id, pct, created_at) VALUES (?, ?, 'practice', NULL, 90, ?)",
                me.getId(), code, Timestamp.valueOf(LocalDateTime.now().minusDays(3)));
        TrainingProgressService.Progress p = training.progress(me, List.of(code), res).get(code);
        assertFalse(p.practiceDone(), "practice from before the new test was reset");
        assertEquals(0, p.score());

        training.record(me.getId(), code, TrainingProgressService.SRC_PRACTICE, null, 60.0);
        p = training.progress(me, List.of(code), res).get(code);
        assertTrue(p.practiceDone());
        assertEquals(30, p.score()); // (practice 60 + link 0) / 2
        assertFalse(p.done());

        training.record(me.getId(), code, TrainingProgressService.SRC_LINK, l.getId(), null);
        p = training.progress(me, List.of(code), res).get(code);
        assertEquals(80, p.score()); // (60 + 100) / 2
        assertTrue(p.done());
    }
}
