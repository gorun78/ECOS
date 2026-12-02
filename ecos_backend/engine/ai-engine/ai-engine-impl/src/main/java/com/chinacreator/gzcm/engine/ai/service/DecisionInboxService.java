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
 * 决策收件箱（T-6.1，2026-12-01；REQ-D2）。
 *
 * <p><b>状态机</b>（V379）：{@code PENDING → ACCEPTED | MODIFIED | REJECTED}，
 * 终态禁回退（A2）。每次动作（A3）：</p>
 * <ol>
 *   <li>条件 UPDATE（{@code WHERE status='PENDING'}）——并发双动作只会有一个成功；</li>
 *   <li>成功后在决策台账落一条 {@code inbox_action} 决策（关联 decision_id），
 *       动作证据在台账 policy_evals/actions 中可查；</li>
 *   <li>台账缺失不影响收件箱状态（WARN 留痕，状态为准）。</li>
 * </ol>
 *
 * <p><b>排序</b>（A1）：{@code priority DESC, impact DESC, create_time DESC}。</p>
 *
 * @license Apache-2.0
 */
public class DecisionInboxService {

    private static final Logger log = LoggerFactory.getLogger(DecisionInboxService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 动作三态。 */
    public enum Action { ACCEPT, MODIFY, REJECT }

    private final JdbcTemplate jdbc;
    private final DecisionLedgerService ledger;

    public DecisionInboxService(JdbcTemplate jdbc, DecisionLedgerService ledger) {
        this.jdbc = jdbc;
        this.ledger = ledger;
    }

    /** 投递建议进收件箱（A1）。返回 inboxId；存储不可用返回 null（不伪装）。 */
    public String submit(String title, String summary, String suggestion, int priority,
                         double impact, String runId, String scenarioId, String tenantId) {
        if (jdbc == null) {
            log.warn("[inbox] JdbcTemplate 未装配，submit 跳过");
            return null;
        }
        String id = UUID.randomUUID().toString();
        jdbc.update(
                "INSERT INTO ecos_control.ecos_decision_inbox " +
                "(inbox_id, title, summary, suggestion, priority, impact, status, run_id, scenario_id, tenant_id) " +
                "VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?)",
                id, title, summary, suggestion, priority, impact, runId, scenarioId,
                tenantId == null || tenantId.isBlank() ? "default" : tenantId);
        return id;
    }

    /** 待处理列表（A1 排序口径）。 */
    public List<Map<String, Object>> pending() {
        if (jdbc == null) {
            return List.of();
        }
        return jdbc.queryForList(
                "SELECT inbox_id AS \"inboxId\", title, summary, suggestion, priority, impact, " +
                "run_id AS \"runId\", scenario_id AS \"scenarioId\", create_time AS \"createTime\" " +
                "FROM ecos_control.ecos_decision_inbox " +
                "WHERE status = 'PENDING' AND is_deleted = 0 " +
                "ORDER BY priority DESC, impact DESC, create_time DESC");
    }

    /**
     * 执行动作（A2/A3）。
     *
     * @param modifiedContent MODIFY 必填（null ⇒ 拒绝并返回 null）；其它动作忽略
     * @param rejectionReason REJECT 必填（同上）
     * @return 新状态；参数非法/非 PENDING/存储不可用 ⇒ null（不伪装成功）
     */
    public String act(String inboxId, Action action, String actedBy,
                      String modifiedContent, String rejectionReason) {
        if (jdbc == null || inboxId == null || action == null) {
            return null;
        }
        String target;
        switch (action) {
            case ACCEPT -> target = "ACCEPTED";
            case MODIFY -> {
                if (modifiedContent == null || modifiedContent.isBlank()) {
                    log.warn("[inbox] MODIFY 必须携带修改内容: {}", inboxId);
                    return null;
                }
                target = "MODIFIED";
            }
            case REJECT -> {
                if (rejectionReason == null || rejectionReason.isBlank()) {
                    log.warn("[inbox] REJECT 必须携带拒绝理由: {}", inboxId);
                    return null;
                }
                target = "REJECTED";
            }
            default -> {
                return null;
            }
        }
        int n = jdbc.update(
                "UPDATE ecos_control.ecos_decision_inbox " +
                "SET status = ?, modified_content = COALESCE(?, modified_content), " +
                "    rejection_reason = COALESCE(?, rejection_reason), acted_by = ?, acted_at = NOW() " +
                "WHERE inbox_id = ? AND status = 'PENDING' AND is_deleted = 0",
                target, modifiedContent, rejectionReason, actedBy, inboxId);
        if (n == 0) {
            log.warn("[inbox] 动作未生效（不存在或已非 PENDING，终态禁回退）: {} action={}", inboxId, action);
            return null;
        }
        recordLedger(inboxId, action, actedBy, target, modifiedContent, rejectionReason);
        return target;
    }

    /** A3：动作留痕进决策台账（失败只 WARN，状态以收件箱为准）。 */
    private void recordLedger(String inboxId, Action action, String actedBy, String target,
                              String modifiedContent, String rejectionReason) {
        if (ledger == null) {
            log.debug("[inbox] 决策台账未装配，动作留痕跳过: {}", inboxId);
            return;
        }
        try {
            Map<String, Object> ctx = new LinkedHashMap<>();
            ctx.put("inboxId", inboxId);
            ctx.put("action", action.name());
            ctx.put("actedBy", actedBy);
            if (modifiedContent != null) {
                ctx.put("modifiedContent", modifiedContent);
            }
            if (rejectionReason != null) {
                ctx.put("rejectionReason", rejectionReason);
            }
            List<Map<String, Object>> evals = List.of(Map.of(
                    "stage", "inbox_action",
                    "verdict", action.name(),
                    "by", actedBy == null ? "" : actedBy));
            List<Map<String, Object>> actions = List.of(Map.of(
                    "seq", 1, "action", "inbox_" + action.name().toLowerCase(java.util.Locale.ROOT),
                    "status", target));
            String decisionId = ledger.open(new DecisionLedgerService.DecisionRecord(
                    null, "inbox-" + inboxId, null, null, null, null,
                    ctx, evals, actions, target, null, actedBy));
            if (decisionId != null) {
                jdbc.update("UPDATE ecos_control.ecos_decision_inbox SET decision_id = ? WHERE inbox_id = ?",
                        decisionId, inboxId);
            }
        } catch (Exception e) {
            log.warn("[inbox] 动作留痕落台账失败（不影响状态机）: inbox={} err={}", inboxId, e.getMessage());
        }
    }

    /** 单条（含终态）。 */
    public Map<String, Object> byId(String inboxId) {
        if (jdbc == null || inboxId == null) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT inbox_id AS \"inboxId\", title, status, decision_id AS \"decisionId\", " +
                "modified_content AS \"modifiedContent\", rejection_reason AS \"rejectionReason\", " +
                "acted_by AS \"actedBy\", acted_at AS \"actedAt\" " +
                "FROM ecos_control.ecos_decision_inbox WHERE inbox_id = ? AND is_deleted = 0", inboxId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
