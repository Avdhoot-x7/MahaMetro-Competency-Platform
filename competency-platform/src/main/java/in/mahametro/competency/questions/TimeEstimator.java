package in.mahametro.competency.questions;

/**
 * Estimates how many seconds a trained employee needs for a question when nobody sets the time:
 * reading time for the question and the options shown (about 3.3 words a second), plus thinking time that grows
 * with the difficulty (DoD). Rounded to 5 seconds and kept between 20 and 600.
 */
public final class TimeEstimator {

    private TimeEstimator() {
    }

    public static int estimate(String stem, Iterable<String> shownOptions, int dod, String qtype) {
        int words = words(stem);
        int optionWords = 0;
        int shown = 0;
        if (shownOptions != null) {
            for (String o : shownOptions) {
                if (shown++ >= 4) break;           // a candidate sees four options
                optionWords += words(o);
            }
        }
        double reading = (words + optionWords) / 3.3;
        int d = Math.max(1, Math.min(5, dod));
        double thinking = switch (d) {
            case 1 -> 10;
            case 2 -> 18;
            case 3 -> 30;
            case 4 -> 50;
            default -> 75;
        };
        String t = qtype == null ? "single" : qtype;
        if (t.equals("numeric")) thinking += 45;
        else if (t.equals("sequence") || t.equals("match")) thinking += 25;
        else if (t.equals("short_text") || t.equals("audio_response")) thinking += 90;
        int secs = (int) Math.round((reading + thinking) / 5.0) * 5;
        return Math.max(20, Math.min(600, secs));
    }

    private static int words(String s) {
        if (s == null || s.isBlank()) return 0;
        return s.trim().split("\\s+").length;
    }
}
