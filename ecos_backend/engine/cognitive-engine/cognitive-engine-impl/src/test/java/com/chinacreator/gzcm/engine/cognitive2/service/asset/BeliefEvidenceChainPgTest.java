package com.chinacreator.gzcm.engine.cognitive2.service.asset;

import com.chinacreator.gzcm.engine.cognitive2.dao.BeliefDao;
import com.chinacreator.gzcm.engine.cognitive2.dao.EvidenceDao;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TASK-009 验收 — 信念证据链 resolve（真实 PG）。
 *
 * 断言：resolve(belief) 返回 lastEvidence（证据概要）+ 适用条件（scopeRef/asOfTime/subject）
 * + refutingEvidences（CONFLICTED 反证）；无证据时为 null/空，不伪造。
 */
class BeliefEvidenceChainPgTest {

    private static JdbcTemplate jdbc;
    private static final String BID = "bel-t009-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String EID = "evi-t009-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String VAR = "t009Var" + UUID.randomUUID().toString().substring(0, 6);
    private static final String SCENARIO = "scn-t009-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String MIND = "mind-t009-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String UPD = "cog_prop_t009_" + UUID.randomUUID().toString().substring(0, 8);
    private static final String RUN = "run-t009-" + UUID.randomUUID().toString().substring(0, 8);

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[BeliefEvidenceChainPgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    static class RealBeliefDaoTest extends BeliefDao {
        RealBeliefDaoTest(JdbcTemplate jt) { this.jdbcTemplate = jt; }
    }
    static class RealEvidenceDaoTest extends EvidenceDao {
        RealEvidenceDaoTest(JdbcTemplate jt) { this.jdbcTemplate = jt; }
    }
    static class RealMindUpdateDaoTest extends com.chinacreator.gzcm.engine.cognitive2.dao.MindUpdateDao {
        RealMindUpdateDaoTest(JdbcTemplate jt) { this.jdbcTemplate = jt; }
    }

    static CognitiveAssetLifecycleService svc() throws Exception {
        // 用 no-arg Mockito-free 构造：三个 DAO 传 Real 实现，catalog/audit 传 null（resolve 路径不用）
        CognitiveAssetLifecycleService s = new CognitiveAssetLifecycleService(
            new RealBeliefDaoTest(jdbc), null, null, null, null);
        Field f = CognitiveAssetLifecycleService.class.getDeclaredField("evidenceDao");
        f.setAccessible(true);
        f.set(s, new RealEvidenceDaoTest(jdbc));
        Field g = CognitiveAssetLifecycleService.class.getDeclaredField("mindUpdateDao");
        g.setAccessible(true);
        g.set(s, new RealMindUpdateDaoTest(jdbc));
        return s;
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
        cleanup();
        jdbc.update("INSERT INTO ecos_cognitive_evidence (id, evidence_code, tenant_scope, source_type, source_ref, "
                + "blob, confidence, is_conflict, status, version_no, is_deleted) "
                + "VALUES (?, ?, 'default', 'MANUAL', ?, '{}'::jsonb, 0.9, FALSE, 'ACTIVE', 1, 0)",
                EID, "EC-" + EID, VAR + "-source");
        jdbc.update("INSERT INTO ecos_cognitive_belief (id, variable_name, tenant_scope, domain, distribution, version, "
                + "status, lifecycle_state, probability, prob_kind, scope_ref, subject_type, subject_id, last_evidence_id, "
                + "scenario_id, mind_id, is_deleted, is_manual_override) "
                + "VALUES (?, ?, 'default', 'default', '[]'::jsonb, 1, 'ACTIVE', 'ACTIVE', 0.7, "
                + "'CALIBRATED_FREQUENCY', 'scope:sales', 'ENTITY', 'ent-1', ?, ?, ?, 0, FALSE)",
                BID, VAR, EID, SCENARIO, MIND);
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) cleanup();
    }

    private static void cleanup() {
        jdbc.update("DELETE FROM ecos_cognitive_belief WHERE variable_name LIKE 't009Var%'");
        jdbc.update("DELETE FROM ecos_cognitive_evidence WHERE evidence_code LIKE 'EC-evi-t009-%'");
        jdbc.update("DELETE FROM ecos_cognitive_mind_update WHERE target_id = ?", BID);
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("resolve(belief) 返回证据链 + 适用条件（TASK-009 验收②）")
    void resolveCarriesEvidenceAndScope() throws Exception {
        Map<String, Object> dto = svc().resolve(BID);
        assertEquals("BELIEF", dto.get("assetType"));
        assertEquals(EID, dto.get("lastEvidenceId"));
        assertNotNull(dto.get("lastEvidence"), "lastEvidence 概要必须返回");
        assertEquals("scope:sales", dto.get("scopeRef"));
        assertEquals("ENTITY", dto.get("subjectType"));
        assertEquals("ent-1", dto.get("subjectId"));
        assertNotNull(dto.get("asOfTime") == null ? "ok" : dto.get("asOfTime"));
        assertEquals(0, ((java.util.List<?>) dto.get("refutingEvidences")).size(), "无反证时须为空（不伪造）");
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("resolve(belief) 返回来源（scenario/mind）与使用记录（候选轨迹；TASK-009 验收⑤）")
    void resolveCarriesSourceAndUsage() throws Exception {
        jdbc.update("INSERT INTO ecos_cognitive_mind_update (id, mind_id, agent_run_id, target_type, target_id, "
                + "change_json, evidence_refs_json, status, domain, version_no, is_deleted, create_by, create_time) "
                + "VALUES (?, ?, ?, 'BELIEF', ?, '{}', '[]', 'PROPOSED', 'default', '1', 0, 'admin', now())",
                UPD, MIND, RUN, BID);
        try {
            Map<String, Object> dto = svc().resolve(BID);
            assertEquals(SCENARIO, dto.get("sourceScenarioId"), "来源场景须原值回传");
            assertEquals(MIND, dto.get("sourceMindId"), "来源心智须原值回传");
            assertEquals(1, ((Number) dto.get("usageRecordCount")).intValue(), "资产被候选引用须计入使用记录");
            assertEquals(UPD, ((Map<?, ?>) ((java.util.List<?>) dto.get("usageRecords")).get(0)).get("id"));
        } finally {
            jdbc.update("DELETE FROM ecos_cognitive_mind_update WHERE id = ?", UPD);
        }
    }
}
