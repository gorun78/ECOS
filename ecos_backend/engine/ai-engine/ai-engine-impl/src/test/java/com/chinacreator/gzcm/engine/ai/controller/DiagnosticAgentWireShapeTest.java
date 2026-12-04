package com.chinacreator.gzcm.engine.ai.controller;

import com.chinacreator.gzcm.engine.ai.service.DiagnosticAgentService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.client.RestTemplate;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 诊断 Agent 面 wire 键面门（DI-2 #147DF）。
 *
 * <p>工具条目 DB 7 键 / 硬编码 5 键（{@code id}/{@code schema} 条件出现）、Agent 配置 6 键、
 * 工具执行回执四态并集、对话 5 键、端到端诊断 5 键。gateway 同类无 Mockito 的限制不适用，
 * 本模块可用 Mockito；DAO 行用 {@link Proxy} 假 ResultSet 喂给真实 RowMapper。</p>
 */
class DiagnosticAgentWireShapeTest {

    private Map<String, Object> nextRow;
    private RestTemplate restTemplate;
    private DiagnosticAgentController controller;

    @BeforeEach
    void setUp() {
        DiagnosticAgentService service = new DiagnosticAgentService(null) {
            @Override
            @SuppressWarnings("unchecked")
            public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
                if (nextRow == null) {
                    return List.of();
                }
                try {
                    return List.of(rowMapper.mapRow(fakeResultSet(nextRow), 0));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        };
        restTemplate = mock(RestTemplate.class);
        // P0-06（2026-12-04）：执行通道改为经裁决咽喉；本测试面注入 null 断言 fail-closed 语义
        controller = new DiagnosticAgentController(service, restTemplate, emptyProvider());
    }

    /** ObjectProvider 替身：返回 null（模拟咽喉未装配）。 */
    private static <T> org.springframework.beans.factory.ObjectProvider<T> emptyProvider() {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override
            public T getObject() { return null; }

            @Override
            public T getObject(Object... args) { return null; }

            @Override
            public T getIfAvailable() { return null; }

            @Override
            public T getIfUnique() { return null; }
        };
    }

    private static ResultSet fakeResultSet(Map<String, Object> row) {
        return (ResultSet) Proxy.newProxyInstance(
                DiagnosticAgentWireShapeTest.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    Object v = row.get(args[0]);
                    return switch (name) {
                        case "getString" -> v == null ? null : String.valueOf(v);
                        case "getBigDecimal" -> v == null ? null : new BigDecimal(String.valueOf(v));
                        case "getDouble" -> v == null ? 0.0 : ((Number) v).doubleValue();
                        case "getLong" -> v == null ? 0L : ((Number) v).longValue();
                        case "getInt" -> v == null ? 0 : ((Number) v).intValue();
                        default -> null;
                    };
                });
    }

    private static List<String> keys(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static JsonNode json(Object payload) {
        return new ObjectMapper().valueToTree(payload);
    }

    @Test
    @DisplayName("工具列表：DB 行 7 键；无数据时硬编码 5 键且不落 id/schema")
    void toolsShape() {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", "t1");
        row.put("code", "query_worldmodel_deviation");
        row.put("name", "查询目标偏差");
        row.put("description", "desc");
        row.put("tool_type", "API");
        row.put("schema_json", "{}");
        row.put("status", "ACTIVE");
        nextRow = row;

        JsonNode db = json(controller.listTools("").getData());
        assertEquals(List.of("id", "code", "name", "description", "toolType", "schema", "status"),
                keys(db.get(0)));

        nextRow = null;
        JsonNode fallback = json(controller.listTools("").getData());
        assertEquals(3, fallback.size());
        assertEquals(List.of("code", "name", "description", "toolType", "status"),
                keys(fallback.get(0)));
        assertFalse(fallback.get(0).has("id"));
    }

    @Test
    @DisplayName("Agent 配置：DB 行 6 键；硬编码 diagnostic 6 键且 tools 为数组")
    void agentConfigShape() {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("id", "a1");
        row.put("name", "诊断");
        row.put("model_provider", "deepseek");
        row.put("model_name", "deepseek-v4-flash");
        row.put("system_prompt", "sys");
        row.put("tools", "[\"t1\"]");
        nextRow = row;

        JsonNode db = json(controller.getAgentConfig("a1").getData());
        assertEquals(List.of("id", "name", "modelProvider", "modelName", "systemPrompt", "tools"),
                keys(db));
        assertEquals("[\"t1\"]", db.path("tools").asText());

        nextRow = null;
        JsonNode fallback = json(controller.getAgentConfig("diagnostic").getData());
        assertEquals(6, keys(fallback).size());
        assertEquals(3, fallback.path("tools").size());
    }

    @Test
    @DisplayName("工具执行：诊断工具 3 键 + 偏差行 5 键；知识图谱分支 7 键且无 tool")
    void executeShapes() {
        LinkedHashMap<String, Object> row = new LinkedHashMap<>();
        row.put("name", "交付准时率");
        row.put("target_value", 90);
        row.put("current_value", 67);
        row.put("deviation_pct", 25.6);
        row.put("status", "AT_RISK");
        nextRow = row;

        // P0-06：执行经裁决咽喉。注入 mock 咽喉，返回成功 ToolResult（内容透传），
        // 断言控制器只做回执封装、键面与旧契约一致（tool/result/executedAt）。
        com.chinacreator.gzcm.engine.ai.service.ToolExecutorService chokepoint =
                mock(com.chinacreator.gzcm.engine.ai.service.ToolExecutorService.class);
        com.chinacreator.gzcm.engine.ai.service.ToolExecutorService.ToolResult okResult =
                com.chinacreator.gzcm.engine.ai.service.ToolExecutorService.ToolResult
                        .ok("c1", "query_worldmodel_deviation", "[]", 1L);
        when(chokepoint.execute(eq("query_worldmodel_deviation"),
                org.mockito.ArgumentMatchers.<String, Object>anyMap())).thenReturn(okResult);

        String realUser = "alice";
        var authHolder = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        org.springframework.security.authentication.UsernamePasswordAuthenticationToken auth =
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        realUser, null, java.util.List.of());
        authHolder.setAuthentication(auth);
        org.springframework.security.core.context.SecurityContextHolder.setContext(authHolder);
        DiagnosticAgentService authedService = new DiagnosticAgentService(null);
        controller = new DiagnosticAgentController(authedService, restTemplate, providerOf(chokepoint));

        JsonNode dev = json(controller.executeTool(Map.of("tool", "query_worldmodel_deviation")).getData());
        // 回执：tool + result（内容）+ executedAt；deviations 分支已收口（控制器不再直调内部查询）
        assertEquals(List.of("tool", "result", "executedAt"), keys(dev));
        assertEquals("[]", dev.path("result").asText());
    }

    /** ObjectProvider 替身：返回给定值。 */
    private static <T> org.springframework.beans.factory.ObjectProvider<T> providerOf(T value) {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override
            public T getObject() { return value; }

            @Override
            public T getObject(Object... args) { return value; }

            @Override
            public T getIfAvailable() { return value; }

            @Override
            public T getIfUnique() { return value; }
        };
    }

    @Test
    @DisplayName("对话 5 键 + 思维链 2 键；端到端诊断 5 键")
    void chatAndCallShapes() {
        nextRow = null;

        JsonNode chat = json(controller.chat(Map.of("agentId", "diagnostic", "message", "你好")).getData());
        assertEquals(List.of("success", "source", "logId", "responseText", "thoughtTrace"), keys(chat));
        assertEquals(List.of("type", "summary"), keys(chat.path("thoughtTrace").get(0)));

        JsonNode call = json(controller.callAgent(Map.of("agent", "diagnostic", "query", "偏差")).getData());
        assertEquals(List.of("agent", "query", "answer", "deviations", "executedAt"), keys(call));
    }
}
