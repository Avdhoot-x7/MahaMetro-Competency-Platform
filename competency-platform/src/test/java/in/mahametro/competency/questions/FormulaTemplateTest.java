package in.mahametro.competency.questions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import in.mahametro.competency.delivery.AttemptItem;
import in.mahametro.competency.delivery.DeliveryService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Phase 3, GEN-04: formula templates and the safe expression evaluator. */
class FormulaTemplateTest {

    private static final String SPEC = """
            {"variables": [{"name": "L", "min": 100, "max": 500, "step": 10},
                           {"name": "g", "min": 1, "max": 3, "step": 0.5}],
             "constraints": ["L / g > 100"],
             "formula": "L * g / 1000",
             "decimals": 3, "tolerance": 0.001, "unit": "km"}
            """;

    @Test
    void evaluatorFollowsPrecedenceAndFunctions() {
        Map<String, Double> v = Map.of("a", 2.0, "b", 3.0);
        assertEquals(14.0, FormulaTemplate.evaluate("a + b * 4", v));
        assertEquals(20.0, FormulaTemplate.evaluate("(a + b) * 4", v));
        assertEquals(8.0, FormulaTemplate.evaluate("a ^ b", v));
        assertEquals(-4.0, FormulaTemplate.evaluate("-a ^ 2", v));
        assertEquals(3.0, FormulaTemplate.evaluate("sqrt(9)", v));
        assertEquals(2.35, FormulaTemplate.evaluate("round(2.345, 2)", v));
        assertEquals(3.0, FormulaTemplate.evaluate("max(a, b, 1)", v));
        assertEquals(1.0, FormulaTemplate.evaluate("a < b and b >= 3", v));
        assertEquals(0.0, FormulaTemplate.evaluate("a > b || b != 3", v));
        assertEquals(1500.0, FormulaTemplate.evaluate("1.5e3", v));
    }

    @Test
    void evaluatorRefusesAnythingButArithmetic() {
        assertThrows(IllegalArgumentException.class, () -> FormulaTemplate.evaluate("System.exit(0)", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> FormulaTemplate.evaluate("x + 1", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> FormulaTemplate.evaluate("2 +", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> FormulaTemplate.evaluate("(2", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> FormulaTemplate.evaluate("eval(1)", Map.of()));
    }

    @Test
    void eachInstanceGetsValuesThatMeetTheConstraints() {
        FormulaTemplate t = FormulaTemplate.parse(SPEC);
        Random rng = new Random(42);
        for (int i = 0; i < 200; i++) {
            Map<String, Double> v = t.generate(rng);
            double l = v.get("L");
            double g = v.get("g");
            assertTrue(l >= 100 && l <= 500 && Math.abs(l % 10) < 1e-9, "L=" + l);
            assertTrue(g >= 1 && g <= 3 && Math.abs((g * 2) % 1) < 1e-9, "g=" + g);
            assertTrue(l / g > 100, "constraint");
            assertEquals(Math.round(l * g) / 1000.0, v.get(FormulaTemplate.ANSWER), 1e-9);
        }
        Map<String, Double> again1 = t.generate(new Random(7));
        Map<String, Double> again2 = t.generate(new Random(7));
        assertEquals(again1, again2, "the same seed gives the same instance");
    }

    @Test
    void stemShowsTheInstanceValues() {
        String stem = "A train runs {{L}} m at gradient {{ g }}. Unknown {{x}} stays.";
        String out = FormulaTemplate.render(stem, Map.of("L", 250.0, "g", 1.5));
        assertEquals("A train runs 250 m at gradient 1.5. Unknown {{x}} stays.", out);
        Map<String, Double> back = FormulaTemplate.fromJson(FormulaTemplate.toJson(Map.of("L", 250.0, "answer", 0.375)));
        assertEquals(0.375, back.get("answer"));
    }

    @Test
    void badTemplatesAreExplained() {
        assertFalse(FormulaTemplate.problems("{not json").isEmpty());
        assertFalse(FormulaTemplate.problems("{\"variables\": [], \"formula\": \"1\"}").isEmpty());
        assertTrue(FormulaTemplate.problems("{\"variables\":[{\"name\":\"a\",\"min\":1,\"max\":2}],\"formula\":\"a + b\"}")
                .get(0).contains("Unknown name 'b'"));
        assertTrue(FormulaTemplate.problems("{\"variables\":[{\"name\":\"a\",\"min\":1,\"max\":2}],\"formula\":\"a\","
                + "\"constraints\":[\"a > 5\"]}").get(0).contains("constraints"));
        assertTrue(FormulaTemplate.problems(SPEC).isEmpty());
    }

    @Test
    void numericAnswerIsMarkedAgainstTheInstanceValue() {
        Question q = new Question("FT-1", "D07", "Distance for {{L}} m at {{g}}?", "AUTHOR");
        q.setQtype("numeric");
        q.setAnswerNumeric(99.0); // the fixed answer must not be used for a template instance
        q.setNumericTolerance(0.0);
        q.setTemplateSpec(SPEC);
        AttemptItem item = new AttemptItem(1L, 1L, 1, "D07", "", "numeric", BigDecimal.ONE, "");
        item.setGeneratedValues(FormulaTemplate.toJson(Map.of("L", 250.0, "g", 1.5, "answer", 0.375)));
        DeliveryService scorer = new DeliveryService(null, null, null, null, null, null, null, null, null, null, null, null, null, null);

        item.setAnsweredText("0.375 km");
        assertEquals(0, BigDecimal.ONE.compareTo(scorer.calculateItemScore(item, q, List.of())));
        item.setAnsweredText("99");
        assertEquals(0, BigDecimal.ZERO.compareTo(scorer.calculateItemScore(item, q, List.of())));
    }

    @Test
    void sourcePassagePicksTheSentencesTheItemCameFrom() {
        String context = "Doors must be closed before departure. The brake test is done at the depot exit. "
                + "If the brake pressure falls below 5 bar, the train must not leave. Lifts are not used in a fire.";
        String best = SourcePassage.best(context, "Brake pressure is 4.5 bar at depot exit; may the train leave?");
        assertTrue(best.contains("brake pressure falls below 5 bar"), best);
        assertFalse(best.contains("Doors must be closed"), best);
        assertEquals("", SourcePassage.best("", "x"));
    }
}
