package com.chinacreator.gzcm.gateway.traffic;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-5.5（2026-12-01）验收：域级灰度切流 + 一键回退。
 *
 * <p>验收断言：A1 核心链路可切（按前缀灰度）；A2 错误率前后可比（双通道计数）；
 * A3 可一键回退（percent=0 + 白名单清空 + 计数留痕）；灰度为稳定哈希（同主体恒同侧）。</p>
 */
class DomainTrafficShiftTest {

    private static final String PREFIX = "/api/v1/pipeline/";

    @Test
    @DisplayName("T-5.5-A3: 灰度→全量→回退演练（0→10→100→回退 0）")
    void shiftAndRollbackDrill() {
        var t = new DomainTrafficShift();
        t.register(PREFIX);

        // 0%：全部 stable
        for (int i = 0; i < 50; i++) {
            assertFalse(t.isCanary(PREFIX, "u" + i), "0% 不得有 canary");
        }
        // 10%：稳定哈希下有部分 canary（统计非零且非全量）
        t.setPercent(PREFIX, 10);
        int canary = 0;
        for (int i = 0; i < 200; i++) {
            if (t.isCanary(PREFIX, "u" + i)) {
                canary++;
            }
        }
        assertTrue(canary > 0 && canary < 200, "10% 灰度应有部分命中，实际=" + canary);
        // 100%：全 canary
        t.setPercent(PREFIX, 100);
        assertTrue(t.isCanary(PREFIX, "any"));
        // 一键回退
        t.rollback(PREFIX);
        assertFalse(t.isCanary(PREFIX, "any"), "回退后必须全 stable");
        Map<String, Object> snap = t.snapshot(PREFIX);
        assertEquals(0, snap.get("percent"));
        assertEquals(1, snap.get("rollbackCount"), "回退必须留痕");
    }

    @Test
    @DisplayName("T-5.5: 稳定哈希——同主体同域恒同侧（禁随机抖动）")
    void stableHashDeterministic() {
        var t = new DomainTrafficShift();
        t.setPercent(PREFIX, 37);
        for (String u : Set.of("alice", "bob", "carol", "dave")) {
            boolean first = t.isCanary(PREFIX, u);
            for (int i = 0; i < 20; i++) {
                assertEquals(first, t.isCanary(PREFIX, u), "同主体必须恒同侧: " + u);
            }
        }
    }

    @Test
    @DisplayName("T-5.5: 白名单先于百分比（0% 时白名单仍进 canary）")
    void allowlistPrecedesPercent() {
        var t = new DomainTrafficShift();
        t.register(PREFIX);
        t.allow(PREFIX, "vip-user", true);
        assertTrue(t.isCanary(PREFIX, "vip-user"), "白名单必须优先于 0%");
        assertFalse(t.isCanary(PREFIX, "normal-user"));
        t.rollback(PREFIX);
        assertFalse(t.isCanary(PREFIX, "vip-user"), "回退必须清空白名单（否则回退不彻底）");
    }

    @Test
    @DisplayName("T-5.5-A2: 错误率双通道可比（stable/canary 分别计数）")
    void errorRatesComparable() {
        var t = new DomainTrafficShift();
        t.register(PREFIX);
        // stable: 10 请求 1 错误（10%）
        for (int i = 0; i < 10; i++) {
            t.record(PREFIX, false, i == 0);
        }
        // canary: 10 请求 1 错误（10%）
        for (int i = 0; i < 10; i++) {
            t.record(PREFIX, true, i == 0);
        }
        Map<String, Object> s = t.snapshot(PREFIX);
        assertEquals(10L, s.get("stableRequests"));
        assertEquals(10L, s.get("canaryRequests"));
        assertEquals(10.0, s.get("stableErrorRate"));
        assertEquals(10.0, s.get("canaryErrorRate"), "错误率必须可对比（持平判定依据）");
    }

    @Test
    @DisplayName("T-5.5: 未注册域不切流；前缀最长匹配")
    void unregisteredAndLongestMatch() {
        var t = new DomainTrafficShift();
        assertFalse(t.isCanary("/api/v1/unknown/", "u"), "未注册域必须全 stable");
        t.register("/api/v1/");
        t.register("/api/v1/pipeline/");
        assertEquals("/api/v1/pipeline/", t.matchPrefix("/api/v1/pipeline/definitions"),
                "必须最长前缀匹配");
        assertEquals("/api/v1/", t.matchPrefix("/api/v1/auth/me"));
        assertNull(t.matchPrefix("/other/path"));
    }

    @Test
    @DisplayName("T-5.5: 非法参数拒绝（percent 越界）")
    void invalidPercentRejected() {
        var t = new DomainTrafficShift();
        assertThrows(IllegalArgumentException.class, () -> t.setPercent(PREFIX, -1));
        assertThrows(IllegalArgumentException.class, () -> t.setPercent(PREFIX, 101));
    }
}
