package com.chinacreator.gzcm.engine.ai.dao;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Repository;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;

/**
 * 决策台账 DAO（{@code ecos_control.ecos_decision_ledger}；F06-17/IR06 下沉）。
 *
 * <p>SQL 原在 DecisionLedgerService 内直持 JdbcTemplate，2026-12-04 P0-06 整改下沉至本 DAO。</p>
 */
@Repository
public class DecisionLedgerDao extends JdbcTemplateDaoSupport {

    /** 测试/非 Spring 场景工厂（Service 构造改收 DAO 后，PgTest 用本方法桥接裸 JdbcTemplate）。 */
    public static DecisionLedgerDao of(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        DecisionLedgerDao dao = new DecisionLedgerDao();
        dao.jdbcTemplate = jdbc;
        return dao;
    }

    private static final String TABLE = "ecos_control.ecos_decision_ledger";

    private static final String SELECT_CHAIN = "SELECT decision_id, run_id, scenario_id, scenario_version, "
            + "pipeline_version, prompt_version, context_json::text AS context, "
            + "policy_evals_json::text AS policy_evals, actions_json::text AS actions, "
            + "outcome, status, tenant_id, actor_id, create_time, close_time FROM " + TABLE + " ";

    public int insertOpen(String decisionId, String runId, String scenarioId, String scenarioVersion,
                          String pipelineVersion, String promptVersion, String contextJson,
                          String policyEvalsJson, String actionsJson, String outcome,
                          String tenantId, String actorId) {
        return update("INSERT INTO " + TABLE + " (decision_id, run_id, scenario_id, scenario_version, "
                        + "pipeline_version, prompt_version, context_json, policy_evals_json, actions_json, "
                        + "outcome, status, tenant_id, actor_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, 'OPEN', ?, ?)",
                decisionId, runId, scenarioId, scenarioVersion, pipelineVersion, promptVersion,
                contextJson, policyEvalsJson, actionsJson, outcome, tenantId, actorId);
    }

    /** 结案：仅 OPEN 行可结（禁改写历史），返回影响行数。 */
    public int closeOpen(String decisionId, String outcome, String finalActionsJson) {
        return update("UPDATE " + TABLE + " SET outcome = ?, actions_json = ?::jsonb, "
                        + "status = 'CLOSED', close_time = NOW() "
                        + "WHERE decision_id = ? AND status = 'OPEN' AND is_deleted = 0",
                outcome, finalActionsJson, decisionId);
    }

    /** 追加策略求值（JSONB 数组拼接，只追加不覆盖）。 */
    public int appendPolicyEval(String decisionId, String evalArrayJson) {
        return update("UPDATE " + TABLE + " SET policy_evals_json = "
                        + "COALESCE(policy_evals_json, '[]'::jsonb) || ?::jsonb "
                        + "WHERE decision_id = ? AND is_deleted = 0",
                evalArrayJson, decisionId);
    }

    /** 按 runId 还原决策链（写入顺序）。 */
    public List<Map<String, Object>> byRun(String runId) {
        return jdbcTemplate.queryForList(SELECT_CHAIN + "WHERE run_id = ? AND is_deleted = 0 "
                + "ORDER BY create_time ASC, decision_id ASC", runId);
    }

    /** 单条（四元组核对）。 */
    public Map<String, Object> byId(String decisionId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                SELECT_CHAIN + "WHERE decision_id = ? AND is_deleted = 0", decisionId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
