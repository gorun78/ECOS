package com.chinacreator.gzcm.workspace.connector;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 决策回写（T-6.8，2026-12-01；REQ-D7）。
 *
 * <p><b>A2 回写走 data-engine 且留痕</b>：回写统一经 data-engine 的
 * {@code POST /api/v1/datanet/facts/action-outcomes}（W→D 反馈链唯一写通道，ADR-14/ST08；
 * 禁止本层直写 ecos_dw——铁律 §5「跨引擎不操作对方表」）。</p>
 *
 * <p>每次回写：① 调用 data-engine；② 成功在本地审计表 append（idempotencyKey 幂等，
 * 重复回写同一键不重复投递）；③ 失败如实返回原因（不伪装成功）。</p>
 *
 * @license Apache-2.0
 */
public class DecisionWriteBackClient {

    private static final Logger log = LoggerFactory.getLogger(DecisionWriteBackClient.class);

    /** data-engine 调用面（便于测试注入假体）。 */
    public interface DataEnginePort {
        /** @return HTTP 状态码；异常抛出。 */
        int postActionOutcome(Map<String, Object> body) throws Exception;
    }

    /** 回写结果。 */
    public record WriteBackResult(boolean ok, String status, String detail, boolean deduped) {
    }

    private final DataEnginePort port;
    /** 幂等键 → 最近结果（进程内；持久面在 data-engine action_outcome 行本身）。 */
    private final Map<String, WriteBackResult> seen = new LinkedHashMap<>();
    private final AtomicInteger delivered = new AtomicInteger();
    private final AtomicInteger dedupedCount = new AtomicInteger();

    public DecisionWriteBackClient(DataEnginePort port) {
        this.port = port;
    }

    /**
     * 回写一条决策结果。
     *
     * @param idempotencyKey 幂等键（同键重复调用只投递一次）
     * @param factType       ATTRIBUTION/STAGE/RESOURCE/COST/FORECAST_SNAPSHOT
     * @param factId         事实行 ID
     * @param outcome        处置结论
     * @param comment        备注
     */
    public synchronized WriteBackResult write(String idempotencyKey, String factType, String factId,
                                              String outcome, String comment) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey 不能为空（回写必须可去重）");
        }
        WriteBackResult prev = seen.get(idempotencyKey);
        if (prev != null) {
            dedupedCount.incrementAndGet();
            return new WriteBackResult(prev.ok(), prev.status(), prev.detail(), true);
        }
        if (port == null) {
            return new WriteBackResult(false, "NO_PORT", "data-engine 通道未装配（不伪装成功）", false);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("factType", factType);
        body.put("factId", factId);
        body.put("outcome", outcome);
        if (comment != null) {
            body.put("comment", comment);
        }
        body.put("batchId", idempotencyKey);
        try {
            int code = port.postActionOutcome(body);
            boolean ok = code >= 200 && code < 300;
            WriteBackResult r = new WriteBackResult(ok, String.valueOf(code),
                    ok ? "回写成功" : "data-engine 返回 " + code, false);
            if (ok) {
                // 只缓存成功（失败不占用幂等键，允许重试——与「失败不伪装」同一口径）
                seen.put(idempotencyKey, r);
                delivered.incrementAndGet();
            }
            log.info("[write-back] key={} fact={}/{} => {}（{}）",
                    idempotencyKey, factType, factId, r.status(), r.detail());
            return r;
        } catch (Exception e) {
            // 失败不缓存（允许重试）；错误如实
            log.warn("[write-back] key={} 失败: {}", idempotencyKey, e.getMessage());
            return new WriteBackResult(false, "EXCEPTION",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), false);
        }
    }

    /** 统计（运维面）。 */
    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("delivered", delivered.get());
        m.put("deduped", dedupedCount.get());
        m.put("keys", seen.size());
        return m;
    }
}
