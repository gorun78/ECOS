package com.chinacreator.gzcm.services.agent.runtime.executor;

import com.chinacreator.gzcm.services.agent.runtime.memory.MemoryService;
import com.chinacreator.gzcm.services.agent.runtime.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class ExecutorServiceImpl implements ExecutorService {
    private static final Logger log = LoggerFactory.getLogger(ExecutorServiceImpl.class);

    private final MemoryService memoryService;

    public ExecutorServiceImpl(MemoryService memoryService) {
        this.memoryService = memoryService;
    }

    /**
     * 执行任务 —— <b>当前为占位实现（不调用 LLM）</b>。
     *
     * <p><b>E12 修复（2026-11-28）</b>：此前无脑置 {@code success=true} 并回
     * {@code "Task completed: <instruction>"}，调用方（{@code POST /api/v1/agent/chat}）
     * 会拿到一段<b>看起来像 AI 回答</b>的伪结果（thoughtChain 也是写死的）。现改为：</p>
     * <ul>
     *   <li>{@code success=false}——不把「没做事」报成成功；</li>
     *   <li>output 明确说明这是占位实现，并指向真 LLM 通道；</li>
     *   <li>metrics 标 {@code stub=true}，便于前端/监控识别。</li>
     * </ul>
     * <p>链路仍返回结果对象（不抛），保证既有调用方不因异常断链；但任何依赖
     * {@code success}/{@code output} 的展示都会看到真实状态。</p>
     */
    @Override
    public ExecutionResult execute(ExecutionTask task) {
        log.info("Executing task: {} (stub executor — no LLM call)", task.getId());

        MemoryContext ctx = memoryService.buildContext(task.getAgentId(), task.getId());
        log.debug("Loaded memory context for agent: {}, working={}, session={}, longTerm={}, enterprise={}",
            task.getAgentId(),
            ctx.getWorkingMemory().size(),
            ctx.getSessionMemory().size(),
            ctx.getLongTermMemory().size(),
            ctx.getEnterpriseMemory().size());

        task.setStatus(TaskStatus.RUNNING);
        ExecutionResult result = new ExecutionResult();
        result.setId(UUID.randomUUID().toString());
        result.setTaskId(task.getId());
        // E12：不伪成功
        result.setSuccess(false);
        result.setOutput("[占位执行器] 本运行时未接入 LLM，未产生真实回答。"
                + "真实对话请使用 POST /api/v1/agent-loop/chat 或 POST /api/v1/copilot/chat。");
        result.getMetrics().put("stub", true);
        task.setStatus(TaskStatus.COMPLETED);
        task.setResult(result);

        MemoryRecord record = new MemoryRecord();
        record.setAgentId(task.getAgentId());
        record.setSessionId(task.getId());
        record.setLayer(MemoryLayer.WORKING);
        record.setContent(task.getInstruction() + " -> " + result.getOutput());
        memoryService.store(record);

        return result;
    }

    @Override
    public ExecutionResult executeWithTools(ExecutionTask task, List<String> toolIds) {
        log.info("Executing task {} with tools: {}", task.getId(), toolIds);
        ExecutionResult result = execute(task);
        result.getMetrics().put("toolsUsed", toolIds.size());
        return result;
    }
}
