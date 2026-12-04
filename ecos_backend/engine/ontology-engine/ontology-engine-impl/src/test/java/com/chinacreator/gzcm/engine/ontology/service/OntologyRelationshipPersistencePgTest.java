package com.chinacreator.gzcm.engine.ontology.service;

import com.chinacreator.gzcm.engine.ontology.dao.OntologyDao;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipSaveDTO;
import com.chinacreator.gzcm.engine.ontology.dto.OntologyRelationshipVO;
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
 * OW-004 验收测试 — 关系类型/基数/映射信息一致性（<b>真实 PG 往返</b>）。
 */
class OntologyRelationshipPersistencePgTest {

    private static JdbcTemplate jdbc;
    private static final String SRC = "ent-ow004s-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String TGT = "ent-ow004t-" + UUID.randomUUID().toString().substring(0, 8);

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[OntologyRelationshipPersistencePgTest] PG 不可达，整类跳过: " + e.getMessage());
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
        for (String id : new String[]{SRC, TGT}) {
            jdbc.update("INSERT INTO ecos_control.ecos_ontology_entity "
                    + "(id, ontology_id, code, name, entity_type, sort_order, created_at) "
                    + "VALUES (?, 'ont-ow004', ?, ?, 'MASTER', 1, now())", id, id, id);
        }
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) cleanup();
    }

    private static void cleanup() {
        jdbc.update("DELETE FROM ecos_control.ecos_ontology_relationship WHERE source_entity_id IN (?, ?) "
                + "OR target_entity_id IN (?, ?)", SRC, TGT, SRC, TGT);
        jdbc.update("DELETE FROM ecos_control.ecos_ontology_entity WHERE id IN (?, ?)", SRC, TGT);
    }

    private static OntologyRelationshipSaveDTO dto(String type) {
        OntologyRelationshipSaveDTO dto = new OntologyRelationshipSaveDTO();
        dto.setTargetEntityId(TGT);
        dto.setCode("rel-" + type.toLowerCase());
        dto.setName("关系-" + type);
        dto.setRelationshipType(type);
        dto.setDescription("订单归属客户（含生效区间）");
        dto.setSourceKey("customer_id");
        dto.setTargetKey("id");
        return dto;
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("四种基本关系类型各自创建并回读类型/描述/映射键（OW-004）")
    void fourTypesRoundTrip() {
        OntologyService svc = service();
        for (String type : new String[]{"ONE_TO_ONE", "ONE_TO_MANY", "MANY_TO_ONE", "MANY_TO_MANY"}) {
            OntologyRelationshipVO created = svc.createRelationship(SRC, dto(type));
            assertNotNull(created, "创建失败: " + type);
            OntologyRelationshipVO loaded = svc.findRelationshipVO(created.getId());
            assertNotNull(loaded, "回读缺失: " + type);
            assertEquals(type, loaded.getRelationshipType(), "类型必须保真: " + type);
            assertEquals("订单归属客户（含生效区间）", loaded.getDescription(), "描述不得丢失: " + type);
            assertEquals("customer_id", loaded.getSourceKey(), "sourceKey 不得丢失: " + type);
            assertEquals("id", loaded.getTargetKey(), "targetKey 不得丢失: " + type);
        }
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("未知关系类型 → ONT-030 显式拒绝，不落库（OW-004）")
    void unknownTypeRejectedNoRow() {
        long before = jdbc.queryForObject(
                "SELECT COUNT(1) FROM ecos_control.ecos_ontology_relationship WHERE source_entity_id = ?",
                Long.class, SRC);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service().createRelationship(SRC, dto("WEIRD_TYPE")));
        assertTrue(ex.getMessage().startsWith("ONT-030"));
        long after = jdbc.queryForObject(
                "SELECT COUNT(1) FROM ecos_control.ecos_ontology_relationship WHERE source_entity_id = ?",
                Long.class, SRC);
        assertEquals(before, after, "非法类型必须零落库");
    }
}
