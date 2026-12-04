package com.chinacreator.gzcm.engine.ai.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Agent 版本化 DAO 真库契约测试（V391；P0-05 核心验收：发布→取代→回滚全链路可复现）。
 *
 * <p>PG 不可达或 V391 未迁移 ⇒ 显式 Skip 并给出原因（不静默绿）。</p>
 */
class AgentVersionDaoPgContractTest {

    private static final String URL = env("ECOS_TEST_PG_URL", "jdbc:postgresql://localhost:5432/sys_man");
    private static final String USER = env("ECOS_TEST_PG_USER", "postgres");
    private static final String PASS = env("ECOS_TEST_PG_PASSWORD", "postgres");

    private AgentVersionDao dao;
    private JdbcTemplate jdbc;
    private String tenant;
    private String agentId;

    private static String env(String k, String d) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? d : v;
    }

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(pgReachable(), "PG 不可达（ecos-postgres 未启动）: " + URL);
        DriverManagerDataSource ds = new DriverManagerDataSource(URL, USER, PASS);
        jdbc = new JdbcTemplate(ds);
        Integer t = jdbc.queryForObject("SELECT COUNT(1) FROM information_schema.tables "
                + "WHERE table_schema='ecos_ai' AND table_name='ecos_agent_version'", Integer.class);
        Assumptions.assumeTrue(t != null && t > 0, "V391 未迁移：ecos_ai.ecos_agent_version 不存在");
        dao = new AgentVersionDao() {
            {
                this.jdbcTemplate = AgentVersionDaoPgContractTest.this.jdbc;
            }
        };
        tenant = "t_" + UUID.randomUUID().toString().substring(0, 8);
        agentId = "agt_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static boolean pgReachable() {
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            return c.isValid(3);
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    @DisplayName("P0-05-1：发布生成 v1/v2 递增快照，config_hash 内容相关（同配置同哈希/异配置异哈希）")
    void publishIncrementsWithStableHash() {
        assertEquals(0, dao.maxVersionNo(tenant, agentId));
        var v1 = dao.publish(tenant, agentId, "{\"prompt\":\"A\"}", "首版", "tester");
        assertEquals(1, v1.getVersionNo());
        assertEquals(64, v1.getConfigHash().length(), "SHA-256 hex 长度");

        var v1Again = dao.publish(tenant, agentId, "{\"prompt\":\"A\"}", "同配置再发", "tester");
        assertEquals(2, v1Again.getVersionNo(), "版本号必须递增（即使配置相同）");
        assertEquals(v1.getConfigHash(), v1Again.getConfigHash(), "同配置 ⇒ 同哈希（内容寻址）");

        var v2 = dao.publish(tenant, agentId, "{\"prompt\":\"B\"}", "改提示词", "tester");
        assertNotEquals(v1.getConfigHash(), v2.getConfigHash(), "异配置 ⇒ 异哈希");
        assertEquals(3, dao.maxVersionNo(tenant, agentId));
    }

    @Test
    @DisplayName("P0-05-2：supersedeOthers 只留一个 ACTIVE；重启后（新 DAO 实例）仍只有一个 ACTIVE")
    void supersedeKeepsSingleActiveAcrossRestart() {
        dao.publish(tenant, agentId, "{\"v\":1}", null, "tester");
        dao.publish(tenant, agentId, "{\"v\":2}", null, "tester");
        var v3 = dao.publish(tenant, agentId, "{\"v\":3}", null, "tester");
        dao.supersedeOthers(tenant, agentId, v3.getVersionNo(), "tester");

        AgentVersionDao fresh = new AgentVersionDao() {
            {
                this.jdbcTemplate = AgentVersionDaoPgContractTest.this.jdbc;
            }
        };
        var active = fresh.findActive(tenant, agentId);
        assertTrue(active.isPresent());
        assertEquals(3, active.get().getVersionNo(), "重启后 ACTIVE 仍为最新发布版");
        Integer activeCount = jdbc.queryForObject("SELECT COUNT(1) FROM ecos_ai.ecos_agent_version "
                + "WHERE tenant_id = ? AND agent_id = ? AND status = 'ACTIVE' AND is_deleted = 0",
                Integer.class, tenant, agentId);
        assertEquals(1, activeCount, "ACTIVE 必须唯一");
        assertEquals(3, fresh.listVersions(tenant, agentId).size(), "历史版本不删（可回滚）");
    }

    @Test
    @DisplayName("P0-05-3：回滚把历史版本重新置 ACTIVE 并记 rollback_from，配置快照逐字还原")
    void rollbackRestoresSnapshotVerbatim() {
        String conf1 = "{\"prompt\":\"原始\",\"temp\":0.2}";
        dao.publish(tenant, agentId, conf1, "首版", "tester");
        var v2 = dao.publish(tenant, agentId, "{\"prompt\":\"改坏\",\"temp\":0.9}", null, "tester");
        dao.supersedeOthers(tenant, agentId, v2.getVersionNo(), "tester");

        int from = dao.findActive(tenant, agentId).map(AgentVersionDao.AgentVersionRow::getVersionNo).orElse(0);
        assertEquals(2, from);
        assertEquals(1, dao.rollbackTo(tenant, agentId, 1, from, "tester"), "回滚 v1 应命中 1 行");
        dao.supersedeOthers(tenant, agentId, 1, "tester");

        var active = dao.findActive(tenant, agentId);
        assertTrue(active.isPresent());
        assertEquals(1, active.get().getVersionNo(), "回滚后 ACTIVE = v1");
        assertEquals(conf1, active.get().getConfigJson(), "配置快照逐字还原（不可变承诺）");
        assertEquals(2, active.get().getRollbackFrom(), "rollback_from 记录来源版本 v2");

        var v2Row = dao.findVersion(tenant, agentId, 2);
        assertTrue(v2Row.isPresent());
        assertEquals("SUPERSEDED", v2Row.get().getStatus(), "被回滚离开的版本置 SUPERSEDED");
    }

    @Test
    @DisplayName("P0-05-4：tenant 隔离 —— 跨租户不可见、版本号各自独立从 v1 起")
    void tenantIsolation() {
        dao.publish(tenant, agentId, "{\"v\":1}", null, "tester");
        String otherTenant = "t_other_" + UUID.randomUUID().toString().substring(0, 6);
        assertTrue(dao.findActive(otherTenant, agentId).isEmpty(), "跨租户不可见");
        assertEquals(0, dao.maxVersionNo(otherTenant, agentId), "版本号按租户独立计数");
        assertEquals(1, dao.publish(otherTenant, agentId, "{\"v\":\"x\"}", null, "tester").getVersionNo(),
                "他租户首版从未被本租户版本号污染，仍从 v1 起");
    }
}
