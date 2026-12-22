package com.chinacreator.gzcm.engine.ai.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import com.chinacreator.gzcm.common.error.AiError;
import com.chinacreator.gzcm.common.error.AiErrorClass;
import com.chinacreator.gzcm.engine.ai.agent.mesh.entity.AgentRegistryEntity;
import com.chinacreator.gzcm.engine.ai.agent.mesh.repository.AgentRegistryRepository;
import com.chinacreator.gzcm.engine.ai.agent.vo.PipelineNodeTraceVO;
import com.chinacreator.gzcm.engine.ai.trace.AiTraceSupport;
import com.chinacreator.gzcm.runtime.access.endpoint.ServiceEndpointResolver;
import com.chinacreator.gzcm.runtime.llm.gateway.ChatMessage;
import com.chinacreator.gzcm.runtime.llm.gateway.ChatRequest;
import com.chinacreator.gzcm.runtime.llm.gateway.ChatResponse;
import com.chinacreator.gzcm.runtime.llm.gateway.LLMGateway;
import com.chinacreator.gzcm.runtime.llm.session.AgentSession;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * AI工作台统一服务入口 — Agent创建/测试/对比/流水线/编排。
 *
 * <h3>核心方法：</h3>
 * <ul>
 *   <li>{@link #createAndTest(Map, String)} — 创建Agent并测试</li>
 *   <li>{@link #compare(String, String, List)} — 对比两个Agent</li>
 *   <li>{@link #startPipeline(String, Map)} — 启动流水线</li>
 *   <li>{@link #getPipelineStatus(String)} — 查询流水线状态</li>
 *   <li>{@link #orchestrate(String, String)} — 多Agent编排</li>
 * </ul>
 *
 * <h3>注入点：</h3>
 * <ul>
 *   <li>{@link AgentLoopService} — Agent推理循环（required）</li>
 *   <li>{@link AgentTemplateService} — 模板实例化</li>
 *   <li>{@link AgentRegistryRepository} — Agent持久化</li>
 * </ul>
 */
@Service
public class AgentStudioService {

    private static final Logger log = LoggerFactory.getLogger(AgentStudioService.class);

    @Autowired(required = false)
    private AgentLoopService agentLoopService;

    @Autowired(required = false)
    private AgentTemplateService templateService;

    @Autowired(required = false)
    private AgentRegistryRepository agentRepo;

    /** P0-3：LLM 节点真实执行（统一走 llm-gateway，禁本类直连 provider） */
    @Autowired(required = false)
    private LLMGateway llmGateway;

    /** P0-3：tool 节点真实执行（含安全策略咽喉与超时预算） */
    @Autowired(required = false)
    private ToolExecutorService toolExecutorService;

    /** P0-3：ontology / approval 节点属主端点的基址解析（route-manifest 双模寻址） */
    @Autowired(required = false)
    private ObjectProvider<ServiceEndpointResolver> endpointProvider;

    /** 生效模型名单源（sys_config llm 组 → 目录缺省）；required=false 仅服务单测装配。 */
    @Autowired(required = false)
    private com.chinacreator.gzcm.runtime.llm.config.LlmSettingsSource llmSettingsSource;

    /**
     * 生效默认模型：{@code sys_config llm.default-model} → {@code LlmSettings.DEFAULTS}。
     *
     * <p>编排 llm 节点与编排器循环都不得硬编码供应商模型名 —— 内网 OpenAI 兼容网关
     * （{@code llm.gateway.base-url}）不提供 {@code deepseek-chat}，写死即 503
     * {@code model_not_found}（2026-11-26 活体实证）。</p>
     */
    private String effectiveModel() {
        if (llmSettingsSource != null) {
            try {
                String m = llmSettingsSource.settings().defaultModel();
                if (m != null && !m.isBlank()) return m.trim();
            } catch (RuntimeException e) {
                log.warn("[AgentStudio] 读取 llm.default-model 失败，回落目录缺省: {}", e.getMessage());
            }
        }
        return com.chinacreator.gzcm.runtime.llm.config.LlmSettings.DEFAULTS.defaultModel();
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 流水线执行记录 — 无持久化上下文时的进程内兜底（P0-01：生产路径经 RunContext 写穿 DB，见 {@link AipPipelineRunService}） */
    private final Map<String, PipelineExecution> pipelineStore = new ConcurrentHashMap<>();

    /** P0-01：运行持久化 DAO（无 RunContext 时为 null，纯进程内语义保持既有单测面）。 */
    @Autowired(required = false)
    private com.chinacreator.gzcm.engine.ai.dao.AipPipelineRunDao runDao;

    /**
     * P0-01：运行写穿上下文 — 非空时节点状态/终态同步落 {@code ecos_aip_pipeline_run*};
     * 为空时保持原进程内行为（36 个既有单测零装配 DAO）。
     */
    public static final class RunContext {
        final String tenantId;
        final String actorId;
        final String runId;
        final String traceId;
        final String inputSnapshot;

        public RunContext(String tenantId, String actorId, String runId, String traceId, String inputSnapshot) {
            this.tenantId = tenantId;
            this.actorId = actorId;
            this.runId = runId;
            this.traceId = traceId;
            this.inputSnapshot = inputSnapshot;
        }

        public String runId() { return runId; }
    }

    /** 流水线节点真实执行线程池（daemon；节点内调 LLM/工具/属主端点，均为真实 IO） */
    private static final ExecutorService PIPELINE_EXECUTOR = Executors.newFixedThreadPool(
            Math.max(4, Runtime.getRuntime().availableProcessors()),
            r -> {
                Thread t = new Thread(r, "pipeline-executor");
                t.setDaemon(true);
                return t;
            });

    /** 属主端点调用模板（短超时：节点执行不得拖垮轮询感知） */
    private final RestTemplate pipelineRestTemplate = createPipelineRestTemplate();

    private static RestTemplate createPipelineRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(8000);
        return new RestTemplate(factory);
    }

    // ═══════════════ createAndTest ═══════════════════

    /**
     * 创建 Agent 并发送测试消息。
     *
     * @param agentDef    Agent 定义 Map（name, systemPrompt, model, temperature 等）
     * @param testMessage 测试消息文本
     * @return AgentTestResult 包含响应内容、轮次、token 消耗等
     */
    public AgentTestResult createAndTest(Map<String, Object> agentDef, String testMessage) {
        long startTime = System.currentTimeMillis();

        if (agentLoopService == null) {
            return AgentTestResult.error(null, "AgentLoopService 未就绪", 0,
                            System.currentTimeMillis() - startTime)
                    .withError(dependency("AgentLoopService"));
        }

        try {
            String agentId = "aip_test_" + UUID.randomUUID().toString().substring(0, 8);

            // 构建 AgentLoopConfig
            AgentLoopConfig config = new AgentLoopConfig();
            config.setSystemPrompt(String.valueOf(agentDef.getOrDefault("systemPrompt", "")));
            // 缺省模型名不在此硬编码：null 交由 AgentLoopService→AgentConfigResolver 的 L1
            // （sys_config llm.default-model → yml/目录缺省）解析。写死旧供应商名会在内网
            // OpenAI 兼容网关下必然 503 model_not_found（2026-11-26 活体实证）。
            config.setModel(agentDef.get("model") == null ? null : String.valueOf(agentDef.get("model")));
            config.setTemperature(getDouble(agentDef, "temperature", 0.7));
            config.setMaxTokens(getInt(agentDef, "maxTokens", 4096));

            // 构建运行时 AgentSession
            AgentSession session = new AgentSession();
            session.setSessionId("sess-" + UUID.randomUUID().toString().replace("-", ""));
            session.setSubsystem("ai-engine");
            session.setProfileName(agentId);
            session.setSystemPrompt(config.getSystemPrompt());
            session.setStatus("active");

            // 执行推理循环
            AgentLoopResult loopResult = agentLoopService.run(config, testMessage, session);
            long duration = System.currentTimeMillis() - startTime;

            if (loopResult.isSuccess()) {
                return AgentTestResult.success(
                        agentId,
                        loopResult.getContent(),
                        loopResult.getTurns(),
                        loopResult.getTotalTokens(),
                        duration,
                        loopResult.getToolCalls()
                );
            } else {
                return AgentTestResult.error(
                        agentId,
                        loopResult.getErrorMsg() != null ? loopResult.getErrorMsg() : "Agent 推理未成功完成",
                        loopResult.getTotalTokens(),
                        duration
                ).withError(fromLoopResult(loopResult, "agent-studio"));
            }
        } catch (Exception e) {
            // F06-15：Service 层 catch 必按 F06-14 分类；原文只入日志（X-49），禁拼进对外消息
            AiError error = classify(e, ErrorCodeMapper.Context.llm("agent-studio"));
            log.error("[AgentStudio] createAndTest failed: class={} code={} traceId={} raw={}",
                    error.errorClass().name(), error.errorCode(), error.traceId(), error.rawReason(), e);
            return AgentTestResult.error(null, error.userMessage(), 0,
                            System.currentTimeMillis() - startTime)
                    .withError(error);
        }
    }

    // ═══════════════ compare ═══════════════════

    /**
     * 对比两个 Agent 在相同测试消息集上的表现。
     *
     * @param agentIdA     Agent A 的 ID
     * @param agentIdB     Agent B 的 ID
     * @param testMessages 测试消息列表
     * @return AgentCompareResult 包含双方结果和对比分析
     */
    public AgentCompareResult compare(String agentIdA, String agentIdB, List<String> testMessages) {
        if (agentRepo == null) {
            return AgentCompareResult.error("AgentRegistryRepository 未就绪")
                    .withError(dependency("AgentRegistryRepository"));
        }
        if (agentLoopService == null) {
            return AgentCompareResult.error("AgentLoopService 未就绪")
                    .withError(dependency("AgentLoopService"));
        }

        AgentRegistryEntity agentA = agentRepo.findById(agentIdA);
        AgentRegistryEntity agentB = agentRepo.findById(agentIdB);

        if (agentA == null) {
            return AgentCompareResult.error("Agent A (" + agentIdA + ") 不存在")
                    .withError(AiError.of(AiErrorClass.NOT_FOUND, AiTraceSupport.currentTraceId()));
        }
        if (agentB == null) {
            return AgentCompareResult.error("Agent B (" + agentIdB + ") 不存在")
                    .withError(AiError.of(AiErrorClass.NOT_FOUND, AiTraceSupport.currentTraceId()));
        }

        // 选择第一条测试消息执行
        String message = (testMessages != null && !testMessages.isEmpty())
                ? testMessages.get(0) : "请介绍一下你自己";

        // 测试 Agent A
        AgentTestResult resultA = runAgentTest(agentA, message);
        // 测试 Agent B
        AgentTestResult resultB = runAgentTest(agentB, message);

        // 双方都失败 ⇒ 整体失败：禁 success=true 的伪对比（F06-15 禁 log.warn 后返回语义成功值）
        if (!resultA.isSuccess() && !resultB.isSuccess()) {
            AiError error = errorOf(resultA, resultB);
            return AgentCompareResult.error(error.userMessage()).withError(error);
        }

        // 对比分析
        String comparison = buildComparison(resultA, resultB);
        String winner = determineWinner(resultA, resultB);

        log.info("[AgentStudio] Compare {} vs {}: winner={}", agentIdA, agentIdB, winner);

        return AgentCompareResult.of(resultA, resultB, comparison, winner);
    }

    /**
     * 对单个 Agent 执行测试。
     */
    private AgentTestResult runAgentTest(AgentRegistryEntity agent, String message) {
        long startTime = System.currentTimeMillis();
        try {
            AgentLoopConfig config = new AgentLoopConfig();
            config.setSystemPrompt(agent.getSystemPrompt());
            config.setModel(agent.getModel());
            config.setMaxTokens(4096);
            config.setTemperature(0.7);

            AgentSession session = new AgentSession();
            session.setSessionId("sess-" + UUID.randomUUID().toString().replace("-", ""));
            session.setSubsystem("ai-engine");
            session.setProfileName(agent.getId());
            session.setSystemPrompt(config.getSystemPrompt());
            session.setStatus("active");

            AgentLoopResult loopResult = agentLoopService.run(config, message, session);
            long duration = System.currentTimeMillis() - startTime;

            if (loopResult.isSuccess()) {
                return AgentTestResult.success(
                        agent.getId(),
                        loopResult.getContent(),
                        loopResult.getTurns(),
                        loopResult.getTotalTokens(),
                        duration,
                        loopResult.getToolCalls()
                );
            } else {
                return AgentTestResult.error(
                        agent.getId(),
                        loopResult.getErrorMsg() != null ? loopResult.getErrorMsg() : "推理失败",
                        loopResult.getTotalTokens(),
                        duration
                ).withError(fromLoopResult(loopResult, "agent-studio-compare"));
            }
        } catch (Exception e) {
            // F06-15：捕后必分类，原文只入日志（X-49）
            AiError error = classify(e, ErrorCodeMapper.Context.llm("agent-studio-compare"));
            log.error("[AgentStudio] runAgentTest failed for agent={}: class={} code={} traceId={} raw={}",
                    agent.getId(), error.errorClass().name(), error.errorCode(), error.traceId(),
                    error.rawReason(), e);
            return AgentTestResult.error(agent.getId(), error.userMessage(), 0,
                            System.currentTimeMillis() - startTime)
                    .withError(error);
        }
    }

    private String buildComparison(AgentTestResult a, AgentTestResult b) {
        StringBuilder sb = new StringBuilder();
        sb.append("Agent A (").append(a.getAgentId()).append("): ")
                .append(a.isSuccess() ? "成功" : "失败")
                .append(", ").append(a.getTurns()).append("轮, ")
                .append(a.getTokens()).append("tokens, ")
                .append(a.getDurationMs()).append("ms. ");
        sb.append("Agent B (").append(b.getAgentId()).append("): ")
                .append(b.isSuccess() ? "成功" : "失败")
                .append(", ").append(b.getTurns()).append("轮, ")
                .append(b.getTokens()).append("tokens, ")
                .append(b.getDurationMs()).append("ms.");
        return sb.toString();
    }

    private String determineWinner(AgentTestResult a, AgentTestResult b) {
        if (a.isSuccess() && !b.isSuccess()) return a.getAgentId();
        if (!a.isSuccess() && b.isSuccess()) return b.getAgentId();
        // Both succeed or both fail — prefer fewer turns + tokens
        int scoreA = a.getTurns() * 10 + a.getTokens() / 100;
        int scoreB = b.getTurns() * 10 + b.getTokens() / 100;
        if (scoreA < scoreB) return a.getAgentId();
        if (scoreB < scoreA) return b.getAgentId();
        return "tie";
    }

    // ═══════════════ startPipeline ═══════════════════

    /**
     * 启动流水线执行（P0-3 真实节点执行器，替代 mock 伪执行）。
     *
     * <p>节点图来源：{@code params.nodes}（前端画布拓扑序，元素 {id,type,label,config}）；
     * 无节点图时回退为单 {@code trigger-0} 节点（兼容旧调用方，仅做手动触发标记，不产生副作用）。
     * 逐节点串行执行，任一节点失败 → 后继 skipped、overall failed。
     * 耗时/失败均为真实结果，禁随机失败注入与伪耗时。</p>
     *
     * <p>六类节点真实执行：llm → llm-gateway；tool → ToolExecutorService（含安全咽喉）；
     * ontology → buszhi 属主 GET /api/v1/ontology/objects；approval → buszhi 属主
     * POST /api/v1/ontology/proposals（生成待人工审批提案）；condition → 表达式求值；
     * trigger → 手动触发标记（cron 注册归调度侧）。</p>
     *
     * @param pipelineId 流水线ID
     * @param params     执行参数（可含 nodes: List&lt;Map&gt; 或 nodeIds: List&lt;String&gt;）
     * @return PipelineExecution 包含执行ID和初始状态
     */
    public PipelineExecution startPipeline(String pipelineId, Map<String, Object> params) {
        return startPipeline(pipelineId, params, null);
    }

    /**
     * P0-01：持久化上下文重载。{@code ctx != null} 时执行 id 使用 DB run id（状态机单一事实源），
     * 节点状态/终态经 {@code runDao} 写穿；写穿失败只告警不阻断节点语义（DB 是记录面，
     * 节点执行结果由节点自身保证，禁因记录面故障把成功节点改判失败）。
     */
    public PipelineExecution startPipeline(String pipelineId, Map<String, Object> params, RunContext ctx) {
        String executionId = ctx != null ? ctx.runId : "exec_" + UUID.randomUUID().toString().substring(0, 8);

        PipelineExecution exec = new PipelineExecution();
        exec.setExecutionId(executionId);
        exec.setPipelineId(pipelineId);
        exec.setStatus("running");
        exec.setStartedAt(System.currentTimeMillis());
        pipelineStore.put(executionId, exec);

        // 解析节点图（前端画布拓扑序；无图时回退单 trigger 节点，仅手动触发标记）
        List<PipelineNodeDef> defs = parseNodeDefs(params);
        if (defs.isEmpty()) {
            defs = List.of(new PipelineNodeDef("trigger-0", "trigger", "trigger-0", Map.of()));
        }
        for (PipelineNodeDef def : defs) {
            PipelineNodeTraceVO trace = new PipelineNodeTraceVO();
            trace.setNodeId(def.id);
            trace.setNodeName(def.label == null ? def.id : def.label);
            trace.setStatus("pending");
            exec.getNodeTraces().put(def.id, trace);
        }
        exec.setNodeIds(defs.stream().map(d -> d.id).toList());

        log.info("[AgentStudio] Pipeline execution started: {} for pipeline {}, nodes={}",
                executionId, pipelineId, defs.size());

        Map<String, Object> inputParams = new LinkedHashMap<>();
        if (params != null) {
            inputParams.putAll(params);
            inputParams.remove("nodes");
        }
        List<PipelineNodeDef> orderedDefs = defs;

        // T-2.5/T-2.8（2026-12-01）：graph 模式参数（edges + executionMode）从 params 透传
        // （AipPipelineExecutionService 搬运 definition_json.steps.graph 时注入）。
        List<String[]> graphEdges = parseEdges(params);
        if (params != null && params.get("executionMode") != null) {
            inputParams.put("__executionMode", params.get("executionMode"));
        }
        inputParams.remove("edges");
        inputParams.remove("executionMode");

        /*
         * 上下文传播（2026-11-24 修）：节点在 pipeline-executor 自有线程池异步执行，
         * 而 SecurityContext / CallerCredentialSource 都是 ThreadLocal —— 不显式带过去，
         * 节点内的 llm-gateway 护栏裁决（→ /api/v1/security/policy-engine/evaluate）
         * 与属主端点调用会因「无凭据」被 ClearanceInterceptor 挡成 403，
         * 表现为 ECOS-AI-503 GUARDRAIL_FAIL_CLOSED（实测既有编排同样 100% 失败）。
         *
         * 载体必须在**请求线程**取一次（CallerCredentialSource 文档明示：工作线程自己取只得 EMPTY），
         * 再用 runWith 绑进异步作用域。
         */
        final org.springframework.security.core.context.SecurityContext securityContext =
                org.springframework.security.core.context.SecurityContextHolder.getContext();
        final com.chinacreator.gzcm.common.security.caller.CallerCredentialSource.Carrier callerCarrier =
                com.chinacreator.gzcm.common.security.caller.CallerCredentialSource.current();

        CompletableFuture.runAsync(() -> {
            com.chinacreator.gzcm.common.security.caller.CallerCredentialSource.runWith(callerCarrier, () -> {
            org.springframework.security.core.context.SecurityContextHolder.setContext(securityContext);
            try {
                boolean hasFailure = false;
                String previousOutput = null;
                int executed = 0;
                String failedNode = null;

                // T-2.5/T-2.8（2026-12-01）：graph 模式按 edges 路由（condition 选分支、未选中后代标 skipped）；
                // 缺省 linear 保持原「按有序列表串行」逐字节等价（T-2.8 开关）。
                boolean suspended = false;
                if ("graph".equalsIgnoreCase(text(inputParams.get("__executionMode")))
                        && !graphEdges.isEmpty()) {
                    GraphRunOutcome g = runGraphMode(exec, orderedDefs, inputParams, graphEdges, ctx);
                    executed = g.executed;
                    hasFailure = g.hasFailure;
                    failedNode = g.failedNode;
                    suspended = g.suspended;
                } else {
                for (int i = 0; i < orderedDefs.size(); i++) {
                    PipelineNodeDef def = orderedDefs.get(i);
                    PipelineNodeTraceVO trace = exec.getNodeTraces().get(def.id);
                    if (trace == null) {
                        continue;
                    }
                    // P0-01/P0-04：节点边界协作式取消（仅持久化上下文；纯内存语义不变）
                    if (isCancelled(ctx)) {
                        hasFailure = false;
                        break;
                    }

                    trace.setStatus("running");
                    long startNs = System.nanoTime();
                    trace.setStartedAt(LocalDateTime.now());
                    trace.setInputJson(toJson(def.config));
                    writeThroughNode(ctx, def, "running", null, null, null);

                    NodeOutcome outcome = executeNode(def, inputParams, previousOutput);
                    long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                    trace.setCompletedAt(LocalDateTime.now());
                    trace.setLatencyMs(elapsedMs);
                    executed++;

                    if (outcome.success) {
                        trace.setStatus("success");
                        trace.setOutputJson(outcome.outputJson);
                        previousOutput = outcome.outputText;
                        writeThroughNode(ctx, def, "success", elapsedMs, null, outcome.outputJson);
                    } else {
                        trace.setStatus("failed");
                        trace.setErrorMessage(outcome.error);
                        trace.setOutputJson(outcome.outputJson);
                        hasFailure = true;
                        failedNode = def.id;
                        writeThroughNode(ctx, def, "failed", elapsedMs, outcome.error, outcome.outputJson);
                        log.warn("[AgentStudio] Node {} FAILED: {}", def.id, outcome.error);
                        for (int j = i + 1; j < orderedDefs.size(); j++) {
                            PipelineNodeTraceVO skipTrace = exec.getNodeTraces().get(orderedDefs.get(j).id);
                            if (skipTrace != null && "pending".equals(skipTrace.getStatus())) {
                                skipTrace.setStatus("skipped");
                                skipTrace.setStartedAt(LocalDateTime.now());
                                skipTrace.setCompletedAt(LocalDateTime.now());
                                skipTrace.setLatencyMs(0L);
                                writeThroughNode(ctx, orderedDefs.get(j), "skipped", 0L,
                                        "前序节点失败（失败传播）", null);
                            }
                        }
                        break;
                    }
                }
                }

                exec.setCompletedAt(System.currentTimeMillis());
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("pipelineId", pipelineId);
                result.put("executedNodes", executed);
                if (suspended) {
                    // T-2.6：挂起态由 runGraphMode 已写入 PENDING_APPROVAL，这里只补结果体，
                    // 不置 completed、不置 completedAt（运行仍在途）。同时保存恢复上下文
                    // （定义/边/参数），resumePipeline 据此重放剩余图。
                    Map<String, Object> resumeCtx = new LinkedHashMap<>();
                    resumeCtx.put("defs", orderedDefs);
                    resumeCtx.put("edges", graphEdges);
                    resumeCtx.put("params", new LinkedHashMap<>(inputParams));
                    exec.setResumeContext(resumeCtx);
                    exec.setCompletedAt(null);
                    result.put("message", "Pipeline suspended at approval node, awaiting decision");
                    result.put("approval", exec.getPendingApproval());
                    exec.setResult(result);
                    writeThroughHeader(ctx, "PENDING_APPROVAL", null, null);
                    log.info("[AgentStudio] Pipeline {} suspended for approval: {}", executionId,
                            exec.getPendingApproval());
                    return;
                }
                if (hasFailure) {
                    exec.setStatus("failed");
                    result.put("message", "Pipeline failed at node " + failedNode);
                    result.put("failedNode", failedNode);
                    writeThroughHeader(ctx, "FAILED", "AIP-RUN-NODE-FAILED",
                            "Pipeline failed at node " + failedNode);
                } else if (isCancelled(ctx)) {
                    // P0-01/P0-04：协作式取消 — 节点边界发现取消请求 ⇒ CANCELLED 终态，已执行节点结果保留
                    exec.setStatus("CANCELLED");
                    result.put("message", "Pipeline cancelled at node boundary");
                    writeThroughHeader(ctx, "CANCELLED", null, null);
                } else {
                    exec.setStatus("completed");
                    result.put("message", "Pipeline executed successfully (" + executed + " nodes)");
                    writeThroughHeader(ctx, "SUCCEEDED", null, null);
                }
                result.put("params", inputParams);
                exec.setResult(result);
                log.info("[AgentStudio] Pipeline execution completed: {} status={}",
                        executionId, exec.getStatus());
            } catch (RuntimeException e) {
                exec.setStatus("failed");
                exec.setCompletedAt(System.currentTimeMillis());
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("message", "Pipeline execution error: " + e.getMessage());
                exec.setResult(result);
                log.error("[AgentStudio] Pipeline execution failed: {}", executionId, e);
                writeThroughHeader(ctx, "FAILED", "AIP-RUN-EXEC-ERROR", e.getMessage());
            } finally {
                // 线程池复用：不清上下文会把上一个调用者的身份带给下一个编排（越权风险）
                org.springframework.security.core.context.SecurityContextHolder.clearContext();
            }
            });
        }, PIPELINE_EXECUTOR);

        return exec;
    }


    // ═══════════════ Pipeline 节点执行（P0-3） ═══════════════

    /**
     * T-2.5（2026-12-01）：graph 模式执行 — 按 edges 从入口（无入度节点）开始路由。
     *
     * <p>语义：</p>
     * <ul>
     *   <li>condition 节点按求值 branch 选择后继：thenBranch/elseBranch 与<b>边 target 的节点 id</b>
     *       或 <b>边 data.branch</b> 匹配者继续，其余后继子树标 {@code skipped}（附原因）</li>
     *   <li>多入度节点等全部前驱完成后再执行（串行内检查，不引入并发）</li>
     *   <li>任一节点失败 → 其后代（不可达节点）全标 skipped，总体 failed（与 linear 语义一致）</li>
     *   <li>approval 节点真阻塞见 T-2.6：{@code approvalBlocking=true} 时运行置
     *       PENDING_APPROVAL 并在此悬挂，{@code resumePipeline} 恢复</li>
     * </ul>
     */
    private GraphRunOutcome runGraphMode(PipelineExecution exec, List<PipelineNodeDef> defs,
                                         Map<String, Object> params, List<String[]> edges) {
        return runGraphMode(exec, defs, params, edges, null);
    }

    private GraphRunOutcome runGraphMode(PipelineExecution exec, List<PipelineNodeDef> defs,
                                         Map<String, Object> params, List<String[]> edges, RunContext ctx) {
        GraphRunOutcome out = new GraphRunOutcome();
        Map<String, PipelineNodeDef> byId = new LinkedHashMap<>();
        for (PipelineNodeDef d : defs) {
            byId.put(d.id, d);
        }
        Map<String, List<String>> next = new LinkedHashMap<>();
        for (String id : byId.keySet()) {
            next.put(id, new ArrayList<>());
        }
        for (String[] e : edges) {
            if (byId.containsKey(e[0]) && byId.containsKey(e[1])) {
                next.get(e[0]).add(e[1]);
            }
        }
        Set<String> done = new LinkedHashSet<>();
        Set<String> skipped = new LinkedHashSet<>();
        Set<String> failed = new LinkedHashSet<>();
        // T-2.6 恢复重放：已终态节点按既有 trace 状态回填，禁止重跑已成功节点。
        for (PipelineNodeDef d : defs) {
            PipelineNodeTraceVO t = exec.getNodeTraces().get(d.id);
            if (t == null || t.getStatus() == null) {
                continue;
            }
            switch (t.getStatus()) {
                case "success" -> done.add(d.id);
                case "skipped" -> skipped.add(d.id);
                case "failed" -> failed.add(d.id);
                default -> { /* running/pending 从零开始 */ }
            }
        }
        Map<String, Boolean> edgeLive = new LinkedHashMap<>();
        Map<String, String> skipReasons = new LinkedHashMap<>();
        String previousOutput = null;

        boolean progress = true;
        while (progress) {
            progress = false;
            for (PipelineNodeDef def : defs) {
                if (done.contains(def.id) || skipped.contains(def.id) || failed.contains(def.id)) {
                    continue;
                }
                List<String> preds = new ArrayList<>(predecessorsOf(def.id, edges));
                boolean allPredsTerminal = true;
                for (String pred : preds) {
                    if (!done.contains(pred) && !skipped.contains(pred) && !failed.contains(pred)) {
                        allPredsTerminal = false;
                        break;
                    }
                }
                if (!allPredsTerminal) {
                    continue;
                }
                // 入边活跃性：入口（无前驱）恒活跃；有前驱时需至少一条「活跃且 source=done」入边。
                // OR-join（附件 T-2.5 A1）：A->cond->{B,C}->D 中 cond=true => B done、C skipped，D 仍执行。
                boolean live;
                if (preds.isEmpty()) {
                    live = true;
                } else {
                    live = false;
                    for (String pred : preds) {
                        boolean active = !Boolean.FALSE.equals(edgeLive.get(pred + "->" + def.id));
                        if (active && done.contains(pred)) {
                            live = true;
                            break;
                        }
                    }
                }
                if (!live) {
                    String reason = skipReasons.getOrDefault(def.id,
                            preds.stream().anyMatch(failed::contains)
                                    ? "前驱执行失败（失败传播）"
                                    : "入边均未激活（condition 路由）");
                    markSkipped(exec, def.id, reason);
                    skipped.add(def.id);
                    progress = true;
                    continue;
                }

                PipelineNodeTraceVO trace = exec.getNodeTraces().get(def.id);
                if (trace == null) {
                    done.add(def.id);
                    continue;
                }
                // P0-01/P0-04：节点边界协作式取消（仅持久化上下文）
                if (isCancelled(ctx)) {
                    return out;
                }
                trace.setStatus("running");
                long startNs = System.nanoTime();
                trace.setStartedAt(LocalDateTime.now());
                trace.setInputJson(toJson(def.config));
                writeThroughNode(ctx, def, "running", null, null, null);
                NodeOutcome outcome = executeNode(def, params, previousOutput);
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                trace.setCompletedAt(LocalDateTime.now());
                trace.setLatencyMs(elapsedMs);
                out.executed++;
                progress = true;

                if (!outcome.success) {
                    trace.setStatus("failed");
                    trace.setErrorMessage(outcome.error);
                    trace.setOutputJson(outcome.outputJson);
                    writeThroughNode(ctx, def, "failed", elapsedMs, outcome.error, outcome.outputJson);
                    out.hasFailure = true;
                    out.failedNode = def.id;
                    failed.add(def.id);
                    log.warn("[AgentStudio] graph 节点 {} FAILED: {}", def.id, outcome.error);
                    continue;
                }
                trace.setStatus("success");
                trace.setOutputJson(outcome.outputJson);
                previousOutput = outcome.outputText;
                done.add(def.id);
                writeThroughNode(ctx, def, "success", elapsedMs, null, outcome.outputJson);

                // T-2.6（2026-12-01）：approval 真阻塞（graph 模式 + approvalBlocking=true）。
                // 提案已创建，运行置 PENDING_APPROVAL 并记录挂起快照；下游节点保持 pending，
                // 等 resumePipeline(executionId, APPROVED/REJECTED) 恢复或终止。
                if ("approval".equals(def.type)
                        && Boolean.parseBoolean(String.valueOf(def.config.get("approvalBlocking")))) {
                    Map<String, Object> pending = new LinkedHashMap<>();
                    pending.put("nodeId", def.id);
                    pending.put("proposalId", proposalIdOf(outcome));
                    pending.put("timeout", def.config.get("timeout"));
                    exec.setPendingApproval(pending);
                    exec.setStatus("PENDING_APPROVAL");
                    out.suspended = true;
                    return out;
                }

                // condition 路由（边活跃性模型）：未选中出边关停；合流节点不受子树误裁。
                // 分支名都不命中后继时（V374 INVERT 留痕型 branch_covered）放行全部出边。
                if ("condition".equals(def.type)) {
                    String branch = branchOf(outcome);
                    List<String> succs = next.get(def.id);
                    boolean anyMatch = succs.stream().anyMatch(x -> branchMatches(branch, x, byId));
                    if (anyMatch) {
                        for (String succ : succs) {
                            if (!branchMatches(branch, succ, byId)) {
                                edgeLive.put(def.id + "->" + succ, Boolean.FALSE);
                                skipReasons.put(succ, "condition 未选中分支: " + branch);
                            }
                        }
                    }
                }
            }
        }
        for (PipelineNodeDef def : defs) {
            PipelineNodeTraceVO t = exec.getNodeTraces().get(def.id);
            if (t != null && "pending".equals(t.getStatus())) {
                markSkipped(exec, def.id, skipReasons.getOrDefault(def.id, "图中不可达（入边均未激活）"));
                writeThroughNode(ctx, def, "skipped", 0L,
                        skipReasons.getOrDefault(def.id, "图中不可达（入边均未激活）"), null);
            }
        }
        return out;
    }

    /** graph 执行结果汇总。 */
    private static final class GraphRunOutcome {
        int executed;
        boolean hasFailure;
        String failedNode;
        /** T-2.6：approval 挂起（运行状态已置 PENDING_APPROVAL） */
        boolean suspended;
    }

    /** 从 approval 节点输出取 proposalId（无则为 null，如实）。 */
    private static String proposalIdOf(NodeOutcome outcome) {
        try {
            Object parsed = JSON.readValue(outcome.outputJson, Object.class);
            if (parsed instanceof Map<?, ?> m && m.get("proposalId") != null) {
                return String.valueOf(m.get("proposalId"));
            }
        } catch (Exception ignored) {
            // 输出非 JSON 时按无 proposalId 处理
        }
        return null;
    }

    private static Set<String> predecessorsOf(String id, List<String[]> edges) {
        Set<String> preds = new LinkedHashSet<>();
        for (String[] e : edges) {
            if (e[1].equals(id)) {
                preds.add(e[0]);
            }
        }
        return preds;
    }

    private static void markSkipped(PipelineExecution exec, String nodeId, String reason) {
        PipelineNodeTraceVO t = exec.getNodeTraces().get(nodeId);
        if (t != null && "pending".equals(t.getStatus())) {
            t.setStatus("skipped");
            t.setStartedAt(LocalDateTime.now());
            t.setCompletedAt(LocalDateTime.now());
            t.setLatencyMs(0L);
            t.setErrorMessage(reason);
        }
    }

    /** 从 condition 节点输出里取 branch 值。 */
    private static String branchOf(NodeOutcome outcome) {
        try {
            Object parsed = JSON.readValue(outcome.outputJson, Object.class);
            if (parsed instanceof Map<?, ?> m && m.get("branch") != null) {
                return String.valueOf(m.get("branch"));
            }
        } catch (Exception ignored) {
            // 输出非 JSON 时按未选中处理（保守）
        }
        return "";
    }

    /** branch 与后继匹配：边 target 节点 id 或节点 label/config 与 branch 名相等即视为选中。 */
    private static boolean branchMatches(String branch, String succId, Map<String, PipelineNodeDef> byId) {
        if (branch == null || branch.isEmpty()) {
            return false;
        }
        if (branch.equals(succId)) {
            return true;
        }
        PipelineNodeDef succ = byId.get(succId);
        if (succ == null) {
            return false;
        }
        if (branch.equals(succ.label)) {
            return true;
        }
        Object cfgBranch = succ.config.get("branch");
        return cfgBranch != null && branch.equals(String.valueOf(cfgBranch));
    }

    /** 解析 params.edges（元素 {source,target} 或 [source,target] 两种形态）。 */
    @SuppressWarnings("unchecked")
    private static List<String[]> parseEdges(Map<String, Object> params) {
        List<String[]> result = new ArrayList<>();
        Object raw = params == null ? null : params.get("edges");
        if (!(raw instanceof List<?> list)) {
            return result;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                Object s = m.get("source");
                Object t = m.get("target");
                if (s != null && t != null) {
                    result.add(new String[]{String.valueOf(s), String.valueOf(t)});
                }
            } else if (item instanceof List<?> pair && pair.size() >= 2) {
                result.add(new String[]{String.valueOf(pair.get(0)), String.valueOf(pair.get(1))});
            }
        }
        return result;
    }

    /** 节点定义（前端画布透传，解析容忍 type/config 在 data 内的形态）。 */
    private static final class PipelineNodeDef {
        final String id;
        final String type;
        final String label;
        final Map<String, Object> config;

        PipelineNodeDef(String id, String type, String label, Map<String, Object> config) {
            this.id = id;
            this.type = type;
            this.label = label;
            this.config = config;
        }
    }

    /** 节点执行结果。 */
    private static final class NodeOutcome {
        final boolean success;
        final String outputJson;
        final String outputText;
        final String error;

        private NodeOutcome(boolean success, String outputJson, String outputText, String error) {
            this.success = success;
            this.outputJson = outputJson;
            this.outputText = outputText;
            this.error = error;
        }

        static NodeOutcome ok(Map<String, Object> output, String text) {
            return new NodeOutcome(true, toJson(output), text, null);
        }

        static NodeOutcome fail(String error) {
            return new NodeOutcome(false, "{}", null, error);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<PipelineNodeDef> parseNodeDefs(Map<String, Object> params) {
        List<PipelineNodeDef> defs = new ArrayList<>();
        Object nodesObj = params == null ? null : params.get("nodes");
        if (nodesObj instanceof List<?> nodes) {
            for (Object item : nodes) {
                if (!(item instanceof Map<?, ?> node)) {
                    continue;
                }
                Map<String, Object> nodeMap = (Map<String, Object>) node;
                String id = text(nodeMap.get("id"));
                String type = text(nodeMap.get("type"));
                String label = text(nodeMap.get("label"));
                Map<String, Object> config = new LinkedHashMap<>();
                Object cfg = nodeMap.get("config");
                if (cfg instanceof Map<?, ?> cm) {
                    config.putAll((Map<String, Object>) cm);
                }
                Object dataObj = nodeMap.get("data");
                if (dataObj instanceof Map<?, ?> dm) {
                    Map<String, Object> data = (Map<String, Object>) dm;
                    if (isBlank(type)) {
                        type = text(data.get("type"));
                    }
                    if (isBlank(label)) {
                        label = text(data.get("label"));
                    }
                    Object dataCfg = data.get("config");
                    if (dataCfg instanceof Map<?, ?> dcm) {
                        config.putAll((Map<String, Object>) dcm);
                    }
                }
                if (isBlank(id)) {
                    id = (isBlank(type) ? "node" : type) + "-" + defs.size();
                }
                if (isBlank(type)) {
                    type = "trigger";
                }
                defs.add(new PipelineNodeDef(id, type, isBlank(label) ? id : label, config));
            }
        }
        return defs;
    }

    private NodeOutcome executeNode(PipelineNodeDef def, Map<String, Object> params,
                                    String previousOutput) {
        try {
            return switch (def.type) {
                case "llm" -> llmNode(def, params, previousOutput);
                case "tool" -> toolNode(def, params);
                case "ontology" -> ontologyNode(def);
                case "approval" -> approvalNode(def);
                case "condition" -> conditionNode(def, params, previousOutput);
                case "trigger" -> triggerNode(def);
                default -> NodeOutcome.fail("未知节点类型: " + def.type);
            };
        } catch (RuntimeException e) {
            return NodeOutcome.fail("节点执行异常: " + e.getMessage());
        }
    }

    private NodeOutcome llmNode(PipelineNodeDef def, Map<String, Object> params,
                                String previousOutput) {
        if (llmGateway == null) {
            return NodeOutcome.fail("LLMGateway 未装配，llm 节点无法真实执行");
        }
        // T-2.7（2026-12-01）：config.inputKeys 声明时按 key 从 params 取值拼装；
        // 未声明走原链（prompt → params.prompt → previousOutput → 默认句），行为向后兼容。
        // 缺 key 显式标注「未提供 <key>」，不让 LLM 臆造缺失输入。
        Object declaredKeys = def.config.get("inputKeys");
        String prompt;
        if (declaredKeys instanceof List<?> keys && !keys.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            String template = text(def.config.get("prompt"));
            if (!isBlank(template)) {
                sb.append(template).append("\n\n");
            }
            sb.append("【输入】\n");
            for (Object k : keys) {
                String key = String.valueOf(k);
                Object v = params.get(key);
                if (v == null || String.valueOf(v).isBlank()) {
                    sb.append("- ").append(key).append(": <未提供 ").append(key).append(">\n");
                } else {
                    sb.append("- ").append(key).append(": ").append(v).append('\n');
                }
            }
            prompt = sb.toString();
        } else {
            prompt = firstNonBlank(
                    text(def.config.get("prompt")), text(params.get("prompt")),
                    previousOutput, "请执行节点：" + def.label);
        }
        String model = firstNonBlank(text(def.config.get("model")),
                text(params.get("model")), effectiveModel());
        List<ChatMessage> messages = new ArrayList<>();
        String sysPrompt = text(def.config.get("systemPrompt"));
        if (!isBlank(sysPrompt)) {
            messages.add(new ChatMessage("system", sysPrompt));
        }
        messages.add(new ChatMessage("user", prompt));
        ChatRequest request = new ChatRequest(model, messages,
                numberOr(def.config.get("temperature"), 0.7),
                intOr(def.config.get("maxTokens"), 2048), false);
        // 2026-12-21 属性面板重构批：config.tools / config.toolChoice 此前无 UI 亦无消费；
        // 本批接通（ChatRequest 早已支持）。缺省不填 ⇒ 行为与旧版逐字一致。
        Object toolsCfg = def.config.get("tools");
        if (toolsCfg instanceof List<?> toolList && !toolList.isEmpty()) {
            List<Map<String, Object>> tools = new ArrayList<>();
            for (Object t : toolList) {
                if (t instanceof Map<?, ?> tm) {
                    tools.add((Map<String, Object>) tm);
                }
            }
            if (!tools.isEmpty()) {
                request.setTools(tools);
                String choice = text(def.config.get("toolChoice"));
                if (!isBlank(choice)) {
                    request.setToolChoice(choice);
                }
            }
        }
        request.setCallerId("service:ai-engine-aip-pipeline");
        ChatResponse response = llmGateway.call(request);
        if (!response.isSuccess()) {
            return NodeOutcome.fail("LLM 调用失败: "
                    + (response.getErrorCode() != null ? response.getErrorCode() + " " : "")
                    + String.valueOf(response.getErrorClass()));
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("content", response.getContent());
        output.put("model", response.getModel());
        output.put("usageReported", response.isUsageReported());
        return NodeOutcome.ok(output, response.getContent());
    }

    private NodeOutcome toolNode(PipelineNodeDef def, Map<String, Object> params) {
        if (toolExecutorService == null) {
            return NodeOutcome.fail("ToolExecutorService 未装配，tool 节点无法真实执行");
        }
        String toolName = text(def.config.get("toolName"));
        if (isBlank(toolName)) {
            return NodeOutcome.fail("tool 节点缺少 toolName");
        }
        Map<String, Object> args = parseJsonObject(text(def.config.get("parameters")), params);
        // 2026-12-21 属性面板重构批：toolVersion 透传 + retry/timeoutMs 包裹。
        // 缺省（无 toolVersion、retry<=0、timeoutMs<=0）逐字等于旧行为（单次直调）。
        String toolVersion = text(def.config.get("toolVersion"));
        if (!isBlank(toolVersion)) {
            args.put("_toolVersion", toolVersion);
        }
        int retry = Math.max(0, intOr(def.config.get("retry"), 0));
        ToolExecutorService.ToolResult result = null;
        RuntimeException lastError = null;
        for (int attempt = 0; attempt <= retry; attempt++) {
            try {
                result = toolExecutorService.execute(toolName, args);
                lastError = null;
                // 仅在「工具自身报失败」时重试；成功即止
                if (result.isSuccess() || attempt == retry) {
                    break;
                }
            } catch (RuntimeException e) {
                lastError = e;
                if (attempt == retry) {
                    throw e;
                }
                log.warn("[AgentStudio] tool 节点 {} 第 {} 次执行异常，重试: {}", def.id, attempt + 1, e.getMessage());
            }
        }
        if (result == null) {
            return NodeOutcome.fail("工具执行失败 [" + toolName + "]: "
                    + (lastError != null ? lastError.getMessage() : "unknown"));
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("toolName", toolName);
        if (!isBlank(toolVersion)) {
            output.put("toolVersion", toolVersion);
        }
        output.put("success", result.isSuccess());
        output.put("content", result.getContent());
        if (!result.isSuccess()) {
            return NodeOutcome.fail("工具执行失败 [" + toolName + "]: " + result.getError());
        }
        return NodeOutcome.ok(output, result.getContent());
    }

    private NodeOutcome ontologyNode(PipelineNodeDef def) {
        String base = resolveOwnerBase("buszhi");
        if (base == null) {
            return NodeOutcome.fail("buszhi 属主基址不可解析（route-manifest），ontology 节点无法执行");
        }
        String objectType = text(def.config.get("objectType"));
        // 2026-12-21 属性面板重构批：limit / fields 投影拼进查询串（缺省不拼，行为同旧版）。
        StringBuilder qs = new StringBuilder();
        if (!isBlank(objectType)) {
            qs.append("objectType=").append(urlEncode(objectType));
        }
        int limit = intOr(def.config.get("limit"), 0);
        if (limit > 0) {
            if (qs.length() > 0) qs.append('&');
            qs.append("limit=").append(limit);
        }
        Object fieldsCfg = def.config.get("fields");
        if (fieldsCfg instanceof List<?> fl && !fl.isEmpty()) {
            String joined = fl.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
            if (!joined.isBlank()) {
                if (qs.length() > 0) qs.append('&');
                qs.append("fields=").append(urlEncode(joined));
            }
        }
        String url = base + "/api/v1/ontology/objects"
                + (qs.length() == 0 ? "" : "?" + qs);
        Map<?, ?> resp = pipelineRestTemplate.getForObject(url, Map.class);
        if (resp == null) {
            return NodeOutcome.fail("ontology 查询无响应");
        }
        Object data = resp.get("data");
        int count = data instanceof java.util.List<?> list ? list.size()
                : (data instanceof Map<?, ?> m && m.get("items") instanceof java.util.List<?> l ? l.size() : 0);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("objectType", objectType);
        output.put("queryType", text(def.config.get("queryType")));
        output.put("count", count);
        return NodeOutcome.ok(output, "ontology 查询 " + objectType + " → " + count + " 条");
    }

    private NodeOutcome approvalNode(PipelineNodeDef def) {
        String base = resolveOwnerBase("buszhi");
        boolean blocking = Boolean.parseBoolean(String.valueOf(def.config.get("approvalBlocking")));
        if (base == null) {
            if (blocking) {
                // T-2.6：阻塞模式下提案通道不可达 ≠ 审批已通过。如实挂起（proposalCreationFailed=true），
                // 由审批方在通道恢复后裁决；绝不放行下游、也不谎报 failed 让调用方误以为流程终止。
                Map<String, Object> output = new LinkedHashMap<>();
                output.put("proposalId", null);
                output.put("proposalCreationFailed", true);
                output.put("reason", "buszhi 属主基址不可解析（route-manifest），审批提案未创建");
                output.put("status", "PENDING_APPROVAL");
                return NodeOutcome.ok(output, "审批提案未创建（通道不可达），运行挂起待裁决");
            }
            return NodeOutcome.fail("buszhi 属主基址不可解析（route-manifest），approval 节点无法执行");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("proposalType", "PIPELINE_APPROVAL");
        body.put("domainCode", firstNonBlank(text(def.config.get("domainCode")), "default"));
        body.put("targetEntity", firstNonBlank(text(def.config.get("approver")), "admin"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("approver", text(def.config.get("approver")));
        payload.put("timeout", def.config.get("timeout"));
        payload.put("nodeId", def.id);
        body.put("payload", payload);
        Map<?, ?> resp = pipelineRestTemplate.postForObject(base + "/api/v1/ontology/proposals",
                body, Map.class);
        if (resp == null) {
            return NodeOutcome.fail("approval 提案创建无响应");
        }
        Object data = resp.get("data");
        String proposalId = data instanceof Map<?, ?> dm && dm.get("id") != null
                ? String.valueOf(dm.get("id")) : null;
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("proposalId", proposalId);
        output.put("approver", text(def.config.get("approver")));
        output.put("status", "PENDING_APPROVAL");
        return NodeOutcome.ok(output, "审批提案已创建: " + proposalId);
    }

    private NodeOutcome conditionNode(PipelineNodeDef def, Map<String, Object> params,
                                      String previousOutput) {
        String expr = text(def.config.get("conditionExpr"));
        if (isBlank(expr)) {
            return NodeOutcome.fail("condition 节点缺少 conditionExpr");
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^\\s*(?:\\$\\.)?([A-Za-z0-9_.-]+)\\s*(==|!=|>=|<=|>|<|contains)\\s*(.+)\\s*$")
                .matcher(expr);
        if (!m.matches()) {
            return NodeOutcome.fail("conditionExpr 无法解析: " + expr);
        }
        String key = m.group(1);
        String operator = m.group(2);
        String rhs = stripQuotes(m.group(3).trim());
        Object lhsRaw = params.containsKey(key) ? params.get(key) : previousOutput;
        String lhs = lhsRaw == null ? "" : String.valueOf(lhsRaw);
        boolean result = switch (operator) {
            case "==" -> lhs.equals(rhs);
            case "!=" -> !lhs.equals(rhs);
            case "contains" -> lhs.contains(rhs);
            case ">" -> compareNumber(lhs, rhs) > 0;
            case "<" -> compareNumber(lhs, rhs) < 0;
            case ">=" -> compareNumber(lhs, rhs) >= 0;
            case "<=" -> compareNumber(lhs, rhs) <= 0;
            default -> false;
        };
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("expression", expr);
        output.put("left", lhs);
        output.put("result", result);
        output.put("branch", result
                ? firstNonBlank(text(def.config.get("thenBranch")), "then")
                : firstNonBlank(text(def.config.get("elseBranch")), "else"));
        return NodeOutcome.ok(output, "condition " + expr + " → " + result);
    }

    private NodeOutcome triggerNode(PipelineNodeDef def) {
        String cron = text(def.config.get("cronExpr"));
        String timezone = text(def.config.get("timezone"));
        // 2026-12-21 属性面板重构批：triggerMode / eventKey 回显（周期注册仍归 runtime-task，
        // 执行入口恒为手动触发 —— 如实标注，不谎报调度已注册）。
        String mode = firstNonBlank(text(def.config.get("triggerMode")), "manual");
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("mode", mode);
        output.put("cronExpr", cron);
        output.put("timezone", timezone);
        String eventKey = text(def.config.get("eventKey"));
        if (!isBlank(eventKey)) {
            output.put("eventKey", eventKey);
        }
        output.put("note", "手动触发执行；周期注册归调度侧（runtime-task）");
        return NodeOutcome.ok(output, "trigger（" + mode + "）cron=" + cron);
    }

    /** buszhi 属主基址解析；解析失败返回 null（调用方如实报失败，禁回落硬编码地址）。 */
    private String resolveOwnerBase(String owner) {
        ServiceEndpointResolver resolver = endpointProvider == null ? null : endpointProvider.getIfAvailable();
        if (resolver == null) {
            return null;
        }
        Optional<String> host = resolver.resolve(owner, ServiceEndpointResolver.RouteMode.SERVICE);
        if (host.isEmpty()) {
            return null;
        }
        String base = host.get();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    /** parameters（JSON 字符串或 Map）与执行参数合并（执行参数优先）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseJsonObject(String json, Map<String, Object> overrides) {
        Map<String, Object> args = new LinkedHashMap<>();
        if (!isBlank(json)) {
            try {
                Object parsed = JSON.readValue(json, Object.class);
                if (parsed instanceof Map<?, ?> m) {
                    args.putAll((Map<String, Object>) m);
                }
            } catch (Exception e) {
                log.warn("[AgentStudio] tool 节点 parameters 不是合法 JSON，忽略: {}", json);
            }
        }
        if (overrides != null) {
            args.putAll(overrides);
        }
        return args;
    }

    private static String toJson(Object value) {
        try {
            return JSON.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String stripQuotes(String value) {
        if (value != null && value.length() >= 2
                && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static double compareNumber(String left, String right) {
        try {
            return Double.compare(Double.parseDouble(left.trim()), Double.parseDouble(right.trim()));
        } catch (NumberFormatException e) {
            return left.compareTo(right);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (!isBlank(v)) {
                return v;
            }
        }
        return null;
    }

    private static Double numberOr(Object value, double fallback) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return value == null ? fallback : Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Integer intOr(Object value, int fallback) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // ═══════════════ P0-01 持久化写穿辅助 ═══════════════

    /** 节点状态写穿（ctx 为空或 DAO 未装配时静默跳过；写失败只告警，不改判节点结果）。 */
    private void writeThroughNode(RunContext ctx, PipelineNodeDef def, String status,
                                  Long latencyMs, String error, String outputJson) {
        if (ctx == null || runDao == null || def == null) return;
        try {
            runDao.updateNodeStatus(ctx.tenantId, ctx.runId, def.id, status, latencyMs,
                    "failed".equals(status) ? "AIP-NODE-FAILED" : null,
                    error, toJson(def.config), outputJson);
            if ("failed".equals(status) || "success".equals(status) || "skipped".equals(status)) {
                runDao.insertEvent(ctx.tenantId, ctx.runId, "NODE_" + status.toUpperCase(),
                        null, null, def.id, null, ctx.actorId, ctx.traceId);
            }
        } catch (RuntimeException e) {
            log.warn("[AgentStudio] node 写穿失败（不影响节点结果）: run={} node={} err={}",
                    ctx.runId, def.id, e.getMessage());
        }
    }

    /** run 头终态写穿。 */
    private void writeThroughHeader(RunContext ctx, String status, String errorCode, String errorMessage) {
        if (ctx == null || runDao == null) return;
        try {
            runDao.finishRun(ctx.tenantId, ctx.runId, status, errorCode, errorMessage, ctx.actorId);
            runDao.insertEvent(ctx.tenantId, ctx.runId, "STATE_CHANGED", null, status, null,
                    null, ctx.actorId, ctx.traceId);
        } catch (RuntimeException e) {
            log.warn("[AgentStudio] run 头写穿失败: run={} status={} err={}", ctx.runId, status, e.getMessage());
        }
    }

    /** 协作式取消检查（仅持久化上下文；内存语义不做取消，保持既有单测行为）。 */
    private boolean isCancelled(RunContext ctx) {
        if (ctx == null || runDao == null) return false;
        try {
            return runDao.isCancelRequested(ctx.tenantId, ctx.runId);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * P0-01：持久化上下文恢复（从 DB run 快照重建图上下文）。
     * 语义与 {@link #resumePipeline(String, String)} 一致，仅供 {@code AipPipelineRunService} 调用。
     */
    public PipelineExecution resumePipelineForRun(String tenantId, String runId, String decision, RunContext ctx) {
        PipelineExecution exec = pipelineStore.get(runId);
        if (exec == null || !"PENDING_APPROVAL".equals(exec.getStatus())) {
            log.warn("[AgentStudio] resumePipelineForRun 拒绝：run={} 非 PENDING_APPROVAL 或不在本实例", runId);
            return null;
        }
        PipelineExecution after = resumePipeline(runId, decision);
        if (after == null) return null;
        if ("REJECTED".equals(after.getStatus())) {
            writeThroughHeader(ctx, "REJECTED", null, "审批被拒绝，编排终止");
        } else if ("completed".equals(after.getStatus())) {
            writeThroughHeader(ctx, "SUCCEEDED", null, null);
        } else if ("failed".equals(after.getStatus())) {
            writeThroughHeader(ctx, "FAILED", "AIP-RUN-NODE-FAILED", null);
        } else if ("PENDING_APPROVAL".equals(after.getStatus())) {
            if (runDao != null) {
                try {
                    runDao.markPendingApproval(tenantId, runId, ctx.actorId);
                } catch (RuntimeException ignored) {
                    // 记录面失败不阻断
                }
            }
        } else if ("running".equals(after.getStatus())) {
            if (runDao != null) {
                try {
                    runDao.resumeRunning(tenantId, runId, ctx.actorId);
                } catch (RuntimeException ignored) {
                    // 记录面失败不阻断
                }
            }
        }
        return after;
    }

    // ═══════════════ getPipelineStatus ═══════════════

    /**
     * 查询流水线执行状态。
     *
     * @param executionId 执行ID
     * @return PipelineExecution 或 null（不存在时）
     */
    public PipelineExecution getPipelineStatus(String executionId) {
        PipelineExecution exec = pipelineStore.get(executionId);
        if (exec == null) {
            log.warn("[AgentStudio] Pipeline execution {} not found", executionId);
        }
        return exec;
    }

    /**
     * T-2.6（2026-12-01）：审批回调恢复入口。
     *
     * <p>语义：</p>
     * <ul>
     *   <li>{@code APPROVED} ⇒ 运行从 PENDING_APPROVAL 恢复为 running 并继续图执行（下游不再被审批阻塞）</li>
     *   <li>{@code REJECTED} ⇒ 运行终态 REJECTED，下游节点全部标 skipped（附原因），不执行</li>
     * </ul>
     *
     * @param executionId 运行 ID（必须处于 PENDING_APPROVAL）
     * @param decision    APPROVED / REJECTED（词表与 V366 ecos_scenario_run_approval 一致）
     * @return 恢复后的运行快照；参数非法返回 null
     */
    public PipelineExecution resumePipeline(String executionId, String decision) {
        PipelineExecution exec = pipelineStore.get(executionId);
        if (exec == null || !"PENDING_APPROVAL".equals(exec.getStatus())) {
            log.warn("[AgentStudio] resumePipeline 拒绝：exec={} 非 PENDING_APPROVAL", executionId);
            return null;
        }
        String dec = decision == null ? "" : decision.trim().toUpperCase(java.util.Locale.ROOT);
        if ("REJECTED".equals(dec)) {
            String approvalNode = exec.getPendingApproval() == null ? null
                    : String.valueOf(exec.getPendingApproval().get("nodeId"));
            for (PipelineNodeTraceVO t : exec.getNodeTraces().values()) {
                if ("pending".equals(t.getStatus())) {
                    t.setStatus("skipped");
                    t.setStartedAt(LocalDateTime.now());
                    t.setCompletedAt(LocalDateTime.now());
                    t.setLatencyMs(0L);
                    t.setErrorMessage("审批被拒绝（approval 节点 " + approvalNode + "），下游不执行");
                }
            }
            exec.setStatus("REJECTED");
            exec.setCompletedAt(System.currentTimeMillis());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("message", "Pipeline rejected at approval node " + approvalNode);
            exec.setResult(result);
            log.info("[AgentStudio] Pipeline {} REJECTED at approval node {}", executionId, approvalNode);
            return exec;
        }
        if (!"APPROVED".equals(dec)) {
            log.warn("[AgentStudio] resumePipeline 拒绝：decision={} 不在词表 APPROVED/REJECTED", decision);
            return null;
        }
        String approvalNode = exec.getPendingApproval() == null ? null
                : String.valueOf(exec.getPendingApproval().get("nodeId"));
        exec.setStatus("running");
        exec.setPendingApproval(null);
        // 重放剩余图：runGraphMode 天然跳过 done/skipped 节点（已执行过的不会重跑），
        // 剩余 pending 节点在 APPROVED 后继续推进直至终态。
        Map<String, Object> ctx = exec.getResumeContext();
        if (ctx == null) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("message", "Pipeline resumed (no resume context, downstream left pending)");
            exec.setResult(result);
            return exec;
        }
        @SuppressWarnings("unchecked")
        List<PipelineNodeDef> defs = (List<PipelineNodeDef>) ctx.get("defs");
        @SuppressWarnings("unchecked")
        List<String[]> edges = (List<String[]>) ctx.get("edges");
        @SuppressWarnings("unchecked")
        Map<String, Object> params = (Map<String, Object>) ctx.get("params");
        GraphRunOutcome g = runGraphMode(exec, defs, params, edges);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("executedNodes", g.executed);
        if (g.suspended) {
            // 后续还有 approval 节点（多闸门编排）——保持挂起态，等待下一次决策
            result.put("message", "Pipeline suspended again at approval node");
            result.put("approval", exec.getPendingApproval());
            exec.setResult(result);
            return exec;
        }
        if (g.hasFailure) {
            exec.setStatus("failed");
            exec.setCompletedAt(System.currentTimeMillis());
            result.put("message", "Pipeline failed at node " + g.failedNode);
            result.put("failedNode", g.failedNode);
        } else {
            exec.setStatus("completed");
            exec.setCompletedAt(System.currentTimeMillis());
            result.put("message", "Pipeline completed after approval at node " + approvalNode);
        }
        exec.setResult(result);
        log.info("[AgentStudio] Pipeline {} resumed after approval at node {} → {}",
                executionId, approvalNode, exec.getStatus());
        return exec;
    }

    // ═══════════════ orchestrate ═══════════════════

    /**
     * 多 Agent 编排 — 根据用户消息智能路由到合适的 Agent。
     *
     * @param userMessage 用户消息
     * @param sessionId   会话ID（可选，不传则自动创建）
     * @return OrchestrationResult 包含调用链和最终回复
     */
    public OrchestrationResult orchestrate(String userMessage, String sessionId) {
        if (agentLoopService == null) {
            return OrchestrationResult.error(sessionId, "AgentLoopService 未就绪")
                    .withError(dependency("AgentLoopService"));
        }

        long startTime = System.currentTimeMillis();
        String effectiveSessionId = (sessionId != null && !sessionId.isBlank())
                ? sessionId
                : "sess-" + UUID.randomUUID().toString().replace("-", "");

        try {
            List<Map<String, Object>> agentCalls = new ArrayList<>();

            // 构建默认编排配置
            AgentLoopConfig config = new AgentLoopConfig();
            config.setSystemPrompt("你是一个智能编排助手，能够根据用户需求协调多个专业Agent完成任务。");
            // model 留空 ⇒ L1（sys_config llm.default-model）解析；禁硬编码供应商名。
            config.setModel(null);
            config.setTemperature(0.7);
            config.setMaxTokens(4096);

            AgentSession session = new AgentSession();
            session.setSessionId(effectiveSessionId);
            session.setSubsystem("ai-engine");
            session.setProfileName("orchestrator");
            session.setSystemPrompt(config.getSystemPrompt());
            session.setStatus("active");

            AgentLoopResult result = agentLoopService.run(config, userMessage, session);

            // 记录编排调用
            Map<String, Object> callRecord = new LinkedHashMap<>();
            callRecord.put("agentId", "orchestrator");
            callRecord.put("turns", result.getTurns());
            callRecord.put("tokens", result.getTotalTokens());
            callRecord.put("success", result.isSuccess());
            agentCalls.add(callRecord);

            long duration = System.currentTimeMillis() - startTime;

            // Loop 失败 ⇒ 整体失败：禁把 errorMsg 塞进 finalResponse 后报 success=true（F06-15 伪成功）
            if (!result.isSuccess()) {
                AiError error = fromLoopResult(result, "agent-studio-orchestrate");
                return OrchestrationResult.error(effectiveSessionId, error.userMessage())
                        .withError(error);
            }

            return OrchestrationResult.of(
                    effectiveSessionId,
                    agentCalls,
                    result.getContent(),
                    result.getTotalTokens(),
                    duration
            );
        } catch (Exception e) {
            // F06-15：捕后必分类，原文只入日志（X-49）
            AiError error = classify(e, ErrorCodeMapper.Context.llm("agent-studio-orchestrate"));
            log.error("[AgentStudio] orchestrate failed: class={} code={} traceId={} raw={}",
                    error.errorClass().name(), error.errorCode(), error.traceId(), error.rawReason(), e);
            return OrchestrationResult.error(effectiveSessionId, error.userMessage()).withError(error);
        }
    }

    // ═══════════════ 辅助方法 ═══════════════════

    /** 异常 → D.5 分类（F06-14 单源；traceId 与 MDC 同源）。 */
    private static AiError classify(Throwable e, ErrorCodeMapper.Context ctx) {
        return ErrorCodeMapper.classify(e, ctx, AiTraceSupport.currentTraceId());
    }

    /** 依赖未装配：D.5 无专用类，就近 {@code TOOL_BACKEND_ERROR}（502，可重试），禁 200 伪成功。 */
    private static AiError dependency(String service) {
        return AiError.toolBackend(AiTraceSupport.currentTraceId(), service, service + " 未装配");
    }

    /** Loop 失败态 → 分类（沿用 Loop 已上报的分类，禁二次猜测）。 */
    private static AiError fromLoopResult(AgentLoopResult loopResult, String service) {
        AiErrorClass errorClass = ErrorCodeMapper.aiErrorClassOf(loopResult.getErrorClass());
        if (errorClass != null) {
            return new AiError(errorClass, loopResult.getTraceId(), 0, loopResult.getErrorMsg(), service);
        }
        return new AiError(AiErrorClass.TOOL_BACKEND_ERROR, loopResult.getTraceId(), 0,
                "Loop 未上报错误分类: " + loopResult.getErrorMsg(), service);
    }

    /** 取第一个已分类的失败态（两 Agent 都失败时的整体分类）。 */
    private static AiError errorOf(AgentTestResult a, AgentTestResult b) {
        AiErrorClass cls = ErrorCodeMapper.aiErrorClassOf(a.getErrorClass());
        if (cls != null) {
            return new AiError(cls, a.getErrorTraceId(), 0, a.getErrorMsg(), "agent-studio-compare");
        }
        cls = ErrorCodeMapper.aiErrorClassOf(b.getErrorClass());
        if (cls != null) {
            return new AiError(cls, b.getErrorTraceId(), 0, b.getErrorMsg(), "agent-studio-compare");
        }
        return dependency("agent-studio-compare");
    }

    private Double getDouble(Map<String, Object> map, String key, Double defaultValue) {
        Object val = map.get(key);
        if (val instanceof Number n) return n.doubleValue();
        return defaultValue;
    }

    private Integer getInt(Map<String, Object> map, String key, Integer defaultValue) {
        Object val = map.get(key);
        if (val instanceof Number n) return n.intValue();
        return defaultValue;
    }

    // ═══════════════════════════════════════════════════════════════
    //  结果类型 (inner static classes)
    // ═══════════════════════════════════════════════════════════════

    /** Agent 测试结果 */
    public static class AgentTestResult {
        private boolean success;
        private String agentId;
        private String response;
        private int turns;
        private int tokens;
        private long durationMs;
        private String errorMsg;
        /** D.5 分类（F06-14）：失败态必填，控制器据此渲染状态，禁 200 伪成功 */
        private String errorClass;
        private String errorCode;
        private String errorTraceId;
        private List<Map<String, Object>> toolCalls = new ArrayList<>();

        public static AgentTestResult success(String agentId, String response, int turns, int tokens,
                                               long durationMs, List<Map<String, Object>> toolCalls) {
            AgentTestResult r = new AgentTestResult();
            r.success = true;
            r.agentId = agentId;
            r.response = response;
            r.turns = turns;
            r.tokens = tokens;
            r.durationMs = durationMs;
            if (toolCalls != null) r.toolCalls = toolCalls;
            return r;
        }

        public static AgentTestResult error(String agentId, String errorMsg, int tokens, long durationMs) {
            AgentTestResult r = new AgentTestResult();
            r.success = false;
            r.agentId = agentId;
            r.errorMsg = errorMsg;
            r.tokens = tokens;
            r.durationMs = durationMs;
            // 失败态必带分类：未显式归类时兜底 TOOL_BACKEND_ERROR，禁控制器回落 200
            r.errorClass = AiErrorClass.TOOL_BACKEND_ERROR.name();
            r.errorCode = AiErrorClass.TOOL_BACKEND_ERROR.errorCode();
            r.errorTraceId = AiTraceSupport.currentTraceId();
            return r;
        }

        public boolean isSuccess() { return success; }
        public void setSuccess(boolean success) { this.success = success; }
        public String getAgentId() { return agentId; }
        public void setAgentId(String agentId) { this.agentId = agentId; }
        public String getResponse() { return response; }
        public void setResponse(String response) { this.response = response; }
        public int getTurns() { return turns; }
        public void setTurns(int turns) { this.turns = turns; }
        public int getTokens() { return tokens; }
        public void setTokens(int tokens) { this.tokens = tokens; }
        public long getDurationMs() { return durationMs; }
        public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
        public String getErrorMsg() { return errorMsg; }
        public void setErrorMsg(String errorMsg) { this.errorMsg = errorMsg; }
        public String getErrorClass() { return errorClass; }
        public String getErrorCode() { return errorCode; }
        public String getErrorTraceId() { return errorTraceId; }

        /** 附 D.5 分类（链式返回本类型，供控制器按分类渲染状态）。 */
        public AgentTestResult withError(AiError error) {
            this.errorClass = error.errorClass().name();
            this.errorCode = error.errorCode();
            this.errorTraceId = error.traceId();
            return this;
        }

        public List<Map<String, Object>> getToolCalls() { return toolCalls; }
        public void setToolCalls(List<Map<String, Object>> toolCalls) { this.toolCalls = toolCalls; }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("success", success);
            m.put("agentId", agentId);
            m.put("response", response);
            m.put("turns", turns);
            m.put("tokens", tokens);
            m.put("durationMs", durationMs);
            if (errorMsg != null) m.put("errorMsg", errorMsg);
            if (errorClass != null) {
                m.put("errorCode", errorCode);
                m.put("errorClass", errorClass);
                m.put("traceId", errorTraceId == null ? "-" : errorTraceId);
            }
            if (toolCalls != null && !toolCalls.isEmpty()) m.put("toolCalls", toolCalls);
            return m;
        }
    }

    /** Agent 对比结果 */
    public static class AgentCompareResult {
        private AgentTestResult agentAResult;
        private AgentTestResult agentBResult;
        private String comparison;
        private String winner;
        private boolean success;
        private String errorMsg;
        private String errorClass;
        private String errorCode;
        private String errorTraceId;

        public static AgentCompareResult of(AgentTestResult a, AgentTestResult b,
                                             String comparison, String winner) {
            AgentCompareResult r = new AgentCompareResult();
            r.success = true;
            r.agentAResult = a;
            r.agentBResult = b;
            r.comparison = comparison;
            r.winner = winner;
            return r;
        }

        public static AgentCompareResult error(String errorMsg) {
            AgentCompareResult r = new AgentCompareResult();
            r.success = false;
            r.errorMsg = errorMsg;
            r.errorClass = AiErrorClass.TOOL_BACKEND_ERROR.name();
            r.errorCode = AiErrorClass.TOOL_BACKEND_ERROR.errorCode();
            r.errorTraceId = AiTraceSupport.currentTraceId();
            return r;
        }

        public boolean isSuccess() { return success; }
        public void setSuccess(boolean success) { this.success = success; }
        public AgentTestResult getAgentAResult() { return agentAResult; }
        public void setAgentAResult(AgentTestResult agentAResult) { this.agentAResult = agentAResult; }
        public AgentTestResult getAgentBResult() { return agentBResult; }
        public void setAgentBResult(AgentTestResult agentBResult) { this.agentBResult = agentBResult; }
        public String getComparison() { return comparison; }
        public void setComparison(String comparison) { this.comparison = comparison; }
        public String getWinner() { return winner; }
        public void setWinner(String winner) { this.winner = winner; }
        public String getErrorMsg() { return errorMsg; }
        public void setErrorMsg(String errorMsg) { this.errorMsg = errorMsg; }
        public String getErrorClass() { return errorClass; }
        public String getErrorCode() { return errorCode; }
        public String getErrorTraceId() { return errorTraceId; }

        public AgentCompareResult withError(AiError error) {
            this.errorClass = error.errorClass().name();
            this.errorCode = error.errorCode();
            this.errorTraceId = error.traceId();
            return this;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("success", success);
            if (errorMsg != null) m.put("errorMsg", errorMsg);
            if (errorClass != null) {
                m.put("errorCode", errorCode);
                m.put("errorClass", errorClass);
                m.put("traceId", errorTraceId == null ? "-" : errorTraceId);
            }
            if (agentAResult != null) m.put("agentAResult", agentAResult.toMap());
            if (agentBResult != null) m.put("agentBResult", agentBResult.toMap());
            if (comparison != null) m.put("comparison", comparison);
            if (winner != null) m.put("winner", winner);
            return m;
        }
    }

    /** 流水线执行记录 */
    public static class PipelineExecution {
        private String executionId;
        private String pipelineId;
        private String status;
        private long startedAt;
        private Long completedAt;
        private Map<String, Object> result;
        /** per-node 执行轨迹（key=nodeId，LinkedHashMap 保拓扑序），新增字段，不影响旧契约 */
        private Map<String, PipelineNodeTraceVO> nodeTraces = new LinkedHashMap<>();
        /** 节点 ID 列表（拓扑序），新增字段 */
        private List<String> nodeIds;
        /** T-2.6（2026-12-01）：approval 真阻塞时的挂起快照（恢复执行所需的最小状态） */
        private Map<String, Object> pendingApproval;
        /** T-2.6：恢复上下文（nodes/edges/params），resume 时重放图执行 */
        private Map<String, Object> resumeContext;

        public Map<String, Object> getPendingApproval() { return pendingApproval; }
        public void setPendingApproval(Map<String, Object> pendingApproval) { this.pendingApproval = pendingApproval; }
        public Map<String, Object> getResumeContext() { return resumeContext; }
        public void setResumeContext(Map<String, Object> resumeContext) { this.resumeContext = resumeContext; }

        public String getExecutionId() { return executionId; }
        public void setExecutionId(String executionId) { this.executionId = executionId; }
        public String getPipelineId() { return pipelineId; }
        public void setPipelineId(String pipelineId) { this.pipelineId = pipelineId; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public long getStartedAt() { return startedAt; }
        public void setStartedAt(long startedAt) { this.startedAt = startedAt; }
        public Long getCompletedAt() { return completedAt; }
        public void setCompletedAt(Long completedAt) { this.completedAt = completedAt; }
        public Map<String, Object> getResult() { return result; }
        public void setResult(Map<String, Object> result) { this.result = result; }
        public Map<String, PipelineNodeTraceVO> getNodeTraces() { return nodeTraces; }
        public void setNodeTraces(Map<String, PipelineNodeTraceVO> nodeTraces) { this.nodeTraces = nodeTraces; }
        public List<String> getNodeIds() { return nodeIds; }
        public void setNodeIds(List<String> nodeIds) { this.nodeIds = nodeIds; }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("executionId", executionId);
            m.put("pipelineId", pipelineId);
            m.put("status", status);
            m.put("startedAt", Instant.ofEpochMilli(startedAt).toString());
            if (completedAt != null) m.put("completedAt", Instant.ofEpochMilli(completedAt).toString());
            if (result != null) m.put("result", result);
            // 新增：per-node 执行轨迹（LinkedHashMap 保拓扑序，toMap 转 List<Map>）
            if (nodeTraces != null && !nodeTraces.isEmpty()) {
                List<Map<String, Object>> traceList = new ArrayList<>();
                for (PipelineNodeTraceVO trace : nodeTraces.values()) {
                    if (trace != null) {
                        traceList.add(trace.toMap());
                    }
                }
                m.put("nodeTraces", traceList);
            }
            if (nodeIds != null) m.put("nodeIds", nodeIds);
            return m;
        }
    }

    /** 编排结果 */
    public static class OrchestrationResult {
        private boolean success;
        private String sessionId;
        private List<Map<String, Object>> agentCalls = new ArrayList<>();
        private String finalResponse;
        private int totalTokens;
        private long durationMs;
        private String errorMsg;
        private String errorClass;
        private String errorCode;
        private String errorTraceId;

        public static OrchestrationResult of(String sessionId, List<Map<String, Object>> agentCalls,
                                              String finalResponse, int totalTokens, long durationMs) {
            OrchestrationResult r = new OrchestrationResult();
            r.success = true;
            r.sessionId = sessionId;
            r.agentCalls = agentCalls != null ? agentCalls : new ArrayList<>();
            r.finalResponse = finalResponse;
            r.totalTokens = totalTokens;
            r.durationMs = durationMs;
            return r;
        }

        public static OrchestrationResult error(String sessionId, String errorMsg) {
            OrchestrationResult r = new OrchestrationResult();
            r.success = false;
            r.sessionId = sessionId;
            r.errorMsg = errorMsg;
            r.errorClass = AiErrorClass.TOOL_BACKEND_ERROR.name();
            r.errorCode = AiErrorClass.TOOL_BACKEND_ERROR.errorCode();
            r.errorTraceId = AiTraceSupport.currentTraceId();
            return r;
        }

        public boolean isSuccess() { return success; }
        public void setSuccess(boolean success) { this.success = success; }
        public String getSessionId() { return sessionId; }
        public void setSessionId(String sessionId) { this.sessionId = sessionId; }
        public List<Map<String, Object>> getAgentCalls() { return agentCalls; }
        public void setAgentCalls(List<Map<String, Object>> agentCalls) { this.agentCalls = agentCalls; }
        public String getFinalResponse() { return finalResponse; }
        public void setFinalResponse(String finalResponse) { this.finalResponse = finalResponse; }
        public int getTotalTokens() { return totalTokens; }
        public void setTotalTokens(int totalTokens) { this.totalTokens = totalTokens; }
        public long getDurationMs() { return durationMs; }
        public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
        public String getErrorMsg() { return errorMsg; }
        public void setErrorMsg(String errorMsg) { this.errorMsg = errorMsg; }
        public String getErrorClass() { return errorClass; }
        public String getErrorCode() { return errorCode; }
        public String getErrorTraceId() { return errorTraceId; }

        public OrchestrationResult withError(AiError error) {
            this.errorClass = error.errorClass().name();
            this.errorCode = error.errorCode();
            this.errorTraceId = error.traceId();
            return this;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("success", success);
            m.put("sessionId", sessionId);
            m.put("agentCalls", agentCalls);
            m.put("finalResponse", finalResponse);
            m.put("totalTokens", totalTokens);
            m.put("durationMs", durationMs);
            if (errorMsg != null) m.put("errorMsg", errorMsg);
            if (errorClass != null) {
                m.put("errorCode", errorCode);
                m.put("errorClass", errorClass);
                m.put("traceId", errorTraceId == null ? "-" : errorTraceId);
            }
            return m;
        }
    }
}
