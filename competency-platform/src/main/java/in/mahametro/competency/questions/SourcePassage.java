package in.mahametro.competency.questions;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Finds the passage of the reference text an item was written from, to show beside the draft (SRS GEN-03). */
public final class SourcePassage {

    private SourcePassage() {
    }

    /**
     * The best-matching sentence and the one after it in {@code context} (sharing the most words with {@code itemText}:
     * the stem, rationale and source reference). Empty when there is no reference text.
     */
    public static String best(String context, String itemText) {
        if (context == null || context.isBlank()) return "";
        List<String> sentences = new ArrayList<>();
        for (String s : context.split("(?<=[.;!?])\\s+|\\R+")) {
            if (!s.isBlank()) sentences.add(s.trim());
        }
        if (sentences.isEmpty()) return "";
        Map<String, Integer> target = QuestionQualityValidator.wordCounts(itemText);
        int bestIdx = 0;
        double bestScore = -1;
        for (int i = 0; i < sentences.size(); i++) {
            double score = QuestionQualityValidator.cosine(target, QuestionQualityValidator.wordCounts(sentences.get(i)));
            if (score > bestScore) {
                bestScore = score;
                bestIdx = i;
            }
        }
        int from = bestIdx;
        int to = Math.min(sentences.size(), bestIdx + 2);
        return String.join(" ", sentences.subList(from, to));
    }
}
