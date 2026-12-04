package com.chinacreator.gzcm.engine.ontology.dao;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.chinacreator.gzcm.engine.ontology.model.OntologyAction;
import com.chinacreator.gzcm.engine.ontology.model.OntologyEntity;
import com.chinacreator.gzcm.engine.ontology.model.OntologyProperty;
import com.chinacreator.gzcm.engine.ontology.model.OntologyRelationship;
import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * B3c 数据访问收口（R2/B3c）：本体持久化 CRUD（实体/属性/关系/动作 + ontology 主表 + 关系边）。
 *
 * <p>SQL / RowMapper 全量搬运自 {@code OntologyRepository}（含 nextId 的
 * {@code regexp_replace ... ::bigint} 白名单表反注入）。风格保留源文件的
 * {@code SELECT *}（存量非 proposal 链路，见各 wave 裁决）。</p>
 */
@Repository
public class OntologyDao extends JdbcTemplateDaoSupport {

    private static final java.util.Set<String> ALLOWED_ID_TABLES = java.util.Set.of(
        "ecos_ontology_entity", "ecos_ontology_property", "ecos_ontology_relationship");

    private final RowMapper<OntologyEntity> ENTITY_MAPPER = (rs, rn) -> {
        OntologyEntity e = new OntologyEntity();
        e.setId(rs.getString("id"));
        e.setOntologyId(rs.getString("ontology_id"));
        e.setCode(rs.getString("code"));
        e.setName(rs.getString("name"));
        e.setDescription(rs.getString("description"));
        e.setEntityType(rs.getString("entity_type"));
        e.setDomainId(rs.getString("domain_id"));
        e.setSortOrder(rs.getInt("sort_order"));
        e.setCreatedAt(ts(rs.getTimestamp("created_at")));
        e.setUpdatedAt(ts(rs.getTimestamp("updated_at")));
        return e;
    };

    private final RowMapper<OntologyProperty> PROP_MAPPER = (rs, rn) -> {
        // V385（OW-003/OW-007）：description/unique_flag/enum_values/default_value/validation_rule/
        // ref_entity_code/max_length/min_value/max_value/primary_key_flag 已全部有列，逐列读出——
        // 此前只读 12 列，VO 声明了全字段却恒 null（「赋值后丢弃」的读侧断链）。
        OntologyProperty p = new OntologyProperty();
        p.setId(rs.getString("id"));
        p.setEntityId(rs.getString("entity_id"));
        p.setCode(rs.getString("code"));
        p.setName(rs.getString("name"));
        p.setDescription(rs.getString("description"));
        p.setPropertyType(rs.getString("property_type"));
        p.setRequiredFlag(rs.getInt("required_flag"));
        p.setSearchableFlag(rs.getInt("searchable_flag"));
        p.setUniqueFlag(rs.getInt("unique_flag"));
        p.setPrimaryKeyFlag(rs.getInt("primary_key_flag"));
        p.setSortOrder(rs.getInt("sort_order"));
        p.setEnumValues(rs.getString("enum_values"));
        p.setDefaultValue(rs.getString("default_value"));
        p.setValidationRule(rs.getString("validation_rule"));
        p.setRefEntityCode(rs.getString("ref_entity_code"));
        p.setMaxLength((Integer) rs.getObject("max_length"));
        p.setMinValue(rs.getObject("min_value") == null ? null : rs.getBigDecimal("min_value").doubleValue());
        p.setMaxValue(rs.getObject("max_value") == null ? null : rs.getBigDecimal("max_value").doubleValue());
        p.setFunctionType(rs.getString("function_type"));
        p.setFunctionExpression(rs.getString("function_expression"));
        p.setCreatedAt(ts(rs.getTimestamp("created_at")));
        return p;
    };

    private final RowMapper<OntologyRelationship> REL_MAPPER = (rs, rn) -> {
        OntologyRelationship r = new OntologyRelationship();
        r.setId(rs.getString("id"));
        r.setSourceEntityId(rs.getString("source_entity_id"));
        r.setTargetEntityId(rs.getString("target_entity_id"));
        r.setCode(rs.getString("code"));
        r.setName(rs.getString("name"));
        // V385（OW-004）：描述与映射键真实读写，不再固定空串
        r.setDescription(rs.getString("description"));
        r.setSourceKey(rs.getString("source_key"));
        r.setTargetKey(rs.getString("target_key"));
        r.setRelationshipType(rs.getString("relationship_type"));
        r.setCreatedAt(ts(rs.getTimestamp("created_at")));
        return r;
    };

    private final RowMapper<OntologyAction> ACTION_MAPPER = (rs, rn) -> {
        OntologyAction a = new OntologyAction();
        a.setId(rs.getString("id"));
        a.setEntityId(rs.getString("entity_id"));
        a.setCode(rs.getString("code"));
        a.setName(rs.getString("name"));
        a.setActionType(rs.getString("action_type"));
        a.setDescription(rs.getString("description"));
        a.setPreconditions(rs.getString("preconditions"));
        a.setEffects(rs.getString("effects"));
        a.setRuleJson(rs.getString("rule_json"));
        a.setStrategy(rs.getString("strategy"));
        a.setStatus(rs.getString("status"));
        a.setCreatedAt(ts(rs.getTimestamp("created_at")));
        a.setUpdatedAt(ts(rs.getTimestamp("updated_at")));
        return a;
    };

    private static java.time.LocalDateTime ts(Timestamp t) {
        return t != null ? t.toLocalDateTime() : null;
    }

    public String nextId(String prefix, String table) {
        if (!ALLOWED_ID_TABLES.contains(table)) {
            throw new IllegalArgumentException("ONT-000: table not allowed for id generation: " + table);
        }
        Long max = jdbcTemplate.queryForObject(
            "SELECT COALESCE(MAX(NULLIF(regexp_replace(id, '\\D', '', 'g'), '')::bigint), 500) "
                + "FROM " + table + " WHERE id LIKE ?", Long.class, prefix + "%");
        return prefix + ((max == null ? 500L : max) + 1L);
    }

    // D135（2026-11-16）：软删行（is_deleted = 1）不得再出现在读面。
    public List<OntologyEntity> findEntitiesByOntology(String ontologyId) {
        return jdbcTemplate.query(
            "SELECT * FROM ecos_ontology_entity WHERE ontology_id = ? AND is_deleted = 0 ORDER BY sort_order",
            ENTITY_MAPPER, ontologyId);
    }

    public Optional<OntologyEntity> findEntityById(String id) {
        List<OntologyEntity> list = jdbcTemplate.query(
            "SELECT * FROM ecos_ontology_entity WHERE id = ? AND is_deleted = 0", ENTITY_MAPPER, id);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    public int insertEntity(OntologyEntity entity) {
        // E11（2026-11-28）：domain_id 与 domain 双列同写——此前只写 domain_id，
        // domain 恒落 DDL 默认 'default'，实体改域后该列仍 default（双事实源分裂）。
        // domain 取 domain_id 的映射域码（无 domain_id 时保持库默认，不显式写）。
        return jdbcTemplate.update("""
            INSERT INTO ecos_ontology_entity (id, ontology_id, code, name, description, entity_type, sort_order, domain_id, domain, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?,
                    COALESCE((SELECT d.code FROM ecos_ontology.ecos_domain d WHERE d.id = ?), 'default'),
                    NOW(), NOW())
            """, entity.getId(), entity.getOntologyId(), entity.getCode(),
            entity.getName(), entity.getDescription(), entity.getEntityType(), entity.getSortOrder(),
            entity.getDomainId(), entity.getDomainId());
    }

    public int updateEntity(String id, String code, String name, String description, String entityType) {
        return jdbcTemplate.update("""
            UPDATE ecos_ontology_entity SET
                code = COALESCE(?, code),
                name = COALESCE(?, name),
                description = COALESCE(?, description),
                entity_type = COALESCE(?, entity_type),
                updated_at = NOW()
            WHERE id = ?
            """, code, name, description, entityType, id);
    }

    /**
     * E11（2026-11-28）：改域——同时写 {@code domain_id} 与它的域码到 {@code domain}，
     * 保证两列永不分裂（此前 old 列停在 'default'）。
     *
     * @param id       实体主键
     * @param domainId 目标域主键（null = 清空归属，domain 回落 'default'）
     * @return 影响行数
     */
    public int updateEntityDomain(String id, String domainId) {
        return jdbcTemplate.update("""
            UPDATE ecos_ontology_entity SET
                domain_id = ?,
                domain = COALESCE((SELECT d.code FROM ecos_ontology.ecos_domain d WHERE d.id = ?), 'default'),
                updated_at = NOW()
            WHERE id = ?
            """, domainId, domainId, id);
    }

    /** OW-010：查双列不一致的实体（domain_id 解析出的域码 ≠ domain 列）。 */
    public List<java.util.Map<String, Object>> findDomainInconsistencies(int limit) {
        return jdbcTemplate.queryForList(
            "SELECT e.id, e.domain_id, e.domain, d.code AS expected_domain "
                + "FROM ecos_ontology_entity e "
                + "LEFT JOIN ecos_ontology.ecos_domain d ON d.id = e.domain_id "
                + "WHERE e.is_deleted = 0 AND ("
                + "  (e.domain_id IS NOT NULL AND d.id IS NOT NULL AND e.domain IS DISTINCT FROM d.code)"
                + "  OR (e.domain_id IS NULL AND e.domain IS DISTINCT FROM 'default')"
                + ") ORDER BY e.id LIMIT ?", limit);
    }

    public int deleteEntity(String id) {
        return jdbcTemplate.update(
            "UPDATE ecos_ontology_entity SET is_deleted = 1, status = 'ARCHIVED', " +
            "updated_at = now(), update_by = 'system' WHERE id = ? AND is_deleted = 0", id);
    }

    public List<OntologyProperty> findPropertiesByEntity(String entityId) {
        return jdbcTemplate.query(
            "SELECT * FROM ecos_ontology_property WHERE entity_id = ? AND is_deleted = 0 ORDER BY sort_order",
            PROP_MAPPER, entityId);
    }

    public Optional<OntologyProperty> findPropertyById(String id) {
        List<OntologyProperty> list = jdbcTemplate.query(
            "SELECT * FROM ecos_ontology_property WHERE id = ? AND is_deleted = 0", PROP_MAPPER, id);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    public int insertProperty(OntologyProperty prop) {
        // V385（OW-003/OW-007）：DTO 声明的全部属性元字段均已落列，逐字段写入——
        // 此前枚举值/默认值/校验规则/引用实体/最大长度/最小最大值/描述/唯一性/主键
        // 全部「Service 赋值后丢弃」（假成功链路）。
        return jdbcTemplate.update("""
            INSERT INTO ecos_ontology_property (id, entity_id, code, name, description, property_type,
                required_flag, searchable_flag, unique_flag, primary_key_flag, sort_order,
                enum_values, default_value, validation_rule, ref_entity_code,
                max_length, min_value, max_value, function_type, function_expression, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
            """, prop.getId(), prop.getEntityId(), prop.getCode(), prop.getName(),
            prop.getDescription(), prop.getPropertyType(), prop.getRequiredFlag(), prop.getSearchableFlag(),
            prop.getUniqueFlag(), prop.getPrimaryKeyFlag(), prop.getSortOrder(),
            prop.getEnumValues(), prop.getDefaultValue(), prop.getValidationRule(), prop.getRefEntityCode(),
            prop.getMaxLength(), prop.getMinValue(), prop.getMaxValue(),
            prop.getFunctionType(), prop.getFunctionExpression());
    }

    public int updateProperty(String id, String code, String name, String description, String propertyType,
                               Integer requiredFlag, Integer searchableFlag, Integer uniqueFlag,
                               String functionType, String functionExpression) {
        // 旧签名保留兼容（调用方沿用它做部分更新）；全字段更新走 updatePropertyFull。
        // V385：description / unique_flag 自此真实落库（此前参数收下即丢弃）。
        return jdbcTemplate.update("""
            UPDATE ecos_ontology_property SET
                code = COALESCE(?, code),
                name = COALESCE(?, name),
                description = COALESCE(?, description),
                property_type = COALESCE(?, property_type),
                required_flag = COALESCE(?, required_flag),
                searchable_flag = COALESCE(?, searchable_flag),
                unique_flag = COALESCE(?, unique_flag),
                function_type = COALESCE(?, function_type),
                function_expression = COALESCE(?, function_expression),
                updated_at = NOW()
            WHERE id = ? AND is_deleted = 0
            """, code, name, description, propertyType, requiredFlag, searchableFlag, uniqueFlag,
            functionType, functionExpression, id);
    }

    /**
     * V385（OW-003/OW-007）：全字段更新重载——属性编辑器提交的全部元字段逐列落库。
     * <p>null = 不改（COALESCE）；0/null 的布尔标志按「未设置」处理，避免把存量值覆盖为 0。</p>
     */
    public int updatePropertyFull(String id, OntologyProperty prop) {
        return jdbcTemplate.update("""
            UPDATE ecos_ontology_property SET
                code = COALESCE(?, code),
                name = COALESCE(?, name),
                description = COALESCE(?, description),
                property_type = COALESCE(?, property_type),
                required_flag = COALESCE(?, required_flag),
                searchable_flag = COALESCE(?, searchable_flag),
                unique_flag = COALESCE(?, unique_flag),
                primary_key_flag = COALESCE(?, primary_key_flag),
                enum_values = COALESCE(?, enum_values),
                default_value = COALESCE(?, default_value),
                validation_rule = COALESCE(?, validation_rule),
                ref_entity_code = COALESCE(?, ref_entity_code),
                max_length = COALESCE(?, max_length),
                min_value = COALESCE(?, min_value),
                max_value = COALESCE(?, max_value),
                function_type = COALESCE(?, function_type),
                function_expression = COALESCE(?, function_expression),
                updated_at = NOW()
            WHERE id = ? AND is_deleted = 0
            """, prop.getCode(), prop.getName(), prop.getDescription(), prop.getPropertyType(),
            prop.getRequiredFlag() == 0 ? null : prop.getRequiredFlag(),
            prop.getSearchableFlag() == 0 ? null : prop.getSearchableFlag(),
            prop.getUniqueFlag() == 0 ? null : prop.getUniqueFlag(),
            prop.getPrimaryKeyFlag() == 0 ? null : prop.getPrimaryKeyFlag(),
            prop.getEnumValues(), prop.getDefaultValue(), prop.getValidationRule(), prop.getRefEntityCode(),
            prop.getMaxLength(), prop.getMinValue(), prop.getMaxValue(),
            prop.getFunctionType(), prop.getFunctionExpression(), id);
    }

    public int deleteProperty(String id) {
        return jdbcTemplate.update(
            "UPDATE ecos_ontology_property SET is_deleted = 1, status = 'ARCHIVED', " +
            "update_time = now(), update_by = 'system' WHERE id = ? AND is_deleted = 0", id);
    }

    public int deletePropertiesByEntity(String entityId) {
        return jdbcTemplate.update(
            "UPDATE ecos_ontology_property SET is_deleted = 1, status = 'ARCHIVED', " +
            "update_time = now(), update_by = 'system' WHERE entity_id = ? AND is_deleted = 0", entityId);
    }

    public List<OntologyRelationship> findRelationshipsByEntity(String entityId) {
        return jdbcTemplate.query(
            "SELECT * FROM ecos_ontology_relationship WHERE (source_entity_id = ? OR target_entity_id = ?) "
                + "AND is_deleted = 0",
            REL_MAPPER, entityId, entityId);
    }

    public List<OntologyRelationship> findAllRelationships() {
        return jdbcTemplate.query(
            "SELECT * FROM ecos_ontology_relationship WHERE is_deleted = 0", REL_MAPPER);
    }

    public Optional<OntologyRelationship> findRelationshipById(String id) {
        List<OntologyRelationship> list = jdbcTemplate.query(
            "SELECT * FROM ecos_ontology_relationship WHERE id = ? AND is_deleted = 0", REL_MAPPER, id);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    public int insertRelationship(OntologyRelationship rel) {
        // V385（OW-004）：描述与映射键真实落库（此前前端固定空串，语义丢失）。
        return jdbcTemplate.update("""
            INSERT INTO ecos_ontology_relationship (id, source_entity_id, target_entity_id, code, name,
                description, source_key, target_key, relationship_type, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
            """, rel.getId(), rel.getSourceEntityId(), rel.getTargetEntityId(),
            rel.getCode(), rel.getName(), rel.getDescription(), rel.getSourceKey(), rel.getTargetKey(),
            rel.getRelationshipType());
    }

    /** V385（OW-004）：关系全字段更新（名称/描述/类型/映射键）。 */
    public int updateRelationship(String id, String name, String description, String relationshipType,
                                  String sourceKey, String targetKey) {
        return jdbcTemplate.update("""
            UPDATE ecos_ontology_relationship SET
                name = COALESCE(?, name),
                description = COALESCE(?, description),
                relationship_type = COALESCE(?, relationship_type),
                source_key = COALESCE(?, source_key),
                target_key = COALESCE(?, target_key),
                update_time = NOW()
            WHERE id = ? AND is_deleted = 0
            """, name, description, relationshipType, sourceKey, targetKey, id);
    }

    // D134（2026-11-16）：关系表的时间列是 update_time，没有 updated_at
    // （V327 只给 ecos_control 镜像补了 create_time/update_time；实体表才有 updated_at）。
    public int deleteRelationship(String id) {
        return jdbcTemplate.update(
            "UPDATE ecos_ontology_relationship SET is_deleted = 1, status = 'ARCHIVED', " +
            "update_time = now(), update_by = 'system' WHERE id = ? AND is_deleted = 0", id);
    }

    public int deleteRelationshipsByEntity(String entityId) {
        return jdbcTemplate.update(
            "UPDATE ecos_ontology_relationship SET is_deleted = 1, status = 'ARCHIVED', " +
            "update_time = now(), update_by = 'system' " +
            "WHERE (source_entity_id = ? OR target_entity_id = ?) AND is_deleted = 0",
            entityId, entityId);
    }

    // ═══════════ OntologyAction CRUD —— 落 action_definition（V200 形态）═══════════
    // 2026-11-17 D125：这七个方法原为「V200 已 DROP ecos_ontology_action ⇒ 保签名 no-op」
    // 的空桩（读返空 / 写返 0）。后果是**写入假成功**：OntologyActionService 不看返回值，
    // 接口一律 200 而库中零行（实测 ecos_ontology.action_definition = 0 行，
    // 而 ecos_control.ecos_ontology_action 残留 3 行旧数据）。
    //
    // V200 的目标形态是 action_definition(id, code, name, type, config jsonb, created_at)，
    // 已由 ActionTypeDao 写入过。本类这些方法改为**真读写同一张表**，字段映射：
    //   code        ←→ code
    //   name        ←→ name
    //   actionType  ←→ type        （V200 的 type 是 action 类型槽）
    //   entityId / description / preconditions / effects / ruleJson / strategy / status
    //               ──→ 无独立列，序列化进 config jsonb（保留全量语义，不静默丢弃）
    // 反向读出时把这些键还原到 POJO，保证写进去什么读出来就是什么。

    private static final String ACTION_COLUMNS = "id, code, name, type, config, created_at";

    /** JSON 序列化（action_definition.config 的扩展键读写）。 */
    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /** action_definition 行 → OntologyAction（config 里的扩展键还原到 POJO）。 */
    private static final RowMapper<OntologyAction> ACTION_ROW_MAPPER = (rs, rowNum) -> {
        OntologyAction a = new OntologyAction();
        a.setId(rs.getString("id"));
        a.setCode(rs.getString("code"));
        a.setName(rs.getString("name"));
        a.setActionType(rs.getString("type"));
        Timestamp created = rs.getTimestamp("created_at");
        if (created != null) a.setCreatedAt(created.toLocalDateTime());
        String config = rs.getString("config");
        if (config != null && !config.isBlank()) {
            try {
                Map<String, Object> cfg = MAPPER.readValue(config, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
                a.setEntityId(str(cfg.get("entityId")));
                a.setDescription(str(cfg.get("description")));
                a.setPreconditions(str(cfg.get("preconditions")));
                a.setEffects(str(cfg.get("effects")));
                a.setRuleJson(str(cfg.get("ruleJson")));
                a.setStrategy(str(cfg.get("strategy")));
                a.setStatus(str(cfg.get("status")));
            } catch (Exception ignore) {
                // config 非本类写入的形态（如 ActionTypeDao 存的纯 preconditions JSON）——
                // 不当错误处理，读出的扩展字段留空即可（读不崩 > 读得全）。
            }
        }
        return a;
    };

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    public List<OntologyAction> findActionsByEntity(String entityId) {
        // entityId 无独立列 —— 在 config jsonb 内按 ->>'entityId' 过滤
        return jdbcTemplate.query(
                "SELECT " + ACTION_COLUMNS + " FROM ecos_ontology.action_definition "
                        + "WHERE config ->> 'entityId' = ? ORDER BY created_at DESC",
                ACTION_ROW_MAPPER, entityId);
    }

    public List<OntologyAction> findAllActions() {
        return jdbcTemplate.query(
                "SELECT " + ACTION_COLUMNS + " FROM ecos_ontology.action_definition ORDER BY created_at DESC",
                ACTION_ROW_MAPPER);
    }

    public Optional<OntologyAction> findActionById(String id) {
        return jdbcTemplate.query(
                "SELECT " + ACTION_COLUMNS + " FROM ecos_ontology.action_definition WHERE id = ?",
                ACTION_ROW_MAPPER, id).stream().findFirst();
    }

    public int insertAction(OntologyAction action) {
        if (action == null || action.getId() == null || action.getId().isBlank()) {
            return 0;
        }
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("entityId", action.getEntityId());
        cfg.put("description", action.getDescription());
        cfg.put("preconditions", action.getPreconditions());
        cfg.put("effects", action.getEffects());
        cfg.put("ruleJson", action.getRuleJson());
        cfg.put("strategy", action.getStrategy());
        cfg.put("status", action.getStatus());
        cfg.values().removeIf(java.util.Objects::isNull);
        return jdbcTemplate.update(
                "INSERT INTO ecos_ontology.action_definition (id, code, name, type, config, created_at) "
                        + "VALUES (?, ?, ?, ?, ?::jsonb, NOW())",
                action.getId(), action.getCode(), action.getName(),
                action.getActionType() == null ? "CUSTOM" : action.getActionType(),
                toJson(cfg));
    }

    public int updateAction(String id, String code, String name, String actionType,
                            String description, String preconditions, String effects,
                            String ruleJson, String strategy, String status) {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("description", description);
        cfg.put("preconditions", preconditions);
        cfg.put("effects", effects);
        cfg.put("ruleJson", ruleJson);
        cfg.put("strategy", strategy);
        cfg.put("status", status);
        cfg.values().removeIf(java.util.Objects::isNull);
        return jdbcTemplate.update(
                "UPDATE ecos_ontology.action_definition SET code = COALESCE(?, code), "
                        + "name = COALESCE(?, name), type = COALESCE(?, type), "
                        + "config = config || ?::jsonb WHERE id = ?",
                code, name, actionType, toJson(cfg), id);
    }

    public int deleteAction(String id) {
        return jdbcTemplate.update("DELETE FROM ecos_ontology.action_definition WHERE id = ?", id);
    }

    public int deleteActionsByEntity(String entityId) {
        return jdbcTemplate.update(
                "DELETE FROM ecos_ontology.action_definition WHERE config ->> 'entityId' = ?", entityId);
    }

    private static String toJson(Map<String, Object> m) {
        try {
            return MAPPER.writeValueAsString(m);
        } catch (Exception e) {
            return "{}";
        }
    }

    public List<OntologyEntity> findEntitiesByDomain(String domainCode) {
        return jdbcTemplate.query(
            "SELECT e.* FROM ecos_ontology_entity e " +
            "INNER JOIN ecos_ontology.ecos_domain d ON e.domain_id = d.id " +
            "WHERE d.code = ? AND e.is_deleted = 0 ORDER BY e.sort_order",
            ENTITY_MAPPER, domainCode);
    }

    public List<OntologyEntity> findAllEntities() {
        return jdbcTemplate.query(
            "SELECT * FROM ecos_ontology_entity WHERE is_deleted = 0 ORDER BY sort_order", ENTITY_MAPPER);
    }

    public List<Map<String, Object>> findAllRelationshipEdges() {
        var mapper = (RowMapper<Map<String, Object>>)(rs, rn) -> {
            var m = new LinkedHashMap<String, Object>();
            m.put("source", rs.getString("source_entity_id"));
            m.put("target", rs.getString("target_entity_id"));
            m.put("code", rs.getString("code"));
            return m;
        };
        return jdbcTemplate.query(
            "SELECT source_entity_id, target_entity_id, code FROM ecos_ontology_relationship WHERE is_deleted = 0",
            mapper);
    }

    // ═══════════════ Ontology CRUD (ecos_ontology 表 —— V200 已 DROP) ═══════════════════
    // V200 治理把旧的本体主表 ecos_ontology 并入域表 ecos_ontology.ecos_domain（D132）。
    // 前端 (OntologyWorkbenchLayout / useOntologyData) 在 T8 已把 /ecos/ontologies
    // 降级为「域兜底源」，权威域源是 /api/v1/ontology/domains。此主表 CRUD 无实存读源，
    // 读路径返回空以保页面健康（不抛 relation-does-not-exist 500），写路径 no-op。
    // 组世代：如后续需单体业务能力，应改读 ecos_ontology.ecos_domain 或回 = E fetchOntologies 路径。

    public List<Map<String, Object>> findAllOntologies() {
        // V200: 表已 DROP，无实存源 —— 返回空列表（前端仅作域兜底，权威域源见 /ontology/domains）
        return java.util.Collections.emptyList();
    }

    public Map<String, Object> findOntologyById(String id) {
        // V200: 表已 DROP —— 无实存源
        return null;
    }

    public int insertOntology(String id, String code, String name, String description) {
        // V200: 表已 DROP —— no-op（主表概念并入域表，本路径无写源）
        return 0;
    }

    public int updateOntology(String id, String name, String description, String status) {
        // V200: 表已 DROP —— no-op
        return 0;
    }

    public int deleteOntology(String id) {
        // V200: 表已 DROP —— no-op
        return 0;
    }

    public List<Map<String, Object>> findRelationshipsByOntology(String ontologyId) {
        String sql = "SELECT r.id, r.source_entity_id, r.target_entity_id, r.code, r.name, r.relationship_type, r.created_at " +
                     "FROM ecos_ontology_relationship r " +
                     "JOIN ecos_ontology_entity se ON r.source_entity_id = se.id " +
                     "WHERE se.ontology_id = ? AND se.is_deleted = 0 AND r.is_deleted = 0 " +
                     "ORDER BY r.created_at DESC";
        return jdbcTemplate.queryForList(sql, ontologyId);
    }
}
