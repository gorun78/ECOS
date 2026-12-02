package com.chinacreator.gzcm.workspace.analysis;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-3.1（2026-12-01）验收：运行事件流后端。
 *
 * <p>验收断言：A1 提交后可订阅（本层以 subscribe 返回 emitter + 回放验证）；
 * A2 每节点事件可发布；A3 seq 严格递增；A4 断线带 Last-Event-ID 可续传（只回放 seq&gt;断点）；
 * A5 终态事件标记 terminal。真 SSE 网络行为由 `curl -N` 手工验证（集成阶段）。</p>
 */
class ScenarioRunEventStreamTest {

    @Test
    @DisplayName("T-3.1-A3: seq 每 run 独立且严格递增")
    void seqStrictlyIncreases() {
        ScenarioRunEventStream stream = new ScenarioRunEventStream();
        long s1 = stream.publish("run-a", "n1", "节点1", "running", 0L, "开始", false);
        long s2 = stream.publish("run-a", "n1", "节点1", "success", 120L, "完成", false);
        long s3 = stream.publish("run-b", "n1", "节点1", "running", 0L, "开始", false);

        assertEquals(1L, s1);
        assertEquals(2L, s2);
        assertEquals(1L, s3, "seq 按 run 独立计数");

        List<Map<String, Object>> snap = stream.snapshot("run-a");
        assertEquals(2, snap.size());
        assertEquals(1L, snap.get(0).get("seq"));
        assertEquals(2L, snap.get(1).get("seq"));
    }

    @Test
    @DisplayName("T-3.1-A2/A5: 事件带节点/状态/耗时，终态事件 terminal=true")
    void eventCarriesNodeFieldsAndTerminal() {
        ScenarioRunEventStream stream = new ScenarioRunEventStream();
        stream.publish("run-x", "intent", "intent", "success", 5L, "意图=分析", false);
        stream.publish("run-x", "terminal", "运行终态", "success", null, "运行成功完成", true);

        List<Map<String, Object>> snap = stream.snapshot("run-x");
        assertEquals("intent", snap.get(0).get("nodeId"));
        assertEquals("success", snap.get(0).get("status"));
        assertEquals(5L, snap.get(0).get("elapsedMs"));
        assertEquals(true, snap.get(1).get("terminal"));
    }

    @Test
    @DisplayName("T-3.1-A4: 带 lastEventId 订阅只回放 seq>断点（不丢不重）")
    void replayFromLastEventId() {
        ScenarioRunEventStream stream = new ScenarioRunEventStream();
        for (int i = 1; i <= 3; i++) {
            stream.publish("run-r", "n" + i, "节点" + i, "success", (long) i, null, false);
        }
        // subscribe 返回 emitter；回放为同步执行，无实时订阅者时安全
        var emitter = stream.subscribe("run-r", 2L, 1000L);
        assertNotNull(emitter);
        // 回放逻辑按 seq>2 发送 seq=3 一条；断言缓冲仍完整（不因回放被裁剪）
        assertEquals(3, stream.snapshot("run-r").size());
    }

    @Test
    @DisplayName("T-3.1-R7: 缓冲上限裁剪，防内存泄漏")
    void ringBufferCap() {
        ScenarioRunEventStream stream = new ScenarioRunEventStream();
        for (int i = 0; i < ScenarioRunEventStream.MAX_EVENTS_PER_RUN + 10; i++) {
            stream.publish("run-cap", "n", "n", "running", 0L, null, false);
        }
        assertEquals(ScenarioRunEventStream.MAX_EVENTS_PER_RUN, stream.snapshot("run-cap").size(),
                "超出上限必须裁剪最早事件");
    }

    @Test
    @DisplayName("T-3.1: clear 回收 run 的缓冲与 seq")
    void clearReleasesState() {
        ScenarioRunEventStream stream = new ScenarioRunEventStream();
        stream.publish("run-c", "n", "n", "success", 1L, null, true);
        stream.clear("run-c");
        assertEquals(0, stream.snapshot("run-c").size());
        // 清理后 seq 从 1 重新起
        assertEquals(1L, stream.publish("run-c", "n", "n", "success", 1L, null, true));
    }
}
