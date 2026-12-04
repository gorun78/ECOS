package com.chinacreator.gzcm.engine.cognitive2.service.decision;

import com.chinacreator.gzcm.engine.cognitive2.dao.DecisionDao;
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
 * TASK-009 验收测试 — 决策依据治理列表（真实 PG）。
 *
 * 断言：列表按 category 过滤、分页偏移、上限收敛 100；不串类目。
 */
class DecisionBasisListPgTest {

    private static JdbcTemplate jdbc;
    private static final String CAT = "t009-" + UUID.randomUUID().toString().substring(0, 8);

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[DecisionBasisListPgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    static class RealDaoTest extends DecisionDao {
        RealDaoTest(JdbcTemplate jt) {
            this.jdbcTemplate = jt;
        }
    }

    static DecisionBasisService svc() {
        return new DecisionBasisService(new RealDaoTest(jdbc));
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
        cleanup();
        for (int i = 1; i <= 3; i++) {
            jdbc.update("INSERT INTO ecos_decision (id, category, scenario, reasoning, outcome, confidence) "
                    + "VALUES (?, ?, 'scenario-A', 'reasoning-' || ?, 'outcome', 0.8)",
                    CAT + "-" + i, CAT, String.valueOf(i));
        }
        jdbc.update("INSERT INTO ecos_decision (id, category, scenario, reasoning, outcome, confidence) "
                + "VALUES (?, ?, 'scenario-B', 'reasoning-B', 'outcome-B', 0.6)", CAT + "-other", CAT + "-other");
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) cleanup();
    }

    private static void cleanup() {
        jdbc.update("DELETE FROM ecos_decision WHERE category LIKE 't009-%'");
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("按 category 过滤 + 分页（TASK-009）")
    void listFilteredPaged() {
        DecisionBasisService s = svc();
        List<Map<String, Object>> page1 = s.list(CAT, 1, 2);
        assertEquals(2, page1.size(), "page 1 = 2 rows");
        List<Map<String, Object>> page2 = s.list(CAT, 2, 2);
        assertEquals(1, page2.size(), "page 2 = 1 row");

        List<Map<String, Object>> all = s.list(CAT, 1, 100);
        assertEquals(3, all.size());
        assertTrue(all.stream().allMatch(r -> CAT.equals(r.get("category"))), "must not leak other categories");

        List<Map<String, Object>> other = s.list(CAT + "-other", 1, 10);
        assertEquals(1, other.size());
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("无 category = 全量；pageSize 收敛到 100 上限")
    void listAllAndClamp() {
        List<Map<String, Object>> all = svc().list(null, 1, 1000);
        assertTrue(all.size() <= 100, "pageSize must clamp to <=100");
    }
}
