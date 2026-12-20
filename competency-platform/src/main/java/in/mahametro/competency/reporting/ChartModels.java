package in.mahametro.competency.reporting;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns dashboard numbers into ready-to-draw shapes for the server-side SVG charts in
 * templates/fragments/charts.html. Charts are drawn on the server: no chart library, no
 * third-party JavaScript, and they print cleanly in reports.
 *
 * Colours: readiness uses the fixed status colours (Red / Amber / Green) and always comes with a
 * written label and count, never colour alone. Single-series charts use one blue.
 */
public final class ChartModels {

    public static final String RED = "#dc3c3d";
    public static final String AMBER = "#fbb315";
    public static final String GREEN = "#0aac23";
    public static final String GREY = "#b8bfc7";
    public static final String BLUE = "#257de0";

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH);

    private ChartModels() {
    }

    // ---------- 100% readiness bar ----------

    public record Segment(String label, int count, double pct, String colour, double x, double width) {}

    public record StatusBar(List<Segment> segments, int total) {
        public boolean isEmpty() { return total == 0; }
    }

    /** One horizontal bar split into Red, Amber, Green and Not assessed, in that order. */
    public static StatusBar statusBar(int red, int amber, int green, int notAssessed) {
        int total = Math.max(0, red) + Math.max(0, amber) + Math.max(0, green) + Math.max(0, notAssessed);
        List<Segment> segs = new ArrayList<>();
        if (total == 0) return new StatusBar(segs, 0);
        String[] labels = {"Red", "Amber", "Green", "Not assessed"};
        int[] counts = {red, amber, green, notAssessed};
        String[] colours = {RED, AMBER, GREEN, GREY};
        double x = 0;
        for (int i = 0; i < 4; i++) {
            if (counts[i] <= 0) continue;
            double w = 100.0 * counts[i] / total;
            segs.add(new Segment(labels[i], counts[i], Math.round(w * 10.0) / 10.0, colours[i], round(x), round(w)));
            x += w;
        }
        return new StatusBar(segs, total);
    }

    // ---------- monthly trend line ----------

    public record TrendPoint(String label, double x, double y, Double value, int assessed, int red, int amber, int green) {}

    public record TrendChart(List<TrendPoint> points, String polyline, int width, int height,
                             int left, int top, int plotWidth, int plotHeight, Double first, Double last) {
        public boolean isDrawable() { return points.stream().filter(p -> p.value() != null).count() >= 2; }
        public Double getChange() {
            return (first == null || last == null) ? null : Math.round((last - first) * 10.0) / 10.0;
        }
        public double yFor(int pct) { return top + plotHeight - plotHeight * pct / 100.0; }
    }

    /** Average competency index per month on a 0-100 scale. */
    public static TrendChart trend(List<ScoreSnapshotService.MonthPoint> months) {
        int width = 960, height = 260, left = 44, top = 22, right = 44, bottom = 34;
        int pw = width - left - right, ph = height - top - bottom;
        List<TrendPoint> pts = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        int n = months.size();
        Double first = null, last = null;
        for (int i = 0; i < n; i++) {
            ScoreSnapshotService.MonthPoint m = months.get(i);
            double x = left + (n == 1 ? pw / 2.0 : pw * i / (double) (n - 1));
            Double v = m.avgIndex();
            double y = v == null ? top + ph : top + ph - ph * Math.max(0, Math.min(100, v)) / 100.0;
            pts.add(new TrendPoint(MONTH.format(m.month()), round(x), round(y), v, m.assessed(), m.red(), m.amber(), m.green()));
            if (v != null) {
                if (line.length() > 0) line.append(' ');
                line.append(round(x)).append(',').append(round(y));
                if (first == null) first = v;
                last = v;
            }
        }
        return new TrendChart(pts, line.toString(), width, height, left, top, pw, ph, first, last);
    }

    // ---------- horizontal bars (top gaps) ----------

    public record Bar(String label, String detail, int value, double widthPct) {}

    public static List<Bar> gapBars(List<DashboardSummary.TopGapDTO> gaps) {
        int max = gaps.stream().mapToInt(DashboardSummary.TopGapDTO::getGapCount).max().orElse(0);
        List<Bar> out = new ArrayList<>();
        for (DashboardSummary.TopGapDTO g : gaps) {
            double w = max == 0 ? 0 : Math.max(2.0, 100.0 * g.getGapCount() / max);
            out.add(new Bar(g.getNameEn() == null || g.getNameEn().isBlank() ? g.getCode() : g.getNameEn(),
                    g.getCode() + (g.isSafetyCritical() ? " · safety critical" : ""), g.getGapCount(), round(w)));
        }
        return out;
    }

    // ---------- breakdown rows (one readiness bar per department / role family) ----------

    public record BreakdownBar(String label, int total, int assessed, Double avgIndex, StatusBar bar) {}

    public static List<BreakdownBar> breakdownBars(List<DashboardSummary.BreakdownRow> rows) {
        List<BreakdownBar> out = new ArrayList<>();
        for (DashboardSummary.BreakdownRow r : rows) {
            int notAssessed = Math.max(0, r.getTotal() - r.getRed() - r.getAmber() - r.getGreen());
            out.add(new BreakdownBar(r.getLabel() == null || r.getLabel().isBlank() ? r.getKey() : r.getLabel(),
                    r.getTotal(), r.getAssessed(), r.getAvgIndex(),
                    statusBar(r.getRed(), r.getAmber(), r.getGreen(), notAssessed)));
        }
        return out;
    }

    // ---------- plain-language highlights ----------

    /** Three to five short sentences a manager can read in ten seconds. */
    public static List<String> highlights(String groupName, DashboardSummary s, TrendChart trend,
                                          List<StaffSummaryRow> lowestFirst) {
        List<String> out = new ArrayList<>();
        if (s == null || s.getTotalPeople() == 0) {
            out.add("No staff are linked to " + groupName + " yet.");
            return out;
        }
        out.add(s.getAssessedPeople() + " of " + s.getTotalPeople() + " people in " + groupName
                + " have been assessed (" + fmt(s.getCoveragePct()) + "%).");
        if (s.getAverageIndexPct() != null) {
            String change = "";
            Double c = trend == null ? null : trend.getChange();
            if (c != null && trend.isDrawable()) {
                change = c > 0 ? ", up " + fmt(c) + " points since " + trend.points().get(0).label()
                        : c < 0 ? ", down " + fmt(-c) + " points since " + trend.points().get(0).label()
                        : ", unchanged since " + trend.points().get(0).label();
            }
            out.add("The average competency score is " + fmt(s.getAverageIndexPct()) + "%" + change + ".");
        }
        if (s.getGreenCount() + s.getAmberCount() + s.getRedCount() > 0) {
            out.add(s.getGreenCount() + " ready (Green), " + s.getAmberCount() + " close (Amber) and "
                    + s.getRedCount() + " need support now (Red).");
        }
        if (!s.getTopGaps().isEmpty()) {
            DashboardSummary.TopGapDTO g = s.getTopGaps().get(0);
            out.add("The most common gap is " + (g.getNameEn() == null ? g.getCode() : g.getNameEn())
                    + " (" + g.getGapCount() + (g.getGapCount() == 1 ? " person)." : " people)."));
        }
        if (s.getSafetyGates() > 0) {
            out.add(s.getSafetyGates() + " safety-critical gap(s) are open and block safety duties until closed.");
        }
        if (lowestFirst != null) {
            lowestFirst.stream().filter(r -> r.getIndexPct() != null).findFirst().ifPresent(r ->
                    out.add("Lowest score: " + r.getNameEn() + " (" + fmt(r.getIndexPct()) + "%). Start support there."));
        }
        return out;
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(Math.round(d * 10.0) / 10.0);
    }

    private static double round(double d) {
        return Math.round(d * 10.0) / 10.0;
    }
}
