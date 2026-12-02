package com.chinacreator.gzcm.workspace.formula;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-6.7（2026-12-01）验收：公式引擎 + 版本追溯 + 回滚复算。
 *
 * <p>A1 公式可版本追溯（save 追加 revision、list 全量、getVersion 取历史）；
 * A2 结果可复算（改公式→回滚→复算一致）。</p>
 */
class FormulaEngineAndVersionTest {

    private static final String ID = "f67-" + UUID.randomUUID().toString().substring(0, 8);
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
        jdbc.update("DELETE FROM ecos_control.ecos_formula_version WHERE formula_id LIKE 'f67-%'");
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) {
            jdbc.update("DELETE FROM ecos_control.ecos_formula_version WHERE formula_id LIKE 'f67-%'");
        }
    }

    // ── 引擎纯逻辑 ──

    @Test
    @DisplayName("T-6.7: 引擎四则/括号/引用/函数/负号全对")
    void engineBasics() {
        Map<String, Double> cells = Map.of("A1", 10.0, "A2", 20.0, "A3", 30.0, "B2", 4.0);
        assertEquals(30.0, FormulaEngine.evaluate("=A1+A2", cells), 1e-9);
        assertEquals(50.0, FormulaEngine.evaluate("=A1+B2*10", cells), 1e-9);
        assertEquals(60.0, FormulaEngine.evaluate("=(A1+A2)*2", cells), 1e-9);
        assertEquals(-10.0, FormulaEngine.evaluate("=-A1", cells), 1e-9);
        assertEquals(60.0, FormulaEngine.evaluate("=SUM(A1:A3)", cells), 1e-9);
        assertEquals(20.0, FormulaEngine.evaluate("=AVG(A1:A3)", cells), 1e-9);
        assertEquals(10.0, FormulaEngine.evaluate("=MIN(A1:A3)", cells), 1e-9);
        assertEquals(30.0, FormulaEngine.evaluate("=MAX(A1:A3)", cells), 1e-9);
    }

    @Test
    @DisplayName("T-6.7: 引擎 fail-closed（未知标识符/无值引用/除零/非法字符）")
    void engineFailClosed() {
        Map<String, Double> cells = Map.of("A1", 1.0);
        assertThrows(IllegalArgumentException.class, () -> FormulaEngine.evaluate("=A1+BOGUS", cells));
        assertThrows(IllegalArgumentException.class, () -> FormulaEngine.evaluate("=Z9+1", cells));
        assertThrows(ArithmeticException.class, () -> FormulaEngine.evaluate("=1/0", cells));
        assertThrows(IllegalArgumentException.class, () -> FormulaEngine.evaluate("=1+;", cells));
        assertThrows(IllegalArgumentException.class, () -> FormulaEngine.evaluate("", cells));
    }

    @Test
    @DisplayName("T-6.7: 引用收集（依赖分析）")
    void referencesCollected() {
        var refs = FormulaEngine.references("=A1+B2*SUM(C3:C5)");
        assertTrue(refs.containsAll(java.util.List.of("A1", "B2", "C3", "C5")));
    }

    // ── 版本化（真实 PG）──

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-6.7-A1/A2: 改公式→回滚→复算一致")
    void versionRollbackRecompute() {
        var s = new FormulaVersionService(jdbc);
        Map<String, Double> inputs = Map.of("A1", 10.0, "A2", 20.0);

        var v1 = s.save(ID, "=A1+A2", "alice", inputs);
        assertNotNull(v1);
        assertEquals(1, v1.get("revision"));
        assertEquals(30.0, v1.get("result"));

        var v2 = s.save(ID, "=A1+A2*2", "bob", inputs);
        assertEquals(2, v2.get("revision"));
        assertEquals(50.0, v2.get("result"));

        // A1 追溯：两版全量可查
        var versions = s.listVersions(ID);
        assertEquals(2, versions.size());
        assertEquals("=A1+A2", versions.get(0).get("formulaText"));
        assertEquals("=A1+A2*2", versions.get(1).get("formulaText"));

        // 回滚：取 v1 原文（后续版本不删）
        var old = s.getVersion(ID, 1);
        assertEquals("=A1+A2", old.get("formulaText"));

        // A2 复算：历史版本用当时输入重算 must match
        var rec1 = s.recompute(ID, 1);
        assertEquals(true, rec1.get("match"), "v1 复算必须一致: " + rec1);
        assertEquals(30.0, ((Number) rec1.get("recomputed")).doubleValue(), 1e-6);
        var rec2 = s.recompute(ID, 2);
        assertEquals(true, rec2.get("match"));
        assertEquals(50.0, ((Number) rec2.get("recomputed")).doubleValue(), 1e-6);
        assertEquals(2, s.listVersions(ID).size(), "回滚读取不得删除后续版本");
    }

    @Test
    @DisplayName("T-6.7: 无存储如实返回 null/空")
    void noStorage() {
        var s = new FormulaVersionService(null);
        assertNull(s.save(ID, "=1+1", null, null));
        assertTrue(s.listVersions(ID).isEmpty());
        assertNull(s.getVersion(ID, 1));
        assertTrue(s.recompute(ID, 1).isEmpty());
    }
}
