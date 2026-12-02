package com.chinacreator.gzcm.workspace.scenario;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 自然语言建场景（T-6.3，2026-12-01；REQ-D4）。
 *
 * <p><b>A1</b>：NL 描述 → 可编辑的 DRAFT 草案（{@link ScenarioSaveDTO} 形态，status=DRAFT，
 * 不直接落库——草案由调用方确认后走既有 create）。</p>
 *
 * <p><b>解析规则</b>（确定性规则引擎，不依赖 LLM 可离线测试；LLM 增强为后续批次）：</p>
 * <ul>
 *   <li>名称：首个「创建一个…场景/关于…的场景」短语，或前 20 字；</li>
 *   <li>优先级：含「紧急/关键/最高」⇒ CRITICAL；「重要/优先」⇒ HIGH；「低」⇒ LOW；默认 MEDIUM；</li>
 *   <li>部门：命中「部/中心/处/组/科」的方位短语；</li>
 *   <li>预算：数字+「万/亿/元」单位归一为 NUMERIC 字符串；</li>
 *   <li>安全指数：命中「安全指数/安全目标」后的数字；</li>
 *   <li>指标：提取「提升X%」「降低X%」等形式为 metrics；</li>
 *   <li>绑定：出现「数据/知识/模型/工具」关键词时生成对应 bindingType 占位条目（由用户后续完善）。</li>
 * </ul>
 *
 * @license Apache-2.0
 */
public class NlScenarioDraftParser {

    private static final Pattern BUDGET = Pattern.compile("预算[^\\d]{0,6}(\\d+(?:\\.\\d+)?)\\s*(亿|万|元)?");
    private static final Pattern SAFETY = Pattern.compile("安全指数[^\\d]{0,8}(\\d+(?:\\.\\d+)?)");
    private static final Pattern DEPT = Pattern.compile("([\\u4e00-\\u9fa5]{2,8}(?:部|中心|处|组|科))");
    private static final Pattern METRIC = Pattern.compile("(提升|提高|降低|下降)\\s*([\\u4e00-\\u9fa5A-Za-z]{2,10}?)\\s*(\\d+(?:\\.\\d+)?)\\s*%");
    private static final Pattern NAME_HINT = Pattern.compile("(?:创建|新建|新增|建)(?:一个|个)?(.{2,30}?)(?:场景|的方案)");

    /** 生成草案（永远返回非 null；空输入抛 IllegalArgumentException）。 */
    public ScenarioSaveDTO parse(String nl) {
        if (nl == null || nl.isBlank()) {
            throw new IllegalArgumentException("NL 描述不能为空");
        }
        String text = nl.strip();
        ScenarioSaveDTO dto = new ScenarioSaveDTO();
        dto.setStatus("DRAFT");  // A1：草案态，禁直接 ACTIVE

        // 名称
        Matcher nm = NAME_HINT.matcher(text);
        String name = nm.find() ? nm.group(1).strip() : (text.length() > 20 ? text.substring(0, 20) : text);
        dto.setName(name.isBlank() ? "未命名场景" : name);

        // 描述：原文
        dto.setDescription(text);
        dto.setBusinessGoal(extractGoal(text));
        dto.setPriority(extractPriority(text));

        Matcher dm = DEPT.matcher(text);
        if (dm.find()) {
            dto.setDepartment(dm.group(1));
        }

        Matcher bm = BUDGET.matcher(text);
        if (bm.find()) {
            dto.setBudget(normalizeBudget(bm.group(1), bm.group(2)));
        }
        Matcher sm = SAFETY.matcher(text);
        if (sm.find()) {
            dto.setSafetyIndexTarget(new java.math.BigDecimal(sm.group(1)));
        }

        dto.setMetrics(extractMetrics(text));
        dto.setBindings(extractBindings(text));
        return dto;
    }

    private static String extractGoal(String text) {
        Matcher m = Pattern.compile("(?:目标|目的|为了)(.{2,60}?)(?:[。；;]|$)").matcher(text);
        return m.find() ? m.group(1).strip() : null;
    }

    static String extractPriority(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        if (t.contains("紧急") || t.contains("关键") || t.contains("最高")) {
            return "CRITICAL";
        }
        if (t.contains("重要") || t.contains("高优先")) {
            return "HIGH";
        }
        if (t.contains("低优先") || t.contains("次要")) {
            return "LOW";
        }
        return "MEDIUM";
    }

    static String normalizeBudget(String num, String unit) {
        java.math.BigDecimal v = new java.math.BigDecimal(num);
        if ("亿".equals(unit)) {
            v = v.multiply(java.math.BigDecimal.valueOf(100_000_000L));
        } else if ("万".equals(unit)) {
            v = v.multiply(java.math.BigDecimal.valueOf(10_000L));
        }
        return v.stripTrailingZeros().toPlainString();
    }

    static Map<String, Object> extractMetrics(String text) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        Matcher m = METRIC.matcher(text);
        while (m.find()) {
            String dir = ("提升".equals(m.group(1)) || "提高".equals(m.group(1))) ? "up" : "down";
            metrics.put(m.group(2).strip(), Map.of("direction", dir,
                    "targetPercent", Double.parseDouble(m.group(3))));
        }
        return metrics.isEmpty() ? null : metrics;
    }

    static List<ScenarioSaveDTO.ScenarioBindingItem> extractBindings(String text) {
        List<ScenarioSaveDTO.ScenarioBindingItem> out = new ArrayList<>();
        if (text.contains("数据")) {
            out.add(binding("DATASET", "待选择数据源（NL 草案占位）"));
        }
        if (text.contains("知识")) {
            out.add(binding("KNOWLEDGE_BASE", "待选择知识库（NL 草案占位）"));
        }
        if (text.contains("模型") || text.contains("算法")) {
            out.add(binding("AI_AGENT", "待选择模型/智能体（NL 草案占位）"));
        }
        if (text.contains("工具") || text.contains("接口")) {
            out.add(binding("INTERFACE", "待选择工具接口（NL 草案占位）"));
        }
        return out.isEmpty() ? null : out;
    }

    private static ScenarioSaveDTO.ScenarioBindingItem binding(String type, String remark) {
        ScenarioSaveDTO.ScenarioBindingItem b = new ScenarioSaveDTO.ScenarioBindingItem();
        b.setBindingType(type);
        b.setRemark(remark);
        return b;
    }

    // ── 角色视图（A2）────────────────────────────────────────────

    /** 角色 → 默认视图配置（不同角色看不同 tab 集合与数据密度）。 */
    public Map<String, Object> roleView(String role) {
        String r = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("role", r.isEmpty() ? "UNKNOWN" : r);
        switch (r) {
            case "ANALYST", "数据分析师" -> {
                v.put("defaultTabs", List.of("overview", "data", "metrics", "retro"));
                v.put("density", "compact");
                v.put("showRawMetrics", true);
            }
            case "MANAGER", "经理", "主管" -> {
                v.put("defaultTabs", List.of("overview", "inbox", "metrics"));
                v.put("density", "comfortable");
                v.put("showRawMetrics", false);
            }
            case "EXECUTIVE", "高管", "决策者" -> {
                v.put("defaultTabs", List.of("overview", "inbox"));
                v.put("density", "comfortable");
                v.put("showRawMetrics", false);
            }
            default -> {
                v.put("defaultTabs", List.of("overview"));
                v.put("density", "comfortable");
                v.put("showRawMetrics", false);
            }
        }
        return v;
    }
}
