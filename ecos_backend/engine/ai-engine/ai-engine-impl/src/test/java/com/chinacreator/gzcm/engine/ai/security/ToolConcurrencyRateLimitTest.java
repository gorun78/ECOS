package com.chinacreator.gzcm.engine.ai.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.chinacreator.gzcm.common.security.guardrail.GuardrailDecisionContract;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-4.5（2026-12-01）验收：受限流约束的工具并发执行。
 *
 * <p>验收断言：A1 并发调用不突破限流阈值（硬上限）；A2 超额有排队行为（等待窗口翻转
 * 而非立即拒绝）；A3 有并发测试（本类）。</p>
 */
class ToolConcurrencyRateLimitTest {

    private static final String KEY = GuardrailDecisionContract.RATE_LIMIT_KEY_PREFIX + "u-1";

    @Test
    @DisplayName("T-4.5-A1/A3: 32 并发只放行 MAX_CALLS_PER_WINDOW 次（硬上限不被突破）")
    @Timeout(30)
    void concurrentNeverExceedsLimit() throws Exception {
        AiToolRateLimitGate gate = new AiToolRateLimitGate();
        int threads = 32;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger passed = new AtomicInteger();
        AtomicInteger denied = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    AiToolRateLimitGate.RateOutcome r = gate.acquire(KEY);
                    if (r.blocks()) {
                        denied.incrementAndGet();
                    } else {
                        passed.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(20, TimeUnit.SECONDS), "并发任务应全部完成");
        pool.shutdownNow();

        assertEquals(AiToolRateLimitGate.MAX_CALLS_PER_WINDOW, passed.get(),
                "放行数必须恰为阈值（不多不少），实际=" + passed.get());
        assertEquals(threads - AiToolRateLimitGate.MAX_CALLS_PER_WINDOW, denied.get(),
                "其余必须被拒，实际=" + denied.get());
    }

    @Test
    @DisplayName("T-4.5-A2: 超额时排队等待，窗口翻转后放行（而非立即拒绝）")
    @Timeout(30)
    void queueWaitsForWindowFlip() throws Exception {
        // 可控时钟：初始 t0；排队期间由测试线程推进到 t0 + WINDOW
        AtomicLong now = new AtomicLong(1_000_000L);
        AiToolRateLimitGate gate = new AiToolRateLimitGate(now::get);

        // 先耗尽额度
        for (int i = 0; i < AiToolRateLimitGate.MAX_CALLS_PER_WINDOW; i++) {
            assertFalse(gate.acquire(KEY).blocks(), "第 " + (i + 1) + " 次应放行");
        }
        assertTrue(gate.acquire(KEY).blocks(), "额度耗尽后立即调用应被拒");

        // 后台把时钟推进过窗口
        Thread flip = new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            now.addAndGet(AiToolRateLimitGate.WINDOW_MILLIS + 1);
        });
        flip.start();

        long t0 = System.currentTimeMillis();
        AiToolRateLimitGate.RateOutcome r = gate.acquireOrAwait(KEY, 10_000);
        long waited = System.currentTimeMillis() - t0;
        flip.join();

        assertFalse(r.blocks(), "窗口翻转后应排队放行，实际: " + r.reason());
        assertTrue(waited >= 150, "必须有真实等待（排队语义），实际等待=" + waited + "ms");
    }

    @Test
    @DisplayName("T-4.5-A2': 排队超时 ⇒ 按配额拒绝（REASON_QUEUE_TIMEOUT）")
    @Timeout(30)
    void queueTimeoutDenies() {
        AtomicLong now = new AtomicLong(5_000_000L);
        AiToolRateLimitGate gate = new AiToolRateLimitGate(now::get);
        for (int i = 0; i < AiToolRateLimitGate.MAX_CALLS_PER_WINDOW; i++) {
            gate.acquire(KEY);
        }
        long t0 = System.currentTimeMillis();
        AiToolRateLimitGate.RateOutcome r = gate.acquireOrAwait(KEY, 300);
        long waited = System.currentTimeMillis() - t0;

        assertTrue(r.blocks(), "等不到额度必须拒绝");
        assertEquals(AiToolRateLimitGate.REASON_QUEUE_TIMEOUT, r.reasonCode());
        assertTrue(waited >= 250, "必须等满等待上限才拒，实际=" + waited + "ms");
        // 排队探测不得额外计额：首次 acquire 已 +1（21 = 阈值 + 超限那一次），排队期间不再增长
        assertEquals(AiToolRateLimitGate.MAX_CALLS_PER_WINDOW + 1, gate.usedCalls(KEY),
                "排队不得重复消耗额度（应停在首次超限计数）");
    }

    @Test
    @DisplayName("T-4.5: 排队不适用于非配额拒绝（键缺失等立即返回）")
    void queueOnlyForQuotaExceeded() {
        AiToolRateLimitGate gate = new AiToolRateLimitGate();
        AiToolRateLimitGate.RateOutcome r = gate.acquireOrAwait("bad-key", 5000);
        assertTrue(r.blocks());
        assertEquals(AiToolRateLimitGate.REASON_KEY_OFF_CONTRACT, r.reasonCode(),
                "非配额拒绝必须立即返回（不排队）");
    }
}
