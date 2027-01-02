package cn.omix.module.impl.combat.aura;

import java.util.Locale;

/** Compiled once per edit. Only numeric operations on a fixed set of target metrics are allowed. */
@FunctionalInterface
interface ScoreExpression {
    /** Evaluate expensive metrics only on the path taken by the formula, once per target. */
    final class Metrics {
        private final AimFrame frame;
        private final AimFrame.Target target;
        private double distance = -1, fov = -1, visible = -1;

        Metrics(AimFrame frame, AimFrame.Target target) {
            this.frame = frame;
            this.target = target;
        }

        double distance() {
            if (distance < 0) distance = frame.distance(target);
            return distance;
        }

        double fov() {
            if (fov < 0) fov = frame.fov(target);
            return fov;
        }

        double visible() {
            if (visible < 0) visible = frame.visibility().test(target, target.head(), false) ? 1 : 0;
            return visible;
        }
    }

    double evaluate(Metrics m);

    static ScoreExpression compile(String formula) {
        if (formula.length() > 512) throw new IllegalArgumentException("Formula is too long");
        Parser parser = new Parser(formula);
        ScoreExpression result = parser.expression(0);
        parser.whitespace();
        if (parser.pos != formula.length()) throw parser.error("Unexpected token");
        return result;
    }

    final class Parser {
        private static final String[] OPERATORS = {"||", "&&", "==", "!=", "<=", ">=", "<", ">", "+", "-", "*", "/", "%", "^"};
        private static final int[] PRECEDENCE = {1, 2, 3, 3, 4, 4, 4, 4, 5, 5, 6, 6, 6, 8};
        private final String text;
        private int pos, depth;

        Parser(String text) { this.text = text; }

        private IllegalArgumentException error(String message) {
            int line = 1, column = 1;
            for (int i = 0; i < pos; i++) {
                if (text.charAt(i) == '\n') { line++; column = 1; }
                else column++;
            }
            String where = line == 1 ? "column " + column : "line " + line + ", column " + column;
            return new IllegalArgumentException(message + " at " + where);
        }

        private void whitespace() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
        }

        private boolean take(String s) {
            whitespace();
            if (!text.startsWith(s, pos)) return false;
            pos += s.length();
            return true;
        }

        private void require(String s) {
            if (!take(s)) throw error("Expected '" + s + "'");
        }

        private ScoreExpression expression(int floor) {
            if (++depth > 48) throw error("Formula is nested too deeply");
            ScoreExpression result = atom();
            while (true) {
                whitespace();
                int i = 0;
                while (i < OPERATORS.length && !text.startsWith(OPERATORS[i], pos)) i++;
                if (i == OPERATORS.length || PRECEDENCE[i] < floor) break;
                String op = OPERATORS[i];
                pos += op.length();
                ScoreExpression rhs = expression(PRECEDENCE[i] + (op.equals("^") ? 0 : 1));
                result = combine(op, result, rhs);
            }
            if (floor == 0 && take("?")) {
                ScoreExpression test = result;
                ScoreExpression yes = expression(0);
                require(":");
                ScoreExpression no = expression(0);
                result = m -> test.evaluate(m) != 0 ? yes.evaluate(m) : no.evaluate(m);
            }
            depth--;
            return result;
        }

        private ScoreExpression atom() {
            if (take("(")) {
                ScoreExpression inner = expression(0);
                require(")");
                return inner;
            }
            if (take("-")) {
                ScoreExpression inner = expression(7);
                return m -> -inner.evaluate(m);
            }
            if (take("+")) return expression(7);
            if (take("!")) {
                ScoreExpression inner = expression(7);
                return m -> inner.evaluate(m) == 0 ? 1 : 0;
            }
            int start = pos;
            if (pos < text.length() && (Character.isDigit(text.charAt(pos)) || text.charAt(pos) == '.')) {
                while (pos < text.length() && (Character.isDigit(text.charAt(pos)) || text.charAt(pos) == '.')) pos++;
                if (pos < text.length() && "eE".indexOf(text.charAt(pos)) >= 0) {
                    pos++;
                    if (pos < text.length() && "+-".indexOf(text.charAt(pos)) >= 0) pos++;
                    while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
                }
                try {
                    double value = Double.parseDouble(text.substring(start, pos));
                    if (!Double.isFinite(value)) throw error("Number out of range");
                    return m -> value;
                } catch (NumberFormatException badNumber) {
                    throw error("Invalid number");
                }
            }
            while (pos < text.length() && Character.isLetter(text.charAt(pos))) pos++;
            if (start == pos) throw error("Expected a value");
            String name = text.substring(start, pos).toLowerCase(Locale.ROOT);
            if (take("(")) {
                ScoreExpression first = expression(0);
                ScoreExpression result = switch (name) {
                    case "abs" -> m -> Math.abs(first.evaluate(m));
                    case "sqrt" -> m -> Math.sqrt(first.evaluate(m));
                    case "log" -> m -> Math.log(first.evaluate(m));
                    case "sin" -> m -> Math.sin(first.evaluate(m));
                    case "cos" -> m -> Math.cos(first.evaluate(m));
                    case "max", "min", "pow" -> {
                        require(",");
                        yield combine(name, first, expression(0));
                    }
                    case "clamp", "if" -> {
                        require(",");
                        ScoreExpression b = expression(0);
                        require(",");
                        ScoreExpression c = expression(0);
                        if (name.equals("if")) yield m -> first.evaluate(m) != 0 ? b.evaluate(m) : c.evaluate(m);
                        yield m -> Math.max(b.evaluate(m), Math.min(c.evaluate(m), first.evaluate(m)));
                    }
                    default -> throw error("Unknown function " + name);
                };
                require(")");
                return result;
            }
            return switch (name) {
                case "distance" -> Metrics::distance;
                case "health" -> m -> m.target.health();
                case "absorption" -> m -> m.target.absorption();
                case "fov" -> Metrics::fov;
                case "livingtime", "age" -> m -> m.target.livingTime();
                case "armor" -> m -> m.target.armor();
                case "hurttime" -> m -> m.target.hurtTime();
                case "speed" -> m -> m.target.motion().length();
                case "current" -> m -> m.target.id() == m.frame.previousId() ? 1 : 0;
                case "visible" -> Metrics::visible;
                case "charge" -> m -> m.frame.charge();
                case "pi" -> m -> Math.PI;
                default -> throw error("Unknown variable " + name);
            };
        }

        private ScoreExpression combine(String op, ScoreExpression a, ScoreExpression b) {
            return switch (op) {
                case "+" -> m -> a.evaluate(m) + b.evaluate(m);
                case "-" -> m -> a.evaluate(m) - b.evaluate(m);
                case "*" -> m -> a.evaluate(m) * b.evaluate(m);
                case "/" -> m -> a.evaluate(m) / b.evaluate(m);
                case "%" -> m -> a.evaluate(m) % b.evaluate(m);
                case "^", "pow" -> m -> Math.pow(a.evaluate(m), b.evaluate(m));
                case "min" -> m -> Math.min(a.evaluate(m), b.evaluate(m));
                case "max" -> m -> Math.max(a.evaluate(m), b.evaluate(m));
                case "<" -> m -> a.evaluate(m) < b.evaluate(m) ? 1 : 0;
                case ">" -> m -> a.evaluate(m) > b.evaluate(m) ? 1 : 0;
                case "<=" -> m -> a.evaluate(m) <= b.evaluate(m) ? 1 : 0;
                case ">=" -> m -> a.evaluate(m) >= b.evaluate(m) ? 1 : 0;
                case "==" -> m -> a.evaluate(m) == b.evaluate(m) ? 1 : 0;
                case "!=" -> m -> a.evaluate(m) != b.evaluate(m) ? 1 : 0;
                case "&&" -> m -> a.evaluate(m) != 0 && b.evaluate(m) != 0 ? 1 : 0;
                case "||" -> m -> a.evaluate(m) != 0 || b.evaluate(m) != 0 ? 1 : 0;
                default -> throw error("Unknown operator");
            };
        }
    }
}
