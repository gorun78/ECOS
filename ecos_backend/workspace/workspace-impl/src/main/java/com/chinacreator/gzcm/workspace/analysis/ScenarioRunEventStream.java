package com.chinacreator.gzcm.workspace.analysis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 场景运行事件流（T-3.1，2026-12-01；REQ-B12）。
 *
 * <p>职责：运行期节点级事件的<b>发布</b>（seq 单调递增）、<b>回放</b>（Last-Event-ID 续传）
 * 与 <b>SSE 推送</b>。事件体契约：</p>
 *
 * <pre>{runId, seq, nodeId, nodeLabel, status, elapsedMs, outputSummary, terminal}</pre>
 *
 * <p>纪律：</p>
 * <ul>
 *   <li>seq 每 run 独立且严格递增；同一事件重复投递由前端按 (runId,seq) 去重；</li>
 *   <li>事件仅数值与标识（无 prompt / 补全原文，F06-03 同纪律）；</li>
 *   <li>内存缓冲（每 run 上限 {@value #MAX_EVENTS_PER_RUN} 条，超出丢弃最早，防泄漏 R7）——
 *       终态以落库（ecos_scenario_run）为准，事件流是对过程的可观测补充，不是真相源；</li>
 *   <li>订阅时带 lastEventId ⇒ 先回放 seq&gt;lastEventId 的历史，再接实时流（不丢不重）；</li>
 *   <li>emitter 异常/超时自动摘除，连接数受客户端卸载与超时双重约束（T-3.2 前端负责 close）。</li>
 * </ul>
 *
 * @license Apache-2.0
 */
@Component
public class ScenarioRunEventStream {

    private static final Logger log = LoggerFactory.getLogger(ScenarioRunEventStream.class);

    /** 每 run 事件缓冲上限（超出丢最早，防内存泄漏）。 */
    static final int MAX_EVENTS_PER_RUN = 500;

    /** 每 run 的 seq 计数器。 */
    private final Map<String, AtomicLong> seqByRun = new ConcurrentHashMap<>();

    /** 每 run 的事件环形缓冲（按 seq 升序）。 */
    private final Map<String, List<Map<String, Object>>> eventsByRun = new ConcurrentHashMap<>();

    /** 活跃订阅者。 */
    private final Map<String, CopyOnWriteArrayList<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    /**
     * 发布一条事件（线程安全；返回分配到的 seq）。
     *
     * @param runId   运行 ID
     * @param nodeId  节点 ID（step 级事件可用 step 名）
     * @param label   节点标签（人类可读）
     * @param status  running/success/failed/skipped
     * @param elapsedMs 耗时（毫秒；未知传 null）
     * @param outputSummary 输出摘要（可为 null；禁传 prompt/补全原文）
     * @param terminal 是否终态事件
     */
    public long publish(String runId, String nodeId, String label, String status,
                        Long elapsedMs, String outputSummary, boolean terminal) {
        if (runId == null || runId.isBlank()) {
            return -1L;
        }
        long seq = seqByRun.computeIfAbsent(runId, k -> new AtomicLong()).incrementAndGet();
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("runId", runId);
        event.put("seq", seq);
        event.put("nodeId", nodeId);
        event.put("nodeLabel", label);
        event.put("status", status);
        event.put("elapsedMs", elapsedMs);
        event.put("outputSummary", outputSummary);
        event.put("terminal", terminal);
        event.put("timestamp", System.currentTimeMillis());

        List<Map<String, Object>> buf = eventsByRun.computeIfAbsent(runId,
                k -> new CopyOnWriteArrayList<>());
        buf.add(event);
        // 环形裁剪：超出上限移最早（并清理 seq 已过期的 run）
        while (buf.size() > MAX_EVENTS_PER_RUN) {
            buf.remove(0);
        }
        push(runId, event);
        return seq;
    }

    private void push(String runId, Map<String, Object> event) {
        CopyOnWriteArrayList<SseEmitter> list = subscribers.get(runId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(event.get("seq")))
                        .name("node")
                        .data(event));
            } catch (IOException | IllegalStateException e) {
                // 客户端已断开：摘除（不刷错误日志，R7 连接泄漏防线）
                list.remove(emitter);
                log.debug("[run-events] emitter 断开摘除: run={} err={}", runId, e.getMessage());
            }
        }
    }

    /**
     * 订阅某 run 的事件流。
     *
     * @param runId   运行 ID
     * @param lastEventId 上次收到的 seq（断线续传；null/0 表示从头）
     * @param timeoutMs emitter 超时（0 用默认 5 分钟）
     */
    public SseEmitter subscribe(String runId, Long lastEventId, long timeoutMs) {
        long timeout = timeoutMs > 0 ? timeoutMs : 5 * 60 * 1000L;
        SseEmitter emitter = new SseEmitter(timeout);
        CopyOnWriteArrayList<SseEmitter> list = subscribers.computeIfAbsent(runId,
                k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        emitter.onCompletion(() -> list.remove(emitter));
        emitter.onTimeout(() -> list.remove(emitter));
        emitter.onError(e -> list.remove(emitter));

        // 回放 seq > lastEventId 的历史（续传不丢）
        long from = lastEventId == null ? 0L : lastEventId;
        List<Map<String, Object>> buf = eventsByRun.get(runId);
        if (buf != null) {
            List<Map<String, Object>> snapshot = new ArrayList<>(buf);
            for (Map<String, Object> ev : snapshot) {
                long seq = ((Number) ev.get("seq")).longValue();
                if (seq <= from) {
                    continue;
                }
                try {
                    emitter.send(SseEmitter.event()
                            .id(String.valueOf(seq))
                            .name("node")
                            .data(ev));
                } catch (IOException e) {
                    list.remove(emitter);
                    break;
                }
            }
        }
        return emitter;
    }

    /** 查询某 run 已发布的事件快照（测试与运维面用）。 */
    public List<Map<String, Object>> snapshot(String runId) {
        List<Map<String, Object>> buf = eventsByRun.get(runId);
        return buf == null ? List.of() : List.copyOf(buf);
    }

    /** 清理某 run 的事件与订阅（运行结束且前端终态确认后可调；当前保留供长期运行回收）。 */
    public void clear(String runId) {
        eventsByRun.remove(runId);
        seqByRun.remove(runId);
        CopyOnWriteArrayList<SseEmitter> list = subscribers.remove(runId);
        if (list != null) {
            for (SseEmitter e : list) {
                try {
                    e.complete();
                } catch (RuntimeException ignored) {
                    // 已结束的 emitter 忽略
                }
            }
        }
    }
}
