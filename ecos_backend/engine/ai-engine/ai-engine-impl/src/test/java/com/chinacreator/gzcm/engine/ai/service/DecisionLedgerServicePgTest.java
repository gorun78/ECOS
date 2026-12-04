package com.chinacreator.gzcm.engine.ai.service;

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
 * T-5.1（2026-12-01）验收：决策台账 —— <b>真实 PG 集成测试</b>。
 *
 * <p>验收断言：A1 四元组复现信息可查（runId/scenarioVersion/pipelineVersion/promptVersion）；
 * A2 策略求值逐条留证（追加不丢）；A3 动作与结果关联（OPEN→CLOSED 终态）；A4 支撑审计（可按键还原链）。</p>
 */
class DecisionLedgerServicePgTest {

    private static JdbcTemplate jdbc;
    private static final String RUN = "run-t51-" + UUID.randomUUID();

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[DecisionLedgerServicePgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
        jdbc.update("DELETE FROM ecos_control.ecos_decision_ledger WHERE run_id LIKE ?", RUN + "%");
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) {
            jdbc.update("DELETE FROM ecos_control.ecos_decision_ledger WHERE run_id LIKE ?", RUN + "%");
        }
    }

    private static DecisionLedgerService newSession() {
        return new DecisionLedgerService(com.chinacreator.gzcm.engine.ai.dao.DecisionLedgerDao.of(
                new JdbcTemplate(new DriverManagerDataSource(
                        "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"))));
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-5.1-A1/A2/A3: 四元组+策略逐条+动作结案全链可还原")
    void fullChainRestorable() {
        var s = newSession();
        String id = s.open(new DecisionLedgerService.DecisionRecord(
                null, RUN, "sc-1", "def-v3", "pipe-v2", "reasoning-system@abc123def456",
                Map.of("userQuery", "分析本月营收"),
                List.of(Map.of("tool", "query_db", "verdict", "ALLOW", "policyId", "p-1")),
                List.of(Map.of("seq", 1, "tool", "query_db", "status", "OK")),
                null, "tenant-x", "u-1"));
        assertNotNull(id, "必须落库返回 id");

        // A2：追加两条求值（逐条不丢）
        assertTrue(s.appendPolicyEval(id, Map.of("tool", "invoke_rest", "verdict", "DENY", "policyId", "p-2")));
        assertTrue(s.appendPolicyEval(id, Map.of("stage", "rate_limit", "verdict", "PASS")));

        // A3：结案（终态）
        assertTrue(s.close(id, "SUCCESS",
                List.of(Map.of("seq", 1, "tool", "query_db", "status", "OK"),
                        Map.of("seq", 2, "tool", "invoke_rest", "status", "SKIPPED_DENIED"))));
        // 已结案禁再结（历史不可改写）
        assertFalse(s.close(id, "FAILED", List.of()), "CLOSED 行不得再次结案");

        // A1：四元组完整
        Map<String, Object> row = s.byId(id);
        assertNotNull(row);
        assertTrue(DecisionLedgerService.hasReproductionTuple(row), "四元组必须完整: " + row);
        assertEquals("reasoning-system@abc123def456", row.get("prompt_version"));
        assertEquals("SUCCESS", row.get("outcome"));
        assertEquals("CLOSED", row.get("status"));
        // A2：求值 3 条在场
        String evals = String.valueOf(row.get("policy_evals"));
        assertTrue(evals.contains("p-1") && evals.contains("p-2") && evals.contains("rate_limit"),
                "策略求值必须逐条留证: " + evals);
        // A3：动作终态含被拒跳过
        String actions = String.valueOf(row.get("actions"));
        assertTrue(actions.contains("SKIPPED_DENIED"), "动作与结果必须关联: " + actions);
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-5.1-A4: 按 runId 还原完整决策链（多决策有序）")
    void byRunChainOrdered() {
        String run = RUN + "-chain";
        jdbc.update("DELETE FROM ecos_control.ecos_decision_ledger WHERE run_id = ?", run);
        var s = newSession();
        String d1 = s.open(rec(run, "d1"));
        String d2 = s.open(rec(run, "d2"));
        try { Thread.sleep(15); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }

        List<Map<String, Object>> chain = s.byRun(run);
        assertEquals(2, chain.size(), "同一 run 的全部决策必须可查");
        assertEquals(d1, chain.get(0).get("decision_id"), "按写入顺序");
        assertEquals(d2, chain.get(1).get("decision_id"));
        jdbc.update("DELETE FROM ecos_control.ecos_decision_ledger WHERE run_id = ?", run);
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-5.1-A1': 四元组缺项如实报告（hasReproductionTuple=false）")
    void tupleMissingDetected() {
        var s = newSession();
        String id = s.open(new DecisionLedgerService.DecisionRecord(
                null, RUN + "-partial", "sc-2", "def-v1", null, null,
                null, null, null, null, null, null));
        Map<String, Object> row = s.byId(id);
        assertNotNull(row);
        assertFalse(DecisionLedgerService.hasReproductionTuple(row),
                "缺失 pipeline/prompt 版本必须判为不可复现");
        jdbc.update("DELETE FROM ecos_control.ecos_decision_ledger WHERE decision_id = ?", id);
    }

    @Test
    @DisplayName("T-5.1: 无存储如实返回空/null（不伪装成功）")
    void noStorageHonest() {
        var s = new DecisionLedgerService((com.chinacreator.gzcm.engine.ai.dao.DecisionLedgerDao) null);
        assertNull(s.open(new DecisionLedgerService.DecisionRecord(
                null, "r", null, null, null, null, null, null, null, null, null, null)));
        assertTrue(s.byRun("r").isEmpty());
        assertNull(s.byId("x"));
        assertFalse(s.close("x", "OK", List.of()));
        assertFalse(s.appendPolicyEval("x", Map.of()));
    }

    private static DecisionLedgerService.DecisionRecord rec(String run, String marker) {
        return new DecisionLedgerService.DecisionRecord(
                null, run, "sc-1", "def-v3", "pipe-v2", "tpl@abc",
                Map.of("marker", marker), List.of(), List.of(), null, null, null);
    }
}
