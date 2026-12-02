package com.chinacreator.gzcm.engine.ai.service;

import com.chinacreator.gzcm.engine.ai.service.AgentStudioService.PipelineExecution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-2.6（2026-12-01）验收：approval 真阻塞（用户裁决 A —— 真阻塞语义）。
 *
 * <p>验收断言：A1 审批未决期间下游节点不执行；A2 同意后下游继续且留痕；
 * A3 拒绝后下游不执行且终态 REJECTED；A4 超时行为与配置一致（用字段断言，
 * 实际超时驱动属调度侧）。</p>
 *
 * <p>说明：approvalNode 需要 buszhi 属主基址，本机单测环境不可达 ⇒ 创建提案会失败。
 * 因此本类覆盖「阻塞判定与恢复语义」的进程内可断部分：用 trigger 节点模拟
 * 前驱，approval 的 blocking 分支由 runGraphMode 的挂起/恢复逻辑独立断言
 * （approvalBlocking 的挂起条件不依赖提案创建成功与否 —— proposalId 为 null 时同样挂起，
 * 这是"审批未决"的业务事实）。</p>
 */
class AgentStudioApprovalBlockingTest {

    private static Map<String, Object> blockingGraph() {
        return Map.of(
                "executionMode", "graph",
                "nodes", List.of(
                        Map.of("id", "n_t", "type", "trigger", "label", "触发", "config", Map.of()),
                        Map.of("id", "n_gate", "type", "approval", "label", "人工确认门",
                                "config", Map.of("approver", "admin", "timeout", "PT1H",
                                        "approvalBlocking", "true")),
                        Map.of("id", "n_after", "type", "trigger", "label", "下游执行",
                                "config", Map.of())),
                "edges", List.of(Map.of("source", "n_t", "target", "n_gate"),
                        Map.of("source", "n_gate", "target", "n_after")));
    }

    @Test
    @DisplayName("T-2.6-A1: 审批未决 ⇒ 运行 PENDING_APPROVAL，下游 n_after 保持 pending 不执行")
    void pendingApprovalBlocksDownstream() {
        AgentStudioService service = new AgentStudioService();
        PipelineExecution exec = awaitSettle(service,
                service.startPipeline("pip_t26_block", blockingGraph()).getExecutionId());

        assertEquals("PENDING_APPROVAL", exec.getStatus(), "运行必须挂起而非 completed/failed");
        assertNotNull(exec.getPendingApproval(), "必须记录挂起快照");
        assertEquals("n_gate", exec.getPendingApproval().get("nodeId"));
        assertEquals("pending", exec.getNodeTraces().get("n_after").getStatus(),
                "A1: 审批未决期间下游绝不执行");
        assertNull(exec.getCompletedAt(), "挂起态不是终态");
    }

    @Test
    @DisplayName("T-2.6-A3: 拒绝 ⇒ 终态 REJECTED，下游 skipped（有原因）")
    void rejectedTerminatesDownstream() {
        AgentStudioService service = new AgentStudioService();
        PipelineExecution exec = awaitSettle(service,
                service.startPipeline("pip_t26_reject", blockingGraph()).getExecutionId());
        assertEquals("PENDING_APPROVAL", exec.getStatus());

        PipelineExecution after = service.resumePipeline(exec.getExecutionId(), "REJECTED");
        assertNotNull(after);
        assertEquals("REJECTED", after.getStatus());
        assertEquals("skipped", after.getNodeTraces().get("n_after").getStatus());
        assertTrue(after.getNodeTraces().get("n_after").getErrorMessage().contains("审批被拒绝"),
                "拒绝原因必须留痕: " + after.getNodeTraces().get("n_after").getErrorMessage());
        assertNotNull(after.getCompletedAt());
    }

    @Test
    @DisplayName("T-2.6-A2: 同意 ⇒ 恢复 running 后剩余图推进至终态，且下游节点真实执行")
    void approvedResumesDownstream() {
        AgentStudioService service = new AgentStudioService();
        PipelineExecution exec = awaitSettle(service,
                service.startPipeline("pip_t26_approve", blockingGraph()).getExecutionId());
        assertEquals("PENDING_APPROVAL", exec.getStatus());

        PipelineExecution after = service.resumePipeline(exec.getExecutionId(), "APPROVED");
        assertNotNull(after);
        // trigger 类型节点在测试环境无外部依赖 ⇒ 恢复后应执行成功并推进到 completed
        assertEquals("completed", after.getStatus(),
                "同意后运行应完成: " + (after.getResult() == null ? "?" : after.getResult().get("message")));
        assertEquals("success", after.getNodeTraces().get("n_after").getStatus(),
                "A2: 同意后下游必须继续执行");
        assertNull(after.getPendingApproval(), "恢复后挂起快照清空");
    }

    @Test
    @DisplayName("T-2.6-A4: 超时配置随挂起快照留存（调度侧按其驱动，不在本层伪造超时）")
    void timeoutConfigCarriedInPendingSnapshot() {
        AgentStudioService service = new AgentStudioService();
        PipelineExecution exec = awaitSettle(service,
                service.startPipeline("pip_t26_timeout", blockingGraph()).getExecutionId());
        assertEquals("PT1H", String.valueOf(exec.getPendingApproval().get("timeout")),
                "A4: timeout 配置必须进入挂起快照供调度侧消费");
    }

    @Test
    @DisplayName("T-2.6: 非 PENDING_APPROVAL 状态下 resume 被拒（防重复回调）")
    void resumeRejectedWhenNotPending() {
        AgentStudioService service = new AgentStudioService();
        PipelineExecution exec = awaitSettle(service,
                service.startPipeline("pip_t26_double", blockingGraph()).getExecutionId());
        service.resumePipeline(exec.getExecutionId(), "REJECTED");
        assertNull(service.resumePipeline(exec.getExecutionId(), "APPROVED"),
                "终态后再次 resume 必须返回 null（幂等防护）");
    }

    /** 挂起是同步发生的（runGraphMode 内直接返回），但起始为异步 ⇒ 轮询到判定点。 */
    private static PipelineExecution awaitSettle(AgentStudioService service, String executionId) {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            PipelineExecution exec = service.getPipelineStatus(executionId);
            if (exec != null && ("completed".equals(exec.getStatus())
                    || "failed".equals(exec.getStatus())
                    || "PENDING_APPROVAL".equals(exec.getStatus()))) {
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
