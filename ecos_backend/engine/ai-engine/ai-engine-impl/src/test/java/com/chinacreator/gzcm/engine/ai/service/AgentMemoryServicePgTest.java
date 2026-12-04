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
 * T-4.3（2026-12-01）验收：长期记忆持久化 + 预算 + 清除 —— <b>真实 PG 集成测试</b>。
 *
 * <p>验收断言：A1 持久化且跨会话可召回（每次 operations 用新 JdbcTemplate 实例模拟新进程连接）；
 * A2 超预算自动淘汰；A3 按 key 清除不影响其他记忆；A4 content 截断 ≤500（只存结论）。</p>
 *
 * <p>PG 不可达时整类跳过（EnabledIf），不让 CI 假绿——本地 dev 应真实执行。</p>
 */
class AgentMemoryServicePgTest {

    private static DriverManagerDataSource ds;
    private static JdbcTemplate jdbc;
    private static final String TENANT = "t4test-" + UUID.randomUUID();
    private static final String AGENT = "agent-1";
    private static final String USER = "u-1";

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[AgentMemoryServicePgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    @BeforeAll
    static void setUp() {
        ds = new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres");
        jdbc = new JdbcTemplate(ds);
        jdbc.update("DELETE FROM ecos_ai.ecos_agent_memory WHERE tenant_id = ?", TENANT);
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) {
            jdbc.update("DELETE FROM ecos_ai.ecos_agent_memory WHERE tenant_id = ?", TENANT);
        }
    }

    /** 新实例 = 模拟新进程/新会话（A1 跨会话证据）。 */
    private static AgentMemoryService newSession() {
        DriverManagerDataSource fresh = new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres");
        return new AgentMemoryService(com.chinacreator.gzcm.engine.ai.dao.AgentMemoryDao.of(new JdbcTemplate(fresh)));
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-4.3-A1: 写入后新会话可召回（真持久化）")
    void persistsAcrossSessions() {
        var s1 = newSession();
        assertTrue(s1.remember(TENANT, AGENT, USER, "pref.table", "用户偏好：表格展示", "run-1"));

        // 新连接实例 → 跨会话召回
        var s2 = newSession();
        Map<String, String> recalled = s2.recall(TENANT, AGENT, USER);
        assertEquals("用户偏好：表格展示", recalled.get("pref.table"));
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-4.3-A4: content 超 500 截断（只存结论）")
    void truncatesContent() {
        var s = newSession();
        String longText = "x".repeat(800);
        assertTrue(s.remember(TENANT, AGENT, USER, "long.key", longText, null));
        String stored = s.recall(TENANT, AGENT, USER).get("long.key");
        assertEquals(AgentMemoryService.MAX_CONTENT_CHARS, stored.length());
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-4.3-A2: 超预算淘汰命中最少/最旧")
    void evictsOverBudget() {
        String t = TENANT + "-budget";
        jdbc.update("DELETE FROM ecos_ai.ecos_agent_memory WHERE tenant_id = ?", t);
        var s = newSession();
        // 3 条 × 100 字 = 300；预算 150 ⇒ 淘汰 2 条
        for (int i = 1; i <= 3; i++) {
            assertTrue(s.remember(t, AGENT, USER, "m" + i, "y".repeat(100), null));
        }
        // 提高 m3 的命中，使其最不应被淘汰
        s.remember(t, AGENT, USER, "m3", "y".repeat(100), null);

        List<String> evicted = s.enforceBudget(t, AGENT, USER, 150);
        assertEquals(2, evicted.size());
        assertFalse(evicted.contains("m3"), "命中多的 m3 不应被淘汰: " + evicted);
        Map<String, String> left = s.recall(t, AGENT, USER);
        assertEquals(1, left.size());
        assertEquals("m3", left.keySet().iterator().next());
        jdbc.update("DELETE FROM ecos_ai.ecos_agent_memory WHERE tenant_id = ?", t);
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-4.3-A3: 按 key 清除不影响其他记忆")
    void clearByKeyIsolated() {
        String t = TENANT + "-clear";
        jdbc.update("DELETE FROM ecos_ai.ecos_agent_memory WHERE tenant_id = ?", t);
        var s = newSession();
        s.remember(t, AGENT, USER, "keep", "保留项", null);
        s.remember(t, AGENT, USER, "drop", "删除项", null);

        assertEquals(1, s.clear(t, AGENT, USER, "drop"));
        Map<String, String> left = s.recall(t, AGENT, USER);
        assertEquals("保留项", left.get("keep"));
        assertNull(left.get("drop"));
        jdbc.update("DELETE FROM ecos_ai.ecos_agent_memory WHERE tenant_id = ?", t);
    }

    @Test
    @DisplayName("T-4.3: 无存储时如实返回空/0（不伪装成功）")
    void noStorageHonest() {
        var s = new AgentMemoryService((com.chinacreator.gzcm.engine.ai.dao.AgentMemoryDao) null);
        assertFalse(s.remember(TENANT, AGENT, USER, "k", "v", null));
        assertTrue(s.recall(TENANT, AGENT, USER).isEmpty());
        assertEquals(0, s.clear(TENANT, AGENT, USER, "k"));
        assertTrue(s.enforceBudget(TENANT, AGENT, USER, 100).isEmpty());
    }
}
