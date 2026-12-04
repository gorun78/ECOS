package com.chinacreator.gzcm.engine.kb.dao;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.stereotype.Repository;

/**
 * TASK-007（2026-12-03）：图谱生命周期质量检查 DAO（只读，不改图）。
 *
 * <p>检查项：孤立节点 / 悬空边 / 未挂本体类型 / 重复标签（大小写不敏感）/
 * 本体版本落后 / 不可追溯（无 source_resource_id 与 trace_id）。</p>
 *
 * <p>归 DAO 层：DataAccessArchTest 禁 *Service 直连 JdbcTemplate（B3c 收口）。</p>
 */
@Repository
public class KnowledgeGraphQualityDao extends JdbcTemplateDaoSupport {

    private static final int SAMPLE_LIMIT = 10;

    /** 全量（或按域）质量检查。 */
    public Map<String, Object> check(String domain) {
        String where = (domain == null || domain.isBlank()) ? "" : " AND n.domain = ?";
        Object[] args = (domain == null || domain.isBlank()) ? new Object[0] : new Object[]{domain};
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", java.time.OffsetDateTime.now().toString());
        out.put("domain", domain);

        Map<String, Object> checks = new LinkedHashMap<>();
        checks.put("isolatedNodes", section(
                "SELECT n.id, n.node_label FROM ecos_knowledge.ecos_kb_graph_node n "
                        + "WHERE n.is_deleted = 0"
                        + " AND NOT EXISTS (SELECT 1 FROM ecos_knowledge.ecos_kb_graph_edge e "
                        + "   WHERE e.is_deleted = 0 AND (e.source_node_id = n.id OR e.target_node_id = n.id))"
                        + where + " LIMIT " + SAMPLE_LIMIT, args));
        checks.put("danglingEdges", section(
                "SELECT e.id, e.source_node_id, e.target_node_id FROM ecos_knowledge.ecos_kb_graph_edge e "
                        + "WHERE e.is_deleted = 0"
                        + " AND (NOT EXISTS (SELECT 1 FROM ecos_knowledge.ecos_kb_graph_node n2 "
                        + "        WHERE n2.id = e.source_node_id AND n2.is_deleted = 0)"
                        + "   OR NOT EXISTS (SELECT 1 FROM ecos_knowledge.ecos_kb_graph_node n3 "
                        + "        WHERE n3.id = e.target_node_id AND n3.is_deleted = 0))"
                        + " LIMIT " + SAMPLE_LIMIT, new Object[0]));
        checks.put("untypedNodes", section(
                "SELECT n.id, n.node_label FROM ecos_knowledge.ecos_kb_graph_node n "
                        + "WHERE n.is_deleted = 0 AND (n.ontology_id IS NULL OR n.ontology_id = '')"
                        + where + " LIMIT " + SAMPLE_LIMIT, args));
        checks.put("duplicateLabels", section(
                "SELECT LOWER(n.node_label) AS node_label, COUNT(1) AS cnt FROM ecos_knowledge.ecos_kb_graph_node n "
                        + "WHERE n.is_deleted = 0"
                        + where
                        + " GROUP BY LOWER(n.node_label) HAVING COUNT(1) > 1 LIMIT " + SAMPLE_LIMIT, args));
        checks.put("outdatedOntologyVersions", section(
                "SELECT n.id, n.ontology_id, n.ontology_version, "
                        + " (SELECT MAX(n2.ontology_version) FROM ecos_knowledge.ecos_kb_graph_node n2 "
                        + "  WHERE n2.ontology_id = n.ontology_id AND n2.is_deleted = 0) AS max_version "
                        + "FROM ecos_knowledge.ecos_kb_graph_node n "
                        + "WHERE n.is_deleted = 0 AND n.ontology_id IS NOT NULL"
                        + " AND n.ontology_version < (SELECT MAX(n3.ontology_version) "
                        + "   FROM ecos_knowledge.ecos_kb_graph_node n3 "
                        + "   WHERE n3.ontology_id = n.ontology_id AND n3.is_deleted = 0)"
                        + where + " LIMIT " + SAMPLE_LIMIT, args));
        checks.put("untraceableNodes", section(
                "SELECT n.id, n.node_label FROM ecos_knowledge.ecos_kb_graph_node n "
                        + "WHERE n.is_deleted = 0"
                        + " AND (n.source_resource_id IS NULL OR n.source_resource_id = '')"
                        + " AND (n.trace_id IS NULL OR n.trace_id = '')"
                        + where + " LIMIT " + SAMPLE_LIMIT, args));
        out.put("checks", checks);
        return out;
    }

    /** 本体版本变化影响识别：版本落后实例清单（治理入口）。 */
    public Map<String, Object> ontologyVersionImpact(String ontologyId) {
        List<Map<String, Object>> nodes = jdbcTemplate.queryForList(
                "SELECT n.id, n.node_label, n.ontology_version, "
                        + " (SELECT MAX(n2.ontology_version) FROM ecos_knowledge.ecos_kb_graph_node n2 "
                        + "  WHERE n2.ontology_id = n.ontology_id AND n2.is_deleted = 0) AS max_version "
                        + "FROM ecos_knowledge.ecos_kb_graph_node n "
                        + "WHERE n.is_deleted = 0 AND n.ontology_id = ? AND n.ontology_version < "
                        + " (SELECT MAX(n3.ontology_version) FROM ecos_knowledge.ecos_kb_graph_node n3 "
                        + "  WHERE n3.ontology_id = n.ontology_id AND n3.is_deleted = 0)",
                ontologyId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ontologyId", ontologyId);
        out.put("affectedNodeCount", nodes.size());
        out.put("nodes", nodes);
        return out;
    }

    private Map<String, Object> section(String sql, Object[] args) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, args);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", rows.size());
        m.put("samples", rows);
        return m;
    }
}
