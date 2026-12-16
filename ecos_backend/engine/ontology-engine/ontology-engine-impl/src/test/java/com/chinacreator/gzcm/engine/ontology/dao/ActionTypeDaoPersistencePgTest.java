package com.chinacreator.gzcm.engine.ontology.dao;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.chinacreator.gzcm.engine.ontology.model.ActionType;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ActionTypeDao 写保真验收（真实 PG 往返，2026-12-16）。
 *
 * <p>背景：修复前 create 把 description→code、objectTypeId→type、preconditions→config 错位写，
 * update 只 UPDATE name。本测试锁定修复后的口径：</p>
 * <ul>
 *   <li>create → 回读：code/name/type/config 四列保真，config 内 legacy 键可还原；</li>
 *   <li>updateActionTypeFull：四列（config 结构）全字段生效；</li>
 *   <li>legacy 行（config 键形不同/非法 JSON）读取不抛错；</li>
 *   <li>delete 行数 = 1。</li>
 * </ul>
 *
 * <p>DAO SQL 用裸表名 {@code action_definition}，故连接 URL 显式带
 * {@code currentSchema=ecos_ontology,public} 对齐运行期 search_path。</p>
 */
class ActionTypeDaoPersistencePgTest {

    private static JdbcTemplate jdbc;
    private static final String PREFIX = "act_probe_" + UUID.randomUUID().toString().substring(0, 8) + "_";

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[ActionTypeDaoPersistencePgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    static class RealDaoTest extends ActionTypeDao {
        RealDaoTest(JdbcTemplate jt) {
            this.jdbcTemplate = jt;
        }
    }

    static ActionTypeDao dao() {
        return new RealDaoTest(jdbc);
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man?currentSchema=ecos_ontology,public",
                "postgres", "postgres"));
        cleanup();
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) cleanup();
    }

    private static void cleanup() {
        jdbc.update("DELETE FROM action_definition WHERE id LIKE ?", PREFIX + "%");
    }

    private static ActionType newBody(String suffix) {
        ActionType body = new ActionType();
        body.setId(PREFIX + suffix);
        body.setName("探针动作_" + suffix);
        body.setCode("probe_action_" + suffix);
        body.setConfig("{\"objectTypeId\":\"ent002\",\"description\":\"探针描述\","
            + "\"preconditions\":[{\"field\":\"status\",\"op\":\"eq\",\"value\":\"ACTIVE\"}],"
            + "\"auditRequired\":true,\"enabled\":true}");
        return body;
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("创建 → 回读：code/name/type/config 四列保真（type 恒为短码 ACTION）")
    void createThenReadBack() {
        ActionTypeDao dao = dao();
        ActionType body = newBody("create");
        dao.createActionType(body);

        Optional<ActionType> loaded = dao.getActionType(body.getId());
        assertTrue(loaded.isPresent(), "回读必须命中");
        ActionType act = loaded.get();
        assertEquals("probe_action_create", act.getCode(), "code 独立落列，不得被 description 顶替");
        assertEquals("探针动作_create", act.getName());
        assertEquals("探针描述", act.getDescription(), "description 由 config 还原");
        assertEquals("ent002", act.getObjectTypeId(), "objectTypeId 由 config 还原（不落 type 列）");
        assertNotNull(act.getPreconditions(), "preconditions 由 config 数组还原");
        assertTrue(act.getPreconditions().contains("\"status\""));
        assertEquals(Boolean.TRUE, act.getAuditRequired());
        assertEquals(Boolean.TRUE, act.getEnabled());
        String type = jdbc.queryForObject(
            "SELECT type FROM action_definition WHERE id = ?", String.class, body.getId());
        assertEquals("ACTION", type, "type 列只存短码，列宽 VARCHAR(16)");
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("updateActionTypeFull：name/code/config 全字段生效")
    void updateFullFields() {
        ActionTypeDao dao = dao();
        ActionType body = newBody("update");
        dao.createActionType(body);

        dao.updateActionTypeFull(body.getId(), "改名动作", "probe_action_renamed", "ACTION",
            "{\"objectTypeId\":\"ent003\",\"description\":\"新描述\",\"enabled\":false}");

        ActionType act = dao.getActionType(body.getId()).orElseThrow();
        assertEquals("改名动作", act.getName());
        assertEquals("probe_action_renamed", act.getCode());
        assertEquals("新描述", act.getDescription());
        assertEquals("ent003", act.getObjectTypeId());
        assertEquals(Boolean.FALSE, act.getEnabled());
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("legacy 字段合并更新（旧签名转调）：description/objectTypeId 落 config")
    void legacyMergeUpdate() {
        ActionTypeDao dao = dao();
        ActionType body = newBody("legacy");
        dao.createActionType(body);

        dao.updateActionType(body.getId(), "旧签名动作", "旧描述", "ent001",
            "[{\"field\":\"a\",\"op\":\"eq\",\"value\":1}]", null, null, null);

        ActionType act = dao.getActionType(body.getId()).orElseThrow();
        assertEquals("旧签名动作", act.getName());
        assertEquals("旧描述", act.getDescription());
        assertEquals("ent001", act.getObjectTypeId());
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("存量行容错：config 非法 JSON / 键形不同 读取不抛")
    void legacyRowTolerance() {
        String badId = PREFIX + "badjson";
        String oddId = PREFIX + "oddjson";
        jdbc.update("INSERT INTO action_definition (id, code, name, type, config, created_at) "
            + "VALUES (?, 'legacy_bad', '坏配置行', 'WORKFLOW', '\"not-an-object\"'::jsonb, NOW())", badId);
        jdbc.update("INSERT INTO action_definition (id, code, name, type, config, created_at) "
            + "VALUES (?, 'legacy_odd', '异形键行', 'WORKFLOW', '{\"entityId\":\"ent001\",\"ruleJson\":\"{}\"}'::jsonb, NOW())",
            oddId);

        ActionType bad = dao().getActionType(badId).orElseThrow();
        assertEquals("legacy_bad", bad.getCode());
        assertNull(bad.getObjectTypeId(), "非法 JSON 降级 null 不抛");

        ActionType odd = dao().getActionType(oddId).orElseThrow();
        assertEquals("legacy_odd", odd.getCode());
        assertNull(odd.getDescription(), "异形键缺 description 即 null");
        assertNotNull(dao().listActionTypes(null), "列表接口必须容错全部存量行");
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("删除：受影响行数 = 1，重复删除 = 0")
    void deleteRows() {
        ActionTypeDao dao = dao();
        ActionType body = newBody("delete");
        dao.createActionType(body);

        assertEquals(1, dao.deleteActionType(body.getId()));
        assertEquals(0, dao.deleteActionType(body.getId()));
        assertTrue(dao.getActionType(body.getId()).isEmpty());
    }
}
