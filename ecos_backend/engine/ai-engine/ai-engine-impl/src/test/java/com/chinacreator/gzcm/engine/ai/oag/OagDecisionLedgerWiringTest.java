package com.chinacreator.gzcm.engine.ai.oag;

import com.chinacreator.gzcm.engine.ai.service.DecisionLedgerService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-5.1（2026-12-01）管道接入验收：运行完成后台账必然落库（真实 PG）。
 *
 * <p>用真实 {@link OagPipelineContext} + 反射驱动引擎私有台账写入点，
 * 断言四元组/策略求值/动作结果真实落库；台账服务缺失时不影响管道（skip 分支）。</p>
 */
class OagDecisionLedgerWiringTest {

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            return false;
        }
    }

    private static Object invokeRecord(OagPipelineEngine engine, OagPipelineContext ctx) throws Exception {
        Method m = OagPipelineEngine.class.getDeclaredMethod("recordDecisionLedger", OagPipelineContext.class);
        m.setAccessible(true);
        return m.invoke(engine, ctx);
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-5.1-A1/A2/A3: 管道完成 ⇒ 台账落库（traceId 为 run 锚，四元组可取）")
    void pipelineRunWritesLedger() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
        String traceId = "trace-t51-" + UUID.randomUUID();

        OagPipelineEngine engine = new OagPipelineEngine();
        var field = OagPipelineEngine.class.getDeclaredField("decisionLedger");
        field.setAccessible(true);
        field.set(engine, new DecisionLedgerService(com.chinacreator.gzcm.engine.ai.dao.DecisionLedgerDao.of(jdbc)));

        OagPipelineContext ctx = new OagPipelineContext("u-t51", "tenant-t51");
        // 用反射设置 traceId 以稳定 runId
        var tf = OagPipelineContext.class.getDeclaredField("traceId");
        tf.setAccessible(true);
        tf.set(ctx, traceId);
        ctx.setUserQuery("T-5.1 台账接入探针");
        ctx.setIntent("ANALYZE");
        ctx.setStatus("COMPLETED");
        ctx.setFinalResponse("已分析完毕。");
        ctx.setRequestParams(Map.of(
                "scenarioId", "sc-t51",
                "scenarioVersion", "def-v9",
                "pipelineVersion", "pipe-v4"));
        ctx.getMetadata().put("promptVersion", "reasoning-system@deadbeef1234");

        invokeRecord(engine, ctx);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT decision_id, run_id, scenario_id, scenario_version, pipeline_version, "
                + "prompt_version, policy_evals_json::text AS pe, actions_json::text AS ac, outcome "
                + "FROM ecos_control.ecos_decision_ledger WHERE run_id = ?", traceId);
        try {
            assertEquals(1, rows.size(), "管道完成必须恰落一条台账");
            Map<String, Object> row = rows.get(0);
            assertEquals("sc-t51", row.get("scenario_id"));
            assertEquals("def-v9", row.get("scenario_version"));
            assertEquals("pipe-v4", row.get("pipeline_version"));
            assertEquals("reasoning-system@deadbeef1234", row.get("prompt_version"),
                    "T-4.1 的 promptVersion 必须落台账");
            assertEquals("SUCCESS", row.get("outcome"));
            assertTrue(String.valueOf(row.get("pe")).contains("security_check"),
                    "A2 策略求值必须留证: " + row.get("pe"));
            assertTrue(String.valueOf(row.get("ac")).contains("pipeline_run"),
                    "A3 动作与结果必须关联: " + row.get("ac"));
        } finally {
            jdbc.update("DELETE FROM ecos_control.ecos_decision_ledger WHERE run_id = ?", traceId);
        }
    }

    @Test
    @DisplayName("T-5.1: 台账服务未装配 ⇒ 管道不被影响（静默 skip）")
    void noLedgerDoesNotBreakPipeline() throws Exception {
        OagPipelineEngine engine = new OagPipelineEngine();
        OagPipelineContext ctx = new OagPipelineContext("u", "t");
        assertDoesNotThrow(() -> invokeRecord(engine, ctx),
                "台账缺失必须不影响管道");
    }
}
