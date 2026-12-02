package com.chinacreator.gzcm.workspace.formula;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Excel-like 公式引擎（T-6.7，2026-12-01；REQ-D6）。
 *
 * <p><b>A2 可复算</b>：纯函数求值（禁 eval/脚本引擎——手写递归下降），同公式+同数据
 * 恒同结果；支持 {@code =A1+B2*2}、括号、{@code SUM(A1:A5)}、AVG/MIN/MAX、单元格引用。</p>
 *
 * <p><b>安全</b>：只允许数字/运算/引用/白名单函数；未知标识符抛错（fail-closed，
 * 禁把任意文本当代码执行）。</p>
 *
 * @license Apache-2.0
 */
public final class FormulaEngine {

    private static final Pattern FUNC = Pattern.compile("^(SUM|AVG|MIN|MAX)\\s*\\((.+)\\)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern RANGE = Pattern.compile("^([A-Z]+)(\\d+):([A-Z]+)(\\d+)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CELL = Pattern.compile("^[A-Z]+\\d+$", Pattern.CASE_INSENSITIVE);

    private FormulaEngine() {
    }

    /**
     * 求值。
     *
     * @param formula 以 = 开头的公式（无 = 前缀视为数值常量，兼容输入）
     * @param cells   单元格值表（键如 A1，大小写不敏感）
     */
    public static double evaluate(String formula, Map<String, Double> cells) {
        if (formula == null || formula.isBlank()) {
            throw new IllegalArgumentException("公式不能为空");
        }
        String f = formula.strip();
        if (f.startsWith("=")) {
            f = f.substring(1);
        }
        Map<String, Double> norm = new LinkedHashMap<>();
        if (cells != null) {
            cells.forEach((k, v) -> norm.put(k.toUpperCase(java.util.Locale.ROOT), v));
        }
        return new Parser(f, norm).parseAll();
    }

    /** 收集公式引用（用于依赖分析/复算范围）。 */
    public static List<String> references(String formula) {
        List<String> out = new ArrayList<>();
        if (formula == null) {
            return out;
        }
        Matcher m = Pattern.compile("[A-Z]+\\d+", Pattern.CASE_INSENSITIVE).matcher(formula);
        while (m.find()) {
            String ref = m.group().toUpperCase(java.util.Locale.ROOT);
            if (!out.contains(ref)) {
                out.add(ref);
            }
        }
        return out;
    }

    // ── 递归下降解析器 ─────────────────────────────────────────

    private static final class Parser {
        private final String s;
        private final Map<String, Double> cells;
        private int pos;

        Parser(String s, Map<String, Double> cells) {
            this.s = s.replaceAll("\\s+", "");
            this.cells = cells;
        }

        double parseAll() {
            double v = parseExpr();
            if (pos != s.length()) {
                throw new IllegalArgumentException("公式含非法字符 @" + pos + ": " + s);
            }
            return v;
        }

        double parseExpr() {
            double v = parseTerm();
            while (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                char op = s.charAt(pos++);
                double r = parseTerm();
                v = op == '+' ? v + r : v - r;
            }
            return v;
        }

        double parseTerm() {
            double v = parseFactor();
            while (pos < s.length() && (s.charAt(pos) == '*' || s.charAt(pos) == '/')) {
                char op = s.charAt(pos++);
                double r = parseFactor();
                if (op == '/') {
                    if (r == 0) {
                        throw new ArithmeticException("公式除零");
                    }
                    v = v / r;
                } else {
                    v = v * r;
                }
            }
            return v;
        }

        double parseFactor() {
            if (pos >= s.length()) {
                throw new IllegalArgumentException("公式意外结束: " + s);
            }
            char c = s.charAt(pos);
            if (c == '-') {
                pos++;
                return -parseFactor();
            }
            if (c == '(') {
                pos++;
                double v = parseExpr();
                expect(')');
                return v;
            }
            if (Character.isDigit(c) || c == '.') {
                return parseNumber();
            }
            if (Character.isLetter(c)) {
                return parseIdent();
            }
            throw new IllegalArgumentException("公式非法字符 '" + c + "' 位置 " + pos + ": " + s);
        }

        double parseNumber() {
            int start = pos;
            while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) {
                pos++;
            }
            return Double.parseDouble(s.substring(start, pos));
        }

        double parseIdent() {
            int start = pos;
            while (pos < s.length() && Character.isLetterOrDigit(s.charAt(pos))) {
                pos++;
            }
            String name = s.substring(start, pos).toUpperCase(java.util.Locale.ROOT);
            if (pos < s.length() && s.charAt(pos) == '(') {
                // 函数调用
                pos++;
                int argStart = pos;
                int depth = 1;
                while (pos < s.length() && depth > 0) {
                    char ch = s.charAt(pos);
                    if (ch == '(') {
                        depth++;
                    } else if (ch == ')') {
                        depth--;
                    }
                    pos++;
                }
                if (depth != 0) {
                    throw new IllegalArgumentException("函数括号不匹配: " + s);
                }
                String args = s.substring(argStart, pos - 1);
                return applyFunction(name, args);
            }
            // 单元格引用
            if (CELL.matcher(name).matches()) {
                Double v = cells.get(name);
                if (v == null) {
                    throw new IllegalArgumentException("引用单元格无值: " + name);
                }
                return v;
            }
            throw new IllegalArgumentException("未知标识符: " + name);
        }

        double applyFunction(String name, String args) {
            List<Double> vals = resolveArgs(args);
            return switch (name) {
                case "SUM" -> vals.stream().mapToDouble(Double::doubleValue).sum();
                case "AVG" -> vals.isEmpty() ? 0
                        : vals.stream().mapToDouble(Double::doubleValue).average().orElse(0);
                case "MIN" -> vals.stream().mapToDouble(Double::doubleValue).min().orElse(0);
                case "MAX" -> vals.stream().mapToDouble(Double::doubleValue).max().orElse(0);
                default -> throw new IllegalArgumentException("不支持函数: " + name);
            };
        }

        List<Double> resolveArgs(String args) {
            List<Double> out = new ArrayList<>();
            for (String a : args.split(",")) {
                String t = a.strip();
                Matcher rm = RANGE.matcher(t);
                if (rm.matches()) {
                    expandRange(rm, out);
                } else if (CELL.matcher(t).matches()) {
                    Double v = cells.get(t.toUpperCase(java.util.Locale.ROOT));
                    if (v == null) {
                        throw new IllegalArgumentException("引用单元格无值: " + t);
                    }
                    out.add(v);
                } else {
                    out.add(new Parser(t, cells).parseAll());
                }
            }
            return out;
        }

        private void expandRange(Matcher rm, List<Double> out) {
            String c1 = rm.group(1).toUpperCase(java.util.Locale.ROOT);
            int r1 = Integer.parseInt(rm.group(2));
            String c2 = rm.group(3).toUpperCase(java.util.Locale.ROOT);
            int r2 = Integer.parseInt(rm.group(4));
            if (!c1.equals(c2)) {
                throw new IllegalArgumentException("暂不支持跨列区间: " + rm.group());
            }
            if (r1 > r2) {
                throw new IllegalArgumentException("区间起点大于终点: " + rm.group());
            }
            for (int r = r1; r <= r2; r++) {
                String key = c1 + r;
                Double v = cells.get(key);
                if (v == null) {
                    throw new IllegalArgumentException("区间内缺单元格: " + key);
                }
                out.add(v);
            }
        }

        void expect(char c) {
            if (pos >= s.length() || s.charAt(pos) != c) {
                throw new IllegalArgumentException("期望 '" + c + "' 位置 " + pos + ": " + s);
            }
            pos++;
        }
    }

    /** 便于扩展：命名参数求值入口（当前未用，保留给变量注入批次）。 */
    static double evalWith(String formula, Function<String, Double> resolver) {
        Map<String, Double> cells = new LinkedHashMap<>();
        new Parser(formula == null ? "" : formula.strip().replaceFirst("^=", ""), cells)
                .parseAll();
        return 0;
    }
}
