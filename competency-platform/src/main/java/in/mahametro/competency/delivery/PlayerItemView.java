package in.mahametro.competency.delivery;

import in.mahametro.competency.questions.Question;
import in.mahametro.competency.questions.QuestionOption;
import in.mahametro.competency.questions.QuestionTextRenderer;
import in.mahametro.competency.questions.QuestionView;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Prepared item for the test player, determining clean single-widget input mode. */
public class PlayerItemView {

    private final AttemptItem attemptItem;
    private final Question question;
    private final String html;
    private final String mediaUrl;
    private final String mediaKind;
    private final List<QuestionOption> options;
    private final String renderMode;
    private final List<String> matchTargets;

    public PlayerItemView(AttemptItem attemptItem, Question question, List<QuestionOption> options) {
        this.attemptItem = attemptItem;
        this.question = question;
        // GEN-04: an instance of a formula template shows its own values.
        this.html = QuestionTextRenderer.toHtml(in.mahametro.competency.questions.FormulaTemplate.render(question.getStemEn(),
                in.mahametro.competency.questions.FormulaTemplate.fromJson(attemptItem == null ? null : attemptItem.getGeneratedValues())));
        QuestionView qv = new QuestionView(question, options);
        this.mediaUrl = qv.getMediaUrl();
        this.mediaKind = qv.getMediaKind();
        this.options = options != null ? options : Collections.emptyList();
        this.renderMode = resolveRenderMode(question, this.options);
        if ("MATCH".equals(this.renderMode)) {
            List<String> targets = new java.util.ArrayList<>(this.options.stream()
                    .map(QuestionOption::getMatchEn)
                    .filter(s -> s != null && !s.isBlank())
                    .distinct()
                    .toList());
            Collections.sort(targets);
            this.matchTargets = targets;
        } else {
            this.matchTargets = Collections.emptyList();
        }
    }

    private static String resolveRenderMode(Question q, List<QuestionOption> opts) {
        String qt = q.getQtype() != null ? q.getQtype().toLowerCase(Locale.ROOT).trim() : "single";
        if (!opts.isEmpty()) {
            if ("multi".equals(qt)) {
                return "MULTI";
            }
            if ("sequence".equals(qt) && opts.stream().anyMatch(o -> o.getSeqPosition() != null)) {
                return "SEQUENCE";
            }
            if ("match".equals(qt) && opts.stream().anyMatch(o -> o.getMatchEn() != null && !o.getMatchEn().isBlank())) {
                return "MATCH";
            }
            return "RADIO";
        }
        if ("numeric".equals(qt)) {
            return "NUMERIC";
        }
        if ("audio_response".equals(qt)) {
            return "AUDIO";
        }
        return "TEXT";
    }

    public boolean isAnswered() {
        return (attemptItem.getSelectedOptions() != null && !attemptItem.getSelectedOptions().isBlank())
                || (attemptItem.getAnsweredText() != null && !attemptItem.getAnsweredText().isBlank());
    }

    public AttemptItem getAttemptItem() { return attemptItem; }
    public Question getQuestion() { return question; }
    public String getHtml() { return html; }
    public String getStemMr() { return question.getStemMr(); }
    public String getQtype() { return question.getQtype(); }
    public String getMediaUrl() { return mediaUrl; }
    public String getMediaKind() { return mediaKind; }
    public List<QuestionOption> getOptions() { return options; }
    public String getRenderMode() { return renderMode; }
    public List<String> getMatchTargets() { return matchTargets; }
}
