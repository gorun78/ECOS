package com.chinacreator.gzcm.engine.ai.oag;

import com.chinacreator.gzcm.engine.ai.service.KnowledgeContextClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Node 5: 知识检索器 — 从知识库/图谱中检索相关上下文。
 *
 * <p>T-1.2 祛伪（2026-12-01）：删除原硬编码模拟片段（relevance 0.92/0.87/0.75），
 * 改调 kb-engine 真实 RAG 检索（{@link KnowledgeContextClient#retrieveStructured}）。
 * 三态语义：</p>
 * <ul>
 *   <li><b>OK</b>：{@code knowledgeChunks} = 属主真实召回（content/score/source 原样，禁加工）</li>
 *   <li><b>EMPTY</b>：kb-engine 可达且明确零命中 → {@code degraded=true, reason="无知识支撑"}，
 *       chunks 为空列表（不伪造"示例片段"）</li>
 *   <li><b>UNAVAILABLE</b>：基址不可解析/调用失败/形态漂移 → {@code degraded=true} 且 reason 说明原因</li>
 * </ul>
 * <p>检索腿不参与安全裁决（安全裁决在 SecurityCheckerNode fail-closed 单源）；
 * 检索不可用时降级为空知识而非编造内容（源文档 P-01/C-4 红线）。</p>
 */
@Component
public class KnowledgeRetrieverNode implements OagNode {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeRetrieverNode.class);

    private final ObjectProvider<KnowledgeContextClient> knowledgeClientProvider;

    public KnowledgeRetrieverNode(ObjectProvider<KnowledgeContextClient> knowledgeClientProvider) {
        this.knowledgeClientProvider = knowledgeClientProvider;
    }

    @Override
    public OagPipelineContext execute(OagPipelineContext ctx) {
        ctx.setCurrentNode("KnowledgeRetriever");

        String query = ctx.getRewrittenQuery() != null ? ctx.getRewrittenQuery() : ctx.getUserQuery();
        String intent = ctx.getIntent();
        Map<String, Object> rlsFilters = ctx.getRlsFilters();

        Map<String, Object> result = new LinkedHashMap<>();

        // 基于意图的检索策略（策略标签保留，检索内容一律来自真实召回）
        switch (intent == null ? "" : intent) {
            case "QUERY":
                result.put("strategy", "schema-aware");
                result.put("includeSchema", true);
                result.put("includeSampleData", true);
                break;
            case "ANALYSIS":
                result.put("strategy", "analytics");
                result.put("includeHistorical", true);
                result.put("includeTrends", true);
                break;
            case "ACTION":
                result.put("strategy", "action-context");
                result.put("includeProcedures", true);
                break;
            default:
                result.put("strategy", "general");
                break;
        }

        // 融入 RLS 过滤条件
        if (rlsFilters != null && !rlsFilters.isEmpty()) {
            result.put("rlsFilters", rlsFilters);
        }

        // 真实检索（三态）
        KnowledgeContextClient client = knowledgeClientProvider == null
                ? null : knowledgeClientProvider.getIfAvailable();
        List<Map<String, Object>> chunks;
        if (client == null) {
            chunks = List.of();
            result.put("degraded", true);
            result.put("retrievalState", "UNAVAILABLE");
            result.put("reason", "知识检索客户端未装配（KnowledgeContextClient 缺位）");
        } else {
            KnowledgeContextClient.Retrieval retrieval = client.retrieveStructured(query, 5);
            chunks = retrieval.items;
            switch (retrieval.state) {
                case OK -> {
                    result.put("degraded", false);
                    result.put("retrievalState", "OK");
                }
                case EMPTY -> {
                    result.put("degraded", true);
                    result.put("retrievalState", "EMPTY");
                    result.put("reason", "无知识支撑");
                }
                case UNAVAILABLE -> {
                    result.put("degraded", true);
                    result.put("retrievalState", "UNAVAILABLE");
                    result.put("reason", retrieval.reason);
                }
            }
        }
        result.put("knowledgeChunks", chunks);

        ctx.setKnowledgeResult(result);
        ctx.getMetadata().put("knowledgeChunks", chunks);
        ctx.getMetadata().put("retrievalState", result.get("retrievalState"));
        ctx.getMetadata().put("retrievalStrategy", result.get("strategy"));

        log.info("[OAG:{}] 知识检索完成 strategy={} state={} chunks={}",
                ctx.getTraceId(), result.get("strategy"), result.get("retrievalState"), chunks.size());

        return ctx;
    }
}
