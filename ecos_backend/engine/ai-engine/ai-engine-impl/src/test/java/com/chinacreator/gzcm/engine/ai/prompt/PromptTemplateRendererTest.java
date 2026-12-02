package com.chinacreator.gzcm.engine.ai.prompt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-4.1（2026-12-01）验收：Prompt 三层模板渲染器。
 *
 * <p>验收断言：A4 三层拼装（stable 前/context 中/volatile 尾）；
 * A2 版本可复现（同模板同版本号 + stable 摘要恒定）；A1 模板来自文件而非硬编码。</p>
 */
class PromptTemplateRendererTest {

    private static final String TPL = ""
            + "你是测试助手。\n\n"
            + "## 安全约束:\n- 不输出敏感信息\n"
            + "<!-- ===== stable:end ===== -->\n\n"
            + "## 当前意图: {{intent}}\n\n"
            + "{{knowledge}}\n"
            + "{{columnSurfaceClaim}}\n\n"
            + "请回答。\n";

    private static Map<String, String> vars() {
        Map<String, String> v = new HashMap<>();
        v.put("intent", "ANALYZE");
        v.put("knowledge", "## 相关知识:\n- 片段A");
        v.put("columnSurfaceClaim", "- 返回列未判定");
        return v;
    }

    @Test
    @DisplayName("T-4.1-A4: 三层拼装顺序 stable → context → volatile")
    void threeLayerOrder() {
        var r = PromptTemplateRenderer.of("t", TPL).render(vars());
        String c = r.content();
        int iStable = c.indexOf("## 安全约束");
        int iIntent = c.indexOf("## 当前意图: ANALYZE");
        int iAsk = c.indexOf("请回答。");
        assertTrue(iStable >= 0 && iStable < iIntent, "stable 必须前于 context");
        assertTrue(iIntent < iAsk, "volatile 尾部指令必须在最后");
        // 占位符必须全部替换
        assertFalse(c.contains("{{"), "不得残留未替换占位符: " + c);
        // 分层摘要齐备
        assertTrue(r.layerDigests().containsKey("stable"));
        assertTrue(r.layerDigests().containsKey("context"));
        assertTrue(r.layerDigests().containsKey("volatile"));
    }

    @Test
    @DisplayName("T-4.1-A2: 同模板同版本号 ⇒ stable 段逐字节可复现")
    void versionReproducible() {
        var r1 = PromptTemplateRenderer.of("sys", TPL).render(vars());
        Map<String, String> v2 = new HashMap<>(vars());
        v2.put("intent", "OTHER");  // context 变化
        var r2 = PromptTemplateRenderer.of("sys", TPL).render(v2);

        assertEquals(r1.promptVersion(), r2.promptVersion(), "版本号只随模板变，不随参数变");
        assertEquals(r1.layerDigests().get("stable"), r2.layerDigests().get("stable"),
                "同版本 stable 摘要恒定（可复现核心）");
        assertNotEquals(r1.layerDigests().get("context"), r2.layerDigests().get("context"),
                "context 随参数变（如实反映）");
    }

    @Test
    @DisplayName("T-4.1-A1: 模板从 classpath 文件加载（非 Java 硬编码）")
    void loadsFromClasspath() {
        var loader = PromptTemplateRenderer.load("reasoning-system");
        var r = loader.render(Map.of(
                "intent", "ANALYZE",
                "knowledge", "",
                "columnSurfaceClaim", "- 未判定"));
        assertTrue(r.content().contains("ECOS 企业认知操作系统"), "必须渲染出模板正文");
        assertTrue(r.promptVersion().startsWith("reasoning-system@"), "版本号带模板名");
        assertTrue(r.promptVersion().length() > "reasoning-system@".length() + 6, "版本号带摘要");
    }

    @Test
    @DisplayName("T-4.1-A2': 模板变更 ⇒ 版本号变更（可发现漂移）")
    void templateChangeChangesVersion() {
        String modified = TPL.replace("测试助手", "测试助手 v2");
        assertNotEquals(
                PromptTemplateRenderer.of("sys", TPL).render(vars()).promptVersion(),
                PromptTemplateRenderer.of("sys", modified).render(vars()).promptVersion(),
                "模板改动必须生成新版本号");
    }

    @Test
    @DisplayName("T-4.1: volatile 层拼在 context 之后")
    void volatileLayerAppended() {
        Map<String, String> v = vars();
        v.put("volatile", "## 附加上下文\n- 临时片段");
        var r = PromptTemplateRenderer.of("t", TPL).render(v);
        assertTrue(r.content().endsWith("- 临时片段"), "volatile 必须在最尾");
    }
}
