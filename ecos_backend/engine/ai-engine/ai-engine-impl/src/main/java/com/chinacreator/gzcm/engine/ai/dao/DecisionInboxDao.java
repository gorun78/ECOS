package com.chinacreator.gzcm.engine.ai.dao;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Repository;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;

/**
 * 决策收件箱 DAO（{@code ecos_control.ecos_decision_inbox}；F06-17/IR06 下沉）。
 *
 * <p>SQL 原在 DecisionInboxService 内直持 JdbcTemplate，2026-12-04 P0-06 整改下沉至本 DAO。</p>
 */
@Repository
public class DecisionInboxDao extends JdbcTemplateDaoSupport {

    private static final String SELECT_PENDING = "SELECT inbox_id AS \"inboxId\", title, summary, suggestion, "
            + "priority, impact, run_id AS \"runId\", scenario_id AS \"scenarioId\", "
            + "create_time AS \"createTime\" FROM ecos_control.ecos_decision_inbox ";

    /** 测试/非 Spring 场景工厂。 */
    public static DecisionInboxDao of(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        DecisionInboxDao dao = new DecisionInboxDao();
        dao.jdbcTemplate = jdbc;
        return dao;
    }

    public int insertPending(String inboxId, String title, String summary, String suggestion,
                             int priority, double impact, String runId, String scenarioId, String tenantId) {
        return update("INSERT INTO ecos_control.ecos_decision_inbox "
                        + "(inbox_id, title, summary, suggestion, priority, impact, status, "
                        + "run_id, scenario_id, tenant_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?)",
                inboxId, title, summary, suggestion, priority, impact, runId, scenarioId, tenantId);
    }

    /** 待处理列表（priority DESC, impact DESC, create_time DESC）。 */
    public List<Map<String, Object>> pending() {
        return jdbcTemplate.queryForList(SELECT_PENDING
                + "WHERE status = 'PENDING' AND is_deleted = 0 "
                + "ORDER BY priority DESC, impact DESC, create_time DESC");
    }

    /** 状态机迁移：仅 PENDING 可迁（终态禁回退），返回影响行数。 */
    public int act(String inboxId, String targetStatus, String modifiedContent,
                   String rejectionReason, String actedBy) {
        return update("UPDATE ecos_control.ecos_decision_inbox "
                        + "SET status = ?, modified_content = COALESCE(?, modified_content), "
                        + "rejection_reason = COALESCE(?, rejection_reason), acted_by = ?, acted_at = NOW() "
                        + "WHERE inbox_id = ? AND status = 'PENDING' AND is_deleted = 0",
                targetStatus, modifiedContent, rejectionReason, actedBy, inboxId);
    }

    /** 动作留痕后回写决策ID。 */
    public int attachDecision(String inboxId, String decisionId) {
        return update("UPDATE ecos_control.ecos_decision_inbox SET decision_id = ? WHERE inbox_id = ?",
                decisionId, inboxId);
    }

    /** 单条（含终态）。 */
    public Map<String, Object> byId(String inboxId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT inbox_id AS \"inboxId\", title, status, decision_id AS \"decisionId\", "
                        + "modified_content AS \"modifiedContent\", rejection_reason AS \"rejectionReason\", "
                        + "acted_by AS \"actedBy\", acted_at AS \"actedAt\" "
                        + "FROM ecos_control.ecos_decision_inbox WHERE inbox_id = ? AND is_deleted = 0",
                inboxId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
