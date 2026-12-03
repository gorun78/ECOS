package com.chinacreator.gzcm.engine.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 决策台账（T-5.1，2026-12-01；REQ-C1）。
 *
 * <p><b>模型</b>（V378 表）：一次决策一行，含四元组复现信息
 * （runId / scenarioVersion / pipelineVersion / promptVersion——T-4.1 产物）
 * 与过程证据（context / policyEvals / actions / outcome）。</p>
 *
 * <p><b>纪律</b>：</p>
 * <ul>
 *   <li>A2 策略求值逐条留（列表 JSONB，禁丢条目）；</li>
 *   <li>A3 动作与结果在 actions 中顺序关联（同一行的 outcome 是终态）；</li>
 *   <li>追加写为主；OPEN → CLOSED 只允许一次收口（close 方法），已结案行禁再改；</li>
 *   <li>无 JdbcTemplate 时如实返回空/false（不伪装成功）。</li>
 * </ul>
 *
 * @license Apache-2.0
 */
public class DecisionLedgerService {

    private static final Logger log = LoggerFactory.getLogger(DecisionLedgerService.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;

    public DecisionLedgerService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 决策记录（入参形态；context/policyEvals/actions 为可序列化 Map/List）。 */
    public record DecisionRecord(String decisionId, String runId, String scenarioId,
                                 String scenarioVersion, String pipelineVersion,
                                 String promptVersion, Map<String, Object> context,
                                 List<Map<String, Object>> policyEvals,
                                 List<Map<String, Object>> actions,
                                 String outcome, String tenantId, String actorId) {
    }

    /**
     * 写入一条决策（OPEN 态）。返回 decisionId；存储不可用返回 null（已 WARN）。
     */
    public String open(DecisionRecord r) {
        if (jdbc == null) {
            log.warn("[decision-ledger] JdbcTemplate 未装配，open 跳过（不伪装成功） runId={}",
                    r == null ? null : r.runId());
            return null;
        }
        if (r == null) {
            return null;
        }
        String id = r.decisionId() != null && !r.decisionId().isBlank()
                ? r.decisionId() : UUID.randomUUID().toString();
        jdbc.update(
                "INSERT INTO ecos_control.ecos_decision_ledger " +
                "(decision_id, run_id, scenario_id, scenario_version, pipeline_version, " +
                " prompt_version, context_json, policy_evals_json, actions_json, outcome, status, tenant_id, actor_id) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, 'OPEN', ?, ?)",
                id, r.runId(), r.scenarioId(), r.scenarioVersion(), r.pipelineVersion(),
                r.promptVersion(), toJson(r.context()), toJson(r.policyEvals()),
                toJson(r.actions()), r.outcome(),
                orDefault(r.tenantId(), "default"), r.actorId());
        return id;
    }

    /**
     * 结案（A3 终态）：仅 OPEN 行可结案；已结案返回 false（禁改写历史）。
     */
    public boolean close(String decisionId, String outcome,
                         List<Map<String, Object>> finalActions) {
        if (jdbc == null) {
            log.warn("[decision-ledger] JdbcTemplate 未装配，close 跳过 decisionId={}", decisionId);
            return false;
        }
        int n = jdbc.update(
                "UPDATE ecos_control.ecos_decision_ledger " +
                "SET outcome = ?, actions_json = ?::jsonb, status = 'CLOSED', close_time = NOW() " +
                "WHERE decision_id = ? AND status = 'OPEN' AND is_deleted = 0",
                outcome, toJson(finalActions), decisionId);
        return n > 0;
    }

    /**
     * 追加一条策略求值（A2）：只追加不进改写（actions/policyEvals 用 JSONB 拼接）。
     */
    public boolean appendPolicyEval(String decisionId, Map<String, Object> eval) {
        if (jdbc == null || decisionId == null || eval == null) {
            return false;
        }
        int n = jdbc.update(
                "UPDATE ecos_control.ecos_decision_ledger " +
                "SET policy_evals_json = COALESCE(policy_evals_json, '[]'::jsonb) || ?::jsonb " +
                "WHERE decision_id = ? AND is_deleted = 0",
                "[" + toJson(eval) + "]", decisionId);
        return n > 0;
    }

    /**
     * 按 runId 查决策链（A1 还原入口）：按写入顺序返回全部行。
     */
    public List<Map<String, Object>> byRun(String runId) {
        if (jdbc == null || runId == null) {
            return List.of();
        }
        return jdbc.queryForList(
                "SELECT decision_id, run_id, scenario_id, scenario_version, pipeline_version, " +
                "prompt_version, context_json::text AS context, policy_evals_json::text AS policy_evals, " +
                "actions_json::text AS actions, outcome, status, tenant_id, actor_id, " +
                "create_time, close_time " +
                "FROM ecos_control.ecos_decision_ledger " +
                "WHERE run_id = ? AND is_deleted = 0 ORDER BY create_time ASC, decision_id ASC",
                runId);
    }

    /** 单条查询（A1 四元组核对）。 */
    public Map<String, Object> byId(String decisionId) {
        if (jdbc == null || decisionId == null) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT decision_id, run_id, scenario_id, scenario_version, pipeline_version, " +
                "prompt_version, context_json::text AS context, policy_evals_json::text AS policy_evals, " +
                "actions_json::text AS actions, outcome, status " +
                "FROM ecos_control.ecos_decision_ledger " +
                "WHERE decision_id = ? AND is_deleted = 0",
                decisionId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 四元组完整性检查（A1）：四个复现字段任一缺失即 false。 */
    public static boolean hasReproductionTuple(Map<String, Object> row) {
        if (row == null) {
            return false;
        }
        for (String k : List.of("run_id", "scenario_version", "pipeline_version", "prompt_version")) {
            Object v = row.get(k);
            if (v == null || String.valueOf(v).isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static String toJson(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof String s) {
            return s;
        }
        try {
            return MAPPER.writeValueAsString(o);
        } catch (Exception e) {
            log.warn("[decision-ledger] JSON 序列化失败，按 null 落库: {}", e.getMessage());
            return null;
        }
    }

    private static String orDefault(String v, String dft) {
        return v == null || v.isBlank() ? dft : v;
    }
}
