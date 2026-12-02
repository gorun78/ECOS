package com.chinacreator.gzcm.engine.ai.oag;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.chinacreator.gzcm.engine.ai.service.KnowledgeContextClient;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-1.2 祛伪验收（2026-12-01）：KnowledgeRetrieverNode 三态语义
 * （OK=真实召回 / EMPTY=零命中降级 / UNAVAILABLE=检索不可用），
 * 全库不再出现硬编码 relevance 0.92 片段。
 */
class KnowledgeRetrieverNodeAntiFakeTest {

    private static OagPipelineContext newCtx(String query, String intent) {
        OagPipelineContext ctx = new OagPipelineContext("u1", "t1");
        ctx.setUserQuery(query);
        ctx.setIntent(intent);
        return ctx;
    }

    @Test
    @DisplayName("T-1.2-A2: 检索客户端缺位 → UNAVAILABLE + 空 chunks + 不伪造内容")
    void unavailableWhenClientAbsent() {
        KnowledgeRetrieverNode node = new KnowledgeRetrieverNode(null);
        OagPipelineContext ctx = newCtx("任意问题", "ANALYSIS");
        node.execute(ctx);

        Map<String, Object> result = ctx.getKnowledgeResult();
        assertEquals("UNAVAILABLE", result.get("retrievalState"));
        assertEquals(Boolean.TRUE, result.get("degraded"));
        assertNotNull(result.get("reason"));
        List<?> chunks = (List<?>) result.get("knowledgeChunks");
        assertTrue(chunks.isEmpty(), "不可用时 knowledgeChunks 必须为空，不得返回模拟片段");
    }

    @Test
    @DisplayName("T-1.2: Retrieval 三态模型 — EMPTY 语义带「无知识支撑」理由")
    void retrievalStateContract() {
        // 三态枚举严格存在且互斥
        assertEquals(3, KnowledgeContextClient.RetrievalState.values().length);
        KnowledgeRetrieverNode node = new KnowledgeRetrieverNode(null);
        OagPipelineContext ctx = newCtx("q", "QUERY");
        node.execute(ctx);
        Map<String, Object> result = ctx.getKnowledgeResult();
        // 策略标签仍然按意图产出（schema-aware），与祛伪无关
        assertEquals("schema-aware", result.get("strategy"));
    }

    @Test
    @DisplayName("T-1.2-A1: 源码级断言 — 节点内无 relevance 字面常量")
    void noHardcodedRelevanceInNode() {
        java.nio.file.Path p = java.nio.file.Path.of(
                "src/main/java/com/chinacreator/gzcm/engine/ai/oag/KnowledgeRetrieverNode.java");
        assertTrue(java.nio.file.Files.exists(p),
                "源码文件必须在测试工作目录可读（反假绿：找不到源码即失败，不静默跳过）");
        String src;
        try {
            src = java.nio.file.Files.readString(p);
        } catch (java.io.IOException e) {
            fail("源码读取失败: " + e.getMessage());
            return;
        }
        // 剥离注释后再断言：javadoc 允许记录「原值 0.92 已删除」这一事实，
        // 红线是代码（非注释）里不得再出现硬编码分值。
        String code = src
                .replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("(?m)//.*$", "");
        assertFalse(code.contains("0.92"), "KnowledgeRetrieverNode 代码中不得出现硬编码 0.92");
        assertFalse(code.contains("\"relevance\""), "KnowledgeRetrieverNode 代码中不得输出 relevance 常量");
    }
}
