package in.mahametro.competency.delivery;

import in.mahametro.competency.questions.QuestionOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Picks the options one candidate sees for one item (SRS v4 D1, section 6.1, QB-05).
 *
 * <ul>
 *   <li>Single correct (also passage items): the correct option + 3 of the distractors.</li>
 *   <li>Multiple correct: 4 options with 1 to 3 correct.</li>
 *   <li>Match the pair: 4 of the pairs.</li>
 *   <li>Everything else (true/false, sequence, SJT, typed answers): all options, as before.</li>
 * </ul>
 *
 * An item written with 4 options or fewer shows them all, so the existing bank works unchanged. Where the pool
 * allows it, the same candidate never gets the same combination twice, and for single-correct items the correct
 * option is never the only longest one on screen (QB-09). Shuffling the order is separate and follows the test.
 */
public final class OptionDraw {

    public static final int SHOWN = 4;
    /** Above this many candidate subsets we stop listing them all and sample instead. */
    private static final int ENUMERATION_CAP = 5000;

    private OptionDraw() {
    }

    /**
     * @param qtype      the item's format
     * @param pool       all options written for the item, in authoring order
     * @param shuffle    shuffle the order of the options shown (never for true/false)
     * @param rng        the paper's random source, so a paper can be rebuilt from its seed
     * @param usedCombos combinations this candidate has already been served for this item (see {@link #comboKey})
     * @return the ids of the options shown, in display order
     */
    public static List<Long> draw(String qtype, List<QuestionOption> pool, boolean shuffle, Random rng,
                                  Set<String> usedCombos) {
        String type = qtype == null ? "single" : qtype.trim().toLowerCase(Locale.ROOT);
        List<QuestionOption> sorted = new ArrayList<>(pool);
        sorted.sort(Comparator.comparingInt(QuestionOption::getOrd).thenComparing(o -> o.getId() == null ? 0L : o.getId()));

        List<QuestionOption> shown = switch (type) {
            case "single", "passage" -> drawSingle(sorted, rng, usedCombos);
            case "multi" -> drawMulti(sorted, rng, usedCombos);
            case "match" -> drawMatch(sorted, rng, usedCombos);
            default -> sorted;
        };

        List<QuestionOption> ordered = new ArrayList<>(shown);
        if (shuffle && !"truefalse".equals(type)) {
            Collections.shuffle(ordered, rng);
        } else {
            ordered.sort(Comparator.comparingInt(QuestionOption::getOrd));
        }
        return ordered.stream().map(QuestionOption::getId).collect(Collectors.toList());
    }

    /** The same set of options in any order gives the same key. */
    public static String comboKey(Collection<Long> optionIds) {
        return optionIds.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
    }

    /** Key of a stored instance (attempt_item.shuffled_option_ids). */
    public static String comboKey(String shuffledOptionIds) {
        List<Long> ids = new ArrayList<>();
        if (shuffledOptionIds != null) {
            for (String part : shuffledOptionIds.split(",")) {
                try {
                    if (!part.isBlank()) ids.add(Long.parseLong(part.trim()));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return comboKey(ids);
    }

    private static List<QuestionOption> drawSingle(List<QuestionOption> sorted, Random rng, Set<String> used) {
        List<QuestionOption> correct = sorted.stream().filter(QuestionOption::isCorrect).toList();
        List<QuestionOption> wrong = sorted.stream().filter(o -> !o.isCorrect()).toList();
        if (sorted.size() <= SHOWN || correct.size() != 1 || wrong.size() < SHOWN - 1) {
            return sorted;
        }
        QuestionOption key = correct.get(0);
        List<List<QuestionOption>> candidates = new ArrayList<>();
        for (List<QuestionOption> distractors : subsets(wrong, SHOWN - 1)) {
            List<QuestionOption> combo = new ArrayList<>(distractors);
            combo.add(key);
            candidates.add(combo);
        }
        // QB-09: avoid showing the correct option as the single longest one, when any other set is possible.
        List<List<QuestionOption>> fair = candidates.stream().filter(c -> !keyIsUniqueLongest(c, key)).toList();
        return pick(fair.isEmpty() ? candidates : fair, rng, used);
    }

    private static List<QuestionOption> drawMulti(List<QuestionOption> sorted, Random rng, Set<String> used) {
        List<QuestionOption> correct = sorted.stream().filter(QuestionOption::isCorrect).toList();
        List<QuestionOption> wrong = sorted.stream().filter(o -> !o.isCorrect()).toList();
        if (sorted.size() <= SHOWN || correct.isEmpty()) {
            return sorted;
        }
        List<List<QuestionOption>> candidates = new ArrayList<>();
        for (int k = 1; k <= Math.min(3, correct.size()); k++) {
            int needWrong = SHOWN - k;
            if (needWrong > wrong.size()) continue;
            for (List<QuestionOption> c : subsets(correct, k)) {
                for (List<QuestionOption> w : subsets(wrong, needWrong)) {
                    List<QuestionOption> combo = new ArrayList<>(c);
                    combo.addAll(w);
                    candidates.add(combo);
                    if (candidates.size() >= ENUMERATION_CAP) break;
                }
            }
        }
        return candidates.isEmpty() ? sorted : pick(candidates, rng, used);
    }

    private static List<QuestionOption> drawMatch(List<QuestionOption> sorted, Random rng, Set<String> used) {
        List<QuestionOption> pairs = sorted.stream()
                .filter(o -> o.getMatchEn() != null && !o.getMatchEn().isBlank())
                .toList();
        if (pairs.size() <= SHOWN || pairs.size() != sorted.size()) {
            return sorted;
        }
        return pick(subsets(pairs, SHOWN), rng, used);
    }

    /** A random candidate this candidate has not had before; a repeat only once every combination is used. */
    private static List<QuestionOption> pick(List<List<QuestionOption>> candidates, Random rng, Set<String> used) {
        List<List<QuestionOption>> fresh = candidates;
        if (used != null && !used.isEmpty()) {
            fresh = candidates.stream()
                    .filter(c -> !used.contains(comboKey(c.stream().map(QuestionOption::getId).toList())))
                    .toList();
            if (fresh.isEmpty()) {
                fresh = candidates;
            }
        }
        return fresh.get(rng.nextInt(fresh.size()));
    }

    private static boolean keyIsUniqueLongest(List<QuestionOption> combo, QuestionOption key) {
        int keyLen = length(key);
        return combo.stream().filter(o -> o != key).allMatch(o -> length(o) < keyLen);
    }

    private static int length(QuestionOption o) {
        return o.getTextEn() == null ? 0 : o.getTextEn().trim().length();
    }

    /** All subsets of the given size, in a stable order (capped for very large pools). */
    static <T> List<List<T>> subsets(List<T> items, int size) {
        List<List<T>> out = new ArrayList<>();
        if (size < 0 || size > items.size()) return out;
        collect(items, size, 0, new ArrayList<>(), out);
        return out;
    }

    private static <T> void collect(List<T> items, int size, int start, List<T> current, List<List<T>> out) {
        if (out.size() >= ENUMERATION_CAP) return;
        if (current.size() == size) {
            out.add(new ArrayList<>(current));
            return;
        }
        for (int i = start; i <= items.size() - (size - current.size()); i++) {
            current.add(items.get(i));
            collect(items, size, i + 1, current, out);
            current.remove(current.size() - 1);
        }
    }
}
