package com.chinacreator.gzcm.workspace.analysis;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * T-2.3 验收（2026-12-01）：数值来源显式标注。
 *
 * <p>附件验收断言：A1 prompt 中每个数值可追踪来源标签；A2 无算法事实时显式声明
 * 「数值不可得」；A3 单测断言 prompt 包含来源标注。</p>
 *
 * <p>被测方法为 private（{@code buildAlgorithmFacts} / {@code buildModelPrompt}），
 * 按「最小改动」不提升可见性，用反射断言行为；依赖以 mock 注入（方法本身不触达）。</p>
 */
class ScenarioQuestionRunValueProvenanceTest {

    private ScenarioQuestionRunService service;

    @BeforeEach
    void setUp() {
        service = new ScenarioQuestionRunService(
                mock(com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao.class),
                mock(com.chinacreator.gzcm.workspace.scenario.AipPipelineRunClient.class),
                mock(AlgorithmExecutionService.class),
                mock(com.chinacreator.gzcm.workspace.scenario.ScenarioRuleEvaluator.class),
                mock(ScenarioRunArtifactWriter.class),
                mock(com.chinacreator.gzcm.workspace.scenario.WorkspaceSecurityAudit.class),
                mock(RestTemplate.class),
                null);
    }

    @Test
    @DisplayName("T-2.3-A1: algorithmFacts 每个数值带 [算法:<code>] 与 (来源:algorithmFacts.metrics.<key>) 标签")
    void algorithmFactsCarryProvenance() throws Exception {
        Map<String, Object> algoResult = Map.of(
                "status", "SUCCEEDED",
                "code", "FORECAST",
                "name", "时序预测",
                "metrics", Map.of("expectedValue", 42.5, "lower", 30.0, "upper", 55.0));

        String facts = invokeString("buildAlgorithmFacts", Map.class, algoResult);

        assertTrue(facts.contains("[算法:FORECAST]"), "数值必须带算法来源标签: " + facts);
        assertTrue(facts.contains("expectedValue=42.5"), "数值必须原样保留: " + facts);
        assertTrue(facts.contains("(来源:algorithmFacts.metrics.expectedValue)"), "必须可追踪到 metrics 键: " + facts);
    }

    @Test
    @DisplayName("T-2.3-A2: 无算法事实时 prompt 显式声明「数值不可得」")
    void missingAlgorithmFactsDeclaredExplicitly() throws Exception {
        String prompt = invokeModelPrompt("测试问题", List.of(), null, null, null);
        assertTrue(prompt.contains("本次无算法事实"), "必须显式声明无算法事实: " + prompt);
        assertTrue(prompt.contains("不得编造或自行估算"), "必须禁止编造: " + prompt);
    }

    @Test
    @DisplayName("T-2.3-A1': ruleFacts 逐条带 [规则:<id>] 标签")
    void ruleFactsCarryProvenance() throws Exception {
        List<Map<String, Object>> rules = List.of(
                Map.of("ruleId", "R-safety-01", "name", "安全阈值", "matched", true));
        String facts = invokeString("buildRuleFacts", List.class, rules);
        assertTrue(facts.contains("[规则:R-safety-01]"), "规则事实必须带来源: " + facts);
    }

    // ── 反射桥（private 方法，最小改动不提升可见性）──────────

    private String invokeString(String method, Class<?> argType, Object arg) throws Exception {
        Method m = ScenarioQuestionRunService.class.getDeclaredMethod(method, argType);
        m.setAccessible(true);
        return (String) m.invoke(service, arg);
    }

    private String invokeModelPrompt(String question, List<Map<String, Object>> hypotheses,
                                     Object ctx, String algoFacts, String ruleFacts) throws Exception {
        Method m = null;
        for (Method cand : ScenarioQuestionRunService.class.getDeclaredMethods()) {
            if (cand.getName().equals("buildModelPrompt")) {
                m = cand;
                break;
            }
        }
        assertNotNull(m, "buildModelPrompt 必须存在");
        m.setAccessible(true);
        // 2026-12-09 方案批次 D：buildModelPrompt 增 context 参数（反射调用同步补 null）
        return (String) m.invoke(service, question, hypotheses, ctx, algoFacts, ruleFacts, null);
    }
}
