package com.chinacreator.gzcm.workspace.service;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 决策台账读面（T-5.1，2026-12-01；REQ-C1）。
 *
 * <p>写面在 ai-engine 的 {@code DecisionLedgerService}（运行期写入）；本类只做查询，
 * 表单源 = {@code ecos_control.ecos_decision_ledger}（V378）。</p>
 *
 * <p>无存储时如实返回空列表（不伪装成功）。</p>
 */
@Service
public class DecisionLedgerQueryService {

    private static final Logger log = LoggerFactory.getLogger(DecisionLedgerQueryService.class);

    private final JdbcTemplate jdbc;

    public DecisionLedgerQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 按 runId 还原决策链（A4 审计入口）。 */
    public List<Map<String, Object>> byRun(String runId) {
        if (jdbc == null || runId == null || runId.isBlank()) {
            return List.of();
        }
        try {
            return jdbc.queryForList(
                    "SELECT decision_id AS \"decisionId\", run_id AS \"runId\", "
                    + "scenario_id AS \"scenarioId\", scenario_version AS \"scenarioVersion\", "
                    + "pipeline_version AS \"pipelineVersion\", prompt_version AS \"promptVersion\", "
                    + "context::text AS context, policy_evals::text AS \"policyEvals\", "
                    + "actions::text AS actions, outcome, status, tenant_id AS \"tenantId\", "
                    + "actor_id AS \"actorId\", create_time AS \"createTime\", close_time AS \"closeTime\" "
                    + "FROM ecos_control.ecos_decision_ledger "
                    + "WHERE run_id = ? AND is_deleted = 0 ORDER BY create_time ASC, decision_id ASC",
                    runId);
        } catch (Exception e) {
            log.error("[decision-ledger] 按 run 查询失败（如实返回空，不伪装）: runId={}, err={}",
                    runId, e.getMessage());
            return List.of();
        }
    }

    /** 单条决策（A1 四元组核对）。 */
    public Map<String, Object> byId(String decisionId) {
        if (jdbc == null || decisionId == null || decisionId.isBlank()) {
            return null;
        }
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT decision_id AS \"decisionId\", run_id AS \"runId\", "
                    + "scenario_id AS \"scenarioId\", scenario_version AS \"scenarioVersion\", "
                    + "pipeline_version AS \"pipelineVersion\", prompt_version AS \"promptVersion\", "
                    + "context::text AS context, policy_evals::text AS \"policyEvals\", "
                    + "actions::text AS actions, outcome, status "
                    + "FROM ecos_control.ecos_decision_ledger "
                    + "WHERE decision_id = ? AND is_deleted = 0", decisionId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception e) {
            log.error("[decision-ledger] 按 id 查询失败: decisionId={}, err={}", decisionId, e.getMessage());
            return null;
        }
    }
}
