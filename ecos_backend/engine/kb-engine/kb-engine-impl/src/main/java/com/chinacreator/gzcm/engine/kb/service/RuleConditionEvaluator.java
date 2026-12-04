package com.chinacreator.gzcm.engine.kb.service;

import org.springframework.expression.EvaluationException;
import org.springframework.expression.spel.SpelParseException;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TASK-001（规则条件真实执行）— 受控表达式求值器。
 *
 * <p><b>背景</b>：重组前 {@code ExpertRuleServiceImpl#evaluateCondition} 只判断
 * 「条件非空 && 上下文非空」后恒返 {@code true}，任何带上下文的规则都会被误判命中。
 * 本类把条件求值收敛为一个受控 SpEL 沙箱：</p>
 *
 * <ul>
 *   <li><b>不改写表达式语法</b>：条件里直接用字段名（如 {@code amount > 10000}），
 *       求值前把上下文键注册为 SpEL 变量 {@code #key}，并把裸标识符改写为 {@code #key}——
 *       这样业务写法与历史 {@code condition_expr} 存量数据零迁移。</li>
 *   <li><b>受控执行</b>：{@link SimpleEvaluationContext#forReadOnlyDataBinding()}，
 *       只读数据绑定，禁 T() 类型引用、禁 new、禁方法调用逃逸（SpEL 在 Simple 上下文下
 *       天然禁用类型解析器）。</li>
 *   <li><b>字段白名单</b>：只把 {@code allowedFields} 中的键注入上下文（调用方传 null
 *       时取上下文全部键）；表达式引用未授权字段 → 显式失败，不做「缺失即 false」的静默降级。</li>
 *   <li><b>失败 ≠ 未命中</b>：语法错误 / 类型不匹配 / 未知字段 / 求值异常一律抛
 *       {@link RuleEvaluationException}（带 errorCode），由调用方记录「执行失败」，
 *       绝不与「条件不成立（fired=false）」混同。</li>
 * </ul>
 *
 * <p>支持的能力（验收口径）：比较（{@code > < >= <= == !=}）、逻辑组合
 * （{@code AND OR NOT && || !}）、空值判断（{@code == null} / {@code isEmpty} 语法外的
 * 空串比较）、数字与字符串字面量、上下文值的字符串/数值自动转换。</p>
 */
@Component
public class RuleConditionEvaluator {

    /** 求值失败的错误码（前端/日志据此区分「执行失败」与「未命中」）。 */
    public static final String ERR_SYNTAX = "RULE-EXPR-001";
    public static final String ERR_FIELD_NOT_ALLOWED = "RULE-EXPR-002";
    public static final String ERR_TYPE_MISMATCH = "RULE-EXPR-003";
    public static final String ERR_EVAL = "RULE-EXPR-004";

    private static final Pattern IDENTIFIER =
            Pattern.compile("(?<![#\\w.])([A-Za-z_][A-Za-z0-9_]*)(?![\\w(])");

    private static final Set<String> SPEL_LITERALS =
            Set.of("true", "false", "null", "and", "or", "not", "eq", "ne", "lt", "le", "gt", "ge",
                    "div", "mod");

    private final SpelExpressionParser parser = new SpelExpressionParser();

    /**
     * 求值入口。
     *
     * @param condition     条件表达式（历史存量形如 {@code amount > 10000}）
     * @param context       上下文字段（null 视为空上下文）
     * @param allowedFields 允许被表达式访问的字段白名单（null = 不限制，取上下文全部键）
     * @return 求值结果（含命中标志与规范化后的表达式）
     * @throws RuleEvaluationException 表达式非法 / 未知字段 / 类型不匹配 / 求值异常
     */
    public Result evaluate(String condition, Map<String, Object> context, Set<String> allowedFields) {
        if (condition == null || condition.isBlank()) {
            throw new RuleEvaluationException(ERR_SYNTAX, "条件表达式为空");
        }
        Map<String, Object> safeContext = context == null ? Map.of() : context;

        // 1) 提取表达式引用的裸标识符，逐个校验白名单
        String normalized = normalizeToVariables(condition, safeContext, allowedFields);

        // 2) 构建只读 SimpleEvaluationContext，注入白名单内的字段
        SimpleEvaluationContext evalContext = SimpleEvaluationContext.forReadOnlyDataBinding().build();
        Map<String, Object> usedVars = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : safeContext.entrySet()) {
            String key = e.getKey();
            if (key == null || key.isBlank()) {
                continue;
            }
            if (allowedFields != null && !allowedFields.contains(key)) {
                continue; // 不在白名单内的字段不注入，防止越权访问
            }
            evalContext.setVariable(key, e.getValue());
            usedVars.put(key, e.getValue());
        }

        // 3) 求值
        try {
            Boolean fired = parser.parseExpression(normalized).getValue(evalContext, Boolean.class);
            if (fired == null) {
                throw new RuleEvaluationException(ERR_TYPE_MISMATCH, "表达式结果不是布尔值: " + condition);
            }
            return new Result(fired, normalized, usedVars);
        } catch (SpelParseException e) {
            throw new RuleEvaluationException(ERR_SYNTAX, "表达式语法错误: " + e.getMessage(), e);
        } catch (EvaluationException e) {
            throw new RuleEvaluationException(ERR_TYPE_MISMATCH, "表达式求值失败（类型/字段不匹配）: "
                    + e.getMessage(), e);
        } catch (RuleEvaluationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new RuleEvaluationException(ERR_EVAL, "表达式求值异常: " + e.getMessage(), e);
        }
    }

    /**
     * 语法预检（创建/更新规则时调用）：只做 parse，不执行。
     *
     * @return {@code null} = 可解析；否则返回错误描述
     */
    public String checkSyntax(String condition) {
        if (condition == null || condition.isBlank()) {
            return "条件表达式为空";
        }
        try {
            parser.parseExpression(normalizeToVariables(condition, Map.of(), null));
            return null;
        } catch (SpelParseException e) {
            return "表达式语法错误: " + e.getMessage();
        } catch (RuntimeException e) {
            return "表达式非法: " + e.getMessage();
        }
    }

    /**
     * 把裸标识符改写为 SpEL 变量引用 {@code #key}；同时把 {@code AND/OR/NOT} 转小写算子。
     *
     * <p><b>字符串字面量保护</b>：单引号内的内容（如 {@code 'VIP'}）绝不改写——否则
     * {@code level == 'VIP'} 会被破坏成 {@code #level == '#VIP'}（实测踩坑）。</p>
     *
     * <p>规则：</p>
     * <ul>
     *   <li>单引号字符串内原样保留（支持 {@code ''} 转义）；</li>
     *   <li>已带 {@code #} 前缀或 {@code .} 成员的标识符不动；</li>
     *   <li>后续紧跟 {@code (} 的标识符不动（函数调用形态在 Simple 上下文会被拒）；</li>
     *   <li>字面量 {@code true/false/null/and/or/not/eq/...} 不动；</li>
     *   <li>其余裸标识符视为字段名：必须在白名单/上下文内，随后改写为 {@code #字段名}。</li>
     * </ul>
     */
    String normalizeToVariables(String condition, Map<String, Object> context, Set<String> allowedFields) {
        String expr = condition
                .replaceAll("\\bAND\\b", "and")
                .replaceAll("\\bOR\\b", "or")
                .replaceAll("\\bNOT\\b", "not");

        StringBuilder out = new StringBuilder(expr.length() + 16);
        int i = 0;
        int n = expr.length();
        while (i < n) {
            char c = expr.charAt(i);
            // 1) 单引号字符串字面量：整段原样拷贝（'' 为转义）
            if (c == '\'') {
                out.append(c);
                i++;
                while (i < n) {
                    char sc = expr.charAt(i);
                    out.append(sc);
                    i++;
                    if (sc == '\'') {
                        if (i < n && expr.charAt(i) == '\'') { // '' 转义
                            out.append('\'');
                            i++;
                            continue;
                        }
                        break;
                    }
                }
                continue;
            }
            // 2) 标识符：按字符类整体扫描
            if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(expr.charAt(i)) || expr.charAt(i) == '_')) {
                    i++;
                }
                String word = expr.substring(start, i);
                // 前导 # 或 . 成员：不动
                boolean prefixed = start > 0 && (expr.charAt(start - 1) == '#' || expr.charAt(start - 1) == '.');
                // 紧跟 ( 的调用形态：不动
                boolean call = i < n && expr.charAt(i) == '(';
                String lower = word.toLowerCase();
                if (prefixed || call || SPEL_LITERALS.contains(lower)) {
                    out.append(word);
                    continue;
                }
                boolean precheck = allowedFields == null && context.isEmpty();
                if (!precheck) {
                    boolean ok = allowedFields != null
                            ? allowedFields.contains(word)
                            : context.containsKey(word);
                    if (!ok) {
                        throw new RuleEvaluationException(ERR_FIELD_NOT_ALLOWED,
                                "表达式引用了未授权或未知字段: " + word);
                    }
                }
                out.append('#').append(word);
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    /** 求值结果。 */
    public static final class Result {
        private final boolean fired;
        private final String normalizedExpression;
        private final Map<String, Object> evaluatedVars;

        public Result(boolean fired, String normalizedExpression, Map<String, Object> evaluatedVars) {
            this.fired = fired;
            this.normalizedExpression = normalizedExpression;
            this.evaluatedVars = evaluatedVars;
        }

        public boolean isFired() { return fired; }
        public String getNormalizedExpression() { return normalizedExpression; }
        public Map<String, Object> getEvaluatedVars() { return evaluatedVars; }
    }

    /** 规则求值失败（区别于「未命中」）。 */
    public static final class RuleEvaluationException extends RuntimeException {
        private final String errorCode;

        public RuleEvaluationException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public RuleEvaluationException(String errorCode, String message, Throwable cause) {
            super(message, cause);
            this.errorCode = errorCode;
        }

        public String getErrorCode() { return errorCode; }
    }

    /** 数值比较辅助（供调用方在类型不匹配时给出更明确的说明；当前仅内部使用）。 */
    static BigDecimal toBigDecimal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal b) return b;
        if (v instanceof Number n) return new BigDecimal(n.toString());
        try {
            return new BigDecimal(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
