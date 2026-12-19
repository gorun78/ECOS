package com.chinacreator.gzcm.engine.kb.dao;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * TASK-004/005/012 — 知识资产注册表数据访问（{@code ecos_knowledge_asset} /
 * {@code _version} / {@code _event} / {@code _relation}，DDL V385）。
 *
 * <p>架构门禁 DataAccessArchTest：Service 不得直接依赖 JdbcTemplate，SQL 全部收敛于此。</p>
 */
@Repository
public class KnowledgeAssetRegistryDao extends JdbcTemplateDaoSupport {

    private final String schema;

    public KnowledgeAssetRegistryDao(@Value("${kb.control-schema:ecos_knowledge}") String schema) {
        this.schema = schema;
    }

    public List<Map<String, Object>> findAssetBySource(String sourceType, String sourceId) {
        return jdbcTemplate.queryForList(
                "SELECT * FROM " + schema + ".ecos_knowledge_asset "
                        + "WHERE source_type = ? AND source_id = ? AND is_deleted = 0",
                sourceType, sourceId);
    }

    public int insertAsset(String assetId, String assetType, String assetName, String domain,
                           String sourceType, String sourceId, String ownerId) {
        return jdbcTemplate.update(
                "INSERT INTO " + schema + ".ecos_knowledge_asset "
                        + "(asset_id, asset_type, asset_name, domain, source_type, source_id, "
                        + "current_version, lifecycle_status, quality_status, publish_status, owner_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 1, 'DRAFT', 'NOT_EVALUATED', 'UNPUBLISHED', ?)",
                assetId, assetType, assetName, domain, sourceType, sourceId, ownerId);
    }

    public List<Map<String, Object>> findAssetById(String assetId) {
        return jdbcTemplate.queryForList(
                "SELECT * FROM " + schema + ".ecos_knowledge_asset WHERE asset_id = ? AND is_deleted = 0",
                assetId);
    }

    public List<Map<String, Object>> listAssets(String assetType, String domain, int limit, int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT * FROM " + schema + ".ecos_knowledge_asset WHERE is_deleted = 0");
        List<Object> args = new ArrayList<>();
        if (assetType != null) {
            sql.append(" AND asset_type = ?");
            args.add(assetType);
        }
        if (domain != null) {
            sql.append(" AND domain = ?");
            args.add(domain);
        }
        sql.append(" ORDER BY update_time DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public int insertRelation(String id, String upstreamId, String downstreamId, String relationType) {
        return jdbcTemplate.update(
                "INSERT INTO " + schema + ".ecos_knowledge_asset_relation "
                        + "(id, upstream_id, downstream_id, relation_type) VALUES (?, ?, ?, ?) "
                        + "ON CONFLICT (upstream_id, downstream_id, relation_type) DO NOTHING",
                id, upstreamId, downstreamId, relationType);
    }

    /** 邻居查询（upstream=true 查依赖我的上游，false 查我派生的下游）。 */
    public List<Map<String, Object>> findNeighbors(String assetId, boolean upstream) {
        String sql = upstream
                ? "SELECT upstream_id AS next_id, relation_type FROM " + schema
                    + ".ecos_knowledge_asset_relation WHERE downstream_id = ?"
                : "SELECT downstream_id AS next_id, relation_type FROM " + schema
                    + ".ecos_knowledge_asset_relation WHERE upstream_id = ?";
        return jdbcTemplate.queryForList(sql, assetId);
    }

    /** TASK-005：资产生命周期事件（按时间倒序）。 */
    public List<Map<String, Object>> findAssetEvents(String assetId, int limit) {
        return jdbcTemplate.queryForList(
                "SELECT event_id, asset_id, asset_type, event_type, from_status, to_status, "
                        + "operator_id, reason, evidence_ref, version_no, trigger_source, run_id, event_time "
                        + "FROM " + schema + ".ecos_knowledge_asset_event WHERE asset_id = ? "
                        + "ORDER BY event_time DESC LIMIT ?",
                assetId, limit);
    }

    /** TASK-005：资产历史版本（不可覆盖，按版本号倒序；列名对齐 V385 实际表结构）。 */
    public List<Map<String, Object>> findAssetVersions(String assetId, int limit) {
        return jdbcTemplate.queryForList(
                "SELECT version_no, snapshot, change_note, operator_id, create_time AS created_at "
                        + "FROM " + schema + ".ecos_knowledge_asset_version WHERE asset_id = ? "
                        + "ORDER BY version_no DESC LIMIT ?",
                assetId, limit);
    }

    // ── V394：注册表写入腿（此前 _version/_event 只有读面，无写入路径） ──

    /** 读取当前版本号（资产不存在返回 -1）。 */
    public int currentVersion(String assetId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT current_version FROM " + schema + ".ecos_knowledge_asset "
                        + "WHERE asset_id = ? AND is_deleted = 0", assetId);
        if (rows.isEmpty()) {
            return -1;
        }
        Object v = rows.get(0).get("current_version");
        return v instanceof Number n ? n.intValue() : 1;
    }

    /** 写一条版本快照并递增资产 current_version（同一调用方事务内两步，禁分叉）。 */
    public int insertVersionAndBump(String assetId, int versionNo, String snapshot, String changeNote,
                                    String operatorId) {
        jdbcTemplate.update(
                "INSERT INTO " + schema + ".ecos_knowledge_asset_version "
                        + "(asset_id, version_no, snapshot, change_note, operator_id, create_time) "
                        + "VALUES (?, ?, ?, ?, ?, now())",
                assetId, versionNo, snapshot, changeNote, operatorId);
        return jdbcTemplate.update(
                "UPDATE " + schema + ".ecos_knowledge_asset SET current_version = ?, update_time = now() "
                        + "WHERE asset_id = ? AND is_deleted = 0",
                versionNo, assetId);
    }

    /** 写一条生命周期事件（_event 写入腿）。 */
    public int insertEvent(String eventId, String assetId, String assetType, String eventType,
                           String fromStatus, String toStatus, String operatorId, String reason,
                           int versionNo) {
        return jdbcTemplate.update(
                "INSERT INTO " + schema + ".ecos_knowledge_asset_event "
                        + "(event_id, asset_id, asset_type, event_type, from_status, to_status, "
                        + "operator_id, reason, version_no, event_time) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())",
                eventId, assetId, assetType, eventType, fromStatus, toStatus, operatorId, reason, versionNo);
    }

    /** 生命周期迁移（资产行状态更新；调用方先行 get() 校验存在与合法迁移）。 */
    public int updateLifecycle(String assetId, String toStatus) {
        return jdbcTemplate.update(
                "UPDATE " + schema + ".ecos_knowledge_asset SET lifecycle_status = ?, update_time = now() "
                        + "WHERE asset_id = ? AND is_deleted = 0", toStatus, assetId);
    }
}
