package com.chinacreator.gzcm.workspace.connector;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-6.8（2026-12-01）验收：高频连接器 + 决策回写。
 *
 * <p>A1 连接器可用（真实本地 HTTP 探活 2xx/4xx 判定）；A2 回写留痕
 * （走 data-engine 通道、幂等去重、失败如实不伪装）。</p>
 */
class ConnectorAndWriteBackTest {

    private static HttpServer server;
    private static int port;

    @BeforeAll
    static void up() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", ex -> {
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        server.createContext("/down", ex -> {
            ex.sendResponseHeaders(503, -1);
            ex.close();
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterAll
    static void down() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("T-6.8-A1: REST/WEBHOOK 真实探活（2xx 通 / 503 不通）")
    void httpProbes() {
        var reg = new ConnectorRegistry();
        reg.register(new ConnectorRegistry.Connector("crm", ConnectorRegistry.Type.REST,
                "http://127.0.0.1:" + port + "/ok", Map.of()));
        reg.register(new ConnectorRegistry.Connector("hooks", ConnectorRegistry.Type.WEBHOOK,
                "http://127.0.0.1:" + port + "/ok", Map.of("X-Source", "ecos")));
        reg.register(new ConnectorRegistry.Connector("broken", ConnectorRegistry.Type.REST,
                "http://127.0.0.1:" + port + "/down", Map.of()));
        reg.register(new ConnectorRegistry.Connector("unreachable", ConnectorRegistry.Type.REST,
                "http://127.0.0.1:1/never", Map.of()));

        var r1 = reg.probe("crm");
        assertTrue(r1.ok());
        assertEquals(200, r1.status());
        assertTrue(reg.probe("hooks").ok(), "WEBHOOK POST 探活应通");

        var r3 = reg.probe("broken");
        assertFalse(r3.ok(), "503 必须判不通");
        assertEquals(503, r3.status());

        var r4 = reg.probe("unreachable");
        assertFalse(r4.ok(), "不可达必须判不通（不伪装）");
        assertEquals(0, r4.status());

        assertFalse(reg.probe("missing").ok());
        assertEquals(4, reg.size());
    }

    @Test
    @DisplayName("T-6.8-A1': JDBC 连接器探活（真连 PG）")
    void jdbcProbe() {
        var reg = new ConnectorRegistry();
        reg.register(new ConnectorRegistry.Connector("pg", ConnectorRegistry.Type.JDBC,
                "jdbc:postgresql://127.0.0.1:5432/sys_man?user=postgres&password=postgres", Map.of()));
        var r = reg.probe("pg");
        if (r.ok()) {
            assertTrue(r.detail().contains("OK"));
        } else {
            // PG 不在时如实失败（不伪装）——detail 必须给原因
            assertFalse(r.detail().isBlank());
        }
    }

    @Test
    @DisplayName("T-6.8-A2: 回写幂等去重（同键只投递一次）+ 成功计数")
    void writeBackIdempotent() {
        AtomicInteger calls = new AtomicInteger();
        DecisionWriteBackClient c = new DecisionWriteBackClient(body -> {
            calls.incrementAndGet();
            assertTrue(body.containsKey("factId"));
            assertEquals("k-1", body.get("batchId"));
            return 201;
        });
        var r1 = c.write("k-1", "ATTRIBUTION", "fact-1", "ACCEPTED", "demo");
        assertTrue(r1.ok());
        assertFalse(r1.deduped());
        var r2 = c.write("k-1", "ATTRIBUTION", "fact-1", "ACCEPTED", "demo");
        assertTrue(r2.ok());
        assertTrue(r2.deduped(), "同键重投必须去重");
        assertEquals(1, calls.get(), "data-engine 只被调一次");
        Map<String, Object> st = c.stats();
        assertEquals(1, st.get("delivered"));
        assertEquals(1, st.get("deduped"));
    }

    @Test
    @DisplayName("T-6.8-A2': 失败如实（异常/非 2xx/无通道均不伪装成功，且可重试）")
    void writeBackFailHonest() {
        var fail = new DecisionWriteBackClient(body -> 500);
        var r1 = fail.write("k-2", "STAGE", "f", "x", null);
        assertFalse(r1.ok());
        assertEquals("500", r1.status());

        var boom = new DecisionWriteBackClient(body -> {
            throw new java.io.IOException("connection refused");
        });
        var r2 = boom.write("k-3", "STAGE", "f", "x", null);
        assertFalse(r2.ok());
        assertEquals("EXCEPTION", r2.status());
        assertTrue(r2.detail().contains("connection refused"));

        // 失败未缓存 ⇒ 可重试
        AtomicInteger calls = new AtomicInteger();
        var retry = new DecisionWriteBackClient(body -> calls.incrementAndGet() == 1 ? 500 : 200);
        assertFalse(retry.write("k-4", "COST", "f", "x", null).ok());
        assertTrue(retry.write("k-4", "COST", "f", "x", null).ok(), "失败后同键可重试成功");

        var noPort = new DecisionWriteBackClient(null);
        var r3 = noPort.write("k-5", "COST", "f", "x", null);
        assertFalse(r3.ok());
        assertEquals("NO_PORT", r3.status());

        assertThrows(IllegalArgumentException.class,
                () -> noPort.write("", "COST", "f", "x", null), "空幂等键必须拒绝");
    }

    @Test
    @DisplayName("T-6.8: 注册表拒绝空 code；describe 汇总")
    void registryBasics() {
        var reg = new ConnectorRegistry();
        assertThrows(IllegalArgumentException.class,
                () -> reg.register(new ConnectorRegistry.Connector("", ConnectorRegistry.Type.REST, "x", Map.of())));
        reg.register(new ConnectorRegistry.Connector("b", ConnectorRegistry.Type.REST, "http://x", Map.of()));
        reg.register(new ConnectorRegistry.Connector("a", ConnectorRegistry.Type.REST, "http://y", Map.of()));
        @SuppressWarnings("unchecked")
        List<String> codes = (List<String>) reg.describe().get("codes");
        assertEquals(List.of("a", "b"), codes);
    }
}
