package com.chinacreator.gzcm.engine.ai.security;

import com.chinacreator.gzcm.engine.ai.service.ToolExecutorService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-5.2（2026-12-01）验收：策略前置拦截 + 求值留证（门本身单测）。
 *
 * <p>验收断言：A1 违规策略执行前被拦截（FORBIDDEN 判定为阻断态）；
 * A2 每次求值可查（lastEvaluations + 台账 entry 形态）；A3 需审批策略转审批（判定为
 * REQUIRE_APPROVAL 且 ToolExecutorService 映射为 APPROVAL_REQUIRED 阻断）。</p>
 *
 * <p>执行链级验证（动作真不执行）见 {@link ActionPolicyFrontGateChokepointTest}。</p>
 */
class ActionPolicyGateTest {

    @Test
    @DisplayName("T-5.2-A1: FORBIDDEN 策略判定为禁止；非法值 fail-closed 同禁止")
    void forbiddenAndFailClosed() {
        var g = new ActionPolicyGate();
        g.setPolicy("delete_db", "FORBIDDEN");
        assertEquals(ActionPolicyGate.Verdict.FORBIDDEN, g.evaluate("delete_db").verdict());
        // 非法值 ⇒ fail-closed
        g.setPolicy("weird_tool", "SOMETIMES");
        assertEquals(ActionPolicyGate.Verdict.FORBIDDEN, g.evaluate("weird_tool").verdict(),
                "非法策略值必须按禁止（fail-closed）");
    }

    @Test
    @DisplayName("T-5.2-A3: REQUIRE_APPROVAL 策略判定为需审批")
    void requireApproval() {
        var g = new ActionPolicyGate();
        g.setPolicy("write_file", "REQUIRE_APPROVAL");
        assertEquals(ActionPolicyGate.Verdict.REQUIRE_APPROVAL, g.evaluate("write_file").verdict());
    }

    @Test
    @DisplayName("T-5.2: 未配置 ⇒ AUTO（不改变既有行为）；AUTO 显式策略同")
    void unconfiguredIsAuto() {
        var g = new ActionPolicyGate();
        assertEquals(ActionPolicyGate.Verdict.AUTO, g.evaluate("anything").verdict());
        g.setPolicy("ok_tool", "AUTO");
        assertEquals(ActionPolicyGate.Verdict.AUTO, g.evaluate("ok_tool").verdict());
    }

    @Test
    @DisplayName("T-5.2: 通配 * 兜底；精确键优先于通配")
    void wildcardFallbackAndPrecedence() {
        var g = new ActionPolicyGate();
        g.setPolicy("*", "REQUIRE_APPROVAL");
        assertEquals(ActionPolicyGate.Verdict.REQUIRE_APPROVAL, g.evaluate("random_tool").verdict(),
                "未精确配置必须走 * 兜底");
        g.setPolicy("trusted_tool", "AUTO");
        assertEquals(ActionPolicyGate.Verdict.AUTO, g.evaluate("trusted_tool").verdict(),
                "精确键必须优先于 *");
    }

    @Test
    @DisplayName("T-5.2-A2: 每次求值可查（顺序保留、数量守恒、含台账 entry 形态）")
    void evaluationsQueryable() {
        var g = new ActionPolicyGate();
        g.setPolicy("t1", "AUTO");
        g.setPolicy("t2", "FORBIDDEN");
        g.evaluate("t1");
        g.evaluate("t2");
        g.evaluate("t3");
        List<ActionPolicyGate.Evaluation> evs = g.lastEvaluations();
        assertEquals(3, evs.size());
        assertEquals("t1", evs.get(0).toolName());
        assertEquals(ActionPolicyGate.Verdict.FORBIDDEN, evs.get(1).verdict());
        var entry = evs.get(1).toLedgerEntry();
        assertEquals("action_policy", entry.get("stage"));
        assertEquals("FORBIDDEN", entry.get("verdict"));
        assertEquals("t2", entry.get("tool"));
    }

    @Test
    @DisplayName("T-5.2: 策略可清除（回到 AUTO）")
    void clearPolicy() {
        var g = new ActionPolicyGate();
        g.setPolicy("t", "FORBIDDEN");
        g.setPolicy("t", "");  // 清除
        assertEquals(ActionPolicyGate.Verdict.AUTO, g.evaluate("t").verdict());
    }
}
