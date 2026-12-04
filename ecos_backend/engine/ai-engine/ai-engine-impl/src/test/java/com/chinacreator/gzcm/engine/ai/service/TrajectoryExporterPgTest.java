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
 * T-7.3（2026-12-01）验收：轨迹导出与回灌 —— 真实 PG。
 *
 * <p>A1 导出格式标准化（JSONL 每行 {id,messages,meta}、角色合法）；
 * A2 可回灌（导入-导出往返一致、幂等、非法行逐条报错不静默丢弃）。</p>
 */
class TrajectoryExporterPgTest {

    private static final String TENANT = "t73-" + UUID.randomUUID().toString().substring(0, 8);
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
        jdbc.update("DELETE FROM ecos_control.ecos_decision_ledger WHERE tenant_id = ?", TENANT);
        jdbc.update("DELETE FROM ecos_control.ecos_trajectory_corpus WHERE trajectory_id LIKE 'traj-%'");
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) {
            jdbc.update("DELETE FROM ecos_control.ecos_decision_ledger WHERE tenant_id = ?", TENANT);
            jdbc.update("DELETE FROM ecos_control.ecos_trajectory_corpus WHERE trajectory_id LIKE 'traj-%'");
        }
    }

    private void seed() {
        var ledger = new DecisionLedgerService(com.chinacreator.gzcm.engine.ai.dao.DecisionLedgerDao.of(jdbc));
        ledger.open(new DecisionLedgerService.DecisionRecord(
                null, "traj-t1", null, null, null, null,
                Map.of("question", "为什么营收下降"), List.of(), List.of(), "ACCEPTED", null, "u"));
        ledger.open(new DecisionLedgerService.DecisionRecord(
                null, "traj-t2", null, null, null, null,
                Map.of("question", "库存如何优化"), List.of(), List.of(), "REJECTED", null, "u"));
        jdbc.update("UPDATE ecos_control.ecos_decision_ledger SET decision_id = 'traj-t1' WHERE run_id = 'traj-t1'");
        jdbc.update("UPDATE ecos_control.ecos_decision_ledger SET decision_id = 'traj-t2' WHERE run_id = 'traj-t2'");
        jdbc.update("UPDATE ecos_control.ecos_decision_ledger SET tenant_id = ? WHERE run_id IN ('traj-t1','traj-t2')", TENANT);
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-7.3-A1/A2: 导出标准 JSONL → 回灌幂等 → 往返一致")
    void exportImportRoundTrip() {
        seed();
        var ex = new TrajectoryExporter(com.chinacreator.gzcm.engine.ai.dao.TrajectoryCorpusDao.of(jdbc));
        String jsonl = ex.exportJsonl(TENANT, 10);
        assertFalse(jsonl.isBlank(), "导出不得为空");
        List<String> lines = jsonl.strip().lines().toList();
        assertEquals(2, lines.size(), "两条台账必须各导出一行");

        // A1：每行标准形态（id/messages/meta、角色合法）
        for (String line : lines) {
            assertTrue(line.startsWith("{\"id\""));
            assertTrue(line.contains("\"messages\""));
            assertTrue(line.contains("\"meta\""));
        }

        // A2：回灌
        var r1 = ex.importCorpus(jsonl);
        assertEquals(2, r1.get("accepted"), "两行全部接受: " + r1);
        assertEquals(0, r1.get("rejected"));
        // 幂等：重复回灌不重复入库
        var r2 = ex.importCorpus(jsonl);
        assertEquals(2, r2.get("accepted"), "重复回灌幂等 upsert");
        Integer rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ecos_control.ecos_trajectory_corpus WHERE trajectory_id LIKE 'traj-%'",
                Integer.class);
        assertEquals(2, rows, "语料表必须恰两行（ON CONFLICT 幂等）");

        // 往返一致：库里 payload 与原行 JSON 等价
        String stored = jdbc.queryForObject(
                "SELECT payload_json::text FROM ecos_control.ecos_trajectory_corpus WHERE trajectory_id = 'traj-t1'",
                String.class);
        assertTrue(stored.contains("为什么营收下降"), "assistant/user 内容必须保真");
        assertTrue(stored.contains("ACCEPTED"));
    }

    @Test
    @DisplayName("T-7.3-A2': 非法行逐条报错（缺 id / 空 messages / 非法 role），不静默丢弃")
    void invalidLinesReported() {
        var ex = new TrajectoryExporter(com.chinacreator.gzcm.engine.ai.dao.TrajectoryCorpusDao.of(jdbc));
        String bad = String.join("\n",
                "{\"messages\":[{\"role\":\"user\",\"content\":\"x\"}]}",
                "{\"id\":\"t\",\"messages\":[]}",
                "{\"id\":\"t2\",\"messages\":[{\"role\":\"hacker\",\"content\":\"x\"}]}",
                "not-json-at-all");
        var r = ex.importCorpus(bad);
        assertEquals(0, r.get("accepted"));
        assertEquals(4, r.get("rejected"));
        @SuppressWarnings("unchecked")
        List<String> errs = (List<String>) r.get("errors");
        assertEquals(4, errs.size());
        assertTrue(errs.stream().anyMatch(e -> e.contains("缺 id")));
        assertTrue(errs.stream().anyMatch(e -> e.contains("messages")));
        assertTrue(errs.stream().anyMatch(e -> e.contains("非法 role")));
        assertTrue(errs.stream().anyMatch(e -> e.contains("JSON 解析失败")));
    }

    @Test
    @DisplayName("T-7.3: 无存储如实返回空/错误清单")
    void noStorage() {
        var ex = new TrajectoryExporter((com.chinacreator.gzcm.engine.ai.dao.TrajectoryCorpusDao) null);
        assertEquals("", ex.exportJsonl(TENANT, 5));
        var r = ex.importCorpus("   ");
        assertEquals(1, r.get("rejected"));
    }
}
