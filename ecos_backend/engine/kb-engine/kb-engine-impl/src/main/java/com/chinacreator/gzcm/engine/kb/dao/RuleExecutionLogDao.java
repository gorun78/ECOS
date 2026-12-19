package com.chinacreator.gzcm.engine.kb.dao;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

/**
 * TASK-002⑥ — 规则执行记录 DAO（{@code <schema>.rule_execution_log}，DDL V385）。
 *
 * <p>执行记录与规则资产通过 {@code rule_id + rule_version} 关联；规则更新/删除
 * 不动历史记录（本表无外键级联，满足「规则更新不会覆盖或破坏历史执行记录」）。</p>
 */
@Repository
public class RuleExecutionLogDao extends JdbcTemplateDaoSupport {

    private final String schema;

    public RuleExecutionLogDao(@Value("${kb.control-schema:ecos_knowledge}") String schema) {
        this.schema = schema;
    }

    public int insert(String executionId, String ruleId, String ruleName, String ruleVersion,
                      String inputSummary, boolean fired, String status,
                      String errorCode, String error, long elapsedMs) {
        return jdbcTemplate.update(
                "INSERT INTO " + schema + ".rule_execution_log "
                        + "(execution_id, rule_id, rule_name, rule_version, input_summary, is_fired, status, "
                        + "error_code, error_message, elapsed_ms, executed_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())",
                executionId, ruleId, ruleName, ruleVersion, inputSummary, fired, status,
                errorCode, error, elapsedMs);
    }

    /** 某规则的执行记录（新→旧）。 */
    public List<Map<String, Object>> listByRule(String ruleId, int limit) {
        int cap = Math.min(Math.max(limit, 1), 200);
        return jdbcTemplate.queryForList(
                "SELECT execution_id, rule_id, rule_name, rule_version, is_fired, status, error_code, "
                        + "error_message, elapsed_ms, executed_at FROM " + schema + ".rule_execution_log "
                        + "WHERE rule_id = ? ORDER BY executed_at DESC LIMIT ?",
                ruleId, cap);
    }

    /**
     * 按规则聚合执行统计（V394 规则中心详情抽屉用）。
     * 每行：rule_id / exec_count / fired_count / avg_elapsed_ms / last_executed_at。
     */
    public List<Map<String, Object>> statsByRule(int limit) {
        int cap = Math.min(Math.max(limit, 1), 500);
        return jdbcTemplate.queryForList(
                "SELECT rule_id, COUNT(*) AS exec_count, "
                        + "SUM(CASE WHEN is_fired THEN 1 ELSE 0 END) AS fired_count, "
                        + "ROUND(AVG(elapsed_ms)) AS avg_elapsed_ms, MAX(executed_at) AS last_executed_at "
                        + "FROM " + schema + ".rule_execution_log "
                        + "GROUP BY rule_id ORDER BY MAX(executed_at) DESC LIMIT ?",
                cap);
    }
}
