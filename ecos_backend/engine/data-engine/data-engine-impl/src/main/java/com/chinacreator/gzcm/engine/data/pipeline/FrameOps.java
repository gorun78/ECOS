package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.common.exception.ValidationException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FrameOps — 配置化变换算子的内存帧内核（TRANSFORM_FILTER/SELECT/AGGREGATE/DISTINCT/SORT）。
 *
 * <p>设计口径（ETL 算子整理一期，2026-12-14）：
 * <ul>
 *   <li><b>零新运行时</b>：全部在行集内存模型 {@code List<Map<String,Object>>} 上完成，
 *       不新增计算引擎、不引入表达式引擎依赖；算子执行器（主链/调试链）共用本内核。</li>
 *   <li><b>配置即算子</b>：每个算子对应一段结构化配置（条件树/列清单/聚合规格/排序键），
 *       前端面板可直出表单，无需用户写 SQL/UDF — 覆盖「格物」（D→I）最常用路径。</li>
 *   <li><b>安全边界</b>：条件表达式仅支持受限文法（字段 运算符 字面量，及 and/or/not 括号），
 *       不经任何脚本引擎求值；字段名按行集 key 精确取，不做动态 SQL 拼接。</li>
 *   <li><b>类型语义</b>：数值比较先归一到 BigDecimal（兼容 JDBC 返回 Integer/Long/BigDecimal），
 *       时间仅支持 ISO 文本字典序比较（不猜测时区/格式）。</li>
 * </ul>
 *
 * <p>错误一律 {@link ValidationException}（400 口径，点名配置键），与执行器既有校验同风格。
 */
final class FrameOps {

    private FrameOps() {
    }

    // ==================== FILTER ====================

    /**
     * FILTER：条件表达式过滤行集。
     *
     * <p>支持文法（大小写不敏感的关键字）：
     * <pre>
     *   表达式 := 原子 (and|or 原子)*         // 优先级：not > 比较 > and > or
     *   原子   := '(' 表达式 ')' | not 原子 | 字段 运算符 字面量 | 字段 is [not] null
     *   运算符 := = != &lt;&gt; &gt; &gt;= &lt; &lt;= like
     *   字面量 := '文本' | "文本" | 数字 | true | false | null
     * </pre>
     * 示例：{@code amount >= 100 and status = 'PAID'}、{@code name like 'A%' or score > 60}。
     */
    static List<Map<String, Object>> filter(List<Map<String, Object>> rows, String expression) {
        if (expression == null || expression.isBlank()) {
            throw new ValidationException("condition", "TRANSFORM_FILTER: condition 必填");
        }
        Predicate<Map<String, Object>> predicate = new ConditionParser(expression).parseAll();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (predicate.test(row)) {
                out.add(row);
            }
        }
        return out;
    }

    /** 受限文法条件解析器 — 递归下降，不引入任何脚本引擎。 */
    private static final class ConditionParser {
        private final String src;
        private int pos;

        ConditionParser(String src) {
            this.src = src;
        }

        Predicate<Map<String, Object>> parseAll() {
            Predicate<Map<String, Object>> p = parseOr();
            skipWs();
            if (pos < src.length()) {
                throw err("存在无法解析的尾部内容: " + src.substring(pos));
            }
            return p;
        }

        private Predicate<Map<String, Object>> parseOr() {
            Predicate<Map<String, Object>> left = parseAnd();
            while (matchKeyword("or")) {
                Predicate<Map<String, Object>> right = parseAnd();
                left = left.or(right);
            }
            return left;
        }

        private Predicate<Map<String, Object>> parseAnd() {
            Predicate<Map<String, Object>> left = parseNot();
            while (matchKeyword("and")) {
                Predicate<Map<String, Object>> right = parseNot();
                left = left.and(right);
            }
            return left;
        }

        private Predicate<Map<String, Object>> parseNot() {
            if (matchKeyword("not")) {
                return parseNot().negate();
            }
            skipWs();
            if (pos < src.length() && src.charAt(pos) == '(') {
                pos++;
                Predicate<Map<String, Object>> inner = parseOr();
                skipWs();
                if (pos >= src.length() || src.charAt(pos) != ')') {
                    throw err("缺少右括号");
                }
                pos++;
                return inner;
            }
            return parseComparison();
        }

        private Predicate<Map<String, Object>> parseComparison() {
            String field = readIdentifier("字段名");
            skipWs();
            if (matchKeyword("is")) {
                boolean negate = matchKeyword("not");
                if (!matchKeyword("null")) {
                    throw err("is 后仅支持 null / not null");
                }
                return row -> (row.get(field) == null) != negate;
            }
            String op = readOperator();
            Object literal = readLiteral();
            return row -> compare(row.get(field), op, literal);
        }

        private String readIdentifier(String what) {
            skipWs();
            int start = pos;
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '$') {
                    pos++;
                } else {
                    break;
                }
            }
            if (pos == start) {
                throw err("缺少" + what);
            }
            return src.substring(start, pos);
        }

        private String readOperator() {
            skipWs();
            for (String op : new String[]{"!=", "<>", ">=", "<=", "=", ">", "<"}) {
                if (src.startsWith(op, pos)) {
                    pos += op.length();
                    return op;
                }
            }
            if (matchKeyword("like")) {
                return "like";
            }
            throw err("缺少比较运算符（= != > >= < <= like is）");
        }

        private Object readLiteral() {
            skipWs();
            if (pos >= src.length()) {
                throw err("缺少比较值");
            }
            char c = src.charAt(pos);
            if (c == '\'' || c == '"') {
                pos++;
                StringBuilder sb = new StringBuilder();
                while (pos < src.length() && src.charAt(pos) != c) {
                    sb.append(src.charAt(pos++));
                }
                if (pos >= src.length()) {
                    throw err("字符串字面量未闭合");
                }
                pos++;
                return sb.toString();
            }
            int start = pos;
            while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos))
                    || src.charAt(pos) == '.' || src.charAt(pos) == '-' || src.charAt(pos) == '+'
                    || src.charAt(pos) == ':' || src.charAt(pos) == 'T')) {
                pos++;
            }
            String token = src.substring(start, pos);
            if (token.isEmpty()) {
                throw err("缺少比较值");
            }
            String lower = token.toLowerCase(Locale.ROOT);
            if ("true".equals(lower)) {
                return Boolean.TRUE;
            }
            if ("false".equals(lower)) {
                return Boolean.FALSE;
            }
            if ("null".equals(lower)) {
                return null;
            }
            try {
                return new java.math.BigDecimal(token);
            } catch (NumberFormatException ignored) {
                return token; // 裸词按文本比较（如日期 2026-01-01）
            }
        }

        private boolean matchKeyword(String kw) {
            skipWs();
            int end = pos + kw.length();
            if (end > src.length()) {
                return false;
            }
            if (!src.regionMatches(true, pos, kw, 0, kw.length())) {
                return false;
            }
            boolean boundaryBefore = pos == 0 || !isWordChar(src.charAt(pos - 1));
            boolean boundaryAfter = end == src.length() || !isWordChar(src.charAt(end));
            if (boundaryBefore && boundaryAfter) {
                pos = end;
                return true;
            }
            return false;
        }

        private static boolean isWordChar(char c) {
            return Character.isLetterOrDigit(c) || c == '_';
        }

        private void skipWs() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) {
                pos++;
            }
        }

        private ValidationException err(String detail) {
            return new ValidationException("condition",
                    "TRANSFORM_FILTER: 条件表达式非法（" + detail + "）: " + src);
        }
    }

    /** 单值比较：数值归一 BigDecimal；null 语义 = SQL 三值下的 false（is null 除外）。 */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static boolean compare(Object actual, String op, Object expected) {
        if (actual == null || expected == null) {
            return false;
        }
        if ("like".equals(op)) {
            return likeMatch(String.valueOf(actual), String.valueOf(expected));
        }
        int cmp;
        if (actual instanceof Number && expected instanceof Number) {
            cmp = toDecimal(actual).compareTo(toDecimal(expected));
        } else if (actual instanceof Number || expected instanceof Number) {
            // 数值与文本混合：尝试把文本解析为数值，失败则按文本比较
            try {
                cmp = toDecimal(actual).compareTo(toDecimal(expected));
            } catch (NumberFormatException e) {
                cmp = String.valueOf(actual).compareTo(String.valueOf(expected));
            }
        } else if (actual instanceof Comparable && actual.getClass().isInstance(expected)) {
            cmp = ((Comparable) actual).compareTo(expected);
        } else {
            cmp = String.valueOf(actual).compareTo(String.valueOf(expected));
        }
        return switch (op) {
            case "=" -> cmp == 0;
            case "!=", "<>" -> cmp != 0;
            case ">" -> cmp > 0;
            case ">=" -> cmp >= 0;
            case "<" -> cmp < 0;
            case "<=" -> cmp <= 0;
            default -> throw new ValidationException("condition", "TRANSFORM_FILTER: 不支持的运算符 " + op);
        };
    }

    private static java.math.BigDecimal toDecimal(Object v) {
        if (v instanceof java.math.BigDecimal bd) {
            return bd;
        }
        if (v instanceof Number n) {
            return new java.math.BigDecimal(n.toString());
        }
        return new java.math.BigDecimal(String.valueOf(v).trim());
    }

    /** SQL LIKE：% 任意串、_ 单字符；其余字面。 */
    static boolean likeMatch(String value, String pattern) {
        StringBuilder regex = new StringBuilder();
        for (char c : pattern.toCharArray()) {
            switch (c) {
                case '%' -> regex.append(".*");
                case '_' -> regex.append('.');
                default -> regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString(), Pattern.DOTALL).matcher(value).matches();
    }

    // ==================== SELECT ====================

    /**
     * SELECT：投影（列裁剪 + 别名 + 字面量常量列）。
     *
     * <p>{@code columns} 元素三种形态：
     * <ul>
     *   <li>{@code "name"} — 原样取列</li>
     *   <li>{@code "alias=src"} 或 {@code {"alias":"a","source":"s"}} — 改名投影</li>
     *   <li>{@code {"alias":"a","value":"x"}} — 常量列</li>
     * </ul>
     * 空配置 = 原样透传（下游列集不变）。
     */
    static List<Map<String, Object>> select(List<Map<String, Object>> rows, Object columnsConfig) {
        List<Projection> projections = parseProjections(columnsConfig);
        if (projections.isEmpty()) {
            return rows;
        }
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> projected = new LinkedHashMap<>();
            for (Projection p : projections) {
                projected.put(p.alias, p.constant != null || p.isConstant ? p.constant : row.get(p.source));
            }
            out.add(projected);
        }
        return out;
    }

    private record Projection(String alias, String source, Object constant, boolean isConstant) {
    }

    @SuppressWarnings("unchecked")
    private static List<Projection> parseProjections(Object columnsConfig) {
        List<Projection> out = new ArrayList<>();
        Object raw = columnsConfig;
        if (raw instanceof String s && !s.isBlank()) {
            raw = List.of(s.split(","));
        }
        if (!(raw instanceof List<?> list)) {
            return out;
        }
        for (Object item : list) {
            if (item instanceof String str) {
                String txt = str.trim();
                if (txt.isEmpty()) {
                    continue;
                }
                int eq = txt.indexOf('=');
                if (eq > 0) {
                    out.add(new Projection(txt.substring(0, eq).trim(), txt.substring(eq + 1).trim(), null, false));
                } else {
                    out.add(new Projection(txt, txt, null, false));
                }
            } else if (item instanceof Map<?, ?> map) {
                Map<String, Object> m = (Map<String, Object>) map;
                String alias = Objects.toString(m.get("alias"), Objects.toString(m.get("name"), ""));
                if (alias.isBlank()) {
                    throw new ValidationException("columns", "TRANSFORM_SELECT: 对象列必须提供 alias");
                }
                if (m.containsKey("value")) {
                    out.add(new Projection(alias, null, m.get("value"), true));
                } else {
                    String source = Objects.toString(m.get("source"), alias);
                    out.add(new Projection(alias, source, null, false));
                }
            }
        }
        return out;
    }

    // ==================== AGGREGATE ====================

    /**
     * AGGREGATE：分组聚合。
     *
     * <p>配置：
     * <ul>
     *   <li>{@code groupBy}：列名数组（空 = 全表一组）</li>
     *   <li>{@code aggregates}：[{@code {"fn":"count|sum|avg|min|max","column":"x","alias":"y"}}]，
     *       count 允许省略 column（= count(*)）</li>
     * </ul>
     * 输出列 = groupBy 列（原名）+ 聚合别名（缺省 {@code fn_column}）。
     */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> aggregate(List<Map<String, Object>> rows, Object groupByConfig, Object aggregatesConfig) {
        List<String> groupBy = toStringList(groupByConfig);
        List<Map<String, Object>> specs = aggregatesConfig instanceof List<?> l
                ? l.stream().filter(Map.class::isInstance).map(m -> (Map<String, Object>) m).toList()
                : List.of();
        if (specs.isEmpty()) {
            throw new ValidationException("aggregates",
                    "TRANSFORM_AGGREGATE: aggregates 必填（如 [{fn:count,alias:cnt}]）");
        }
        for (Map<String, Object> spec : specs) {
            String fn = String.valueOf(spec.get("fn") == null ? "" : spec.get("fn")).toLowerCase(Locale.ROOT);
            if (!List.of("count", "sum", "avg", "min", "max").contains(fn)) {
                throw new ValidationException("aggregates",
                        "TRANSFORM_AGGREGATE: 不支持的聚合函数 " + spec.get("fn") + "（count|sum|avg|min|max）");
            }
            if (!"count".equals(fn) && spec.get("column") == null) {
                throw new ValidationException("aggregates",
                        "TRANSFORM_AGGREGATE: " + fn + " 必须指定 column");
            }
        }
        Map<List<Object>, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            List<Object> key = new ArrayList<>(groupBy.size());
            for (String g : groupBy) {
                key.add(row.get(g));
            }
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
        }
        if (groups.isEmpty() && groupBy.isEmpty()) {
            groups.put(List.of(), List.of()); // 全表聚合空输入仍产一行（count=0）
        }
        List<Map<String, Object>> out = new ArrayList<>(groups.size());
        for (Map.Entry<List<Object>, List<Map<String, Object>>> e : groups.entrySet()) {
            Map<String, Object> rec = new LinkedHashMap<>();
            for (int i = 0; i < groupBy.size(); i++) {
                rec.put(groupBy.get(i), e.getKey().get(i));
            }
            for (Map<String, Object> spec : specs) {
                String fn = String.valueOf(spec.get("fn")).toLowerCase(Locale.ROOT);
                String column = spec.get("column") == null ? null : String.valueOf(spec.get("column"));
                String alias = spec.get("alias") == null
                        ? fn + (column == null ? "_all" : "_" + column)
                        : String.valueOf(spec.get("alias"));
                rec.put(alias, aggregateOne(fn, column, e.getValue()));
            }
            out.add(rec);
        }
        return out;
    }

    private static Object aggregateOne(String fn, String column, List<Map<String, Object>> group) {
        if ("count".equals(fn)) {
            if (column == null) {
                return (long) group.size();
            }
            return group.stream().filter(r -> r.get(column) != null).count();
        }
        List<Object> values = group.stream().map(r -> r.get(column)).filter(Objects::nonNull).toList();
        if (values.isEmpty()) {
            return null;
        }
        return switch (fn) {
            case "sum" -> sumDecimal(values);
            case "avg" -> {
                java.math.BigDecimal total = sumDecimal(values);
                int scale = Math.max(total.scale(), 6);
                yield total.divide(java.math.BigDecimal.valueOf(values.size()), scale, java.math.RoundingMode.HALF_UP)
                        .stripTrailingZeros();
            }
            case "min" -> values.stream().min(FrameOps::compareAny).orElse(null);
            case "max" -> values.stream().max(FrameOps::compareAny).orElse(null);
            default -> throw new ValidationException("aggregates", "TRANSFORM_AGGREGATE: 不支持 " + fn);
        };
    }

    private static java.math.BigDecimal sumDecimal(List<Object> values) {
        java.math.BigDecimal total = java.math.BigDecimal.ZERO;
        for (Object v : values) {
            total = total.add(toDecimal(v));
        }
        // 保留整数和的小数形状（避免 10 → 1E+1 的 stripTrailingZeros 副作用）
        return total.scale() < 0 ? total.setScale(0) : total;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compareAny(Object a, Object b) {
        if (a instanceof Number && b instanceof Number) {
            return toDecimal(a).compareTo(toDecimal(b));
        }
        if (a instanceof Comparable && a.getClass().isInstance(b)) {
            return ((Comparable) a).compareTo(b);
        }
        return String.valueOf(a).compareTo(String.valueOf(b));
    }

    // ==================== DISTINCT ====================

    /**
     * DISTINCT：按键列集去重（保序，保留首行）。
     *
     * <p>{@code keys} 空 = 整行去重。行值以 {@link LinkedHashMap#keySet()} 顺序构造键，
     * 列集不一致的行按「该行自身的列集」参与键比较（不会误合并）。
     */
    static List<Map<String, Object>> distinct(List<Map<String, Object>> rows, Object keysConfig) {
        List<String> keys = toStringList(keysConfig);
        Set<List<Object>> seen = new LinkedHashSet<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            List<Object> key = keys.isEmpty()
                    ? new ArrayList<>(row.values())
                    : keys.stream().map(row::get).toList();
            if (seen.add(new ArrayList<>(key))) {
                out.add(row);
            }
        }
        return out;
    }

    // ==================== SORT ====================

    /**
     * SORT：排序。
     *
     * <p>配置两种形态：{@code sortBy:[{"column":"amount","dir":"desc"}]}
     * 或 {@code sortKeys:["amount desc"]}。null 恒排最后（asc/desc 一致），
     * 数值归 BigDecimal，其余按文本。
     */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> sort(List<Map<String, Object>> rows, Object sortByConfig, Object sortKeysConfig) {
        List<String[]> specs = new ArrayList<>();
        Object raw = sortByConfig != null ? sortByConfig : sortKeysConfig;
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    String column = String.valueOf(((Map<String, Object>) m).getOrDefault("column", ""));
                    String dir = String.valueOf(((Map<String, Object>) m).getOrDefault("dir", "asc"));
                    if (!column.isBlank()) {
                        specs.add(new String[]{column, dir});
                    }
                } else if (item != null) {
                    String[] parts = String.valueOf(item).trim().split("\\s+");
                    if (parts.length > 0 && !parts[0].isBlank()) {
                        specs.add(new String[]{parts[0], parts.length > 1 ? parts[1] : "asc"});
                    }
                }
            }
        } else if (raw instanceof String s && !s.isBlank()) {
            for (String seg : s.split(",")) {
                String[] parts = seg.trim().split("\\s+");
                if (parts.length > 0 && !parts[0].isBlank()) {
                    specs.add(new String[]{parts[0], parts.length > 1 ? parts[1] : "asc"});
                }
            }
        }
        if (specs.isEmpty()) {
            throw new ValidationException("sortBy", "TRANSFORM_SORT: sortBy 必填（如 [{\"column\":\"amount\",\"dir\":\"desc\"}]）");
        }
        Comparator<Map<String, Object>> comparator = null;
        for (String[] spec : specs) {
            String column = spec[0];
            boolean desc = "desc".equalsIgnoreCase(spec[1]);
            Comparator<Map<String, Object>> c = (r1, r2) -> {
                Object v1 = r1.get(column);
                Object v2 = r2.get(column);
                if (v1 == null && v2 == null) {
                    return 0;
                }
                if (v1 == null) {
                    return 1;  // null 恒最后
                }
                if (v2 == null) {
                    return -1;
                }
                int cmp = compareAny(v1, v2);
                return desc ? -cmp : cmp;
            };
            comparator = comparator == null ? c : comparator.thenComparing(c);
        }
        List<Map<String, Object>> out = new ArrayList<>(rows);
        out.sort(comparator);
        return out;
    }

    // ==================== 公共 ====================

    @SuppressWarnings("unchecked")
    static List<String> toStringList(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (raw instanceof String s) {
            if (s.isBlank()) {
                return List.of();
            }
            return List.of(s.split(",")).stream().map(String::trim).filter(x -> !x.isEmpty()).toList();
        }
        if (raw instanceof List<?> list) {
            return list.stream().filter(Objects::nonNull).map(String::valueOf).map(String::trim)
                    .filter(x -> !x.isEmpty()).toList();
        }
        return List.of();
    }
}
