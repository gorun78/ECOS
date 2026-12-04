package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.engine.data.dao.PipelineDefinitionDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pipeline Repository — 数据模型 CRUD 门面（委托 {@link PipelineDefinitionDao} 落库）。
 *
 * <p>B4a 收口：本类不再私持 {@code JdbcTemplate}、不再 inline raw-SQL；所有
 * SQL 下沉 {@link PipelineDefinitionDao}（{@code ..dao..}），本 Repository 仅做
 * 业务编排（参数前置校验、行 mapper 组装、状态默认值补齐），原方法签名与
 * 返回契约保持不变（API 只增不改）。
 *
 * @author DataBridge Datanet Team
 */
@Repository
public class PipelineRepository {

    private static final Logger log = LoggerFactory.getLogger(PipelineRepository.class);

    private final PipelineDefinitionDao dao;

    public PipelineRepository(PipelineDefinitionDao dao) {
        this.dao = dao;
    }

    // H8-T1: ecos_pipeline_node.depends_on 列由 db/migration 单一来源维护（V25_1 已含
    // CREATE + ALTER ADD COLUMN IF NOT EXISTS），运行时不再内嵌 DDL。

    // ==================== PipelineDefinition ====================

    public PipelineDefinition insertDefinition(PipelineDefinition def) {
        String id = def.getId() != null ? def.getId() : UUID.randomUUID().toString().replace("-", "");
        String definitionJson = PipelineDefinitionDao.buildDefinitionJson(def);
        dao.insertDefinition(id, def.getName(), def.getDescription(),
                definitionJson,
                def.getStatus() != null ? def.getStatus() : "DRAFT");
        return findDefinitionById(id);
    }

    public PipelineDefinition updateDefinition(String id, String name, String description, String status) {
        StringBuilder set = new StringBuilder();
        List<Object> params = new ArrayList<>();

        if (name != null) {
            set.append("name = ?, ");
            params.add(name);
        }
        if (description != null) {
            set.append("description = ?, ");
            params.add(description);
        }
        if (status != null) {
            set.append("status = ?, ");
            params.add(status);
        }

        if (set.isEmpty()) {
            return findDefinitionById(id);
        }

        set.append("updated_at = NOW()");
        params.add(id);

        dao.updateDefinition(id, set.toString(), params);
        return findDefinitionById(id);
    }

    /**
     * 更新 Pipeline 定义的 schedule（cron + scheduleId），存入 definition JSONB 列。
     *
     * <p>PMO-75 批1-T1/T2（C-01）：语义为<b>键级合并</b>——只覆盖 definition 的 {@code schedule}
     * 键，根上其他键（extensions 平铺元数据）原样保留。写失败<b>不再吞掉</b>：以
     * {@link IllegalStateException} 抛出，由调用方决定回滚/上报（调度未落库即视为注册失败）。
     *
     * @param scheduleCron cron；null 表示清除调度（schedule 写 null）
     * @param scheduleId   runtime-task 调度 ID；null 表示无
     */
    public void updateDefinitionSchedule(String id, String scheduleCron, String scheduleId) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper om = new com.fasterxml.jackson.databind.ObjectMapper();
            String json;
            if (scheduleCron == null) {
                // 清除调度：显式 JSON null，jsonb_set 后 schedule = null（键保留但无内容）
                json = "null";
            } else {
                Map<String, Object> schedule = new LinkedHashMap<>();
                schedule.put("cron", scheduleCron);
                if (scheduleId != null) schedule.put("scheduleId", scheduleId);
                json = om.writeValueAsString(schedule);
            }
            dao.updateDefinitionScheduleJson(json, id);
        } catch (RuntimeException e) {
            // 已是运行期异常（含 DataAccessException）：原样抛出，禁止"写失败=保存成功"
            log.error("Failed to persist schedule for definition {}", id, e);
            throw e;
        } catch (Exception e) {
            log.error("Failed to serialize/persist schedule for definition {}", id, e);
            throw new IllegalStateException("调度持久化失败: " + id, e);
        }
    }

    public void deleteDefinition(String id) {
        dao.archiveDefinition(id);
    }

    public PipelineDefinition findDefinitionById(String id) {
        List<Map<String, Object>> rows = dao.findDefinitionRow(id);
        if (rows.isEmpty()) return null;
        return PipelineDefinitionDao.mapDefinition(rows.get(0));
    }

    public List<PipelineDefinition> findAllDefinitions() {
        List<Map<String, Object>> rows = dao.findDefinitionRowsActive();
        List<PipelineDefinition> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            result.add(PipelineDefinitionDao.mapDefinition(row));
        }
        return result;
    }

    public boolean definitionExists(String id) {
        Integer count = dao.countDefinition(id);
        return count != null && count > 0;
    }

    // ==================== PipelineNode ====================

    public void insertNode(PipelineNode node) {
        String id = node.getId() != null ? node.getId() : UUID.randomUUID().toString().replace("-", "");
        dao.insertNode(id, node.getDefinitionId(), node.getNodeId(), node.getType(),
                node.getConfig(), node.getDependsOn() != null ? node.getDependsOn() : "[]",
                node.getPositionX(), node.getPositionY());
    }

    public void deleteNodesByDefinitionId(String definitionId) {
        dao.deleteNodesByDefinitionId(definitionId);
    }

    public void updateNodeDependsOn(String definitionId, String nodeId, String dependsOnJson) {
        dao.updateNodeDependsOn(definitionId, nodeId, dependsOnJson);
    }

    public List<PipelineNode> findNodesByDefinitionId(String definitionId) {
        List<Map<String, Object>> rows = dao.findNodeRowsByDefinitionId(definitionId);
        List<PipelineNode> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            result.add(PipelineDefinitionDao.mapNode(row));
        }
        return result;
    }

    // ==================== PipelineExecution ====================

    public PipelineExecution insertExecution(PipelineExecution exec) {
        String id = exec.getId() != null ? exec.getId() : UUID.randomUUID().toString().replace("-", "");
        dao.insertExecution(id, exec.getDefinitionId(),
                exec.getStatus() != null ? exec.getStatus() : "PENDING");
        return findExecutionById(id);
    }

    /**
     * PMO-75 批2-T3：带运行快照的执行记录插入（definition_version/task_id/triggered_by）。
     * 任一快照值为 null 时落 NULL（未知即未知，不填占位值冒充已知）。
     */
    public PipelineExecution insertExecution(PipelineExecution exec, String definitionVersion,
                                             String taskId, String triggeredBy) {
        String id = exec.getId() != null ? exec.getId() : UUID.randomUUID().toString().replace("-", "");
        dao.insertExecution(id, exec.getDefinitionId(),
                exec.getStatus() != null ? exec.getStatus() : "PENDING",
                definitionVersion, taskId, triggeredBy);
        return findExecutionById(id);
    }

    public void updateExecutionStatus(String id, String status, String errorMessage, Long rowsProcessed) {
        boolean finishedNow = "COMPLETED".equals(status) || "FAILED".equals(status);
        dao.updateExecutionStatus(id, status, errorMessage, rowsProcessed, finishedNow);
    }

    public PipelineExecution findExecutionById(String id) {
        List<Map<String, Object>> rows = dao.findExecutionRow(id);
        if (rows.isEmpty()) return null;
        return PipelineDefinitionDao.mapExecution(rows.get(0));
    }

    /**
     * 按 definitionId 分页查询执行历史（V4 执行历史端点使用）。
     *
     * @param definitionId Pipeline 定义 ID
     * @param page         页码（从 1 开始）
     * @param pageSize     每页大小
     * @return 执行记录列表（按 started_at 倒序）
     */
    public List<PipelineExecution> findExecutionsByDefinitionId(String definitionId, int page, int pageSize) {
        int offset = (Math.max(page, 1) - 1) * Math.max(pageSize, 1);
        List<Map<String, Object>> rows = dao.findExecutionRowsByDefinitionId(definitionId, Math.max(pageSize, 1), offset);
        List<PipelineExecution> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            result.add(PipelineDefinitionDao.mapExecution(row));
        }
        return result;
    }

    /**
     * 按 definitionId 统计执行记录总数（分页 total 用）。
     */
    public long countExecutionsByDefinitionId(String definitionId) {
        Integer count = dao.countExecutionsByDefinitionId(definitionId);
        return count != null ? count : 0L;
    }

    /** PMO-75 批2-T4：同定义活跃执行（PENDING/RUNNING）计数，执行幂等互斥门用。 */
    public long countActiveExecutions(String definitionId) {
        Integer count = dao.countActiveExecutions(definitionId);
        return count != null ? count : 0L;
    }
}
