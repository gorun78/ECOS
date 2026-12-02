package com.chinacreator.gzcm.workspace.connector;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 高频连接器适配层（T-6.8，2026-12-01；REQ-D7）。
 *
 * <p><b>A1 连接器可用</b>：内置三型高频连接器，探活即真实调用：</p>
 * <ul>
 *   <li>{@code REST}：GET 端点探活（2xx 为通）；</li>
 *   <li>{@code WEBHOOK}：POST JSON 探活（2xx 为通）；</li>
 *   <li>{@code JDBC}：{@code Connection.isValid} 探活。</li>
 * </ul>
 *
 * <p>连接器定义在注册表内（code → 配置），探活结果如实返回（错误不吞）。</p>
 *
 * @license Apache-2.0
 */
public class ConnectorRegistry {

    /** 连接器类型。 */
    public enum Type { REST, WEBHOOK, JDBC }

    /** 连接器定义。 */
    public record Connector(String code, Type type, String endpoint, Map<String, String> headers) {
    }

    /** 探活结果。 */
    public record ProbeResult(boolean ok, int status, String detail, long elapsedMs) {
    }

    private final Map<String, Connector> connectors = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    public void register(Connector c) {
        if (c == null || c.code() == null || c.code().isBlank()) {
            throw new IllegalArgumentException("连接器 code 不能为空");
        }
        connectors.put(c.code(), c);
    }

    public Connector get(String code) {
        return connectors.get(code);
    }

    public int size() {
        return connectors.size();
    }

    /** 探活（A1）：真实网络/DB 调用，异常折叠为 ok=false + 原因（不是静默成功）。 */
    public ProbeResult probe(String code) {
        Connector c = connectors.get(code);
        if (c == null) {
            return new ProbeResult(false, 0, "连接器未注册: " + code, 0);
        }
        long start = System.currentTimeMillis();
        try {
            return switch (c.type()) {
                case REST -> probeHttp(c, "GET", null);
                case WEBHOOK -> probeHttp(c, "POST", "{\"probe\":true}");
                case JDBC -> probeJdbc(c, start);
            };
        } catch (Exception e) {
            return new ProbeResult(false, 0,
                    c.type() + " 探活异常: " + e.getClass().getSimpleName() + ": " + e.getMessage(),
                    System.currentTimeMillis() - start);
        }
    }

    private ProbeResult probeHttp(Connector c, String method, String body) throws Exception {
        long start = System.currentTimeMillis();
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(c.endpoint()))
                .timeout(Duration.ofSeconds(8));
        if (c.headers() != null) {
            c.headers().forEach(b::header);
        }
        if ("POST".equals(method)) {
            b.header("Content-Type", "application/json");
            b.POST(HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body));
        } else {
            b.GET();
        }
        HttpResponse<String> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        boolean ok = resp.statusCode() >= 200 && resp.statusCode() < 300;
        return new ProbeResult(ok, resp.statusCode(),
                ok ? "OK" : "HTTP " + resp.statusCode(),
                System.currentTimeMillis() - start);
    }

    private ProbeResult probeJdbc(Connector c, long start) {
        try (java.sql.Connection conn = java.sql.DriverManager.getConnection(c.endpoint())) {
            boolean ok = conn.isValid(3);
            return new ProbeResult(ok, 0, ok ? "OK" : "isValid=false",
                    System.currentTimeMillis() - start);
        } catch (Exception e) {
            return new ProbeResult(false, 0, "JDBC 失败: " + e.getMessage(),
                    System.currentTimeMillis() - start);
        }
    }

    /** 汇总（运维面）。 */
    public Map<String, Object> describe() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", connectors.size());
        out.put("codes", connectors.keySet().stream().sorted().toList());
        return out;
    }
}
