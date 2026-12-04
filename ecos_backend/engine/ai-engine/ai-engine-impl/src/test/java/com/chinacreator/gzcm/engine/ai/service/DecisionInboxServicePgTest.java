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
 * T-6.1（2026-12-01）验收：决策收件箱 + 动作状态机 —— <b>真实 PG 集成测试</b>。
 *
 * <p>验收断言：A1 建议可进 Inbox 且按紧迫度/影响排序；A2 接受/修改/拒绝三动作状态正确、
 * 终态禁回退；A3 动作留痕（决策台账 decision_id 关联 + 台账行可查）。</p>
 */
class DecisionInboxServicePgTest {

    private static final String TENANT = "t61-" + UUID.randomUUID().toString().substring(0, 8);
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
        jdbc.update("DELETE FROM ecos_control.ecos_decision_inbox WHERE tenant_id = ?", TENANT);
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) {
            jdbc.update("DELETE FROM ecos_control.ecos_decision_inbox WHERE tenant_id = ?", TENANT);
            jdbc.update("DELETE FROM ecos_control.ecos_decision_ledger WHERE tenant_id = ? OR run_id LIKE 'inbox-%' AND actor_id = 'u-61'", TENANT);
        }
    }

    private static DecisionInboxService svc() {
        return new DecisionInboxService(com.chinacreator.gzcm.engine.ai.dao.DecisionInboxDao.of(jdbc), new DecisionLedgerService(com.chinacreator.gzcm.engine.ai.dao.DecisionLedgerDao.of(jdbc)));
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-6.1-A1: 建议进 Inbox 并按 priority/impact 排序")
    void inboxOrdered() {
        var s = svc();
        String low = s.submit("低优先级", null, "s1", 1, 10, null, null, TENANT);
        String high = s.submit("高优先级", null, "s2", 3, 99, null, null, TENANT);
        String mid = s.submit("中优先级", null, "s3", 3, 50, null, null, TENANT);
        assertNotNull(low);
        List<Map<String, Object>> list = s.pending().stream()
                .filter(m -> TENANT.equals(m.get("tenantId")) || m.get("inboxId").equals(low)
                        || m.get("inboxId").equals(high) || m.get("inboxId").equals(mid))
                .toList();
        // pending() 无 tenant 过滤（读面全租户）——按本条目的三个 id 顺序校验
        List<String> ids = s.pending().stream().map(m -> String.valueOf(m.get("inboxId"))).toList();
        int iHigh = ids.indexOf(high), iMid = ids.indexOf(mid), iLow = ids.indexOf(low);
        assertTrue(iHigh >= 0 && iMid >= 0 && iLow >= 0, "三条都应在 pending 中");
        assertTrue(iHigh < iMid, "priority 相同时 impact 大者在前");
        assertTrue(iMid < iLow, "priority 高者必须在前");
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("T-6.1-A2/A3: 三类动作状态正确 + 终态禁回退 + 台账留痕")
    void threeActionsAndTrace() {
        var s = svc();
        String a = s.submit("接受测试", "sum", "do X", 2, 10, null, null, TENANT);
        String m = s.submit("修改测试", "sum", "do Y", 2, 10, null, null, TENANT);
        String r = s.submit("拒绝测试", "sum", "do Z", 2, 10, null, null, TENANT);

        assertEquals("ACCEPTED", s.act(a, DecisionInboxService.Action.ACCEPT, "u-61", null, null));
        assertEquals("MODIFIED", s.act(m, DecisionInboxService.Action.MODIFY, "u-61", "改写后的建议", null));
        assertEquals("REJECTED", s.act(r, DecisionInboxService.Action.REJECT, "u-61", null, "不合规"));

        // 终态禁回退
        assertNull(s.act(a, DecisionInboxService.Action.REJECT, "u-61", null, "想反悔"),
                "已 ACCEPTED 不得再转为 REJECTED");
        assertEquals("ACCEPTED", s.byId(a).get("status"));

        // 参数强约束
        assertNull(s.act(s.submit("x", null, null, 1, 0, null, null, TENANT),
                DecisionInboxService.Action.MODIFY, "u-61", "", null), "MODIFY 缺内容必须拒绝");
        assertNull(s.act(s.submit("y", null, null, 1, 0, null, null, TENANT),
                DecisionInboxService.Action.REJECT, "u-61", null, null), "REJECT 缺理由必须拒绝");

        // A3：台账留痕（decision_id 关联 + 台账行可查）
        Map<String, Object> ma = s.byId(a);
        String decisionId = String.valueOf(ma.get("decisionId"));
        assertNotEquals("null", decisionId, "动作必须关联决策台账");
        List<Map<String, Object>> ledgerRows = jdbc.queryForList(
                "SELECT decision_id, outcome, policy_evals_json::text AS pe FROM ecos_control.ecos_decision_ledger " +
                "WHERE decision_id = ?", decisionId);
        assertEquals(1, ledgerRows.size(), "台账必须恰一行");
        assertEquals("ACCEPTED", ledgerRows.get(0).get("outcome"));
        assertTrue(String.valueOf(ledgerRows.get(0).get("pe")).contains("inbox_action"),
                "留痕必须标注 inbox_action 阶段");

        // 修改内容/拒绝理由落库
        assertEquals("改写后的建议", s.byId(m).get("modifiedContent"));
        assertEquals("不合规", s.byId(r).get("rejectionReason"));
    }

    @Test
    @DisplayName("T-6.1: 无存储如实返回 null/空（不伪装）")
    void noStorageHonest() {
        var s = new DecisionInboxService((com.chinacreator.gzcm.engine.ai.dao.DecisionInboxDao) null, null);
        assertNull(s.submit("t", null, null, 1, 0, null, null, null));
        assertTrue(s.pending().isEmpty());
        assertNull(s.act("x", DecisionInboxService.Action.ACCEPT, null, null, null));
        assertNull(s.byId("x"));
    }
}
