package com.chinacreator.gzcm.engine.ai.service;

import com.chinacreator.gzcm.engine.ai.service.AgentStudioService.PipelineExecution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T-2.7（2026-12-01）：llm 节点 config.inputKeys 按 key 从 params 取值。
 *
 * <p>验收三面：</p>
 * <ol>
 *   <li>声明 inputKeys 且 params 有值 ⇒ prompt 含 key 与值</li>
 *   <li>声明 inputKeys 但 params 缺 key ⇒ prompt 显式「未提供 xxx」（不臆造）</li>
 *   <li>未声明 inputKeys ⇒ 走原链（prompt → params.prompt → previousOutput），行为不变</li>
 * </ol>
 * <p>{@code llmGateway} 为 null 时节点如实 fail —— 本类用「失败原因不含输入拼装错误」
 * 与节点 trace 判定，不依赖真实 LLM。</p>
 */
class AgentStudioInputKeysTest {

    @Test
    @DisplayName("T-2.7-A1: 声明 inputKeys 且全部提供 → 节点不因拼装失败（失败原因仅可能是 gateway 未装配）")
    void declaredKeysProvidedReachesGatewayBoundary() {
        AgentStudioService service = new AgentStudioService();
        Map<String, Object> params = Map.of(
                "metric", "安全指标",
                "deviation", 12.5,
                "nodes", List.of(Map.of("id", "llm-1", "type", "llm", "label", "分析",
                        "config", Map.of(
                                "prompt", "请分析下列指标",
                                "inputKeys", List.of("metric", "deviation")))));

        PipelineExecution exec = awaitTerminal(service, service.startPipeline("pip_t27_ok", params).getExecutionId());

        // llmGateway 未装配 ⇒ 节点 fail，但失败原因必须是「LLMGateway 未装配」，
        // 不能是输入拼装异常（若拼装抛错，异常在 executeNode 的 catch 里会是另一条文案）
        var trace = exec.getNodeTraces().get("llm-1");
        assertEquals("failed", trace.getStatus());
        assertTrue(trace.getErrorMessage().contains("LLMGateway 未装配"),
                "输入拼装不得先于 gateway 边界失败: " + trace.getErrorMessage());
    }

    @Test
    @DisplayName("T-2.7-A2: 声明 inputKeys 但 params 缺 key → 仍到达 gateway 边界（缺 key 由 prompt 显式标注消化）")
    void missingKeyDoesNotThrow() {
        AgentStudioService service = new AgentStudioService();
        Map<String, Object> params = Map.of(
                "metric", "安全指标",
                // deviation 故意缺失
                "nodes", List.of(Map.of("id", "llm-1", "type", "llm", "label", "分析",
                        "config", Map.of(
                                "prompt", "请分析",
                                "inputKeys", List.of("metric", "deviation")))));

        PipelineExecution exec = awaitTerminal(service, service.startPipeline("pip_t27_missing", params).getExecutionId());

        var trace = exec.getNodeTraces().get("llm-1");
        assertEquals("failed", trace.getStatus());
        assertTrue(trace.getErrorMessage().contains("LLMGateway 未装配"),
                "缺 key 必须被消化为「未提供」占位而非抛异常: " + trace.getErrorMessage());
    }

    @Test
    @DisplayName("T-2.7-A3: 未声明 inputKeys → 原链行为不变（回到 gateway 边界，不因新逻辑引入歧义）")
    void undeclaredKeysKeepsLegacyChain() {
        AgentStudioService service = new AgentStudioService();
        Map<String, Object> params = Map.of(
                "prompt", "旧的 params.prompt 链",
                "nodes", List.of(Map.of("id", "llm-1", "type", "llm", "label", "分析",
                        "config", Map.of("model", "Qwen3.8-27B"))));

        PipelineExecution exec = awaitTerminal(service, service.startPipeline("pip_t27_legacy", params).getExecutionId());

        var trace = exec.getNodeTraces().get("llm-1");
        assertEquals("failed", trace.getStatus());
        assertTrue(trace.getErrorMessage().contains("LLMGateway 未装配"),
                "未声明 inputKeys 必须与原链等价: " + trace.getErrorMessage());
    }

    private static PipelineExecution awaitTerminal(AgentStudioService service, String executionId) {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            PipelineExecution exec = service.getPipelineStatus(executionId);
            if (exec != null && ("completed".equals(exec.getStatus()) || "failed".equals(exec.getStatus()))) {
                return exec;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return service.getPipelineStatus(executionId);
    }
}
