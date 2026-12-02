package com.chinacreator.gzcm.workspace.analysis;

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
 * T-6.2（2026-12-01）验收：复盘持久化 + 召回 + previous 重算 —— 真实 PG。
 *
 * <p>A1 结论落表可查；A2 召回结果可解释（score + breakdown）；A3 previous 可对比重算（逐键 delta）。</p>
 */
class ScenarioRetroPersistServicePgTest {

    private static final String SC = "sc62-" + UUID.randomUUID().toString().substring(0, 8);
    private static JdbcTemplate jdbc;

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            return false;
        }
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
        jdbc.update("DELETE FROM ecos_control.ecos_scenario_retrospective WHERE scenario_id = ?", SC);
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) {
            jdbc.update("DELETE FROM ecos_control.ecos_scenario_retrospective WHERE scenario_id = ?", SC);
        }
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-6.2-A1: 结论落表可查且 run 幂等")
    void persistIdempotent() {
        var s = new ScenarioRetroPersistService(jdbc);
        String id1 = s.persist(SC, SC + "-run1", "q1", "结论A", 2, Map.of("revenue", 100));
        String id2 = s.persist(SC, SC + "-run1", "q1", "结论A-修正", 3, Map.of("revenue", 120));
        assertNotNull(id1);
        assertEquals(id1, id2, "同 run 重入必须幂等（同 retroId）");
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT conclusion, importance FROM ecos_control.ecos_scenario_retrospective WHERE run_id = ?",
                SC + "-run1");
        assertEquals("结论A-修正", row.get("conclusion"), "重入必须覆盖为最新结论");
        assertEquals(3, ((Number) row.get("importance")).intValue());
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-6.2-A2: 召回按重要性×近因加权且分项可解释")
    void recallExplainable() {
        var s = new ScenarioRetroPersistService(jdbc);
        s.persist(SC, SC + "-hi", "qh", "高重要", 3, Map.of("k", 1));
        s.persist(SC, SC + "-lo", "ql", "低重要", 1, Map.of("k", 1));
        List<Map<String, Object>> out = s.recall(SC, 10);
        assertTrue(out.size() >= 2, "两条必须可召回（共用父场景，实际=" + out.size() + "）");
        for (int i = 1; i < out.size(); i++) {
            assertTrue((double) out.get(i - 1).get("score") >= (double) out.get(i).get("score"),
                    "必须按 score 降序");
        }
        int iHi = -1, iLo = -1;
        for (int i = 0; i < out.size(); i++) {
            if ((SC + "-hi").equals(out.get(i).get("runId"))) iHi = i;
            if ((SC + "-lo").equals(out.get(i).get("runId"))) iLo = i;
        }
        assertTrue(iHi >= 0 && iLo >= 0);
        assertTrue(iHi < iLo, "重要性高者（3 vs 1）必须排前");
        @SuppressWarnings("unchecked")
        Map<String, Object> bd = (Map<String, Object>) out.get(0).get("breakdown");
        assertEquals(3, bd.get("importance"), "分项可解释：importance");
        assertTrue(bd.containsKey("recency"), "分项可解释：recency");
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-6.2-A3: previous 同问题跨运行对比重算（逐键 delta）")
    void previousRecompute() throws Exception {
        var s = new ScenarioRetroPersistService(jdbc);
        s.persist(SC, SC + "-p1", "同一问题", "第一版", 1, Map.of("revenue", 80.5, "cost", 30));
        Thread.sleep(30);
        s.persist(SC, SC + "-p2", "同一问题", "第二版", 2, Map.of("revenue", 100.0, "cost", 25));
        Map<String, Object> re = s.comparePrevious(SC, SC + "-p2");
        assertEquals(SC + "-p1", re.get("previousRunId"));
        @SuppressWarnings("unchecked")
        Map<String, Object> deltas = (Map<String, Object>) re.get("deltas");
        @SuppressWarnings("unchecked")
        Map<String, Object> rev = (Map<String, Object>) deltas.get("revenue");
        assertEquals(19.5, rev.get("delta"), "revenue 100 - 80.5 = 19.5");
        @SuppressWarnings("unchecked")
        Map<String, Object> cost = (Map<String, Object>) deltas.get("cost");
        assertEquals(-5.0, cost.get("delta"), "cost 25 - 30 = -5");
    }

    @Test
    @DisplayName("T-6.2: 无存储如实返回空")
    void noStorage() {
        var s = new ScenarioRetroPersistService(null);
        assertNull(s.persist(SC, "r", "q", "c", 1, null));
        assertTrue(s.recall(SC, 5).isEmpty());
        assertTrue(s.comparePrevious(SC, "r").isEmpty());
    }
}
