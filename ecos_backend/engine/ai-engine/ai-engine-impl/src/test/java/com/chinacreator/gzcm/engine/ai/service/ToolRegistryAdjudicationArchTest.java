package com.chinacreator.gzcm.engine.ai.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-4.4 A3（2026-12-01）架构守卫：工具执行必经裁决咽喉。
 *
 * <p>静态扫描 ai-engine-impl main 源码：</p>
 * <ul>
 *   <li>签发令牌（{@code issueAdjudicatedToken}）的调用点<b>只允许</b>出现在
 *       {@link ToolExecutorService}（裁决链所在类）；</li>
 *   <li>registry 通道执行（{@code executeAdjudicated}）的调用点同样只允许在
 *       {@link ToolExecutorService}；</li>
 *   <li>ToolRegistry 自身对 {@code execute(} 的公开直调已 fail-closed（行为由
 *       ToolRegistryAdjudicationGuardTest 覆盖）。</li>
 * </ul>
 */
class ToolRegistryAdjudicationArchTest {

    private static final Path MAIN = Paths.get("src/main/java");

    private static List<String> javaFiles() throws IOException {
        try (Stream<Path> st = Files.walk(MAIN)) {
            return st.filter(p -> p.toString().endsWith(".java"))
                    .map(p -> p.toString().replace('\\', '/'))
                    .toList();
        }
    }

    /** 收集某符号的调用点（排除符号定义所在类与注释行）。 */
    private static List<String> callSites(String symbol) throws IOException {
        List<String> hits = new ArrayList<>();
        for (String f : javaFiles()) {
            String name = f.substring(f.lastIndexOf('/') + 1);
            if ("ToolRegistry.java".equals(name)) {
                continue; // 定义类本身
            }
            String content = Files.readString(Paths.get(f), StandardCharsets.UTF_8);
            for (String line : content.lines().toList()) {
                String t = line.trim();
                if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) {
                    continue; // 注释不算调用
                }
                if (t.contains(symbol)) {
                    hits.add(name + ": " + t);
                }
            }
        }
        return hits;
    }

    @Test
    @DisplayName("T-4.4-A3: 令牌签发只允许在 ToolExecutorService")
    void tokenIssuanceOnlyInExecutor() throws IOException {
        List<String> sites = callSites("issueAdjudicatedToken(");
        List<String> illegal = sites.stream()
                .filter(s -> !s.startsWith("ToolExecutorService.java:"))
                .toList();
        assertTrue(illegal.isEmpty(),
                "令牌签发只允许在 ToolExecutorService（裁决链），违规调用点: " + illegal);
        assertFalse(sites.isEmpty(), "ToolExecutorService 必须持有唯一签发点（否则执行链断了）");
    }

    @Test
    @DisplayName("T-4.4-A3: executeAdjudicated 只允许在 ToolExecutorService 调用")
    void adjudicatedExecutionOnlyInExecutor() throws IOException {
        List<String> sites = callSites("executeAdjudicated(");
        List<String> illegal = sites.stream()
                .filter(s -> !s.startsWith("ToolExecutorService.java:"))
                .toList();
        assertTrue(illegal.isEmpty(),
                "registry 执行只允许经 ToolExecutorService，违规调用点: " + illegal);
    }

    @Test
    @DisplayName("T-4.4-A2': ToolRegistry 的裸 execute 已 fail-closed（源码证据）")
    void bareExecuteIsFailClosed() throws IOException {
        String src = Files.readString(
                Paths.get("src/main/java/com/chinacreator/gzcm/engine/ai/service/ToolRegistry.java"),
                StandardCharsets.UTF_8);
        // 裸 execute 方法体内必须直接返回 fail（不得出现 executor.apply 调用）
        int idx = src.indexOf("public ToolExecutorService.ToolResult execute(String name");
        assertTrue(idx > 0, "execute(String, Map) 必须存在（兼容签名）");
        int bodyEnd = src.indexOf("\n    }", idx);
        String body = src.substring(idx, bodyEnd);
        assertTrue(body.contains("ToolResult.fail"), "裸 execute 必须直接 fail: " + body);
        assertFalse(body.contains("executor.apply"), "裸 execute 不得触达执行器");
    }
}
