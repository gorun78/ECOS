package com.chinacreator.gzcm.workspace.analysis;

import com.chinacreator.gzcm.workspace.scenario.ScenarioContextService;

import java.util.List;
import java.util.Map;

/**
 * 上下文提示渲染单源（2026-12-09 场景上下文方案批次 D，用户要求 ④）。
 *
 * <p><b>为什么抽出</b>：心智模型与智能体此前各自拼 prompt，上下文引用口径不一；
 * 本类把「问题 + 已确认假设 + 参考资料 + 算法事实 + 规则事实 + 上下文锚点」收敛为一个渲染入口，
 * 两种执行载体共用。行为口径与既有 {@code ScenarioQuestionRunService.buildModelPrompt}
 * 逐段一致（golden 对比守门），仅新增上下文锚点段。</p>
 *
 * <p>红线保留：无算法事实时显式声明「数值不可得，不得编造」（C-1）。</p>
 */
public final class ContextPromptRenderer {

    private ContextPromptRenderer() {
    }

    /**
     * 渲染执行载体输入 prompt。
     *
     * @param question     用户问题
     * @param hypotheses   已确认假设（confirmed=false 的跳过）
     * @param knowledgeSection 参考资料段（含绑定引用与文档片段；由调用方按现有查库/检索装配）
     * @param algorithmFacts   算法事实（数值唯一事实来源；空则显式声明不可得）
     * @param ruleFacts        规则事实（只读求值结果；空则省略）
     * @param context         场景上下文解析结果（可空；非空时附 digest 锚点）
     */
    public static String render(String question,
                                List<Map<String, Object>> hypotheses,
                                String knowledgeSection,
                                String algorithmFacts,
                                String ruleFacts,
                                ScenarioContextService.ResolvedContext context) {
        StringBuilder sb = new StringBuilder();
        sb.append("问题：").append(question == null ? "" : question).append('\n');
        if (hypotheses != null && !hypotheses.isEmpty()) {
            sb.append("已确认的假设与信念：\n");
            for (Map<String, Object> h : hypotheses) {
                Object text = h.get("text");
                Object confirmed = h.get("confirmed");
                if (text != null && !Boolean.FALSE.equals(confirmed)) {
                    sb.append("- ").append(text).append('\n');
                }
            }
        }
        if (knowledgeSection != null && !knowledgeSection.isBlank()) {
            sb.append('\n').append(knowledgeSection);
        }
        if (algorithmFacts != null && !algorithmFacts.isBlank()) {
            sb.append('\n').append("算法事实（只能解释，不得新增或改动数字）：\n").append(algorithmFacts);
        } else {
            sb.append('\n').append("算法事实：本次无算法事实，期望值/区间等数值不可得，不得编造或自行估算。\n");
        }
        if (ruleFacts != null && !ruleFacts.isBlank()) {
            sb.append('\n').append("规则事实（只读求值结果）：\n").append(ruleFacts);
        }
        // 上下文锚点（新增）：让 LLM 知道自己拿到的是哪一份场景上下文，禁把它当"无来源的常识"
        if (context != null) {
            sb.append('\n').append(ScenarioContextService.renderContextSection(context)).append('\n');
        }
        return sb.toString();
    }
}
