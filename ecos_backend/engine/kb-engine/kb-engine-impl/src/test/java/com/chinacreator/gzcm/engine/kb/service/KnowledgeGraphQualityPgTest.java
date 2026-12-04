package com.chinacreator.gzcm.engine.kb.service;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TASK-007 验收测试 — 图谱质量检查（真实 PG，域隔离）。
 *
 * 断言：孤立节点/悬空边/未挂类型/重复标签/版本落后/不可追溯 六项检查各自命中；
 * 本体版本影响识别返回版本落后实例清单；干净数据零误报。
 */
class KnowledgeGraphQualityPgTest {

    private static JdbcTemplate jdbc;
    private static final String DOM = "t007-" + UUID.randomUUID().toString().substring(0, 8);

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[KnowledgeGraphQualityPgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    static class RealSvcTest extends com.chinacreator.gzcm.engine.kb.dao.KnowledgeGraphQualityDao {
        RealSvcTest(JdbcTemplate jt) {
            this.jdbcTemplate = jt;
        }
    }

    static com.chinacreator.gzcm.engine.kb.dao.KnowledgeGraphQualityDao svc() {
        return new RealSvcTest(jdbc);
    }

    private static void insertNode(String id, String label, String ontId, Integer ontVer, String src, String trace) {
        jdbc.update("INSERT INTO ecos_knowledge.ecos_kb_graph_node "
                + "(id, node_label, node_type, ontology_id, ontology_version, source_resource_id, trace_id, domain, create_time) "
                + "VALUES (?, ?, 'ENTITY', ?, ?, ?, ?, ?, now())",
                id, label, ontId, ontVer, src, trace, DOM);
    }

    private static int count(Map<String, Object> result, String check) {
        return ((Number) ((Map<?, ?>) ((Map<?, ?>) result.get("checks")).get(check)).get("count")).intValue();
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
        cleanup();
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) cleanup();
    }

    private static void cleanup() {
        jdbc.update("DELETE FROM ecos_knowledge.ecos_kb_graph_edge WHERE domain = ?", DOM);
        jdbc.update("DELETE FROM ecos_knowledge.ecos_kb_graph_node WHERE domain = ?", DOM);
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("六项质量检查各自命中（域隔离，干净数据零误报）")
    void sixChecks() {
        // 干净对照：两节点 + 一边，全部合规（v2 为域内最大版本）
        insertNode(DOM + "-n1", "Alpha", "ontX", 2, "doc-1", "tr-1");
        insertNode(DOM + "-n2", "Beta", "ontX", 2, "doc-1", "tr-1");
        jdbc.update("INSERT INTO ecos_knowledge.ecos_kb_graph_edge "
                + "(id, source_node_id, target_node_id, edge_type, ontology_id, ontology_version, domain, create_time) "
                + "VALUES (?, ?, ?, 'REL', 'ontX', 2, ?, now())", DOM + "-e1", DOM + "-n1", DOM + "-n2", DOM);

        Map<String, Object> clean = svc().check(DOM);
        assertEquals(0, count(clean, "isolatedNodes"), "干净数据不得误报孤立节点");
        assertEquals(0, count(clean, "danglingEdges"), "干净数据不得误报悬空边");
        assertEquals(0, count(clean, "outdatedOntologyVersions"), "干净数据不得误报版本落后");

        // 注入六类缺陷
        insertNode(DOM + "-iso", "Isolated", "ontX", 2, "doc-2", "tr-2");            // 孤立
        jdbc.update("INSERT INTO ecos_knowledge.ecos_kb_graph_edge "
                + "(id, source_node_id, target_node_id, edge_type, domain, create_time) "
                + "VALUES (?, ?, ?, 'REL', ?, now())", DOM + "-dang", DOM + "-n1", "missing-node-x", DOM); // 悬空
        insertNode(DOM + "-untyped", "NoType", null, null, "doc-2", "tr-2");         // 未挂类型
        insertNode(DOM + "-dup1", "DupLabel", "ontX", 2, "doc-2", "tr-2");           // 重复标签
        insertNode(DOM + "-dup2", "duplabel", "ontX", 2, "doc-2", "tr-2");           // 重复标签（大小写不同）
        insertNode(DOM + "-old", "Outdated", "ontX", 1, "doc-2", "tr-2");            // 版本落后
        insertNode(DOM + "-noTrace", "NoTrace", "ontX", 2, null, null);              // 不可追溯（且孤立）

        Map<String, Object> bad = svc().check(DOM);
        assertTrue(count(bad, "isolatedNodes") >= 2, "Isolated/NoTrace 应命中孤立: " + bad);
        assertEquals(1, count(bad, "danglingEdges"), "悬空边应命中: " + bad);
        assertEquals(1, count(bad, "untypedNodes"), "未挂类型应命中: " + bad);
        assertTrue(count(bad, "duplicateLabels") >= 1, "重复标签（大小写不敏感）应命中: " + bad);
        assertEquals(1, count(bad, "outdatedOntologyVersions"), "版本落后应命中: " + bad);
        assertEquals(1, count(bad, "untraceableNodes"), "不可追溯应命中: " + bad);
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("本体版本影响识别：返回版本落后实例清单（TASK-007⑤）")
    void ontologyVersionImpact() {
        String ont = "ontImp-" + UUID.randomUUID().toString().substring(0, 6);
        String dom2 = "t007b-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            jdbc.update("INSERT INTO ecos_knowledge.ecos_kb_graph_node "
                    + "(id, node_label, node_type, ontology_id, ontology_version, domain, create_time) "
                    + "VALUES (?, 'Old1', 'ENTITY', ?, 1, ?, now())", dom2 + "-a", ont, dom2);
            jdbc.update("INSERT INTO ecos_knowledge.ecos_kb_graph_node "
                    + "(id, node_label, node_type, ontology_id, ontology_version, domain, create_time) "
                    + "VALUES (?, 'New1', 'ENTITY', ?, 3, ?, now())", dom2 + "-b", ont, dom2);
            Map<String, Object> r = svc().ontologyVersionImpact(ont);
            assertEquals(1, ((Number) r.get("affectedNodeCount")).intValue(), "仅 v1 实例受影响");
        } finally {
            jdbc.update("DELETE FROM ecos_knowledge.ecos_kb_graph_node WHERE domain = ?", dom2);
        }
    }
}
