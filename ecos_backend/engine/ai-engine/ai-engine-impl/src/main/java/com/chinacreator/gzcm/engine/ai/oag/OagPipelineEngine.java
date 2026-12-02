package com.chinacreator.gzcm.engine.ai.oag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * OAG Pipeline 引擎 — 8步 DAG 编排器。
 *
 * <pre>
 *   1. IntentClassifier   → 意图识别
 *   2. ContextLoader      → 上下文加载
 *   3. QueryRewriter      → 查询改写
 *   4. SecurityChecker    → 安全检查 (RLS/CLS)
 *   5. KnowledgeRetriever → 知识检索
 *   6. ReasoningEngine    → LLM 推理
 *   7. ResponseCompiler   → 响应编译
 *   8. AuditLogger        → 审计日志
 * </pre>
 *
 * <p>设计原则：</p>
 * <ul>
 *   <li>每个节点独立可测试，通过 {@link OagNode} 接口统一</li>
 *   <li>节点间通过 {@link OagPipelineContext} 传递状态</li>
 *   <li>安全检查不通过时提前终止（短路）</li>
 *   <li>支持 SSE 事件回调（每完成一个节点推送事件）</li>
 * </ul>
 */
@Service
public class OagPipelineEngine {

    private static final Logger log = LoggerFactory.getLogger(OagPipelineEngine.class);

    @Autowired
    private IntentClassifierNode intentClassifier;

    @Autowired
    private ContextLoaderNode contextLoader;

    @Autowired
    private QueryRewriterNode queryRewriter;

    @Autowired
    private SecurityCheckerNode securityChecker;

    @Autowired
    private KnowledgeRetrieverNode knowledgeRetriever;

    @Autowired
    private ReasoningEngineNode reasoningEngine;

    @Autowired
    private ResponseCompilerNode responseCompiler;

    @Autowired
    private AuditLoggerNode auditLogger;

    /** T-5.1（2026-12-01）：决策台账写入面（可选装配；缺失时 SKIP 并留痕，不影响管道结果）。 */
    @Autowired(required = false)
    private com.chinacreator.gzcm.engine.ai.service.DecisionLedgerService decisionLedger;

    /**
     * 同步执行完整管道。
     *
     * @param userQuery       用户输入
     * @param requestParams   请求参数 (model, temperature, maxTokens 等)
     * @param userId          用户标识
     * @param tenantId        租户标识
     * @return 管道上下文（含最终结果）
     */
    public OagPipelineContext run(String userQuery, Map<String, Object> requestParams,
                                   String userId, String tenantId) {
        return run(userQuery, requestParams, userId, tenantId, null);
    }

    /**
     * 执行管道（带 SSE 回调）。
     *
     * @param userQuery       用户输入
     * @param requestParams   请求参数
     * @param userId          用户标识
     * @param tenantId        租户标识
     * @param eventCallback   每个节点完成后的回调 (节点名, 摘要)→void，null 表示不推送
     * @return 管道上下文
     */
    public OagPipelineContext run(String userQuery, Map<String, Object> requestParams,
                                   String userId, String tenantId,
                                   Consumer<Map<String, Object>> eventCallback) {
        OagPipelineContext ctx = new OagPipelineContext(userId, tenantId);
        ctx.setUserQuery(userQuery);
        ctx.setRequestParams(requestParams != null ? requestParams : new LinkedHashMap<>());

        log.info("[OAG:{}] 管道启动 query='{}' userId={} tenantId={}",
                ctx.getTraceId(), truncate(userQuery), userId, tenantId);

        try {
            // ── Step 1: 意图分类 ──────────────────────
            if (!executeNode(ctx, intentClassifier, eventCallback)) return ctx;

            // ── Step 2: 上下文加载 ────────────────────
            if (!executeNode(ctx, contextLoader, eventCallback)) return ctx;

            // ── Step 3: 查询改写 ──────────────────────
            if (!executeNode(ctx, queryRewriter, eventCallback)) return ctx;

            // ── Step 4: 安全检查 ──────────────────────
            if (!executeNode(ctx, securityChecker, eventCallback)) return ctx;

            // 安全检查不通过 → 短路，直接跳到审计
            if (!ctx.isSecurityPassed()) {
                log.warn("[OAG:{}] 安全检查不通过，跳过后续节点", ctx.getTraceId());
                ctx.setStatus("BLOCKED");
                ctx.setFinalResponse("您的请求未通过安全检查: " + ctx.getSecurityBlockReason());
                // 仍然执行审计日志
                executeNode(ctx, auditLogger, eventCallback);
                return ctx;
            }

            // ── Step 5: 知识检索 ──────────────────────
            if (!executeNode(ctx, knowledgeRetriever, eventCallback)) return ctx;

            // ── Step 6: LLM 推理 ──────────────────────
            if (!executeNode(ctx, reasoningEngine, eventCallback)) return ctx;

            // ── Step 7: 响应编译 ──────────────────────
            if (!executeNode(ctx, responseCompiler, eventCallback)) return ctx;

            // ── Step 8: 审计日志 ──────────────────────
            if (!executeNode(ctx, auditLogger, eventCallback)) return ctx;

        } catch (Exception e) {
            log.error("[OAG:{}] 管道异常 at node={}", ctx.getTraceId(), ctx.getCurrentNode(), e);
            ctx.setStatus("FAILED");
            ctx.setErrorMessage(e.getMessage());
            ctx.setFinalResponse("管道执行异常: " + e.getMessage());
        }

        log.info("[OAG:{}] 管道完成 status={} elapsed={}ms",
                ctx.getTraceId(), ctx.getStatus(), ctx.getElapsedMs());

        // T-5.1：决策台账落一条（四元组 + 策略求值 + 动作/结果）。台账失败绝不影响管道结果。
        recordDecisionLedger(ctx);

        return ctx;
    }

    /**
     * T-5.1 决策台账：每次管道运行落一行（OPEN 即结案，运行是一次原子决策）。
     *
     * <p>四元组：runId=traceId（运行锚）/ scenarioVersion、pipelineVersion 取自请求参数
     * （缺省如实落 null）/ promptVersion 取自推理节点回写的 metadata。策略求值取
     * {@code securityPassed/securityBlockReason} 与知识片段数；动作取最终响应摘要
     * （只存长度与状态，不存正文，防台账膨胀与敏感面外溢）。</p>
     */
    private void recordDecisionLedger(OagPipelineContext ctx) {
        if (decisionLedger == null) {
            log.debug("[OAG:{}] 决策台账未装配，跳过（不影响运行）", ctx.getTraceId());
            return;
        }
        try {
            Map<String, Object> params = ctx.getRequestParams() != null
                    ? ctx.getRequestParams() : Map.of();
            Map<String, Object> context = new java.util.LinkedHashMap<>();
            context.put("userQuery", ctx.getUserQuery());
            context.put("intent", ctx.getIntent());
            context.put("knowledgeChunks", ctx.getMetadata().get("knowledgeChunks") == null ? 0
                    : ((java.util.List<?>) ctx.getMetadata().get("knowledgeChunks")).size());
            java.util.List<Map<String, Object>> evals = new java.util.ArrayList<>();
            evals.add(Map.of("stage", "security_check",
                    "verdict", ctx.isSecurityPassed() ? "PASS" : "BLOCK",
                    "reason", ctx.getSecurityBlockReason() == null ? "" : ctx.getSecurityBlockReason()));
            Object nodes = ctx.getMetadata().get("nodeTimings");
            if (nodes instanceof Map<?, ?> m) {
                evals.add(Map.of("stage", "node_timings", "detail", String.valueOf(m)));
            }
            java.util.List<Map<String, Object>> actions = new java.util.ArrayList<>();
            String finalResponse = ctx.getFinalResponse();
            actions.add(Map.of("seq", 1,
                    "action", "pipeline_run",
                    "status", ctx.getStatus() == null ? "UNKNOWN" : ctx.getStatus(),
                    "responseChars", finalResponse == null ? 0 : finalResponse.length()));
            String outcome = "COMPLETED".equals(ctx.getStatus()) ? "SUCCESS"
                    : "BLOCKED".equals(ctx.getStatus()) ? "BLOCKED" : "FAILED";
            String id = decisionLedger.open(new com.chinacreator.gzcm.engine.ai.service.DecisionLedgerService.DecisionRecord(
                    null,
                    ctx.getTraceId(),
                    params.get("scenarioId") instanceof String sId ? sId : null,
                    params.get("scenarioVersion") instanceof String sv ? sv : null,
                    params.get("pipelineVersion") instanceof String pv ? pv : null,
                    ctx.getMetadata().get("promptVersion") instanceof String pve ? pve : null,
                    context, evals, actions, outcome, ctx.getTenantId(), ctx.getUserId()));
            if (id != null) {
                log.info("[OAG:{}] 决策台账已落: decisionId={} outcome={} promptVersion={}",
                        ctx.getTraceId(), id, outcome, ctx.getMetadata().get("promptVersion"));
            }
        } catch (Exception e) {
            log.warn("[OAG:{}] 决策台账写入失败（不影响管道结果）: {}", ctx.getTraceId(), e.getMessage());
        }
    }

    /**
     * 执行单个节点，捕获异常并推送事件。
     *
     * @return true 继续执行，false 中断
     */
    private boolean executeNode(OagPipelineContext ctx, OagNode node,
                                 Consumer<Map<String, Object>> eventCallback) {
        try {
            long start = System.currentTimeMillis();
            node.execute(ctx);
            long elapsed = System.currentTimeMillis() - start;

            if (eventCallback != null) {
                Map<String, Object> event = ctx.toSummary();
                event.put("node", node.name());
                event.put("nodeElapsedMs", elapsed);
                eventCallback.accept(event);
            }

            log.debug("[OAG:{}] {} 完成 ({}ms)", ctx.getTraceId(), node.name(), elapsed);
            return true;
        } catch (Exception e) {
            log.error("[OAG:{}] {} 执行失败", ctx.getTraceId(), node.name(), e);
            ctx.setStatus("FAILED");
            ctx.setErrorMessage(node.name() + ": " + e.getMessage());
            return false;
        }
    }

    private String truncate(String s) {
        if (s == null) return "null";
        return s.length() > 100 ? s.substring(0, 100) + "..." : s;
    }
}
