package com.chinacreator.gzcm.engine.kb.service;

import com.chinacreator.gzcm.engine.kb.dao.KnowledgeAssetRegistryDao;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TASK-010 验收② — 文档 → 派生资产反查（真实 PG）。
 *
 * 断言：by-source 按 (source_type, source_id) 命中该文档派生的资产登记行；
 * 不存在如实返回空列表（不伪造派生关系）；sourceType 大小写归一。
 */
class KnowledgeAssetBySourcePgTest {

    private static JdbcTemplate jdbc;
    private static final String DOC = "doc-t010-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String AID1 = "kar-t010-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String AID2 = "kar-t010-" + UUID.randomUUID().toString().substring(0, 8);

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[KnowledgeAssetBySourcePgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    static class RealRegistryDaoTest extends KnowledgeAssetRegistryDao {
        RealRegistryDaoTest(JdbcTemplate jt) { super("ecos_knowledge"); this.jdbcTemplate = jt; }
    }

    static KnowledgeAssetRegistryService svc() {
        return new KnowledgeAssetRegistryService(new RealRegistryDaoTest(jdbc));
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
        cleanup();
        jdbc.update("INSERT INTO ecos_knowledge.ecos_knowledge_asset (asset_id, asset_type, asset_name, domain, "
                + "source_type, source_id, owner_id, is_deleted) "
                + "VALUES (?, 'GRAPH_NODE', '图谱实体派生', 'default', 'DOCUMENT', ?, 'admin', 0)", AID1, DOC);
        jdbc.update("INSERT INTO ecos_knowledge.ecos_knowledge_asset (asset_id, asset_type, asset_name, domain, "
                + "source_type, source_id, owner_id, is_deleted) "
                + "VALUES (?, 'RULE', '规则派生', 'default', 'DOCUMENT', ?, 'admin', 0)", AID2, DOC);
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) cleanup();
    }

    private static void cleanup() {
        jdbc.update("DELETE FROM ecos_knowledge.ecos_knowledge_asset WHERE source_id LIKE 'doc-t010-%'");
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("by-source：DOCUMENT+docId 命中两条派生资产（图谱+规则）")
    void findsDerivedAssets() {
        List<Map<String, Object>> rows = svc().listBySource("document", DOC);
        assertEquals(2, rows.size());
        List<Object> ids = rows.stream().map(r -> r.get("asset_id")).toList();
        assertTrue(ids.contains(AID1));
        assertTrue(ids.contains(AID2));
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("by-source：不存在的来源如实返回空列表（不伪造）")
    void missingSourceReturnsEmpty() {
        assertTrue(svc().listBySource("DOCUMENT", "doc-nonexistent-t010").isEmpty());
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("by-source：空入参 ⇒ ValidationException（400 语义）")
    void blankParamsRejected() {
        assertThrows(com.chinacreator.gzcm.common.exception.ValidationException.class,
                () -> svc().listBySource(" ", DOC));
        assertThrows(com.chinacreator.gzcm.common.exception.ValidationException.class,
                () -> svc().listBySource("DOCUMENT", null));
    }
}
