package com.chinacreator.gzcm.engine.ai.service;

import com.chinacreator.gzcm.engine.ai.service.AgentStudioService.PipelineExecution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-2.5（2026-12-01）：graph 模式 condition 真路由。
 *
 * <p>附件用例：A→cond→{B,C}→D，cond=true ⇒ B 执行、C skipped（有原因）、D 执行；
 * cond=false 反之。D 为合流节点，不应被子树裁剪误伤（OR-join 语义）。</p>
 */
class AgentStudioGraphConditionRoutingTest {

    /** trigger → cond → {branchA, branchB} → merge；cond 表达式读 status。 */
    private static Map<String, Object> graphParams(String status) {
        return Map.of(
                "status", status,
                "executionMode", "graph",
                "nodes", List.of(
                        Map.of("id", "n_t", "type", "trigger", "label", "触发",
                                "config", Map.of("cronExpr", "")),
                        Map.of("id", "n_cond", "type", "condition", "label", "判断",
                                "config", Map.of("conditionExpr", "status == \"ok\"",
                                        "thenBranch", "branchA", "elseBranch", "branchB")),
                        Map.of("id", "branchA", "type", "trigger", "label", "A 分支",
                                "config", Map.of("branch", "branchA")),
                        Map.of("id", "branchB", "type", "trigger", "label", "B 分支",
                                "config", Map.of("branch", "branchB")),
                        Map.of("id", "n_merge", "type", "trigger", "label", "合流",
                                "config", Map.of())),
                "edges", List.of(
                        Map.of("source", "n_t", "target", "n_cond"),
                        Map.of("source", "n_cond", "target", "branchA"),
                        Map.of("source", "n_cond", "target", "branchB"),
                        Map.of("source", "branchA", "target", "n_merge"),
                        Map.of("source", "branchB", "target", "n_merge")));
    }

    @Test
    @DisplayName("T-2.5-A1: cond=true ⇒ branchA 执行、branchB skipped（有原因）、merge 执行")
    void conditionTrueRoutesBranchA() {
        AgentStudioService service = new AgentStudioService();
        PipelineExecution exec = awaitTerminal(service,
                service.startPipeline("pip_t25_true", graphParams("ok")).getExecutionId());

        assertEquals("completed", exec.getStatus());
        assertEquals("success", exec.getNodeTraces().get("n_cond").getStatus());
        assertEquals("success", exec.getNodeTraces().get("branchA").getStatus(),
                "选中分支必须真实执行");
        assertEquals("skipped", exec.getNodeTraces().get("branchB").getStatus(),
                "未选中分支必须标 skipped");
        assertNotNull(exec.getNodeTraces().get("branchB").getErrorMessage(),
                "T-2.5-A3: skipped 必须有原因");
        assertEquals("success", exec.getNodeTraces().get("n_merge").getStatus(),
                "合流节点不得被子树裁剪误伤（OR-join）");
    }

    @Test
    @DisplayName("T-2.5-A2: cond=false ⇒ 反之")
    void conditionFalseRoutesBranchB() {
        AgentStudioService service = new AgentStudioService();
        PipelineExecution exec = awaitTerminal(service,
                service.startPipeline("pip_t25_false", graphParams("blocked")).getExecutionId());

        assertEquals("completed", exec.getStatus());
        assertEquals("skipped", exec.getNodeTraces().get("branchA").getStatus());
        assertEquals("success", exec.getNodeTraces().get("branchB").getStatus());
        assertEquals("success", exec.getNodeTraces().get("n_merge").getStatus());
    }

    @Test
    @DisplayName("T-2.8: 缺省 executionMode=linear 时行为不变（全部节点按序执行，无 skipped 路由）")
    void linearModeUnchanged() {
        Map<String, Object> params = Map.of(
                "status", "ok",
                "nodes", List.of(
                        Map.of("id", "n_t", "type", "trigger", "label", "触发", "config", Map.of()),
                        Map.of("id", "n_cond", "type", "condition", "label", "判断",
                                "config", Map.of("conditionExpr", "status == \"ok\"")),
                        Map.of("id", "branchB", "type", "trigger", "label", "B", "config", Map.of())),
                "edges", List.of(Map.of("source", "n_t", "target", "n_cond"),
                        Map.of("source", "n_cond", "target", "branchB")));
        AgentStudioService service = new AgentStudioService();
        PipelineExecution exec = awaitTerminal(service,
                service.startPipeline("pip_t28_linear", params).getExecutionId());

        assertEquals("completed", exec.getStatus());
        // linear 模式不路由：branchB 照样执行
        assertEquals("success", exec.getNodeTraces().get("branchB").getStatus());
    }

    @Test
    @DisplayName("T-2.5-A2': 失败节点阻断后，其后代标 skipped（不静默）")
    void failureSkipsDescendantsInGraphMode() {
        Map<String, Object> params = Map.of(
                "executionMode", "graph",
                "nodes", List.of(
                        Map.of("id", "n_cond", "type", "condition", "label", "坏表达式",
                                "config", Map.of("conditionExpr", "!!!bad")),
                        Map.of("id", "n_after", "type", "trigger", "label", "后继", "config", Map.of())),
                "edges", List.of(Map.of("source", "n_cond", "target", "n_after")));
        AgentStudioService service = new AgentStudioService();
        PipelineExecution exec = awaitTerminal(service,
                service.startPipeline("pip_t25_fail", params).getExecutionId());

        assertEquals("failed", exec.getStatus());
        assertEquals("failed", exec.getNodeTraces().get("n_cond").getStatus());
        assertEquals("skipped", exec.getNodeTraces().get("n_after").getStatus(),
                "失败节点的后继必须 skipped 而非 pending/静默");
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
