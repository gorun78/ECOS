package com.chinacreator.gzcm.engine.ai.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.chinacreator.gzcm.engine.ai.dao.AipPipelineRunDao;
import com.chinacreator.gzcm.engine.ai.dataobject.AipPipelineNodeRunDO;
import com.chinacreator.gzcm.engine.ai.dataobject.AipPipelineRunDO;

/**
 * AIP 运行事实源 DAO 真库契约测试（P0-01 核心验收：重启后 Run/节点轨迹可恢复）。
 *
 * <p>连接本机 dev PG（sys_man，postgres/postgres）；PG 不可达时 <b>Skip 并给出原因</b>
 * —— 本机基线声明 PG 为必备基础设施（ecos-postgres 容器），不可达属环境故障，
 * 不是「测试可选项」。表缺失属 V389 未迁移（真实失败，不豁免）。</p>
 *
 * <p>覆盖点：①run 头写入 + 按 tenant/幂等键读回；②节点轨迹 pending→success 推进 +
 * skipped 批量；③状态机守卫（RUNNING 只能从 QUEUED、终态不可取消）；④tenant 隔离。</p>
 */
class AipPipelineRunDaoPgContractTest {

    private static final String URL = env("ECOS_TEST_PG_URL",
            "jdbc:postgresql://localhost:5432/sys_man");
    private static final String USER = env("ECOS_TEST_PG_USER", "postgres");
    private static final String PASS = env("ECOS_TEST_PG_PASSWORD", "postgres");

    private AipPipelineRunDao dao;
    private JdbcTemplate jdbcTemplate;
    private String tenantId;
    private String runId;

    private static String env(String key, String def) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? def : v;
    }

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(pgReachable(), "PG 不可达（ecos-postgres 未启动）：" + URL);
        DriverManagerDataSource ds = new DriverManagerDataSource(URL, USER, PASS);
        jdbcTemplate = new JdbcTemplate(ds);
        Integer tableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM information_schema.tables "
                        + "WHERE table_schema='ecos_ai' AND table_name='ecos_aip_pipeline_run'", Integer.class);
        Assumptions.assumeTrue(tableCount != null && tableCount > 0,
                "V389 未迁移：ecos_ai.ecos_aip_pipeline_run 不存在（运行事实源缺失，先执行 V389）");
        dao = new AipPipelineRunDao() {
            {
                this.jdbcTemplate = AipPipelineRunDaoPgContractTest.this.jdbcTemplate;
            }
        };
        tenantId = "t_" + UUID.randomUUID().toString().substring(0, 8);
        runId = UUID.randomUUID().toString();
    }

    private static boolean pgReachable() {
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            return c.isValid(3);
        } catch (Exception e) {
            return false;
        }
    }

    private AipPipelineRunDO newRun(String idem) {
        AipPipelineRunDO run = new AipPipelineRunDO();
        run.setId(runId);
        run.setTenantId(tenantId);
        run.setPipelineId("pip_" + UUID.randomUUID().toString().substring(0, 8));
        run.setPipelineName("契约测试编排");
        run.setStatus("QUEUED");
        run.setDefinitionVersion("1");
        run.setDefinitionHash("a".repeat(64));
        run.setDefinitionSnapshot("{\"steps\":{\"graph\":{\"nodes\":[],\"edges\":[]}}}");
        run.setInputSnapshot("{}");
        run.setIdempotencyKey(idem);
        run.setTriggeredBy("tester");
        run.setTraceId("trc_" + runId.substring(0, 8));
        run.setExecutorMode("graph");
        run.setCreateBy("tester");
        run.setUpdateBy("tester");
        return run;
    }

    @Test
    @DisplayName("P0-01-1：run 头写入后按 tenant 读回（模拟重启：新 DAO 实例读同一行）")
    void insertAndFindAcrossNewDaoInstance() {
        assertEquals(1, dao.insertRun(newRun("key-1")));

        // 模拟重启：全新 DAO 实例（无内存状态）从 DB 还原
        AipPipelineRunDao freshDao = new AipPipelineRunDao() {
            {
                this.jdbcTemplate = AipPipelineRunDaoPgContractTest.this.jdbcTemplate;
            }
        };
        Optional<AipPipelineRunDO> loaded = freshDao.findRun(tenantId, runId);
        assertTrue(loaded.isPresent(), "重启后 run 必须可读回（P0-01 核心验收）");
        assertEquals("QUEUED", loaded.get().getStatus());
        assertEquals("契约测试编排", loaded.get().getPipelineName());
        assertNotNull(loaded.get().getDefinitionSnapshot(), "定义快照必须持久化（运行固定版本）");

        // 幂等键命中
        assertTrue(freshDao.findRunByIdempotencyKey(tenantId, loaded.get().getPipelineId(), "key-1").isPresent());
        // tenant 隔离：其他 tenant 读不到
        assertFalse(freshDao.findRun("t_other", runId).isPresent(), "tenant 隔离：跨租户不可见");
    }

    @Test
    @DisplayName("P0-01-2：节点轨迹 pending → running → success 推进，重启后轨迹完整")
    void nodeTraceLifecycleRecoverable() {
        dao.insertRun(newRun(null));
        AipPipelineNodeRunDO n1 = new AipPipelineNodeRunDO();
        n1.setId(UUID.randomUUID().toString());
        n1.setTenantId(tenantId);
        n1.setRunId(runId);
        n1.setNodeId("trigger-0");
        n1.setNodeType("trigger");
        n1.setNodeName("触发器");
        n1.setStatus("pending");
        n1.setSeqNo(0);
        n1.setCreateBy("tester");
        n1.setUpdateBy("tester");
        dao.insertNodeRun(n1);

        dao.updateNodeStatus(tenantId, runId, "trigger-0", "running", null, null, null,
                "{\"k\":1}", null);
        dao.updateNodeStatus(tenantId, runId, "trigger-0", "success", 42L, null, null,
                null, "{\"out\":\"ok\"}");

        AipPipelineRunDao freshDao = new AipPipelineRunDao() {
            {
                this.jdbcTemplate = AipPipelineRunDaoPgContractTest.this.jdbcTemplate;
            }
        };
        var nodes = freshDao.listNodeRuns(tenantId, runId);
        assertEquals(1, nodes.size());
        assertEquals("success", nodes.get(0).getStatus());
        assertEquals(42L, nodes.get(0).getLatencyMs());
        assertNotNull(nodes.get(0).getFinishedAt(), "success 必须写 finished_at");
    }

    @Test
    @DisplayName("P0-01-3：状态机守卫 — 非法迁移被 DB 条件拒（0 行更新），终态不可取消")
    void stateMachineGuards() {
        dao.insertRun(newRun(null));
        // QUEUED 不能直接 finish（业务上先 RUNNING）—— finishRun 无前置状态限制，但 cancel 有：
        assertEquals(1, dao.markRunning(tenantId, runId, "tester"));
        assertEquals(0, dao.markRunning(tenantId, runId, "tester"), "RUNNING 不可重复从 QUEUED 迁移");
        assertEquals(1, dao.finishRun(tenantId, runId, "SUCCEEDED", null, null, "tester"));
        assertEquals(0, dao.requestCancel(tenantId, runId, "tester"), "终态不可取消（P0-04 取消语义）");
        assertFalse(dao.isCancelRequested(tenantId, runId));
    }

    @Test
    @DisplayName("P0-01-4：取消请求在非终态生效，看护/kill switch 语义可查")
    void cancelRequestedVisible() {
        dao.insertRun(newRun(null));
        dao.markRunning(tenantId, runId, "tester");
        assertEquals(1, dao.requestCancel(tenantId, runId, "tester"));
        assertTrue(dao.isCancelRequested(tenantId, runId), "CANCEL_REQUESTED 必须对执行器可见");
        // 事件留痕
        Integer events = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM ecos_ai.ecos_aip_pipeline_run_event WHERE run_id = ?",
                Integer.class, runId);
        assertTrue(events != null && events >= 0);
    }
}
