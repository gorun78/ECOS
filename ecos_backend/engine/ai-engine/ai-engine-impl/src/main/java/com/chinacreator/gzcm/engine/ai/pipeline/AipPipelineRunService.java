package com.chinacreator.gzcm.engine.ai.pipeline;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.chinacreator.gzcm.engine.ai.dao.AipPipelineDao;
import com.chinacreator.gzcm.engine.ai.dao.AipPipelineRunDao;
import com.chinacreator.gzcm.engine.ai.dataobject.AipPipelineDO;
import com.chinacreator.gzcm.engine.ai.dataobject.AipPipelineNodeRunDO;
import com.chinacreator.gzcm.engine.ai.dataobject.AipPipelineRunDO;
import com.chinacreator.gzcm.engine.ai.service.AgentStudioService;
import com.chinacreator.gzcm.engine.ai.service.AgentStudioService.PipelineExecution;
import com.chinacreator.gzcm.engine.ai.trace.AiTraceSupport;

/**
 * AIP 编排运行权威服务（P0-01：唯一状态机 + 唯一持久化事实源）。
 *
 * <h3>职责边界</h3>
 * <ul>
 *   <li><b>创建</b>：从已存定义（{@code ecos_aip_pipeline.definition_json}）生成不可变快照，
 *       写 {@code ecos_aip_pipeline_run}（QUEUED）+ 节点占位行（pending）；幂等键命中直接返回既有 Run；</li>
 *   <li><b>执行</b>：委托 {@link AgentStudioService#startPipeline} 的六类节点实现
 *       （节点语义单源），执行器经 {@code RunContext} 写穿三张运行表；</li>
 *   <li><b>查询</b>：run + node_run 从 DB 还原（重启后不丢）；</li>
 *   <li><b>取消</b>：置 CANCEL_REQUESTED，执行器在节点边界协作式停机 → CANCELLED；</li>
 *   <li><b>恢复</b>：PENDING_APPROVAL → resume 后从快照重建上下文续跑；</li>
 *   <li><b>超时</b>：看护延迟任务到点仍非终态 ⇒ TIMED_OUT（执行器下一节点边界停机）。</li>
 * </ul>
 *
 * <p>状态机（DB 列 {@code status}，终态不可逆）：QUEUED → RUNNING → SUCCEEDED | FAILED |
 * TIMED_OUT | CANCELLED；RUNNING ↔ PENDING_APPROVAL；PENDING_APPROVAL → REJECTED。
 * 重试 = 新建 Run。</p>
 */
@Service
public class AipPipelineRunService {

    private static final Logger log = LoggerFactory.getLogger(AipPipelineRunService.class);

    /** 异步跑看护预算（到点未终态 ⇒ TIMED_OUT；执行器节点边界协作停机）。 */
    public static final long DEFAULT_RUN_TIMEOUT_MS = 10 * 60 * 1000L;

    private final AipPipelineDao pipelineDao;
    private final AipPipelineRunDao runDao;
    private final AgentStudioService studioService;
    private final ObjectProvider<AipPipelineRunDao> runDaoProvider;

    public AipPipelineRunService(AipPipelineDao pipelineDao,
                                 ObjectProvider<AipPipelineRunDao> runDaoProvider,
                                 AgentStudioService studioService) {
        this.pipelineDao = pipelineDao;
        this.runDaoProvider = runDaoProvider;
        this.runDao = runDaoProvider.getIfAvailable();
        this.studioService = studioService;
    }

    /** 创建运行（不执行）。返回 run 头。 */
    public AipPipelineRunDO createRun(String tenantId, String actorId, String pipelineId,
                                      Map<String, Object> inputs, String idempotencyKey,
                                      long timeoutMillis) {
        requireDao();
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<AipPipelineRunDO> existing = runDao.findRunByIdempotencyKey(tenantId, pipelineId, idempotencyKey);
            if (existing.isPresent()) {
                log.info("AIP run 幂等命中: pipeline={} key={} run={}", pipelineId, idempotencyKey,
                        existing.get().getId());
                return existing.get();
            }
        }
        AipPipelineDO def = pipelineDao.findById(tenantId, pipelineId).orElseThrow(
                () -> new IllegalArgumentException("AIP-EXEC-404: 编排不存在: " + pipelineId));
        List<Map<String, Object>> nodes = AipPipelineExecutionService.nodeGraphOf(def.getDefinitionJson());
        if (nodes.isEmpty()) {
            throw new IllegalArgumentException("AIP-EXEC-01: 编排 " + pipelineId
                    + " 无节点图（definition_json.steps.graph.nodes 为空），拒绝空跑成功");
        }
        // 拓扑校验前置（环/悬空边在创建期即拒绝，不进入执行）
        List<String> ordered = AipPipelineExecutionService.topoOrder(
                nodes, AipPipelineExecutionService.edgesOf(def.getDefinitionJson()));

        String runId = UUID.randomUUID().toString();
        AipPipelineRunDO run = new AipPipelineRunDO();
        run.setId(runId);
        run.setTenantId(tenantId);
        run.setPipelineId(pipelineId);
        run.setPipelineName(def.getName());
        run.setStatus("QUEUED");
        run.setDefinitionVersion(def.getVersionNo());
        run.setDefinitionHash(sha256(def.getDefinitionJson()));
        run.setDefinitionSnapshot(def.getDefinitionJson());
        run.setInputSnapshot(toJson(inputs == null ? Map.of() : inputs));
        run.setIdempotencyKey(idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey);
        run.setTriggeredBy(actorId);
        run.setTraceId(AiTraceSupport.currentTraceId());
        run.setExecutorMode(AipPipelineExecutionService.executionModeOf(def.getDefinitionJson()));
        run.setCreateBy(actorId);
        run.setUpdateBy(actorId);
        runDao.insertRun(run);

        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> n : nodes) byId.put(String.valueOf(n.get("id")), n);
        int seq = 0;
        for (String nodeId : ordered) {
            Map<String, Object> n = byId.get(nodeId);
            AipPipelineNodeRunDO nodeRun = new AipPipelineNodeRunDO();
            nodeRun.setId(UUID.randomUUID().toString());
            nodeRun.setTenantId(tenantId);
            nodeRun.setRunId(runId);
            nodeRun.setNodeId(nodeId);
            nodeRun.setNodeType(n == null ? null : str(n.get("type")));
            nodeRun.setNodeName(n == null ? nodeId : str(n.get("label")));
            nodeRun.setStatus("pending");
            nodeRun.setSeqNo(seq++);
            nodeRun.setTraceId(run.getTraceId());
            nodeRun.setCreateBy(actorId);
            nodeRun.setUpdateBy(actorId);
            runDao.insertNodeRun(nodeRun);
        }
        runDao.insertEvent(tenantId, runId, "RUN_CREATED", null, "QUEUED", null,
                toJson(Map.of("pipelineId", pipelineId, "definitionHash", run.getDefinitionHash())),
                actorId, run.getTraceId());
        log.info("AIP run created: run={} pipeline={} nodes={} idem={}",
                runId, pipelineId, ordered.size(), idempotencyKey);
        scheduleWatchdog(tenantId, runId, timeoutMillis);
        return run;
    }

    /**
     * 创建并异步启动执行（提交即返回 runId）。
     * 幂等命中且既有 Run 未终态 ⇒ 不重复启动。
     */
    public AipPipelineRunDO startRun(String tenantId, String actorId, String pipelineId,
                                     Map<String, Object> inputs, String idempotencyKey,
                                     long timeoutMillis) {
        AipPipelineRunDO run = createRun(tenantId, actorId, pipelineId, inputs, idempotencyKey, timeoutMillis);
        if (!"QUEUED".equals(run.getStatus())) {
            return run; // 幂等命中已有运行（任何状态都不重复执行副作用）
        }
        launch(tenantId, actorId, run, inputs);
        return runDao.findRun(tenantId, run.getId()).orElse(run);
    }

    /** 同步跑：创建 + 启动 + 等到终态或预算耗尽。返回终态 run 视图。 */
    public Map<String, Object> executeSync(String tenantId, String actorId, String pipelineId,
                                           Map<String, Object> inputs, String idempotencyKey,
                                           long timeoutMillis) {
        AipPipelineRunDO run = startRun(tenantId, actorId, pipelineId, inputs, idempotencyKey, timeoutMillis);
        long budget = timeoutMillis > 0 ? timeoutMillis : AipPipelineExecutionService.DEFAULT_TIMEOUT_MS;
        long deadline = System.currentTimeMillis() + budget;
        while (System.currentTimeMillis() < deadline && !isTerminal(run.getStatus())) {
            try {
                Thread.sleep(100L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            run = runDao.findRun(tenantId, run.getId()).orElse(run);
        }
        Map<String, Object> view = toView(run);
        if (!isTerminal(run.getStatus())) {
            view.put("status", "TIMEOUT");
            view.put("message", "编排执行超时（" + budget + "ms)未到终态，状态未知，不视为成功");
        }
        return view;
    }

    /** 启动执行（内部）。 */
    void launch(String tenantId, String actorId, AipPipelineRunDO run, Map<String, Object> inputs) {
        List<Map<String, Object>> nodes = AipPipelineExecutionService.nodeGraphOf(run.getDefinitionSnapshot());
        List<Map<String, Object>> edges = new java.util.ArrayList<>();
        for (String[] p : AipPipelineExecutionService.edgesOf(run.getDefinitionSnapshot())) {
            Map<String, Object> em = new LinkedHashMap<>();
            em.put("source", p[0]);
            em.put("target", p[1]);
            edges.add(em);
        }
        Map<String, Object> params = new LinkedHashMap<>();
        if (inputs != null) params.putAll(inputs);
        params.put("nodes", nodes);
        params.put("edges", edges);
        params.put("executionMode", run.getExecutorMode() == null ? "linear" : run.getExecutorMode());

        AgentStudioService.RunContext ctx = new AgentStudioService.RunContext(
                tenantId, actorId, run.getId(), run.getTraceId(), run.getInputSnapshot());
        runDao.markRunning(tenantId, run.getId(), actorId);
        runDao.insertEvent(tenantId, run.getId(), "STATE_CHANGED", "QUEUED", "RUNNING", null,
                null, actorId, run.getTraceId());
        studioService.startPipeline(run.getPipelineId(), params, ctx);
    }

    public Optional<Map<String, Object>> getRun(String tenantId, String runId) {
        requireDao();
        return runDao.findRun(tenantId, runId).map(this::toView);
    }

    public List<Map<String, Object>> listRuns(String tenantId, String pipelineId, String status,
                                              int limit, int offset) {
        requireDao();
        return runDao.listRuns(tenantId, pipelineId, status, limit, offset).stream()
                .map(this::toView).toList();
    }

    /** 请求取消：非终态 → CANCEL_REQUESTED；已终态 → 返回 409 语义（null）。 */
    public Map<String, Object> cancel(String tenantId, String actorId, String runId) {
        requireDao();
        AipPipelineRunDO run = runDao.findRun(tenantId, runId).orElse(null);
        if (run == null || isTerminal(run.getStatus())) {
            return null;
        }
        int n = runDao.requestCancel(tenantId, runId, actorId);
        if (n == 0) {
            // 并发下已进入终态
            return runDao.findRun(tenantId, runId).map(this::toView).orElse(null);
        }
        runDao.insertEvent(tenantId, runId, "CANCEL_REQUESTED", run.getStatus(), "CANCEL_REQUESTED",
                null, null, actorId, run.getTraceId());
        return runDao.findRun(tenantId, runId).map(this::toView).orElse(null);
    }

    /** 审批恢复：PENDING_APPROVAL + decision APPROVED/REJECTED → 续跑或终止。 */
    public Map<String, Object> resume(String tenantId, String actorId, String runId, String decision) {
        requireDao();
        AipPipelineRunDO run = runDao.findRun(tenantId, runId).orElse(null);
        if (run == null || !"PENDING_APPROVAL".equals(run.getStatus())) {
            return null;
        }
        runDao.insertEvent(tenantId, runId, "APPROVAL_DECIDED", "PENDING_APPROVAL", decision, null,
                null, actorId, run.getTraceId());
        PipelineExecution after = studioService.resumePipelineForRun(tenantId, runId, decision,
                new AgentStudioService.RunContext(tenantId, actorId, runId, run.getTraceId(),
                        run.getInputSnapshot()));
        if (after == null) {
            return null;
        }
        return runDao.findRun(tenantId, runId).map(this::toView).orElse(null);
    }

    /** 运行视图（run 头 + 节点轨迹，键名与既有前端契约对齐）。 */
    public Map<String, Object> toView(AipPipelineRunDO run) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("runId", run.getId());
        m.put("executionId", run.getId()); // 兼容既有轮询键
        m.put("pipelineId", run.getPipelineId());
        m.put("pipelineName", run.getPipelineName());
        m.put("status", run.getStatus());
        m.put("definitionVersion", run.getDefinitionVersion());
        m.put("definitionHash", run.getDefinitionHash());
        m.put("triggeredBy", run.getTriggeredBy());
        m.put("traceId", run.getTraceId());
        m.put("executorMode", run.getExecutorMode());
        if (run.getErrorCode() != null) m.put("errorCode", run.getErrorCode());
        if (run.getErrorMessage() != null) m.put("errorMessage", run.getErrorMessage());
        if (run.getStartedAt() != null) m.put("startedAt", run.getStartedAt().toInstant(java.time.ZoneOffset.UTC).toString());
        if (run.getFinishedAt() != null) m.put("finishedAt", run.getFinishedAt().toInstant(java.time.ZoneOffset.UTC).toString());
        // P1-13：总耗时如实派生（在途用 now-开始，终态用 finish-开始）；无开始时刻不臆造
        if (run.getStartedAt() != null) {
            java.time.LocalDateTime end = run.getFinishedAt() != null
                    ? run.getFinishedAt() : java.time.LocalDateTime.now();
            long elapsed = java.time.Duration.between(run.getStartedAt(), end).toMillis();
            m.put("elapsedMs", Math.max(elapsed, 0));
        }
        m.put("createdAt", run.getCreateTime() == null ? null
                : run.getCreateTime().toInstant(java.time.ZoneOffset.UTC).toString());
        if (runDao != null) {
            Map<String, Object> traces = new LinkedHashMap<>();
            for (AipPipelineNodeRunDO n : runDao.listNodeRuns(run.getTenantId(), run.getId())) {
                Map<String, Object> t = new LinkedHashMap<>();
                t.put("nodeId", n.getNodeId());
                t.put("nodeName", n.getNodeName());
                t.put("status", n.getStatus());
                if (n.getLatencyMs() != null) t.put("latencyMs", n.getLatencyMs());
                if (n.getErrorMessage() != null) t.put("error", n.getErrorMessage());
                if (n.getOutputJson() != null) t.put("output", n.getOutputJson());
                traces.put(n.getNodeId(), t);
            }
            m.put("nodeTraces", traces);
        }
        if ("PENDING_APPROVAL".equals(run.getStatus())) {
            // 挂起快照以事件为准（追加式），这里给最小可消费信息
            Map<String, Object> approval = new LinkedHashMap<>();
            approval.put("status", "PENDING_APPROVAL");
            // P1-13：审批等待时长如实派生（自挂起时刻起算；以 run.updateTime 为挂起时刻下界）
            if (run.getUpdateTime() != null) {
                approval.put("pendingSince", run.getUpdateTime().toInstant(java.time.ZoneOffset.UTC).toString());
                long waitMs = java.time.Duration.between(
                        run.getUpdateTime(), java.time.LocalDateTime.now()).toMillis();
                approval.put("waitedMs", Math.max(waitMs, 0));
            }
            m.put("approval", approval);
        }
        return m;
    }

    public static boolean isTerminal(String status) {
        return "SUCCEEDED".equals(status) || "FAILED".equals(status)
                || "CANCELLED".equals(status) || "TIMED_OUT".equals(status)
                || "REJECTED".equals(status);
    }

    // ── 内部 ─────────────────────────────────────────────

    private void scheduleWatchdog(String tenantId, String runId, long timeoutMillis) {
        long budget = timeoutMillis > 0 ? timeoutMillis : DEFAULT_RUN_TIMEOUT_MS;
        CompletableFuture.delayedExecutor(budget, TimeUnit.MILLISECONDS).execute(() -> {
            try {
                if (runDao == null) return;
                Optional<AipPipelineRunDO> cur = runDao.findRun(tenantId, runId);
                if (cur.isEmpty() || isTerminal(cur.get().getStatus())) return;
                runDao.finishRun(tenantId, runId, "TIMED_OUT", "AIP-RUN-TIMEOUT",
                        "运行超过 " + budget + "ms 未到终态，看护置 TIMED_OUT", "system");
                runDao.insertEvent(tenantId, runId, "STATE_CHANGED", cur.get().getStatus(), "TIMED_OUT",
                        null, null, "system", cur.get().getTraceId());
                log.warn("AIP run 超时看护触发: run={} 原状态={}", runId, cur.get().getStatus());
            } catch (RuntimeException e) {
                log.warn("AIP run 超时看护执行失败（不影响主链路）: run={} err={}", runId, e.getMessage());
            }
        });
    }

    private void requireDao() {
        if (runDao == null) {
            throw new IllegalStateException("AIP-RUN-501: 运行持久化 DAO 未装配");
        }
    }

    private static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String toJson(Object o) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(o);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    /** 供 AipPipelineExecutionService 判空用。 */
    public boolean hasDao() {
        return runDao != null;
    }

    /** 当前时间戳（ISO），供控制器回执。 */
    public static String nowIso() {
        return Instant.now().toString();
    }
}
