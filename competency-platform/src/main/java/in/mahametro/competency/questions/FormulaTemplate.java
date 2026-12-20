package in.mahametro.competency.questions;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Formula templates (SRS GEN-04, QB spec section 12): an approved formula, value ranges and rounding rules.
 * Each instance gets its own values; the stem shows them through placeholders such as {{L}}, the computed
 * answer is {{answer}}, and a numeric answer is marked against the value computed for that instance.
 *
 * <pre>
 * {"variables": [{"name": "L", "min": 100, "max": 500, "step": 10},
 *                {"name": "g", "min": 1, "max": 3, "step": 0.5}],
 *  "constraints": ["L / g > 50"],
 *  "formula": "L * g / 1000",
 *  "decimals": 2,
 *  "tolerance": 0.01,
 *  "unit": "km"}
 * </pre>
 *
 * The formula is evaluated by a small parser (numbers, variables, + - * / ^ %, brackets, comparisons, and,
 * or, and the functions sqrt abs round floor ceil min max pow ln log10), never by a script engine.
 */
public final class FormulaTemplate {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}}");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final int MAX_TRIES = 200;
    public static final String ANSWER = "answer";

    public record Variable(String name, double min, double max, double step) {
    }

    private final List<Variable> variables;
    private final List<String> constraints;
    private final String formula;
    private final int decimals;
    private final double tolerance;
    private final String unit;

    private FormulaTemplate(List<Variable> variables, List<String> constraints, String formula, int decimals,
                            double tolerance, String unit) {
        this.variables = variables;
        this.constraints = constraints;
        this.formula = formula;
        this.decimals = decimals;
        this.tolerance = tolerance;
        this.unit = unit;
    }

    public List<Variable> variables() { return variables; }
    public String formula() { return formula; }
    public int decimals() { return decimals; }
    public double tolerance() { return tolerance; }
    public String unit() { return unit; }

    /** Parses a template spec. Throws IllegalArgumentException with a plain reason when it is not valid. */
    public static FormulaTemplate parse(String json) {
        if (json == null || json.isBlank()) throw new IllegalArgumentException("The template is empty.");
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (Exception ex) {
            throw new IllegalArgumentException("The template is not valid JSON.");
        }
        List<Variable> vars = new ArrayList<>();
        JsonNode vs = root.path("variables");
        if (!vs.isArray() || vs.isEmpty()) throw new IllegalArgumentException("The template needs at least one variable.");
        for (JsonNode v : vs) {
            String name = v.path("name").asString("").trim();
            if (!NAME.matcher(name).matches() || ANSWER.equals(name)) {
                throw new IllegalArgumentException("Variable name '" + name + "' is not allowed.");
            }
            double min = v.path("min").asDouble(Double.NaN);
            double max = v.path("max").asDouble(Double.NaN);
            double step = v.path("step").asDouble(1);
            if (Double.isNaN(min) || Double.isNaN(max) || max < min || step <= 0) {
                throw new IllegalArgumentException("Variable " + name + " needs min <= max and a step above 0.");
            }
            if ((max - min) / step > 1_000_000) {
                throw new IllegalArgumentException("Variable " + name + " has too many values; use a larger step.");
            }
            if (vars.stream().anyMatch(x -> x.name().equals(name))) {
                throw new IllegalArgumentException("Variable " + name + " is listed twice.");
            }
            vars.add(new Variable(name, min, max, step));
        }
        String formula = root.path("formula").asString("").trim();
        if (formula.isEmpty()) throw new IllegalArgumentException("The template needs a formula.");
        List<String> cons = new ArrayList<>();
        for (JsonNode c : root.path("constraints")) {
            if (!c.asString("").isBlank()) cons.add(c.asString("").trim());
        }
        int decimals = Math.max(0, Math.min(6, root.path("decimals").asInt(2)));
        double tol = Math.max(0, root.path("tolerance").asDouble(Math.pow(10, -decimals) / 2));
        FormulaTemplate t = new FormulaTemplate(List.copyOf(vars), List.copyOf(cons), formula, decimals, tol,
                root.path("unit").asString("").trim());
        // Check the expressions with the middle of each range, so typing mistakes surface when it is saved.
        Map<String, Double> probe = new LinkedHashMap<>();
        for (Variable v : vars) probe.put(v.name(), v.min());
        evaluate(formula, probe);
        for (String c : cons) evaluate(c, probe);
        return t;
    }

    /** Problems with the template, or an empty list: parse errors, and no values that meet the constraints. */
    public static List<String> problems(String json) {
        List<String> out = new ArrayList<>();
        try {
            FormulaTemplate t = parse(json);
            t.generate(new Random(1));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            out.add(ex.getMessage());
        }
        return out;
    }

    /** Draws values for one instance that meet every constraint, plus the computed, rounded answer. */
    public Map<String, Double> generate(Random rng) {
        for (int attempt = 0; attempt < MAX_TRIES; attempt++) {
            Map<String, Double> values = new LinkedHashMap<>();
            for (Variable v : variables) {
                long steps = (long) Math.floor((v.max() - v.min()) / v.step() + 1e-9);
                double raw = v.min() + v.step() * (steps <= 0 ? 0 : rng.nextLong(steps + 1));
                values.put(v.name(), clean(raw));
            }
            boolean ok = true;
            for (String c : constraints) {
                if (evaluate(c, values) == 0) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;
            double answer = evaluate(formula, values);
            if (Double.isNaN(answer) || Double.isInfinite(answer)) continue;
            values.put(ANSWER, round(answer, decimals));
            return values;
        }
        throw new IllegalStateException("No values within the ranges meet the constraints (or the formula has no "
                + "finite answer). Widen the ranges or relax the constraints.");
    }

    /** Fills {{name}} placeholders with the instance's values. Unknown names are left as they are. */
    public static String render(String text, Map<String, Double> values) {
        if (text == null || values == null || values.isEmpty()) return text;
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Double v = values.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? m.group() : format(v)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static String format(double v) {
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }

    public static String toJson(Map<String, Double> values) {
        try {
            return JSON.writeValueAsString(values);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static Map<String, Double> fromJson(String json) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (json == null || json.isBlank()) return out;
        try {
            JsonNode n = JSON.readTree(json);
            for (Map.Entry<String, JsonNode> e : n.properties()) {
                if (e.getValue().isNumber()) out.put(e.getKey(), e.getValue().asDouble());
            }
        } catch (Exception ignored) {
            // Stored values are written by toJson; anything else is treated as no values.
        }
        return out;
    }

    private static double round(double v, int decimals) {
        return BigDecimal.valueOf(v).setScale(decimals, RoundingMode.HALF_UP).doubleValue();
    }

    private static double clean(double v) {
        return BigDecimal.valueOf(v).setScale(9, RoundingMode.HALF_UP).stripTrailingZeros().doubleValue();
    }

    /** Evaluates an expression. Comparisons and and/or give 1 or 0. */
    public static double evaluate(String expression, Map<String, Double> vars) {
        Parser p = new Parser(expression, vars);
        double v = p.parseOr();
        p.skipSpaces();
        if (p.pos < p.src.length()) {
            throw new IllegalArgumentException("Cannot read '" + expression + "' near '" + p.src.substring(p.pos) + "'.");
        }
        return v;
    }

    /** Recursive-descent parser; holds no state beyond one expression. */
    private static final class Parser {
        private final String src;
        private final Map<String, Double> vars;
        private int pos;

        Parser(String src, Map<String, Double> vars) {
            this.src = src == null ? "" : src;
            this.vars = vars;
        }

        void skipSpaces() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }

        boolean eat(String token) {
            skipSpaces();
            if (src.startsWith(token, pos)) {
                pos += token.length();
                return true;
            }
            return false;
        }

        boolean eatWord(String word) {
            skipSpaces();
            int end = pos + word.length();
            if (src.regionMatches(true, pos, word, 0, word.length())
                    && (end >= src.length() || !Character.isLetterOrDigit(src.charAt(end)))) {
                pos = end;
                return true;
            }
            return false;
        }

        double parseOr() {
            double v = parseAnd();
            while (eat("||") || eatWord("or")) {
                double r = parseAnd();
                v = (v != 0 || r != 0) ? 1 : 0;
            }
            return v;
        }

        double parseAnd() {
            double v = parseComparison();
            while (eat("&&") || eatWord("and")) {
                double r = parseComparison();
                v = (v != 0 && r != 0) ? 1 : 0;
            }
            return v;
        }

        double parseComparison() {
            double v = parseSum();
            while (true) {
                if (eat("<=")) v = v <= parseSum() ? 1 : 0;
                else if (eat(">=")) v = v >= parseSum() ? 1 : 0;
                else if (eat("==")) v = Math.abs(v - parseSum()) < 1e-9 ? 1 : 0;
                else if (eat("!=")) v = Math.abs(v - parseSum()) >= 1e-9 ? 1 : 0;
                else if (eat("<")) v = v < parseSum() ? 1 : 0;
                else if (eat(">")) v = v > parseSum() ? 1 : 0;
                else return v;
            }
        }

        double parseSum() {
            double v = parseProduct();
            while (true) {
                if (eat("+")) v += parseProduct();
                else if (eat("-")) v -= parseProduct();
                else return v;
            }
        }

        double parseProduct() {
            double v = parseUnary();
            while (true) {
                if (eat("*")) v *= parseUnary();
                else if (eat("/")) v /= parseUnary();
                else if (eat("%")) v %= parseUnary();
                else return v;
            }
        }

        double parseUnary() {
            if (eat("-")) return -parseUnary();
            if (eat("+")) return parseUnary();
            return parsePower();
        }

        double parsePower() {
            double base = parseAtom();
            if (eat("^")) return Math.pow(base, parseUnary());
            return base;
        }

        double parseAtom() {
            skipSpaces();
            if (eat("(")) {
                double v = parseOr();
                expect(")");
                return v;
            }
            int start = pos;
            if (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) {
                while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) pos++;
                if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
                    int save = pos++;
                    if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
                    if (pos < src.length() && Character.isDigit(src.charAt(pos))) {
                        while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
                    } else {
                        pos = save;
                    }
                }
                try {
                    return Double.parseDouble(src.substring(start, pos));
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException("'" + src.substring(start, pos) + "' is not a number.");
                }
            }
            if (pos < src.length() && (Character.isLetter(src.charAt(pos)) || src.charAt(pos) == '_')) {
                while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_')) pos++;
                String name = src.substring(start, pos);
                skipSpaces();
                if (pos < src.length() && src.charAt(pos) == '(') {
                    pos++;
                    List<Double> args = new ArrayList<>();
                    if (!eat(")")) {
                        do {
                            args.add(parseOr());
                        } while (eat(","));
                        expect(")");
                    }
                    return call(name.toLowerCase(Locale.ROOT), args);
                }
                if (name.equalsIgnoreCase("pi")) return Math.PI;
                Double v = vars.get(name);
                if (v == null) throw new IllegalArgumentException("Unknown name '" + name + "' in the formula.");
                return v;
            }
            throw new IllegalArgumentException("Cannot read the formula near '" + src.substring(pos) + "'.");
        }

        void expect(String token) {
            if (!eat(token)) throw new IllegalArgumentException("Missing '" + token + "' in the formula.");
        }

        double call(String fn, List<Double> a) {
            return switch (fn) {
                case "sqrt" -> one(fn, a, Math::sqrt);
                case "abs" -> one(fn, a, Math::abs);
                case "floor" -> one(fn, a, Math::floor);
                case "ceil" -> one(fn, a, Math::ceil);
                case "ln" -> one(fn, a, Math::log);
                case "log10" -> one(fn, a, Math::log10);
                case "round" -> {
                    if (a.size() == 1) yield Math.round(a.get(0));
                    if (a.size() == 2) yield round(a.get(0), (int) Math.max(0, Math.min(9, a.get(1))));
                    throw new IllegalArgumentException("round takes 1 or 2 values.");
                }
                case "min" -> a.stream().mapToDouble(Double::doubleValue).min()
                        .orElseThrow(() -> new IllegalArgumentException("min needs values."));
                case "max" -> a.stream().mapToDouble(Double::doubleValue).max()
                        .orElseThrow(() -> new IllegalArgumentException("max needs values."));
                case "pow" -> {
                    if (a.size() != 2) throw new IllegalArgumentException("pow takes 2 values.");
                    yield Math.pow(a.get(0), a.get(1));
                }
                default -> throw new IllegalArgumentException("Unknown function '" + fn + "'.");
            };
        }

        private static double one(String fn, List<Double> a, java.util.function.DoubleUnaryOperator op) {
            if (a.size() != 1) throw new IllegalArgumentException(fn + " takes 1 value.");
            return op.applyAsDouble(a.get(0));
        }
    }
}
