package com.chinacreator.gzcm.engine.ai.dao;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.chinacreator.gzcm.engine.ai.dataobject.AipPipelineNodeRunDO;
import com.chinacreator.gzcm.engine.ai.dataobject.AipPipelineRunDO;
import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;

/**
 * AIP 编排运行事实源 DAO（V389；P0-01 收敛：内存 {@code ConcurrentHashMap} → {@code ecos_ai} 三表）。
 *
 * <p>纪律：所有读写按 {@code tenant_id} 过滤（REQ-PLT-24/25）；tenant 由服务端身份解析注入，
 * 禁取请求体自报值。node_run / run_event 追加式：只 INSERT + 状态列 UPDATE，不物理删除。</p>
 */
@Repository
public class AipPipelineRunDao extends JdbcTemplateDaoSupport {

    private static final String RUN_TABLE = "ecos_ai.ecos_aip_pipeline_run";
    private static final String NODE_TABLE = "ecos_ai.ecos_aip_pipeline_node_run";
    private static final String EVENT_TABLE = "ecos_ai.ecos_aip_pipeline_run_event";

    private static final String RUN_COLUMNS = "id, tenant_id, pipeline_id, pipeline_name, status, "
            + "definition_version, definition_hash, definition_snapshot, input_snapshot, idempotency_key, "
            + "triggered_by, trace_id, executor_mode, error_code, error_message, cancel_requested_at, "
            + "started_at, finished_at, create_time, update_time, create_by, update_by, is_deleted";

    private static final String RUN_INSERT = "INSERT INTO " + RUN_TABLE + " ("
            + "id, tenant_id, pipeline_id, pipeline_name, status, definition_version, definition_hash, "
            + "definition_snapshot, input_snapshot, idempotency_key, triggered_by, trace_id, executor_mode, "
            + "create_by, update_by) VALUES ("
            + ":id, :tenantId, :pipelineId, :pipelineName, :status, :definitionVersion, :definitionHash, "
            + ":definitionSnapshot, :inputSnapshot, :idempotencyKey, :triggeredBy, :traceId, :executorMode, "
            + ":createBy, :updateBy)";

    private static final String NODE_COLUMNS = "id, tenant_id, run_id, node_id, node_type, node_name, status, "
            + "seq_no, latency_ms, error_code, error_message, input_json, output_json, started_at, finished_at, "
            + "trace_id, create_time, update_time, create_by, update_by, is_deleted";

    private static final String NODE_INSERT = "INSERT INTO " + NODE_TABLE + " ("
            + "id, tenant_id, run_id, node_id, node_type, node_name, status, seq_no, trace_id, create_by, update_by"
            + ") VALUES ("
            + ":id, :tenantId, :runId, :nodeId, :nodeType, :nodeName, :status, :seqNo, :traceId, :createBy, :updateBy)";

    // ═══════════ run 头 ═══════════

    public int insertRun(AipPipelineRunDO run) {
        return insertByBean(RUN_INSERT, run);
    }

    public Optional<AipPipelineRunDO> findRun(String tenantId, String runId) {
        List<AipPipelineRunDO> rows = queryList("SELECT " + RUN_COLUMNS + " FROM " + RUN_TABLE
                + " WHERE id = ? AND tenant_id = ? AND is_deleted = 0", AipPipelineRunDO.class, runId, tenantId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /** 幂等查询：同 tenant+pipeline+key 的既有运行（含终态；重放语义由调用方裁决）。 */
    public Optional<AipPipelineRunDO> findRunByIdempotencyKey(String tenantId, String pipelineId, String key) {
        List<AipPipelineRunDO> rows = queryList("SELECT " + RUN_COLUMNS + " FROM " + RUN_TABLE
                + " WHERE tenant_id = ? AND pipeline_id = ? AND idempotency_key = ? AND is_deleted = 0",
                AipPipelineRunDO.class, tenantId, pipelineId, key);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /** 列表（tenant 隔离，最新在前，分页）。 */
    public List<AipPipelineRunDO> listRuns(String tenantId, String pipelineId, String status, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + RUN_COLUMNS + " FROM " + RUN_TABLE
                + " WHERE tenant_id = ? AND is_deleted = 0");
        List<Object> args = new java.util.ArrayList<>();
        args.add(tenantId);
        if (pipelineId != null && !pipelineId.isBlank()) {
            sql.append(" AND pipeline_id = ?");
            args.add(pipelineId);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = ?");
            args.add(status);
        }
        sql.append(" ORDER BY create_time DESC LIMIT ? OFFSET ?");
        args.add(Math.max(1, Math.min(limit, 200)));
        args.add(Math.max(0, offset));
        return queryList(sql.toString(), AipPipelineRunDO.class, args.toArray());
    }

    /** 置 RUNNING（QUEUED → RUNNING；started_at 一次写入）。 */
    public int markRunning(String tenantId, String runId, String updateBy) {
        return update("UPDATE " + RUN_TABLE + " SET status = 'RUNNING', started_at = CURRENT_TIMESTAMP, "
                + "update_by = ?, update_time = CURRENT_TIMESTAMP "
                + "WHERE id = ? AND tenant_id = ? AND status = 'QUEUED' AND is_deleted = 0",
                updateBy, runId, tenantId);
    }

    /** 置审批挂起（RUNNING → PENDING_APPROVAL）。 */
    public int markPendingApproval(String tenantId, String runId, String updateBy) {
        return update("UPDATE " + RUN_TABLE + " SET status = 'PENDING_APPROVAL', "
                + "update_by = ?, update_time = CURRENT_TIMESTAMP "
                + "WHERE id = ? AND tenant_id = ? AND status = 'RUNNING' AND is_deleted = 0",
                updateBy, runId, tenantId);
    }

    /** 审批恢复（PENDING_APPROVAL → RUNNING）。 */
    public int resumeRunning(String tenantId, String runId, String updateBy) {
        return update("UPDATE " + RUN_TABLE + " SET status = 'RUNNING', "
                + "update_by = ?, update_time = CURRENT_TIMESTAMP "
                + "WHERE id = ? AND tenant_id = ? AND status = 'PENDING_APPROVAL' AND is_deleted = 0",
                updateBy, runId, tenantId);
    }

    /**
     * 请求取消（QUEUED/RUNNING/PENDING_APPROVAL → CANCEL_REQUESTED）。
     * 已终态不可取消（返回 0，调用方按 409 处理）。
     */
    public int requestCancel(String tenantId, String runId, String updateBy) {
        return update("UPDATE " + RUN_TABLE + " SET status = 'CANCEL_REQUESTED', "
                + "cancel_requested_at = CURRENT_TIMESTAMP, update_by = ?, update_time = CURRENT_TIMESTAMP "
                + "WHERE id = ? AND tenant_id = ? AND status IN ('QUEUED','RUNNING','PENDING_APPROVAL') "
                + "AND is_deleted = 0",
                updateBy, runId, tenantId);
    }

    /** 终态落定（CANCEL_REQUESTED → CANCELLED；RUNNING → TIMED_OUT；等）。 */
    public int finishRun(String tenantId, String runId, String status, String errorCode,
                         String errorMessage, String updateBy) {
        return update("UPDATE " + RUN_TABLE + " SET status = ?, error_code = ?, error_message = ?, "
                + "finished_at = CURRENT_TIMESTAMP, update_by = ?, update_time = CURRENT_TIMESTAMP "
                + "WHERE id = ? AND tenant_id = ? AND is_deleted = 0",
                status, errorCode, errorMessage, updateBy, runId, tenantId);
    }

    /** 是否已请求取消（执行器在节点边界检查）。 */
    public boolean isCancelRequested(String tenantId, String runId) {
        Integer n = queryInt("SELECT COUNT(1) FROM " + RUN_TABLE
                + " WHERE id = ? AND tenant_id = ? AND status = 'CANCEL_REQUESTED' AND is_deleted = 0",
                runId, tenantId);
        return n != null && n > 0;
    }

    // ═══════════ node 轨迹 ═══════════

    public int insertNodeRun(AipPipelineNodeRunDO node) {
        return insertByBean(NODE_INSERT, node);
    }

    public List<AipPipelineNodeRunDO> listNodeRuns(String tenantId, String runId) {
        return queryList("SELECT " + NODE_COLUMNS + " FROM " + NODE_TABLE
                + " WHERE tenant_id = ? AND run_id = ? AND is_deleted = 0 ORDER BY seq_no, create_time",
                AipPipelineNodeRunDO.class, tenantId, runId);
    }

    /** 节点状态推进（running/success/failed/skipped + 耗时/输出/错误）。 */
    public int updateNodeStatus(String tenantId, String runId, String nodeId, String status,
                                Long latencyMs, String errorCode, String errorMessage,
                                String inputJson, String outputJson) {
        return update("UPDATE " + NODE_TABLE + " SET status = ?, latency_ms = ?, error_code = ?, "
                + "error_message = ?, input_json = COALESCE(?, input_json), output_json = COALESCE(?, output_json), "
                + "started_at = COALESCE(started_at, CURRENT_TIMESTAMP), "
                + "finished_at = CASE WHEN ? IN ('success','failed','skipped') THEN CURRENT_TIMESTAMP ELSE finished_at END, "
                + "update_time = CURRENT_TIMESTAMP "
                + "WHERE tenant_id = ? AND run_id = ? AND node_id = ? AND is_deleted = 0",
                status, latencyMs, errorCode, errorMessage, inputJson, outputJson, status,
                tenantId, runId, nodeId);
    }

    /** 批量把 pending 节点标 skipped（失败传播/条件未选中）。 */
    public int skipPendingNodes(String tenantId, String runId, String reason) {
        return update("UPDATE " + NODE_TABLE + " SET status = 'skipped', error_message = ?, "
                + "latency_ms = 0, finished_at = CURRENT_TIMESTAMP, update_time = CURRENT_TIMESTAMP "
                + "WHERE tenant_id = ? AND run_id = ? AND status = 'pending' AND is_deleted = 0",
                reason, tenantId, runId);
    }

    // ═══════════ run 事件（追加式） ═══════════

    public int insertEvent(String tenantId, String runId, String eventType, String fromStatus,
                           String toStatus, String nodeId, String payloadJson, String actorId, String traceId) {
        return insert("INSERT INTO " + EVENT_TABLE + " (id, tenant_id, run_id, event_type, from_status, "
                + "to_status, node_id, payload_json, actor_id, trace_id, create_by) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                java.util.UUID.randomUUID().toString(), tenantId, runId, eventType, fromStatus,
                toStatus, nodeId, payloadJson, actorId, traceId, actorId);
    }
}
