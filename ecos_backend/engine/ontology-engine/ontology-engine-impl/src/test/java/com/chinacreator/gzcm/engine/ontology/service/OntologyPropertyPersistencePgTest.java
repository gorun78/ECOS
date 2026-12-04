package com.chinacreator.gzcm.engine.ontology.service;

import com.chinacreator.gzcm.engine.ontology.dao.OntologyDao;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyPropertySaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyPropertyVO;
import com.chinacreator.gzcm.engine.ontology.model.OntologyEntity;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyMappingStore;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * OW-003 / OW-007 验收测试 — 属性全字段持久化（<b>真实 PG 往返</b>）。
 *
 * <p>验收断言：</p>
 * <ul>
 *   <li>创建后回读：描述/枚举/默认值/校验规则/引用实体/最大长度/最小值/最大值全部一致；</li>
 *   <li>主键与唯一性独立设置、独立回读（uniqueFlag=1 不得变成主键）；</li>
 *   <li>修改（updatePropertyFull）后重新加载信息完整；</li>
 *   <li>空串清空描述可生效。</li>
 * </ul>
 */
class OntologyPropertyPersistencePgTest {

    private static JdbcTemplate jdbc;
    private static final String ENT = "ent-ow003-" + UUID.randomUUID().toString().substring(0, 8);

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[OntologyPropertyPersistencePgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    static class RealDaoTest extends OntologyDao {
        RealDaoTest(JdbcTemplate jt) {
            this.jdbcTemplate = jt;
        }
    }

    static OntologyService service() {
        return new OntologyService(new OntologyRepository(new RealDaoTest(jdbc)), new OntologyMappingStore());
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
        cleanup();
        jdbc.update("INSERT INTO ecos_control.ecos_ontology_entity "
                + "(id, ontology_id, code, name, entity_type, sort_order, created_at) "
                + "VALUES (?, 'ont-ow003', 'ow003e', 'OW003实体', 'MASTER', 1, now())", ENT);
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) cleanup();
    }

    private static void cleanup() {
        jdbc.update("DELETE FROM ecos_control.ecos_ontology_property WHERE entity_id = ?", ENT);
        jdbc.update("DELETE FROM ecos_control.ecos_ontology_entity WHERE id = ?", ENT);
    }

    private static OntologyPropertySaveDTO fullDto() {
        OntologyPropertySaveDTO dto = new OntologyPropertySaveDTO();
        dto.setCode("amount");
        dto.setName("金额");
        dto.setDescription("订单金额（含税）");
        dto.setPropertyType("DECIMAL");
        dto.setRequiredFlag(1);
        dto.setSearchableFlag(1);
        dto.setUniqueFlag(1);        // 唯一
        dto.setPrimaryKeyFlag(0);    // 但非主键 —— OW-003 语义分离
        dto.setEnumValues("[\"A\",\"B\"]");
        dto.setDefaultValue("0");
        dto.setValidationRule("min:0,max:999999");
        dto.setRefEntityCode("Order");
        dto.setMaxLength(64);
        dto.setMinValue(0.0);
        dto.setMaxValue(999999.0);
        dto.setFunctionType("SUM");
        dto.setFunctionExpression("amount * rate");
        return dto;
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("创建属性 → 回读：全部 9 个元字段一致（OW-007）")
    void createThenReadBackFullFields() {
        OntologyPropertyVO created = service().createProperty(ENT, fullDto());
        assertNotNull(created);
        OntologyPropertyVO loaded = service().findPropertyVO(created.getId());
        assertNotNull(loaded, "回读必须命中");
        assertEquals("订单金额（含税）", loaded.getDescription());
        assertEquals("[\"A\",\"B\"]", loaded.getEnumValues());
        assertEquals("0", loaded.getDefaultValue());
        assertEquals("min:0,max:999999", loaded.getValidationRule());
        assertEquals("Order", loaded.getRefEntityCode());
        assertEquals(64, loaded.getMaxLength());
        assertEquals(0.0, loaded.getMinValue());
        assertEquals(999999.0, loaded.getMaxValue());
        assertEquals("SUM", loaded.getFunctionType());
        assertEquals("amount * rate", loaded.getFunctionExpression());
        assertEquals("DECIMAL", loaded.getPropertyType());
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("uniqueFlag=1 但 primaryKeyFlag=0：唯一性不转主键（OW-003）")
    void uniqueIsNotPrimaryKey() {
        OntologyPropertyVO created = service().createProperty(ENT, fullDto());
        OntologyPropertyVO loaded = service().findPropertyVO(created.getId());
        assertEquals(1, loaded.getUniqueFlag(), "唯一性必须回读为 1");
        assertEquals(0, loaded.getPrimaryKeyFlag(), "主键必须回读为 0（禁转换）");
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("全字段更新 → 回读一致；空串可清空描述")
    void updateFullThenReadBack() {
        OntologyPropertyVO created = service().createProperty(ENT, fullDto());
        OntologyPropertySaveDTO patch = new OntologyPropertySaveDTO();
        patch.setDescription("");             // 清空
        patch.setPrimaryKeyFlag(1);           // 改主键
        patch.setMaxLength(128);
        patch.setValidationRule("max:128");
        OntologyPropertyVO updated = service().updatePropertyOwned(ENT, created.getId(), patch);
        assertNotNull(updated);
        assertEquals("", updated.getDescription(), "空串必须清空描述");
        assertEquals(1, updated.getPrimaryKeyFlag(), "主键修改必须落库");
        assertEquals(128, updated.getMaxLength());
        assertEquals("max:128", updated.getValidationRule());
        // 其余未提交字段保持原值
        assertEquals("[\"A\",\"B\"]", updated.getEnumValues());
        assertEquals("Order", updated.getRefEntityCode());
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("OW-010：双列漂移行被一致性检查捕获，写侧改域后自动消除")
    void domainDualColumnConsistency() {
        // 构造漂移：domain_id = 某真实域 id，domain 列故意写错
        String domainId = jdbc.queryForObject(
                "SELECT id FROM ecos_ontology.ecos_domain ORDER BY id LIMIT 1", String.class);
        org.junit.jupiter.api.Assumptions.assumeTrue(domainId != null, "无可用域行，跳过");
        String code = jdbc.queryForObject(
                "SELECT code FROM ecos_ontology.ecos_domain WHERE id = ?", String.class, domainId);

        String ent2 = "ent-ow010-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            jdbc.update("INSERT INTO ecos_control.ecos_ontology_entity "
                    + "(id, ontology_id, code, name, entity_type, sort_order, domain_id, domain, created_at) "
                    + "VALUES (?, 'ont-ow010', 'ow010e', 'OW010实体', 'MASTER', 1, ?, 'default-mismatch', now())",
                    ent2, domainId);

            var inconsistent = service().findDomainInconsistencies(500);
            assertTrue(inconsistent.stream().anyMatch(r -> ent2.equals(String.valueOf(r.get("id")))),
                    "漂移行必须被捕获: " + inconsistent);

            // 写侧改域 → 双列归一，漂移消除
            service().updateEntityDomainOwned("ont-ow010", ent2, domainId);
            var after = service().findDomainInconsistencies(500);
            assertFalse(after.stream().anyMatch(r -> ent2.equals(String.valueOf(r.get("id")))),
                    "改域后不得再漂移");
            String dom = jdbc.queryForObject(
                    "SELECT domain FROM ecos_control.ecos_ontology_entity WHERE id = ?", String.class, ent2);
            assertEquals(code, dom, "domain 列必须等于域码");
        } finally {
            jdbc.update("DELETE FROM ecos_control.ecos_ontology_entity WHERE id = ?", ent2);
        }
    }
}
