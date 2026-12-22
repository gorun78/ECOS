package com.chinacreator.gzcm.engine.ai.pipeline;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AipNodeTypesCatalogParityTest — 目录与执行器 switch 源码扫描对账（2026-12-21 属性面板重构批）。
 *
 * <p>照搬数据治理侧 {@code NodeCatalogParityTest} 纪律：目录是能力声明，执行器是事实，
 * 二者必须同源；{@code AgentStudioService.executeNode} 增删 case 分支必须同步
 * {@link AipNodeTypesCatalog#SUPPORTED}，漂移即 FAIL。</p>
 */
class AipNodeTypesCatalogParityTest {

    private static final Path STUDIO = Path.of(
            "src/main/java/com/chinacreator/gzcm/engine/ai/service/AgentStudioService.java");

    @Test
    @DisplayName("执行器 executeNode switch 分支类型集合与 SUPPORTED 等值")
    void switchBranchesMatchCatalog() throws IOException {
        String src = Files.readString(STUDIO, StandardCharsets.UTF_8);
        // 取 executeNode 的 switch (def.type) { ... } 块内 case "x" -> 的 x
        int switchStart = src.indexOf("switch (def.type)");
        assertTrue(switchStart > 0, "AgentStudioService 中未找到 switch (def.type) — 执行器分派点已改形，本门需同步");
        String block = src.substring(switchStart, Math.min(src.length(), switchStart + 1500));
        Matcher m = Pattern.compile("case\\s+\"([a-z]+)\"\\s*->").matcher(block);
        Set<String> branches = new TreeSet<>();
        while (m.find()) {
            branches.add(m.group(1));
        }
        assertEquals(new TreeSet<>(AipNodeTypesCatalog.SUPPORTED), branches,
                "执行器 switch 分支与 AipNodeTypesCatalog.SUPPORTED 漂移：目录=" + AipNodeTypesCatalog.SUPPORTED + " 分支=" + branches);
    }

    @Test
    @DisplayName("目录恰六类（与前端 nodeSchema 六类同源）")
    void catalogHasSixTypes() {
        assertEquals(6, AipNodeTypesCatalog.SUPPORTED.size());
    }
}
