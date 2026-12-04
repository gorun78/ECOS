package com.chinacreator.gzcm.engine.data.dao;

import com.chinacreator.gzcm.engine.data.pipeline.PipelineDefinition;
import com.chinacreator.gzcm.engine.data.pipeline.PipelineExecution;
import com.chinacreator.gzcm.engine.data.pipeline.PipelineNode;
import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * B4a 数据访问收口（R2-B4a）：{@code PipelineRepository} 内联 raw-SQL
 * （ecos_pipeline_definition / ecos_pipeline_node / ecos_pipeline_execution）
 * 的 DAO 承载点，返回原始 Row Map 与写入结果，行级 mapper 保留在
 * {@code PipelineRepository}。
 *
 * <p>架构铁律 §2.5#1 / IR06：Repository 层禁私持 {@code JdbcTemplate}，
 * SQL 一律下沉到 {@code ..dao..}；本 DAO 只搬不改，SQL 文本/表名/字段/
 * 参数序与 {@code PipelineRepository} 原实现逐字节一致。</p>
 */
@Repository
public class PipelineDefinitionDao extends JdbcTemplateDaoSupport {

    private static final Logger log = LoggerFactory.getLogger(PipelineDefinitionDao.class);

    public void insertDefinition(String id, String name, String description,
                                 String definitionJson, String status) {
        String sql = "INSERT INTO ecos_pipeline_definition (id, name, description, definition, status, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?::jsonb, ?, NOW(), NOW())";
        jdbcTemplate.update(sql, id, name, description,
                definitionJson,
                status != null ? status : "DRAFT");
    }

    public int updateDefinition(String id, String setSql, List<Object> params) {
        String sql = "UPDATE ecos_pipeline_definition SET " + setSql + " WHERE id = ?";
        return jdbcTemplate.update(sql, params.toArray());
    }

    /**
     * PMO-75 批1-T1：调度写入必须是<b>键级合并</b>，不得整列替换。
     *
     * <p>原实现 {@code SET definition = ?::jsonb} 会把 definition 根上所有非 schedule 键
     * （extensions 平铺键等）一并抹掉；随后 {@code cancelExistingSchedule} 从
     * {@code extensions.scheduleId} 读不到旧调度 ⇒ 取消失败 ⇒ runtime-task 残留幽灵调度。
     * 现改为 {@code jsonb_set(definition, '{schedule}', ?)}，只覆盖 schedule 键。
     *
     * <p>参数为<b>完整 schedule 对象</b>（cron + scheduleId）；写 null 传 JSON null 表示清除。
     */
    public void updateDefinitionScheduleJson(String scheduleJson, String id) {
        String sql = "UPDATE ecos_pipeline_definition "
                + "SET definition = jsonb_set(COALESCE(definition, '{}'::jsonb), '{schedule}', "
                + "    CAST(? AS jsonb), true), "
                + "    updated_at = NOW() "
                + "WHERE id = ?";
        jdbcTemplate.update(sql, scheduleJson, id);
    }

    public void archiveDefinition(String id) {
        String sql = "UPDATE ecos_pipeline_definition SET status = 'ARCHIVED', updated_at = NOW() WHERE id = ?";
        jdbcTemplate.update(sql, id);
    }

    public List<Map<String, Object>> findDefinitionRow(String id) {
        // PMO-75 批4-T1：补 definition_json 合规列（C-06 双列漂移读面）
        String sql = "SELECT id, name, description, definition, definition_json, status, created_at, updated_at " +
                "FROM ecos_pipeline_definition WHERE id = ?";
        return jdbcTemplate.queryForList(sql, id);
    }

    public List<Map<String, Object>> findDefinitionRowsActive() {
        String sql = "SELECT id, name, description, definition, definition_json, status, created_at, updated_at " +
                "FROM ecos_pipeline_definition WHERE status != 'ARCHIVED' ORDER BY created_at DESC";
        return jdbcTemplate.queryForList(sql);
    }

    public Integer countDefinition(String id) {
        String sql = "SELECT COUNT(*) FROM ecos_pipeline_definition WHERE id = ?";
        return jdbcTemplate.queryForObject(sql, Integer.class, id);
    }

    // ==================== PipelineNode ====================

    public void insertNode(String id, String definitionId, String nodeId, String type,
                           String config, String dependsOn, Integer positionX, Integer positionY) {
        String sql = "INSERT INTO ecos_pipeline_node (id, definition_id, node_id, type, config, depends_on, position_x, position_y, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, NOW(), NOW())";
        jdbcTemplate.update(sql, id, definitionId, nodeId, type,
                config, dependsOn, positionX, positionY);
    }

    public int deleteNodesByDefinitionId(String definitionId) {
        String sql = "DELETE FROM ecos_pipeline_node WHERE definition_id = ?";
        return jdbcTemplate.update(sql, definitionId);
    }

    public int updateNodeDependsOn(String definitionId, String nodeId, String dependsOnJson) {
        String sql = "UPDATE ecos_pipeline_node SET depends_on = ?::jsonb WHERE definition_id = ? AND node_id = ?";
        return jdbcTemplate.update(sql, dependsOnJson, definitionId, nodeId);
    }

    public List<Map<String, Object>> findNodeRowsByDefinitionId(String definitionId) {
        String sql = "SELECT id, definition_id, node_id, type, config, depends_on, position_x, position_y, created_at, updated_at " +
                "FROM ecos_pipeline_node WHERE definition_id = ? ORDER BY created_at";
        return jdbcTemplate.queryForList(sql, definitionId);
    }

    // ==================== PipelineExecution ====================

    public void insertExecution(String id, String definitionId, String status) {
        insertExecution(id, definitionId, status, null, null, null);
    }

    /**
     * PMO-75 批2-T3：插入执行记录并落运行快照（V384 四列，均为可空，未知即 NULL）。
     */
    public void insertExecution(String id, String definitionId, String status,
                                String definitionVersion, String taskId, String triggeredBy) {
        String sql = "INSERT INTO ecos_pipeline_execution "
                + "(id, pipeline_id, status, definition_version, task_id, triggered_by, started_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, NOW())";
        jdbcTemplate.update(sql, id, definitionId,
                status != null ? status : "PENDING",
                definitionVersion, taskId, triggeredBy);
    }

    public int updateExecutionStatus(String id, String status, String errorMessage,
                                     Long rowsProcessed, boolean finishedNow) {
        String sql = "UPDATE ecos_pipeline_execution SET status = ?, error_message = ?, rows_processed = ?";
        List<Object> params = new ArrayList<>();
        params.add(status);
        params.add(errorMessage);
        params.add(rowsProcessed);

        if (finishedNow) {
            sql += ", finished_at = NOW()";
        }
        sql += " WHERE id = ?";
        params.add(id);

        return jdbcTemplate.update(sql, params.toArray());
    }

    public List<Map<String, Object>> findExecutionRow(String id) {
        String sql = "SELECT id, pipeline_id, status, started_at, finished_at, error_message, rows_processed " +
                "FROM ecos_pipeline_execution WHERE id = ?";
        return jdbcTemplate.queryForList(sql, id);
    }

    public List<Map<String, Object>> findExecutionRowsByDefinitionId(String definitionId, int pageSize, int offset) {
        String sql = "SELECT id, pipeline_id, status, started_at, finished_at, error_message, rows_processed " +
                "FROM ecos_pipeline_execution WHERE pipeline_id = ? " +
                "ORDER BY started_at DESC, created_at DESC LIMIT ? OFFSET ?";
        return jdbcTemplate.queryForList(sql, definitionId, pageSize, offset);
    }

    public Integer countExecutionsByDefinitionId(String definitionId) {
        String sql = "SELECT COUNT(*) FROM ecos_pipeline_execution WHERE pipeline_id = ?";
        return jdbcTemplate.queryForObject(sql, Integer.class, definitionId);
    }

    /**
     * PMO-75 批2-T4：同定义「活跃执行」计数（PENDING/RUNNING），供执行幂等互斥门使用。
     * 以数据库为唯一裁判（不设应用层内存锁），多实例部署下语义一致。
     */
    public Integer countActiveExecutions(String definitionId) {
        String sql = "SELECT COUNT(*) FROM ecos_pipeline_execution "
                + "WHERE pipeline_id = ? AND status IN ('PENDING','RUNNING')";
        return jdbcTemplate.queryForObject(sql, Integer.class, definitionId);
    }

    // ==================== Mappers (moved from PipelineRepository so it can drop JdbcTemplate) ====================

    public static PipelineDefinition mapDefinition(Map<String, Object> row) {
        PipelineDefinition def = new PipelineDefinition();
        def.setId((String) row.get("id"));
        def.setName((String) row.get("name"));
        def.setDescription((String) row.get("description"));
        def.setStatus((String) row.get("status"));
        // PMO-75 批4-T1（C-06）：双列兼容读。
        // 列史：definition(jsonb) 为 knownLegacy 形态，definition_json(TEXT) 为 MC02 合规列；
        // PipelineGitDao 双写两列，而本映射原只读 definition ⇒ Git 导入后走普通读取路径读不到最新内容。
        // 读取优先级：definition_json 非空优于 definition（合规列为写入单源），
        // definition 为空时才回落 definition_json（反之亦然）——任一列有值即可解析。
        Object defVal = row.get("definition");
        Object defJsonVal = row.get("definition_json");
        Object effective = defJsonVal != null && !defJsonVal.toString().isBlank()
                ? defJsonVal : defVal;
        if (effective == null) {
            // definition_json 列缺席于结果集（旧 SELECT 面）时兜底 definition
            effective = defVal;
        }
        if (effective != null) {
            parseDefinitionJson(def, effective.toString());
        }
        def.setCreatedAt(toLocalDateTime(row.get("created_at")));
        def.setUpdatedAt(toLocalDateTime(row.get("updated_at")));
        return def;
    }

    public static PipelineNode mapNode(Map<String, Object> row) {
        PipelineNode node = new PipelineNode();
        node.setId((String) row.get("id"));
        node.setDefinitionId((String) row.get("definition_id"));
        node.setNodeId((String) row.get("node_id"));
        node.setType((String) row.get("type"));
        Object configVal = row.get("config");
        node.setConfig(configVal != null ? configVal.toString() : null);
        Object dependsOnVal = row.get("depends_on");
        node.setDependsOn(dependsOnVal != null ? dependsOnVal.toString() : null);
        node.setPositionX(toInteger(row.get("position_x")));
        node.setPositionY(toInteger(row.get("position_y")));
        node.setCreatedAt(toLocalDateTime(row.get("created_at")));
        node.setUpdatedAt(toLocalDateTime(row.get("updated_at")));
        return node;
    }

    public static PipelineExecution mapExecution(Map<String, Object> row) {
        PipelineExecution exec = new PipelineExecution();
        exec.setId((String) row.get("id"));
        exec.setDefinitionId((String) row.get("pipeline_id"));
        exec.setStatus((String) row.get("status"));
        exec.setStartedAt(toLocalDateTime(row.get("started_at")));
        exec.setCompletedAt(toLocalDateTime(row.get("finished_at")));
        exec.setErrorMessage((String) row.get("error_message"));
        exec.setRowsProcessed(toLong(row.get("rows_processed")));
        return exec;
    }

    @SuppressWarnings("unchecked")
    static void parseDefinitionJson(PipelineDefinition def, String json) {
        if (json == null || json.isBlank() || "{}".equals(json)) return;
        try {
            com.fasterxml.jackson.databind.ObjectMapper om = new com.fasterxml.jackson.databind.ObjectMapper();
            Map<String, Object> root = om.readValue(json, Map.class);
            Object schedule = root.get("schedule");
            Map<String, Object> extensions = new LinkedHashMap<>(root);
            if (schedule instanceof Map) {
                Map<String, Object> sch = (Map<String, Object>) schedule;
                Object cron = sch.get("cron");
                if (cron != null) def.setScheduleCron(cron.toString());
                Object sid = sch.get("scheduleId");
                if (sid != null) extensions.put("scheduleId", sid);
            }
            // PMO-75 批1-T1：extensions 暴露的是「调度之外的扩展元数据」视图 + 提级的 scheduleId。
            // 原实现把根上 schedule 子对象原样留作 extensions["schedule"]，使取消路径的通用
            // 键读取与写入侧 buildDefinitionJson 的「schedule 不落 extensions」语义相反，
            // 两侧各说各话。此处统一剔除 schedule 键，scheduleId 只以提级形式存在。
            extensions.remove("schedule");
            def.setExtensions(extensions);
        } catch (Exception e) {
            log.warn("Failed to parse definition JSON: {}", json, e);
        }
    }

    public static String buildDefinitionJson(PipelineDefinition def) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper om = new com.fasterxml.jackson.databind.ObjectMapper();
            Map<String, Object> root = new LinkedHashMap<>();
            if (def.getScheduleCron() != null || def.getExtensions() != null) {
                Map<String, Object> schedule = new LinkedHashMap<>();
                if (def.getScheduleCron() != null) schedule.put("cron", def.getScheduleCron());
                if (def.getExtensions() != null && def.getExtensions().get("scheduleId") != null) {
                    schedule.put("scheduleId", def.getExtensions().get("scheduleId"));
                }
                root.put("schedule", schedule);
            }
            if (def.getExtensions() != null) {
                for (Map.Entry<String, Object> e : def.getExtensions().entrySet()) {
                    if (!"schedule".equals(e.getKey()) && !"scheduleId".equals(e.getKey())) {
                        root.put(e.getKey(), e.getValue());
                    }
                }
            }
            return om.writeValueAsString(root);
        } catch (Exception e) {
            return "{}";
        }
    }

    static LocalDateTime toLocalDateTime(Object val) {
        if (val == null) return null;
        if (val instanceof Timestamp ts) return ts.toLocalDateTime();
        if (val instanceof LocalDateTime ldt) return ldt;
        return null;
    }

    static Integer toInteger(Object val) {
        if (val == null) return 0;
        if (val instanceof Number n) return n.intValue();
        return 0;
    }

    static Long toLong(Object val) {
        if (val == null) return 0L;
        if (val instanceof Number n) return n.longValue();
        return 0L;
    }
}
