package com.chinacreator.gzcm.engine.ai.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * T-4.4（2026-12-01）验收：工具注册表化 + 裁决咽喉不可绕过。
 *
 * <p>验收断言：A1 新工具经 register 即接入（零代码：schema+executor 注入即可用）；
 * A2 未持裁决令牌的执行一律 fail-closed；令牌与工具名不匹配也拒；
 * 持合法令牌则正常执行（证明不是把功能打死）。</p>
 */
class ToolRegistryAdjudicationGuardTest {

    private static ToolRegistry newRegistry() {
        return new ToolRegistry(mock(RestTemplate.class));
    }

    private static ToolSchema schema(String name) {
        ToolSchema s = new ToolSchema();
        s.setName(name);
        s.setDescription("test tool");
        return s;
    }

    @Test
    @DisplayName("T-4.4-A2: 直接 execute（未裁决）⇒ fail-closed，且执行器不被调用")
    void directExecuteDenied() {
        ToolRegistry reg = newRegistry();
        boolean[] invoked = {false};
        reg.register(schema("t.echo"), args -> {
            invoked[0] = true;
            return ToolExecutorService.ToolResult.ok("id", "t.echo", "{}", 0);
        });

        var r = reg.execute("t.echo", Map.of());
        assertFalse(r.isSuccess(), "未裁决执行必须被拒");
        assertTrue(String.valueOf(r.getError()).contains("裁决"), "拒绝原因必须指明裁决咽喉: " + r.getError());
        assertFalse(invoked[0], "拒绝必须发生在执行器调用之前");
    }

    @Test
    @DisplayName("T-4.4-A2: 令牌工具名不匹配 ⇒ 拒绝")
    void mismatchedTokenDenied() {
        ToolRegistry reg = newRegistry();
        boolean[] invoked = {false};
        reg.register(schema("t.a"), args -> {
            invoked[0] = true;
            return ToolExecutorService.ToolResult.ok("id", "t.a", "{}", 0);
        });
        var r = reg.executeAdjudicated(ToolRegistry.issueAdjudicatedToken("t.b"), "t.a", Map.of());
        assertFalse(r.isSuccess());
        assertFalse(invoked[0]);
    }

    @Test
    @DisplayName("T-4.4-A1/A2: 持合法令牌 ⇒ 正常执行（裁决后通道可用）")
    void adjudicatedExecutionWorks() {
        ToolRegistry reg = newRegistry();
        boolean[] invoked = {false};
        reg.register(schema("t.ok"), args -> {
            invoked[0] = true;
            return ToolExecutorService.ToolResult.ok("id", "t.ok", "{\"v\":1}", 0);
        });
        var r = reg.executeAdjudicated(ToolRegistry.issueAdjudicatedToken("t.ok"), "t.ok", Map.of());
        assertTrue(r.isSuccess(), "裁决后必须可执行: " + r.getError());
        assertTrue(invoked[0]);
    }

    @Test
    @DisplayName("T-4.4-A1: 零代码接入 —— register 后立即出现在 schema 列表与 has()")
    void zeroCodeRegistration() {
        ToolRegistry reg = newRegistry();
        reg.register(schema("t.new"), args -> ToolExecutorService.ToolResult.ok("id", "t.new", "{}", 0));
        assertTrue(reg.has("t.new"));
        assertNotNull(reg.get("t.new"));
        assertTrue(reg.listAll().stream().anyMatch(s -> "t.new".equals(s.getName())));
    }
}
