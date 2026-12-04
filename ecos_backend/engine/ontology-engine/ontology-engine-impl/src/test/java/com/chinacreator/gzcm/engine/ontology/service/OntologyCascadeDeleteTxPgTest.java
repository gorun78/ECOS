package com.chinacreator.gzcm.engine.ontology.service;

import com.chinacreator.gzcm.engine.ontology.dao.OntologyDao;
import com.chinacreator.gzcm.engine.ontology.model.OntologyEntity;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyMappingStore;
import com.chinacreator.gzcm.engine.ontology.repository.OntologyRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * OW-006 验收测试 — 实体级联删除的事务原子性（<b>真实 PG 故障注入</b>）。
 *
 * <p>验证口径：级联 4 步（属性/关系/动作/实体）在同一 {@link TransactionTemplate} 事务内，
 * 任意中间步骤失败必须整体回滚 —— 不存在「属性已软删、实体仍 ACTIVE」的半删状态。</p>
 *
 * <p>注入方式：{@link FaultInjectingRepository} 让第 3 步（deleteActionsByEntity）抛
 * {@link IllegalStateException}，然后断言前两步的软删效果被回滚（实查 DB 的 is_deleted 列）。</p>
 *
 * <p>依赖真实 PG（127.0.0.1:5432/sys_man）；不可达时整类跳过并打印原因
 * （与仓库既有 DecisionLedgerServicePgTest 同口径，不伪造绿）。</p>
 */
class OntologyCascadeDeleteTxPgTest {

    private static JdbcTemplate jdbc;
    private static final String ENT = "ent-ow006-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String ENT2 = "ent-ow006ok-" + UUID.randomUUID().toString().substring(0, 8);

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[OntologyCascadeDeleteTxPgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
        cleanup();
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) cleanup();
    }

    private static void cleanup() {
        jdbc.update("DELETE FROM ecos_control.ecos_ontology_property WHERE entity_id IN (?, ?)", ENT, ENT2);
        jdbc.update("DELETE FROM ecos_control.ecos_ontology_entity WHERE id IN (?, ?)", ENT, ENT2);
    }

    /** 真实 DAO（测试装配 jdbcTemplate）。 */
    static class RealDaoTest extends OntologyDao {
        RealDaoTest(JdbcTemplate jt) {
            this.jdbcTemplate = jt;
        }
    }

    /** 故障注入仓库：第 3 步删除动作抛异常。 */
    static class FaultInjectingRepository extends OntologyRepository {
        private final OntologyRepository delegate;
        FaultInjectingRepository(OntologyRepository delegate) {
            super(new RealDaoTest(null));
            this.delegate = delegate;
        }
        @Override public Optional<OntologyEntity> findEntityById(String id) {
            return delegate.findEntityById(id);
        }
        @Override public int deletePropertiesByEntity(String entityId) {
            return delegate.deletePropertiesByEntity(entityId);
        }
        @Override public int deleteRelationshipsByEntity(String entityId) {
            return delegate.deleteRelationshipsByEntity(entityId);
        }
        @Override public int deleteActionsByEntity(String entityId) {
            throw new IllegalStateException("OW-006 故障注入：第 3 步删除动作失败");
        }
    }

    private OntologyRepository realRepo() {
        return new OntologyRepository(new RealDaoTest(jdbc));
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("级联删除第 3 步失败 → 第 1/2 步软删全部回滚（无半删状态）")
    void cascadeRollbackOnMidStepFailure() {
        String prop = "prop-ow006-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            jdbc.update("INSERT INTO ecos_control.ecos_ontology_entity "
                    + "(id, ontology_id, code, name, entity_type, sort_order, created_at) "
                    + "VALUES (?, 'ont-ow006', 'ow006e', 'OW006实体', 'MASTER', 1, now())", ENT);
            jdbc.update("INSERT INTO ecos_control.ecos_ontology_property "
                    + "(id, entity_id, code, name, property_type, required_flag, searchable_flag, sort_order, created_at) "
                    + "VALUES (?, ?, 'ow006p', 'OW006属性', 'STRING', 0, 0, 1, now())", prop, ENT);

            OntologyService service = new OntologyService(
                    new FaultInjectingRepository(realRepo()), new OntologyMappingStore());

            assertThrows(Exception.class, () -> tx().execute(status -> service.deleteEntity(ENT)),
                    "第 3 步故障必须传播");

            Integer propDeleted = jdbc.queryForObject(
                    "SELECT is_deleted FROM ecos_control.ecos_ontology_property WHERE id = ?", Integer.class, prop);
            Integer entDeleted = jdbc.queryForObject(
                    "SELECT is_deleted FROM ecos_control.ecos_ontology_entity WHERE id = ?", Integer.class, ENT);
            assertEquals(0, propDeleted, "OW-006：属性软删必须回滚（无半删）");
            assertEquals(0, entDeleted, "OW-006：实体软删必须回滚");
        } finally {
            jdbc.update("DELETE FROM ecos_control.ecos_ontology_property WHERE entity_id = ?", ENT);
            jdbc.update("DELETE FROM ecos_control.ecos_ontology_entity WHERE id = ?", ENT);
        }
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("级联删除全步骤成功 → 4 层软删提交 + 重复删除幂等返回 false")
    void cascadeAllStepsCommit() {
        String prop2 = "prop-ow006ok-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            jdbc.update("INSERT INTO ecos_control.ecos_ontology_entity "
                    + "(id, ontology_id, code, name, entity_type, sort_order, created_at) "
                    + "VALUES (?, 'ont-ow006', 'ow006ok', 'OW006成功实体', 'MASTER', 1, now())", ENT2);
            jdbc.update("INSERT INTO ecos_control.ecos_ontology_property "
                    + "(id, entity_id, code, name, property_type, required_flag, searchable_flag, sort_order, created_at) "
                    + "VALUES (?, ?, 'ow006okp', 'OW006成功属性', 'STRING', 0, 0, 1, now())", prop2, ENT2);

            OntologyService service = new OntologyService(realRepo(), new OntologyMappingStore());

            Boolean ok = tx().execute(status -> service.deleteEntity(ENT2));
            assertEquals(Boolean.TRUE, ok);

            assertEquals(1, jdbc.queryForObject(
                    "SELECT is_deleted FROM ecos_control.ecos_ontology_property WHERE id = ?", Integer.class, prop2));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT is_deleted FROM ecos_control.ecos_ontology_entity WHERE id = ?", Integer.class, ENT2));

            Boolean again = tx().execute(status -> service.deleteEntity(ENT2));
            assertEquals(Boolean.FALSE, again, "重复删除必须返回 false 且不抛错");
        } finally {
            jdbc.update("DELETE FROM ecos_control.ecos_ontology_property WHERE entity_id = ?", ENT2);
            jdbc.update("DELETE FROM ecos_control.ecos_ontology_entity WHERE id = ?", ENT2);
        }
    }
}
