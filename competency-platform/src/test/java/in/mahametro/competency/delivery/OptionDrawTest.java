package in.mahametro.competency.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import in.mahametro.competency.questions.QuestionOption;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Phase 2: option pool draw (SRS v4 D1, section 6.1, QB-05) and marking against the shown options. */
class OptionDrawTest {

    private static QuestionOption opt(long id, int ord, String text, boolean correct) {
        return new QuestionOption(id, 1L, ord, text, "", correct, correct ? "" : "misconception");
    }

    private static List<QuestionOption> singlePool() {
        List<QuestionOption> pool = new ArrayList<>();
        pool.add(opt(1, 1, "Stop and inform OCC", true));
        for (int i = 2; i <= 6; i++) {
            pool.add(opt(i, i, "Wrong answer no " + i, false));
        }
        return pool;
    }

    @Test
    void fourOptionItemShowsAllFourAsBefore() {
        List<QuestionOption> pool = singlePool().subList(0, 4);
        List<Long> shown = OptionDraw.draw("single", pool, false, new Random(1), Set.of());
        assertEquals(List.of(1L, 2L, 3L, 4L), shown);
    }

    @Test
    void singlePoolShowsCorrectPlusThreeAndNeverRepeatsACombination() {
        List<QuestionOption> pool = singlePool();
        Random rng = new Random(42);
        Set<String> used = new HashSet<>();
        // 5 distractors choose 3 = 10 different combinations, all of them must come up before any repeat.
        for (int i = 0; i < 10; i++) {
            List<Long> shown = OptionDraw.draw("single", pool, true, rng, used);
            assertEquals(4, shown.size());
            assertTrue(shown.contains(1L), "correct option is always shown");
            assertTrue(used.add(OptionDraw.comboKey(shown)), "combination repeated at draw " + (i + 1));
        }
        // Once every combination is used, a repeat is allowed rather than failing.
        assertEquals(4, OptionDraw.draw("single", pool, true, rng, used).size());
    }

    @Test
    void correctOptionIsNeverTheOnlyLongestOnScreen() {
        List<QuestionOption> pool = new ArrayList<>();
        pool.add(opt(1, 1, "Stop the train and inform the OCC controller", true));
        pool.add(opt(2, 2, "Carry on", false));
        pool.add(opt(3, 3, "Reverse", false));
        pool.add(opt(4, 4, "Call depot", false));
        pool.add(opt(5, 5, "Isolate brakes and continue to the next station slowly", false));
        pool.add(opt(6, 6, "Wait", false));
        Map<Long, QuestionOption> byId = pool.stream().collect(Collectors.toMap(QuestionOption::getId, Function.identity()));
        Random rng = new Random(7);
        for (int i = 0; i < 30; i++) {
            List<Long> shown = OptionDraw.draw("single", pool, true, rng, Set.of());
            assertTrue(shown.contains(5L), "only sets containing the long distractor keep the key from standing out");
            assertTrue(shown.stream().map(byId::get).anyMatch(o -> !o.isCorrect()
                    && o.getTextEn().length() >= byId.get(1L).getTextEn().length()));
        }
    }

    @Test
    void multiPoolShowsFourWithOneToThreeCorrect() {
        List<QuestionOption> pool = new ArrayList<>();
        for (int i = 1; i <= 4; i++) pool.add(opt(i, i, "Right " + i, true));
        for (int i = 5; i <= 9; i++) pool.add(opt(i, i, "Wrong " + i, false));
        Random rng = new Random(3);
        Set<Integer> correctCounts = new HashSet<>();
        for (int i = 0; i < 60; i++) {
            List<Long> shown = OptionDraw.draw("multi", pool, true, rng, Set.of());
            assertEquals(4, shown.size());
            long correct = shown.stream().filter(id -> id <= 4).count();
            assertTrue(correct >= 1 && correct <= 3, "shown correct = " + correct);
            correctCounts.add((int) correct);
        }
        assertEquals(Set.of(1, 2, 3), correctCounts);
    }

    @Test
    void matchShowsFourOfSixPairs() {
        List<QuestionOption> pool = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            QuestionOption o = opt(i, i, "Signal " + i, false);
            o.setMatchEn("Meaning " + i);
            pool.add(o);
        }
        assertEquals(4, OptionDraw.draw("match", pool, true, new Random(5), Set.of()).size());
    }

    @Test
    void trueFalseAndSequenceKeepAllOptionsAndTrueFalseKeepsItsOrder() {
        List<QuestionOption> tf = List.of(opt(1, 1, "True", true), opt(2, 2, "False", false));
        for (int seed = 0; seed < 5; seed++) {
            assertEquals(List.of(1L, 2L), OptionDraw.draw("truefalse", tf, true, new Random(seed), Set.of()));
        }
        assertEquals(6, OptionDraw.draw("sequence", singlePool(), true, new Random(1), Set.of()).size());
    }

    @Test
    void multiIsMarkedAgainstTheShownOptionsOnly() {
        List<QuestionOption> pool = new ArrayList<>();
        for (int i = 1; i <= 4; i++) pool.add(opt(i, i, "Right " + i, true));
        for (int i = 5; i <= 9; i++) pool.add(opt(i, i, "Wrong " + i, false));
        DeliveryService scoring = new DeliveryService(null, null, null, null, null, null, null, null, null, null, null, null, null, null);

        // Shown: 2 correct (1, 2) and 2 wrong (5, 6). Ticking exactly the 2 shown correct ones is full marks,
        // even though the pool has 2 more correct options the candidate never saw.
        AttemptItem item = new AttemptItem(1L, 1L, 1, "C01", "", "multi", BigDecimal.ONE, "5,1,6,2");
        item.setSelectedOptions("1,2");
        assertEquals(0, BigDecimal.ONE.compareTo(scoring.calculateItemScore(item, null, pool)));
        assertTrue(item.getIsCorrect());

        AttemptItem wrong = new AttemptItem(1L, 1L, 1, "C01", "", "multi", BigDecimal.ONE, "5,1,6,2");
        wrong.setSelectedOptions("1");
        assertEquals(0, BigDecimal.ZERO.compareTo(scoring.calculateItemScore(wrong, null, pool)));
    }
}
