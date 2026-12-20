package in.mahametro.competency.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import in.mahametro.competency.employees.Employee;
import in.mahametro.competency.framework.Competency;
import in.mahametro.competency.framework.CompetencyRepository;
import in.mahametro.competency.employees.EmployeeRepository;
import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** An official test may only be published when every topic it draws from has enough different wordings. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class VariantDepthGateTest {

    @Autowired TestService testService;
    @Autowired AssessmentTestRepository testRepository;
    @Autowired BlueprintRepository blueprintRepository;
    @Autowired BlueprintRuleRepository ruleRepository;
    @Autowired QuestionRepository questionRepository;
    @Autowired EmployeeRepository employeeRepository;
    @Autowired CompetencyRepository competencyRepository;

    private Employee cell;
    private String comp;

    @BeforeEach
    void setUp() {
        testService.setVariantDepthRules(3, true);
        cell = employeeRepository.save(new Employee("CELL-VD-" + System.nanoTime(), "Cell Officer"));
        comp = "VD" + (System.nanoTime() % 100000);
        competencyRepository.save(new Competency(comp, "Variant depth check", "Technical", false));
    }

    @AfterEach
    void tearDown() {
        testService.setVariantDepthRules(3, false);
    }

    private void addVariants(String topic, int howMany, String pool) {
        for (int v = 1; v <= howMany; v++) {
            Question q = new Question(comp + "-" + topic + "-" + v + "-" + System.nanoTime(), comp, "Stem " + topic + " v" + v, "AUTHOR");
            q.setTopicNo(topic);
            q.setVariationNo(v);
            q.setPool(pool);
            q.setStatus(Question.APPROVED);
            questionRepository.save(q);
        }
    }

    private AssessmentTest officialTestNeeding(int items) {
        Blueprint bp = blueprintRepository.save(new Blueprint("VD blueprint " + comp, "ALL", "ALL"));
        ruleRepository.save(new BlueprintRule(bp.getId(), comp, items, 3));
        AssessmentTest t = new AssessmentTest("VD-" + System.nanoTime(), "Variant depth", AssessmentTest.KIND_T1, 60);
        t.setBlueprintId(bp.getId());
        return testService.createTest(t, cell);
    }

    @Test
    void thinBankBlocksPublishing() {
        addVariants("1", 3, "exam");
        addVariants("2", 2, "exam");          // only two wordings: does not count
        addVariants("3", 5, "practice");      // practice items never count for official tests
        AssessmentTest t = officialTestNeeding(2);

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> testService.publishTest(t.getId(), cell));
        assertTrue(e.getMessage().contains(comp), e.getMessage());
        assertEquals(AssessmentTest.STATUS_DRAFT, testRepository.findById(t.getId()).orElseThrow().getStatus());
    }

    @Test
    void deepEnoughBankPublishes() {
        addVariants("1", 3, "exam");
        addVariants("2", 4, "exam");
        AssessmentTest t = officialTestNeeding(2);

        assertEquals(AssessmentTest.STATUS_PUBLISHED, testService.publishTest(t.getId(), cell).getStatus());
    }

    @Test
    void practiceTestsAreNotGated() {
        AssessmentTest t = new AssessmentTest("VDP-" + System.nanoTime(), "Practice", AssessmentTest.KIND_PRACTICE, 30);
        t = testService.createTest(t, cell);
        assertTrue(testService.variantDepthShortfalls(t).isEmpty());
    }
}
