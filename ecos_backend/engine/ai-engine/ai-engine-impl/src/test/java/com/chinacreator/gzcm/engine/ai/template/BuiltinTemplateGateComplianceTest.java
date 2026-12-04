package com.chinacreator.gzcm.engine.ai.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.chinacreator.gzcm.engine.ai.plan.AiPlan;
import com.chinacreator.gzcm.engine.ai.plan.AiPlanEnums.GoalIntent;
import com.chinacreator.gzcm.engine.ai.plan.AiPlanEnums.PlanSource;

/**
 * P0-03 内置编排门禁合规测试（2026-12-04）。
 *
 * <p>把 {@code _win_tasks/check-pipeline-graph.ps1} 的静态规则 V1/V2/V5/V6 固化为单测，
 * 对每个 {@link GoalIntent} 的内置骨架生成图逐一断言，防止再次出现「库里内置实例过不了门禁」：</p>
 * <ul>
 *   <li>V1 图非空 / V6 节点数 ≥4（结构不退化）；</li>
 *   <li>V2 无环（converter 用 Kahn 拓扑，环会 fail-loud；此处断言转换成功）；</li>
 *   <li>V5 存在 llm 节点且 config.inputKeys 声明入参消费（含 prompt）；</li>
 *   <li>V6 结构指纹两两不同（不同意图的骨架不得雷同）。</li>
 * </ul>
 */
class BuiltinTemplateGateComplianceTest {

    private final BuiltinPipelineTemplateCatalog catalog = new BuiltinPipelineTemplateCatalog();
    private final PlaybookToGraphConverter converter = new PlaybookToGraphConverter();

    private PlaybookToGraphConverter.ConvertedGraph build(GoalIntent intent) {
        AiPlan.Plan plan = new AiPlan.Plan(PlanSource.PLAYBOOK, null, null, catalog.stepsOf(intent));
        return converter.convert(plan);
    }

    @Test
    @DisplayName("P0-03-V1/V2/V6：每个内置意图的骨架图非空、无环、≥4 节点、全部映射成功")
    void everyIntentGraphIsStructurallyValid() {
        for (GoalIntent intent : GoalIntent.values()) {
            PlaybookToGraphConverter.ConvertedGraph g = build(intent);
            assertTrue(g.nodes().size() >= 4,
                    intent + " 节点数 " + g.nodes().size() + " < 4（V6 结构退化）");
            assertEquals(List.of(), g.unmapped(), intent + " 存在不可映射步骤（V1 完整性）");
            // V2：无环 —— 有环时 topoOrder 为空、converter 直接抛异常，能走到这里即无环
        }
    }

    @Test
    @DisplayName("P0-03-V5：每个内置意图的骨架图都含 llm 汇总节点并声明 inputKeys 消费 prompt")
    void everyIntentConsumesPromptViaLlmSummary() {
        for (GoalIntent intent : GoalIntent.values()) {
            PlaybookToGraphConverter.ConvertedGraph g = build(intent);
            boolean consumes = g.nodes().stream().anyMatch(n -> "llm".equals(n.get("type")) && hasPromptKey(n));
            assertTrue(consumes, intent + " 无 llm 节点消费 params.prompt（V5 红：用户诉求无入口）");
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean hasPromptKey(Map<String, Object> node) {
        Object data = node.get("data");
        if (!(data instanceof Map<?, ?> dm)) return false;
        Object cfg = dm.get("config");
        if (!(cfg instanceof Map<?, ?> cm)) return false;
        Object keys = cm.get("inputKeys");
        return keys instanceof List<?> list && list.contains("prompt");
    }

    @Test
    @DisplayName("P0-03-V6：不同意图的结构指纹两两不同（禁雷同骨架）")
    void intentFingerprintsArePairwiseDistinct() {
        Set<String> seen = new HashSet<>();
        for (GoalIntent intent : GoalIntent.values()) {
            PlaybookToGraphConverter.ConvertedGraph g = build(intent);
            StringBuilder fp = new StringBuilder();
            for (Map<String, Object> n : g.nodes()) {
                fp.append(n.get("type")).append(':').append(n.get("id")).append('>');
            }
            String key = fp.toString();
            assertNotNull(key);
            assertTrue(seen.add(key), intent + " 结构指纹与其他意图雷同: " + key);
        }
    }
}
