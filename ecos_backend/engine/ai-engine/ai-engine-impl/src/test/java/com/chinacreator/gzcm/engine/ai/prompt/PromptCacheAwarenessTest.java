package com.chinacreator.gzcm.engine.ai.prompt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-4.2（2026-12-01）验收：上下文缓存感知（稳定段前置）。
 *
 * <p>验收断言：A1 稳定段位置不变且可断言（stableFirst/stableChars）；
 * A2 同会话多轮 token 可量化对比（估算口径：chars/4，如实声明非真实 tokenizer）；
 * 前缀缓存语义：多轮之间内容前缀（stable 段）逐字节相同。</p>
 */
class PromptCacheAwarenessTest {

    private static final String TPL = ""
            + "STABLE-HEADER 你是助手。安全约束恒定。\n"
            + "<!-- ===== stable:end ===== -->\n"
            + "意图={{intent}} 知识={{knowledge}}";

    private static PromptTemplateRenderer.Rendered round(int n) {
        Map<String, String> v = new HashMap<>();
        v.put("intent", "INTENT-" + n);
        v.put("knowledge", "知识片段" + n);
        return PromptTemplateRenderer.of("sys", TPL).render(v);
    }

    @Test
    @DisplayName("T-4.2-A1: 稳定段永远在首位且长度恒定（可断言）")
    void stableAlwaysFirstAndConstant() {
        for (int i = 1; i <= 5; i++) {
            var r = round(i);
            assertEquals(true, r.cacheMeta().get("stableFirst"), "第 " + i + " 轮 stable 必须在最前");
            assertEquals(round(1).cacheMeta().get("stableChars"), r.cacheMeta().get("stableChars"),
                    "stable 长度跨轮恒定");
            assertTrue(r.content().startsWith("STABLE-HEADER"));
        }
    }

    @Test
    @DisplayName("T-4.2-A2: 多轮前缀逐字节相同（缓存命中区）+ token 估算可对比")
    void prefixIdenticalAcrossRounds() {
        String stable1 = stablePrefix(round(1).content());
        for (int i = 2; i <= 5; i++) {
            assertEquals(stable1, stablePrefix(round(i).content()),
                    "多轮 stable 前缀必须逐字节相同（缓存命中前提）");
        }
        var r = round(1);
        int est = (Integer) r.cacheMeta().get("estStableTokens");
        assertTrue(est > 0, "稳定段 token 估算必须 > 0");
        assertTrue((Integer) r.cacheMeta().get("estTotalTokens") >= est);
        assertEquals("chars/4-approx", r.cacheMeta().get("tokenEstimator"),
                "估算口径必须如实声明（非真实 tokenizer）");
    }

    /** 取内容里 stable 结束前的部分（测试侧按模板常量切）。 */
    private static String stablePrefix(String content) {
        int idx = content.indexOf("意图=");
        return idx < 0 ? content : content.substring(0, idx);
    }
}
