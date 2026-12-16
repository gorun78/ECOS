package com.chinacreator.gzcm.engine.ontology.dao;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.chinacreator.gzcm.engine.ontology.model.ActionType;
import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * B3-a 数据访问收口（R2-B3 / 架构铁律 §2.5 #1 / IR06）：{@code ActionTypeServiceImpl}
 * （动作类型表 CRUD）的 JDBC 落点。
 *
 * <p><b>V200 数据模型对齐</b>：V200 治理将旧 {@code ecos_action_type}（11 列富模型）
 * 合并/重塑为 {@code action_definition(id, code, name, type, config jsonb, created_at)}。
 * 本 DAO 直接对齐 V200 目标形态，读写保真口径（2026-12-16 修复，此前写侧字段错位）：
 * <ul>
 *   <li>{@code code} ← POJO {@code code}（缺省由 name 归一化）；</li>
 *   <li>{@code name} ← POJO {@code name}；</li>
 *   <li>{@code type} ← POJO {@code type} 短码（缺省 {@code 'ACTION'}；列宽 VARCHAR(16)，
 *       <b>不得</b>写入 objectTypeId 长值，否则 22001）；</li>
 *   <li>{@code config} ← POJO {@code config} 原文（缺省由 legacy 字段合成
 *       {@code {objectTypeId, description, preconditions, postActions, auditRequired, enabled}}）。</li>
 * </ul>
 * 回读：config 内合法 JSON 键优先还原 legacy 字段；历史行 config（entityId/ruleJson 等键形）
 * 解析失败或键缺失时降级为 null，不抛错（列表接口必须容错全部存量行）。
 */
@Repository
public class ActionTypeDao extends JdbcTemplateDaoSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** V200 目标列（显式列名，禁 SELECT *）。 */
    private static final String COLUMNS = "id, code, name, type, config, created_at";

    /** {@code type} 列宽上限（VARCHAR(16)）。 */
    private static final int TYPE_MAX_LEN = 16;

    private final RowMapper<ActionType> ROW_MAPPER = (rs, rn) -> {
        ActionType a = new ActionType();
        a.setId(rs.getString("id"));
        a.setName(rs.getString("name"));
        a.setCode(rs.getString("code"));
        String rawConfig = rs.getString("config");
        a.setConfig(rawConfig);
        a.setCreatedAt(toLocalDateTime(rs.getTimestamp("created_at")));
        // legacy 字段由 config 解析还原；解析失败/键缺失一律降级 null（存量行容错）
        restoreLegacyFields(a, rawConfig);
        return a;
    };

    /**
     * 从 config jsonb 文本还原 legacy POJO 字段。
     * config 既是新富模型整体，也兼容旧行散键（entityId/ruleJson…），键缺失即 null。
     */
    private static void restoreLegacyFields(ActionType a, String rawConfig) {
        if (rawConfig == null || rawConfig.isBlank()) {
            return;
        }
        try {
            JsonNode root = MAPPER.readTree(rawConfig);
            if (root == null || !root.isObject()) {
                return;
            }
            a.setDescription(textOrNull(root, "description"));
            a.setObjectTypeId(textOrNull(root, "objectTypeId"));
            JsonNode pre = root.get("preconditions");
            a.setPreconditions(pre != null && !pre.isNull() ? pre.toString() : null);
            JsonNode post = root.get("postActions");
            a.setPostActions(post != null && !post.isNull() ? post.toString() : null);
            a.setAuditRequired(boolOrNull(root, "auditRequired"));
            a.setEnabled(boolOrNull(root, "enabled"));
        } catch (Exception e) {
            // 存量行 config 非合法 JSON 对象：不阻断列表，legacy 字段保持 null
        }
    }

    private static String textOrNull(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node != null && !node.isNull() ? node.asText() : null;
    }

    private static Boolean boolOrNull(JsonNode root, String field) {
        JsonNode node = root.get(field);
        return node != null && node.isBoolean() ? node.asBoolean() : null;
    }

    private static LocalDateTime toLocalDateTime(Timestamp ts) {
        return ts != null ? ts.toLocalDateTime() : null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** name → code 归一化（缺省 code 用：小写下划线字母数字）。 */
    private static String codeFromName(String name) {
        if (name == null) {
            return null;
        }
        String normalized = name.trim().toLowerCase().replaceAll("[^a-z0-9]+", "_")
            .replaceAll("^_+|_+$", "");
        return normalized.isEmpty() ? null : normalized;
    }

    /** type 短码规整：动作定义统一 'ACTION'，超宽截断防 22001（列宽 VARCHAR(16)）。 */
    private static String normalizeType(String type) {
        String value = blankToNull(type);
        if (value == null) {
            return "ACTION";
        }
        return value.length() > TYPE_MAX_LEN ? value.substring(0, TYPE_MAX_LEN) : value;
    }

    /**
     * 组装落库 config 文本：POJO config 原文优先；缺失时由 legacy 字段合成 JSON 对象。
     * 传入的 legacy 富结构（preconditions/postActions 为 JSON 数组文本）原样嵌入。
     */
    private static String composeConfig(ActionType body) {
        String config = blankToNull(body.getConfig());
        if (config != null) {
            return config;
        }
        try {
            var node = MAPPER.createObjectNode();
            if (body.getObjectTypeId() != null) {
                node.put("objectTypeId", body.getObjectTypeId());
            }
            if (body.getDescription() != null) {
                node.put("description", body.getDescription());
            }
            appendJsonField(node, "preconditions", body.getPreconditions());
            appendJsonField(node, "postActions", body.getPostActions());
            if (body.getAuditRequired() != null) {
                node.put("auditRequired", body.getAuditRequired());
            }
            if (body.getEnabled() != null) {
                node.put("enabled", body.getEnabled());
            }
            return MAPPER.writeValueAsString(node);
        } catch (Exception e) {
            // 序列化失败回落空对象，避免 ?::jsonb 强转 22P02 报错
            return "{}";
        }
    }

    /** 子字段为合法 JSON 时嵌入结构值，否则按纯文本字符串落键。 */
    private static void appendJsonField(com.fasterxml.jackson.databind.node.ObjectNode parent,
                                        String key, String jsonText) {
        if (jsonText == null || jsonText.isBlank()) {
            return;
        }
        try {
            parent.set(key, MAPPER.readTree(jsonText));
        } catch (Exception e) {
            parent.put(key, jsonText);
        }
    }

    // ── CRUD ───────────────────────────────────────────

    /**
     * 动作类型列表（objectTypeId 空/空白时全量，按 created_at 倒序）。
     */
    public List<ActionType> listActionTypes(String objectTypeId) {
        return jdbcTemplate.query(
            "SELECT " + COLUMNS + " FROM action_definition ORDER BY created_at DESC",
            ROW_MAPPER);
    }

    /**
     * 按主键查询单条动作类型。
     */
    public Optional<ActionType> getActionType(String id) {
        List<ActionType> list = jdbcTemplate.query(
            "SELECT " + COLUMNS + " FROM action_definition WHERE id = ?",
            ROW_MAPPER, id);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    /**
     * 新增动作类型：四列（code/name/type/config）正确落位。
     */
    public void createActionType(ActionType body) {
        String code = blankToNull(body.getCode());
        if (code == null) {
            code = codeFromName(body.getName());
        }
        String type = normalizeType(null);
        String config = composeConfig(body);
        jdbcTemplate.update(
            "INSERT INTO action_definition (id, code, name, type, config, created_at) VALUES (?, ?, ?, ?, ?::jsonb, NOW())",
            body.getId(), code, body.getName(), type, config);
    }

    /**
     * 全字段更新（Service 已合并新旧值）：name/code/type 为空时保留原值（COALESCE 语义），
     * config 以传入值为准（调用方保证为最新合并结果）。
     */
    public void updateActionTypeFull(String id, String name, String code, String type, String config) {
        String safeConfig = blankToNull(config) != null ? config : "{}";
        jdbcTemplate.update(
            "UPDATE action_definition SET name = COALESCE(?, name), code = COALESCE(?, code), " +
                "type = COALESCE(?, type), config = ?::jsonb WHERE id = ?",
            blankToNull(name), blankToNull(code), blankToNull(type), safeConfig, id);
    }

    /**
     * 旧签名兼容转调：以合并后的 name 与 legacy 字段重新合成 config。
     * 保留签名（Service/API 只增不改），实现走 {@link #updateActionTypeFull}。
     */
    public void updateActionType(String id, String name, String desc, String objTypeId,
                                 String pre, String post, Boolean audit, Boolean enabled) {
        ActionType merged = new ActionType();
        merged.setName(name);
        merged.setDescription(desc);
        merged.setObjectTypeId(objTypeId);
        merged.setPreconditions(pre);
        merged.setPostActions(post);
        merged.setAuditRequired(audit);
        merged.setEnabled(enabled);
        updateActionTypeFull(id, name, null, null, composeConfig(merged));
    }

    /**
     * 按主键删除动作类型。
     *
     * @return 受影响行数
     */
    public int deleteActionType(String id) {
        return jdbcTemplate.update("DELETE FROM action_definition WHERE id = ?", id);
    }
}
