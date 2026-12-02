package com.chinacreator.gzcm.runtime.llm.metrics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-4.7（2026-12-01）验收：成本核算与 token 预算。
 *
 * <p>验收断言：A1 成本可按会话/租户归集（租户进程内视图 + 单价折算）；
 * A2 超配额拒绝（计前校验，必拒且不改既有默认行为）；A3 有单测（本类）。</p>
 */
class LlmCostAndQuotaTest {

    @Test
    @DisplayName("T-4.7-A1: 成本折算 = 输入/输出分别按单价（分/百万 token）")
    void costFenComputation() {
        // 1M 输入 @ 200 分 + 0.5M 输出 @ 600 分 = 200 + 300 = 500 分
        assertEquals(500L, LlmUsageMeter.costFen(1_000_000L, 500_000L, 200L, 600L));
        // 小额：1000 输入 @ 200 分/M = 0.2 分 ⇒ 四舍五入 0
        assertEquals(0L, LlmUsageMeter.costFen(1_000L, 0L, 200L, 600L));
        // 仅输出计价
        assertEquals(6L, LlmUsageMeter.costFen(0L, 10_000L, 200L, 600L));
    }

    @Test
    @DisplayName("T-4.7-A1: 未定价 ⇒ 成本不可得(-1)，禁按 0 假装免费")
    void unpricedIsUnavailable() {
        assertEquals(-1L, LlmUsageMeter.costFen(1000L, 1000L, -1L, -1L));
        assertEquals(-1L, LlmUsageMeter.costFen(1000L, 0L, -1L, 600L), "输入有量但输入未定价");
        assertEquals(-1L, LlmUsageMeter.costFen(0L, 1000L, 200L, -1L), "输出有量但输出未定价");
        // 零 token 不触发定价要求
        assertEquals(0L, LlmUsageMeter.costFen(0L, 0L, -1L, -1L));
    }

    @Test
    @DisplayName("T-4.7-A2: 预算内放行、超预算拒绝（>= 预算即拒）")
    void quotaDecision() {
        LlmQuotaGuard guard = new LlmQuotaGuard();
        assertEquals(LlmQuotaGuard.Decision.OK, guard.check(100, 1000));
        assertEquals(LlmQuotaGuard.Decision.OK, guard.check(999, 1000));
        assertEquals(LlmQuotaGuard.Decision.EXCEEDED, guard.check(1000, 1000));
        assertEquals(LlmQuotaGuard.Decision.EXCEEDED, guard.check(2000, 1000));
    }

    @Test
    @DisplayName("T-4.7-A2': 预算未启用（<=0）⇒ 恒放行（不改变既有行为）")
    void quotaDisabled() {
        LlmQuotaGuard guard = new LlmQuotaGuard();
        assertEquals(LlmQuotaGuard.Decision.OK, guard.check(Long.MAX_VALUE / 2, 0));
        assertEquals(LlmQuotaGuard.Decision.OK, guard.check(Long.MAX_VALUE / 2, -5));
    }

    @Test
    @DisplayName("T-4.7-A1: 租户归集累计；空租户/非正 token 不计")
    void tenantAggregation() {
        LlmQuotaGuard guard = new LlmQuotaGuard();
        guard.record("tenant-a", 100);
        guard.record("tenant-a", 250);
        guard.record("tenant-b", 50);
        guard.record(null, 1000);
        guard.record("tenant-a", 0);
        guard.record("tenant-a", -3);
        assertEquals(350L, guard.tenantUsage("tenant-a"));
        assertEquals(50L, guard.tenantUsage("tenant-b"));
        assertEquals(0L, guard.tenantUsage("tenant-unknown"));
        assertEquals(0L, guard.tenantUsage(null));
    }
}
