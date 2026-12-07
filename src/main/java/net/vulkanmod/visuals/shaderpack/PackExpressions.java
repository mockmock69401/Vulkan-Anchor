package net.vulkanmod.visuals.shaderpack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Custom uniforms and variables of {@code shaders.properties} (spec 3.4): {@code uniform.<type>.<name> = <expression>} and
 * {@code variable.<type>.<name> = <expression>}, evaluated once a frame in file order, each able to read the built-in
 * uniforms and the ones before it. Values are doubles; vectors are arrays. Supported: arithmetic, comparisons, {@code && || !},
 * swizzles ({@code .x} to {@code .w}, {@code .r} to {@code .a}), vector constructors and the documented functions ({@code if},
 * {@code smooth}, {@code in}, {@code between}, {@code equals}, {@code clamp}, {@code min}, {@code max}, the math functions).
 * Names it does not know read as 0.
 */
public final class PackExpressions {
    /** One definition: its type ("float", "int", "bool", "vec2"...), its name, whether it is a uniform, and its expression. */
    public record Definition(String type, String name, boolean uniform, Node expression) {
    }

    interface Node {
        double[] eval(Context c);
    }

    /** What an evaluation reads: the frame's values by name, the time step for smooth(), and smooth()'s state. */
    public static final class Context {
        final Function<String, double[]> values;
        final Map<String, double[]> defined = new HashMap<>();
        final double frameSeconds;
        final Map<String, Double> smoothState;
        int smoothCounter;
        String definition = "";

        Context(Function<String, double[]> values, double frameSeconds, Map<String, Double> smoothState) {
            this.values = values;
            this.frameSeconds = frameSeconds;
            this.smoothState = smoothState;
        }

        double[] get(String name) {
            double[] v = this.defined.get(name);
            if (v != null) return v;
            v = this.values.apply(name);
            if (v == null) throw UNKNOWN;
            return v;
        }
    }

    /**
     * A name that is neither a uniform the game gives nor a definition before it: Iris does not create such a custom uniform (its
     * parser rejects the name), so it, and what is defined from it, keeps its declared value. Reading the name as 0 instead
     * would make {@code in(biome, BIOME_PALE_GARDEN)} true where no such biome exists.
     */
    private static final class UnknownName extends RuntimeException {
        UnknownName() {
            super(null, null, false, false);
        }
    }

    private static final UnknownName UNKNOWN = new UnknownName();

    private final List<Definition> definitions;
    private final Map<String, Double> smoothState = new HashMap<>();

    private PackExpressions(List<Definition> definitions) {
        this.definitions = definitions;
    }

    public static PackExpressions parse(Map<String, String> properties, List<String> notes) {
        List<Definition> defs = new ArrayList<>();
        for (Map.Entry<String, String> e : properties.entrySet()) {
            String key = e.getKey();
            boolean uniform = key.startsWith("uniform.");
            if (!uniform && !key.startsWith("variable.")) continue;
            String[] parts = key.split("\\.", 3);
            if (parts.length != 3) continue;
            try {
                defs.add(new Definition(parts[1], parts[2], uniform, new Parser(e.getValue()).parseAll()));
            } catch (RuntimeException ex) {
                notes.add("custom uniform " + parts[2] + ": " + ex.getMessage());
            }
        }
        return new PackExpressions(defs);
    }

    /** One expression evaluated once, its names read through {@code names}; throws on an expression that does not parse. */
    static double[] constant(String expression, Function<String, double[]> names) {
        return new Parser(expression).parseAll().eval(new Context(names, 0, new HashMap<>()));
    }

    public List<Definition> definitions() {
        return this.definitions;
    }

    /** Evaluates every definition in order; returns the uniforms' values by name. */
    public Map<String, double[]> evaluate(Function<String, double[]> values, double frameSeconds) {
        Context c = new Context(values, frameSeconds, this.smoothState);
        Map<String, double[]> out = new LinkedHashMap<>();
        for (Definition d : this.definitions) {
            c.smoothCounter = 0;
            c.definition = d.name;
            double[] v;
            try {
                v = d.expression.eval(c);
            } catch (UnknownName unknown) {
                continue;
            }
            v = cast(d.type, v);
            c.defined.put(d.name, v);
            if (d.uniform) out.put(d.name, v);
        }
        return out;
    }

    private static double[] cast(String type, double[] v) {
        switch (type) {
            case "int" -> {
                return new double[]{(long) v[0]};
            }
            case "bool" -> {
                return new double[]{v[0] != 0 ? 1 : 0};
            }
            case "float" -> {
                return new double[]{v[0]};
            }
            default -> {
                int n = type.length() == 4 && Character.isDigit(type.charAt(3)) ? type.charAt(3) - '0' : v.length;
                double[] r = new double[n];
                for (int i = 0; i < n; i++) r[i] = v.length == 1 ? v[0] : i < v.length ? v[i] : 0;
                if (type.startsWith("ivec")) for (int i = 0; i < n; i++) r[i] = (long) r[i];
                return r;
            }
        }
    }

    /** A recursive-descent parser over the expression grammar of spec 3.4. */
    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) {
            this.s = s;
        }

        Node parseAll() {
            Node n = this.or();
            this.skip();
            if (this.i != this.s.length()) throw new IllegalArgumentException("unexpected '" + this.s.substring(this.i) + "'");
            return n;
        }

        private void skip() {
            while (this.i < this.s.length() && Character.isWhitespace(this.s.charAt(this.i))) this.i++;
        }

        private boolean eat(String op) {
            this.skip();
            if (this.s.startsWith(op, this.i)) {
                // "<" must not take the first char of "<="; "!" not the first of "!="
                if ((op.equals("<") || op.equals(">") || op.equals("!") || op.equals("=")) && this.s.startsWith("=", this.i + 1)) return false;
                if ((op.equals("&") || op.equals("|")) && !this.s.startsWith(op + op, this.i)) return false;
                this.i += op.length();
                return true;
            }
            return false;
        }

        private Node or() {
            Node l = this.and();
            while (this.eat("||")) {
                Node a = l, b = this.and();
                l = c -> new double[]{truth(a.eval(c)) || truth(b.eval(c)) ? 1 : 0};
            }
            return l;
        }

        private Node and() {
            Node l = this.equality();
            while (this.eat("&&")) {
                Node a = l, b = this.equality();
                l = c -> new double[]{truth(a.eval(c)) && truth(b.eval(c)) ? 1 : 0};
            }
            return l;
        }

        private Node equality() {
            Node l = this.relation();
            while (true) {
                if (this.eat("==")) {
                    Node a = l, b = this.relation();
                    l = c -> new double[]{a.eval(c)[0] == b.eval(c)[0] ? 1 : 0};
                } else if (this.eat("!=")) {
                    Node a = l, b = this.relation();
                    l = c -> new double[]{a.eval(c)[0] != b.eval(c)[0] ? 1 : 0};
                } else {
                    return l;
                }
            }
        }

        private Node relation() {
            Node l = this.additive();
            while (true) {
                Node a = l;
                if (this.eat("<=")) {
                    Node b = this.additive();
                    l = c -> new double[]{a.eval(c)[0] <= b.eval(c)[0] ? 1 : 0};
                } else if (this.eat(">=")) {
                    Node b = this.additive();
                    l = c -> new double[]{a.eval(c)[0] >= b.eval(c)[0] ? 1 : 0};
                } else if (this.eat("<")) {
                    Node b = this.additive();
                    l = c -> new double[]{a.eval(c)[0] < b.eval(c)[0] ? 1 : 0};
                } else if (this.eat(">")) {
                    Node b = this.additive();
                    l = c -> new double[]{a.eval(c)[0] > b.eval(c)[0] ? 1 : 0};
                } else {
                    return l;
                }
            }
        }

        private Node additive() {
            Node l = this.multiplicative();
            while (true) {
                Node a = l;
                if (this.eat("+")) {
                    Node b = this.multiplicative();
                    l = c -> zip(a.eval(c), b.eval(c), Double::sum);
                } else if (this.eat("-")) {
                    Node b = this.multiplicative();
                    l = c -> zip(a.eval(c), b.eval(c), (x, y) -> x - y);
                } else {
                    return l;
                }
            }
        }

        private Node multiplicative() {
            Node l = this.unary();
            while (true) {
                Node a = l;
                if (this.eat("*")) {
                    Node b = this.unary();
                    l = c -> zip(a.eval(c), b.eval(c), (x, y) -> x * y);
                } else if (this.eat("/")) {
                    Node b = this.unary();
                    l = c -> zip(a.eval(c), b.eval(c), (x, y) -> y == 0 ? 0 : x / y);
                } else if (this.eat("%")) {
                    Node b = this.unary();
                    l = c -> zip(a.eval(c), b.eval(c), (x, y) -> y == 0 ? 0 : x - y * Math.floor(x / y));
                } else {
                    return l;
                }
            }
        }

        private Node unary() {
            if (this.eat("-")) {
                Node a = this.unary();
                return c -> map(a.eval(c), x -> -x);
            }
            if (this.eat("+")) return this.unary();
            if (this.eat("!")) {
                Node a = this.unary();
                return c -> new double[]{truth(a.eval(c)) ? 0 : 1};
            }
            return this.postfix();
        }

        private Node postfix() {
            Node n = this.primary();
            while (true) {
                this.skip();
                // A matrix element as Iris writes it: m.<column>.<row> (JOML's m<column><row>; the values hold 16 column-major numbers)
                if (this.i + 3 < this.s.length() && this.s.charAt(this.i) == '.' && Character.isDigit(this.s.charAt(this.i + 1))
                        && this.s.charAt(this.i + 2) == '.' && Character.isDigit(this.s.charAt(this.i + 3))) {
                    int column = this.s.charAt(this.i + 1) - '0', row = this.s.charAt(this.i + 3) - '0';
                    this.i += 4;
                    Node base = n;
                    n = c -> {
                        double[] v = base.eval(c);
                        int size = v.length == 16 ? 4 : v.length == 9 ? 3 : v.length == 4 ? 2 : 0;
                        return new double[]{column < size && row < size ? v[column * size + row] : 0};
                    };
                    continue;
                }
                if (this.i < this.s.length() && this.s.charAt(this.i) == '.' && this.i + 1 < this.s.length()
                        && Character.isLetter(this.s.charAt(this.i + 1))) {
                    this.i++;
                    String sw = this.identifier();
                    int[] idx = new int[sw.length()];
                    for (int k = 0; k < sw.length(); k++) idx[k] = "xyzw".indexOf(sw.charAt(k)) >= 0 ? "xyzw".indexOf(sw.charAt(k)) : "rgba".indexOf(sw.charAt(k));
                    Node base = n;
                    n = c -> {
                        double[] v = base.eval(c);
                        double[] r = new double[idx.length];
                        for (int k = 0; k < idx.length; k++) r[k] = idx[k] >= 0 && idx[k] < v.length ? v[idx[k]] : 0;
                        return r;
                    };
                } else {
                    return n;
                }
            }
        }

        private String identifier() {
            int start = this.i;
            while (this.i < this.s.length() && (Character.isLetterOrDigit(this.s.charAt(this.i)) || this.s.charAt(this.i) == '_')) this.i++;
            return this.s.substring(start, this.i);
        }

        private Node primary() {
            this.skip();
            if (this.i >= this.s.length()) throw new IllegalArgumentException("expression ends early");
            char ch = this.s.charAt(this.i);
            if (ch == '(') {
                this.i++;
                Node n = this.or();
                if (!this.eat(")")) throw new IllegalArgumentException("missing ')'");
                return n;
            }
            if (Character.isDigit(ch) || ch == '.') {
                int start = this.i;
                while (this.i < this.s.length() && (Character.isDigit(this.s.charAt(this.i)) || this.s.charAt(this.i) == '.'
                        || this.s.charAt(this.i) == 'e' || this.s.charAt(this.i) == 'E')) this.i++;
                String num = this.s.substring(start, this.i);
                if (this.i < this.s.length() && (this.s.charAt(this.i) == 'f' || this.s.charAt(this.i) == 'F')) this.i++;
                double v = Double.parseDouble(num);
                return c -> new double[]{v};
            }
            String name = this.identifier();
            if (name.isEmpty()) throw new IllegalArgumentException("unexpected '" + ch + "'");
            if (this.eat("(")) {
                List<Node> args = new ArrayList<>();
                if (!this.eat(")")) {
                    do {
                        args.add(this.or());
                    } while (this.eat(","));
                    if (!this.eat(")")) throw new IllegalArgumentException("missing ')' after " + name);
                }
                return function(name, args);
            }
            return switch (name) {
                case "true" -> c -> new double[]{1};
                case "false" -> c -> new double[]{0};
                case "pi", "PI" -> c -> new double[]{Math.PI};
                default -> c -> c.get(name);
            };
        }
    }

    private static Node function(String name, List<Node> a) {
        return switch (name) {
            case "if" -> c -> {
                for (int k = 0; k + 1 < a.size(); k += 2) if (truth(a.get(k).eval(c))) return a.get(k + 1).eval(c);
                return a.size() % 2 == 1 ? a.get(a.size() - 1).eval(c) : new double[]{0};
            };
            case "in" -> c -> {
                double x = a.get(0).eval(c)[0];
                for (int k = 1; k < a.size(); k++) if (a.get(k).eval(c)[0] == x) return new double[]{1};
                return new double[]{0};
            };
            case "between" -> c -> {
                double x = a.get(0).eval(c)[0];
                return new double[]{x >= a.get(1).eval(c)[0] && x <= a.get(2).eval(c)[0] ? 1 : 0};
            };
            case "equals" -> c -> new double[]{Math.abs(a.get(0).eval(c)[0] - a.get(1).eval(c)[0]) <= a.get(2).eval(c)[0] ? 1 : 0};
            case "smooth" -> smooth(a);
            case "vec2", "vec3", "vec4", "ivec2", "ivec3", "ivec4" -> c -> {
                List<Double> out = new ArrayList<>();
                for (Node n : a) for (double v : n.eval(c)) out.add(v);
                int size = name.charAt(name.length() - 1) - '0';
                double[] r = new double[size];
                for (int k = 0; k < size; k++) r[k] = out.isEmpty() ? 0 : out.size() == 1 ? out.get(0) : k < out.size() ? out.get(k) : 0;
                return r;
            };
            case "min" -> c -> {
                double[] r = a.get(0).eval(c);
                for (int k = 1; k < a.size(); k++) r = zip(r, a.get(k).eval(c), Math::min);
                return r;
            };
            case "max" -> c -> {
                double[] r = a.get(0).eval(c);
                for (int k = 1; k < a.size(); k++) r = zip(r, a.get(k).eval(c), Math::max);
                return r;
            };
            case "clamp" -> c -> zip(zip(a.get(0).eval(c), a.get(1).eval(c), Math::max), a.get(2).eval(c), Math::min);
            case "pow" -> c -> zip(a.get(0).eval(c), a.get(1).eval(c), Math::pow);
            case "atan2" -> c -> zip(a.get(0).eval(c), a.get(1).eval(c), Math::atan2);
            case "fmod" -> c -> zip(a.get(0).eval(c), a.get(1).eval(c), (x, y) -> y == 0 ? 0 : x % y);
            case "random" -> c -> new double[]{Math.random()};
            case "abs", "sqrt", "sin", "cos", "tan", "asin", "acos", "atan", "floor", "ceil", "frac", "fract", "exp", "exp2", "log",
                 "log2", "signum", "sign", "round", "torad", "todeg" -> {
                java.util.function.DoubleUnaryOperator f = switch (name) {
                    case "abs" -> Math::abs;
                    case "sqrt" -> Math::sqrt;
                    case "sin" -> Math::sin;
                    case "cos" -> Math::cos;
                    case "tan" -> Math::tan;
                    case "asin" -> Math::asin;
                    case "acos" -> Math::acos;
                    case "atan" -> Math::atan;
                    case "floor" -> Math::floor;
                    case "ceil" -> Math::ceil;
                    case "frac", "fract" -> x -> x - Math.floor(x);
                    case "exp" -> Math::exp;
                    case "exp2" -> x -> Math.pow(2, x);
                    case "log" -> Math::log;
                    case "log2" -> x -> Math.log(x) / Math.log(2);
                    case "signum", "sign" -> Math::signum;
                    case "round" -> x -> (double) Math.round(x);
                    case "torad" -> Math::toRadians;
                    default -> Math::toDegrees;
                };
                yield c -> map(a.get(0).eval(c), f);
            }
            default -> c -> new double[]{0};
        };
    }

    /**
     * smooth([id,] value[, fadeUp[, fadeDown]]): an exponential approach to value, fadeUp seconds to go most of the way up and
     * fadeDown down (default 1). Each call keeps its own state, keyed by the definition and its place in it.
     */
    private static Node smooth(List<Node> a) {
        return c -> {
            int at = c.smoothCounter++;
            String key = c.definition + "#" + at;
            Node value;
            double up, down;
            if (a.size() == 4) {
                value = a.get(1);
                up = a.get(2).eval(c)[0];
                down = a.get(3).eval(c)[0];
            } else if (a.size() == 3) {
                value = a.get(0);
                up = a.get(1).eval(c)[0];
                down = a.get(2).eval(c)[0];
            } else if (a.size() == 2) {
                value = a.get(0);
                up = down = a.get(1).eval(c)[0];
            } else {
                value = a.get(0);
                up = down = 1;
            }
            double target = value.eval(c)[0];
            Double prev = c.smoothState.get(key);
            if (prev == null) {
                c.smoothState.put(key, target);
                return new double[]{target};
            }
            double t = target > prev ? up : down;
            double k = t <= 0 ? 1 : 1 - Math.exp(-c.frameSeconds * Math.log(100) / t);
            double v = prev + (target - prev) * k;
            c.smoothState.put(key, v);
            return new double[]{v};
        };
    }

    static boolean truth(double[] v) {
        return v[0] != 0;
    }

    private static double[] map(double[] v, java.util.function.DoubleUnaryOperator f) {
        double[] r = new double[v.length];
        for (int k = 0; k < v.length; k++) r[k] = f.applyAsDouble(v[k]);
        return r;
    }

    private static double[] zip(double[] x, double[] y, java.util.function.DoubleBinaryOperator f) {
        int n = Math.max(x.length, y.length);
        double[] r = new double[n];
        for (int k = 0; k < n; k++) r[k] = f.applyAsDouble(x.length == 1 ? x[0] : k < x.length ? x[k] : 0, y.length == 1 ? y[0] : k < y.length ? y[k] : 0);
        return r;
    }
}
