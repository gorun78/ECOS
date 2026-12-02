package com.chinacreator.gzcm.workspace.scenario;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-6.3（2026-12-01）验收：NL 建场景草案 + 角色视图。
 *
 * <p>A1 NL 可生成可编辑草案（DRAFT 态、字段从描述抽取、绑定占位）；
 * A2 角色视图不同（分析师/经理/高管 tab 集与密度不同）。</p>
 */
class NlScenarioDraftParserTest {

    private final NlScenarioDraftParser p = new NlScenarioDraftParser();

    @Test
    @DisplayName("T-6.3-A1: 完整业务描述 ⇒ 可编辑 DRAFT 草案")
    void fullDescription() {
        ScenarioSaveDTO dto = p.parse(
                "创建一个门店营收分析场景，目标是提升营收效率。部门：销售部。"
                        + "预算是500万，安全指数不低于0.95。需要接入数据、知识库和模型。"
                        + "要求提升转化率15%。");
        assertEquals("DRAFT", dto.getStatus(), "草案必须 DRAFT（禁直接 ACTIVE）");
        assertNotNull(dto.getName());
        assertTrue(dto.getName().contains("门店营收分析"), "名称应从描述抽取: " + dto.getName());
        assertEquals("销售部", dto.getDepartment());
        assertEquals("5000000", dto.getBudget(), "500万 = 5,000,000");
        assertNotNull(dto.getSafetyIndexTarget());
        assertEquals(0, dto.getSafetyIndexTarget().compareTo(new java.math.BigDecimal("0.95")));
        // 指标
        assertNotNull(dto.getMetrics());
        assertTrue(dto.getMetrics().containsKey("转化率"), "metrics 应含转化率: " + dto.getMetrics());
        // 绑定占位
        assertNotNull(dto.getBindings());
        List<String> types = dto.getBindings().stream().map(b -> b.getBindingType()).toList();
        assertTrue(types.contains("DATASET") && types.contains("KNOWLEDGE_BASE") && types.contains("AI_AGENT"),
                "数据/知识/模型关键词应生成绑定占位: " + types);
    }

    @Test
    @DisplayName("T-6.3-A1': 最简输入也可生成草案（不炸、名称兜底）")
    void minimalInput() {
        ScenarioSaveDTO dto = p.parse("做一个库存优化场景");
        assertEquals("DRAFT", dto.getStatus());
        assertNotNull(dto.getName());
        assertEquals("MEDIUM", dto.getPriority(), "未提优先级默认 MEDIUM");
        assertThrows(IllegalArgumentException.class, () -> p.parse("  "));
    }

    @Test
    @DisplayName("T-6.3-A1'': 优先级三档识别")
    void priorityExtraction() {
        assertEquals("CRITICAL", NlScenarioDraftParser.extractPriority("这是紧急项目"));
        assertEquals("HIGH", NlScenarioDraftParser.extractPriority("比较重要的工作"));
        assertEquals("LOW", NlScenarioDraftParser.extractPriority("低优先事项"));
        assertEquals("MEDIUM", NlScenarioDraftParser.extractPriority("普通事项"));
    }

    @Test
    @DisplayName("T-6.3-A2: 角色视图不同（tab 集/密度/原始指标可见性）")
    void roleViewsDiffer() {
        Map<String, Object> analyst = p.roleView("ANALYST");
        Map<String, Object> manager = p.roleView("MANAGER");
        Map<String, Object> exec = p.roleView("EXECUTIVE");
        @SuppressWarnings("unchecked")
        List<String> aTabs = (List<String>) analyst.get("defaultTabs");
        @SuppressWarnings("unchecked")
        List<String> mTabs = (List<String>) manager.get("defaultTabs");
        @SuppressWarnings("unchecked")
        List<String> eTabs = (List<String>) exec.get("defaultTabs");
        assertNotEquals(aTabs, mTabs, "分析师与经理视图必须不同");
        assertNotEquals(mTabs, eTabs, "经理与高管视图必须不同");
        assertTrue(aTabs.contains("data"), "分析师应有 data tab");
        assertTrue(mTabs.contains("inbox"), "经理应有 inbox tab");
        assertEquals(true, analyst.get("showRawMetrics"));
        assertEquals(false, exec.get("showRawMetrics"), "高管不应默认看原始指标");
        assertEquals("compact", analyst.get("density"));
        assertEquals("UNKNOWN", p.roleView(null).get("role"), "空角色如实 UNKNOWN");
    }

    @Test
    @DisplayName("T-6.3: 中文角色名同样可识别")
    void chineseRoles() {
        assertEquals("compact", p.roleView("数据分析师").get("density"));
        assertEquals("comfortable", p.roleView("经理").get("density"));
    }
}
