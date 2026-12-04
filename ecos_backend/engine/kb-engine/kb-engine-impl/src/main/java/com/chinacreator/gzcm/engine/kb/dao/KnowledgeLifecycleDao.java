package com.chinacreator.gzcm.engine.kb.dao;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

/**
 * <p>V200/R3-B1: schema 由 `${kb.control-schema:ecos_knowledge}` 注入 (MC06 全面落地)。</p>
 */
@Repository
public class KnowledgeLifecycleDao extends JdbcTemplateDaoSupport {

    private final String schema;

    public KnowledgeLifecycleDao(
            @Value("${kb.control-schema:ecos_knowledge}") String schema) {
        this.schema = schema;
    }

    public List<Map<String, Object>> listAssets(int limit, int offset) {
        return jdbcTemplate.queryForList(
                    "SELECT id, title, status, updated_at FROM " + schema + ".knowledge_article "
                            + "ORDER BY updated_at DESC LIMIT ? OFFSET ?",
                    limit, offset);
    }

    public List<Map<String, Object>> listAssetsByStatus(String placeholders, Object[] args) {
        return jdbcTemplate.queryForList(
                    "SELECT id, title, status, updated_at FROM " + schema + ".knowledge_article "
                            + "WHERE lower(status) IN (" + placeholders + ") "
                            + "ORDER BY updated_at DESC LIMIT ? OFFSET ?",
                    args);
    }

    /** TASK-005：读取文章当前状态与标题（不存在 → ValidationException）。 */
    public String[] requireArticle(String assetId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT status, title FROM " + schema + ".knowledge_article WHERE id = ?",
                assetId);
        if (rows.isEmpty()) {
            throw new com.chinacreator.gzcm.common.exception.ValidationException(
                    "ONT-001: 知识资产不存在: " + assetId);
        }
        Map<String, Object> r = rows.get(0);
        String status = r.get("status") == null ? "DRAFT" : String.valueOf(r.get("status")).toUpperCase();
        String title = r.get("title") == null ? "" : String.valueOf(r.get("title"));
        return new String[]{status, title};
    }

    /** TASK-005：更新文章生命周期状态。 */
    public int updateArticleStatus(String assetId, String toState) {
        return jdbcTemplate.update(
                "UPDATE " + schema + ".knowledge_article SET status = ?, updated_at = now() WHERE id = ?",
                toState.toUpperCase(), assetId);
    }

    /** TASK-005：追加资产事件（V385 ecos_knowledge_asset_event）。 */
    public int insertAssetEvent(String eventId, String assetId, String assetType, String eventType,
                                String fromStatus, String toStatus, String operatorId,
                                String reason, String evidenceRef) {
        return jdbcTemplate.update(
                "INSERT INTO " + schema + ".ecos_knowledge_asset_event "
                        + "(event_id, asset_id, asset_type, event_type, from_status, to_status, "
                        + "operator_id, reason, evidence_ref, trigger_source, event_time) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'API', now())",
                eventId + "-" + java.util.UUID.randomUUID().toString().substring(0, 8),
                assetId, assetType, eventType, fromStatus, toStatus,
                operatorId, reason, evidenceRef);
    }

    public List<Map<String, Object>> listAudit(int limit, int offset) {
        return jdbcTemplate.queryForList(
                // #146h D-7（2026-10-27）：kg_sync_log（V115，dev 库面不存在）→ V179 合规新表 ecos_kg_sync_log；
                // 列名 sync_op AS op / create_time AS created_at 保持既有 map 键面合同不变。
                // TASK-005（V385）：ecos_kg_sync_log 无 from_status / operator_id 列 ⇒ 本投影不含这两键，
                // 服务层据此把 from/operator 填 null（此前硬编码 "draft"/"kb-engine" 属伪造审计语义）。
                "SELECT id, object_type, sync_op AS op, status, create_time AS created_at FROM " + schema + ".ecos_kg_sync_log "
                        + "ORDER BY create_time DESC LIMIT ? OFFSET ?",
                limit, offset);
    }
}
