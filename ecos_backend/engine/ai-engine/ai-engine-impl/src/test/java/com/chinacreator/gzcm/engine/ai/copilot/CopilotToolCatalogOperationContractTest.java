package com.chinacreator.gzcm.engine.ai.copilot;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S2-3（2026-12-03）——Copilot 工具目录的「操作类型」契约。
 *
 * <p>背景（审查 S2 修复建议）：OPA 白名单豁免依赖 {@code toolOperation == "read"}。
 * 若调用方把写操作错误地标记成 read，策略侧五条判据仍成立 ⇒ 授权漏洞。
 * 本测试钉住目录声明的自洽性：</p>
 * <ul>
 *   <li>T1 只读工具必须用 GET（或 POST 且语义为只读的既有例外在下方白名单逐条登记）；</li>
 *   <li>T2/T3 写类工具不得使用 GET/HEAD（写操作伪装成读请求即红）；</li>
 *   <li>{@link CopilotToolRegistrar} 的声明映射：T1 ⇒ {@code read}，T2/T3 ⇒ {@code write}
 *       （S2-3 后 T1 也显式声明，不再依赖 ToolExecutorService 的推断兜底）。</li>
 * </ul>
 *
 * <p>已知只读 POST 例外（逐条登记理由，新增必须补行）：
 * {@code knowledge_search}/{@code knowledge_answer}/{@code knowledge_rag}/{@code knowledge_graph_search}/
 * {@code knowledge_extract_dry_run}（检索/试运行，不落库）、{@code ai_validate_tool}/{@code ai_dry_run_tool}
 * （校验/干跑）、{@code security_evaluate}/{@code security_decide}/{@code security_mask_apply}
 * （裁决/脱敏计算，不写业务表）、{@code ontology_diff_versions}（对比）、
 * {@code data_governance_suggest}（生成建议，T2 草稿类外唯一登记）。</p>
 */
class CopilotToolCatalogOperationContractTest {

    /** 只读语义但用 POST 的既有工具（键面 = 工具名；新增须同时更新本表与 CopilotToolCatalog 注释）。 */
    private static final java.util.Set<String> READONLY_POST_TOOLS = java.util.Set.of(
            "knowledge_search", "knowledge_answer", "knowledge_rag", "knowledge_graph_search",
            "knowledge_extract_dry_run", "ai_validate_tool", "ai_dry_run_tool",
            "security_evaluate", "security_decide", "security_mask_apply",
            "ontology_diff_versions");

    @Test
    @DisplayName("T2/T3 写类工具不得声明 GET/HEAD（写操作伪装读请求）")
    void writeTierToolsMustNotUseGet() {
        for (CopilotToolCatalog.Tool t : CopilotToolCatalog.all()) {
            if ("T1".equals(t.tier())) {
                continue;
            }
            String m = t.method().toUpperCase(Locale.ROOT);
            assertFalse(m.startsWith("GET") || m.startsWith("HEAD"),
                    "写类工具 " + t.name() + "（tier=" + t.tier() + "）不得用 " + m
                            + "：写操作伪装成读请求会让 toolOperation 推断成 read");
        }
    }

    @Test
    @DisplayName("T1 只读工具：GET 之外仅允许已登记的只读 POST 例外")
    void readTierToolsAreGetOrRegisteredException() {
        for (CopilotToolCatalog.Tool t : CopilotToolCatalog.all()) {
            if (!"T1".equals(t.tier())) {
                continue;
            }
            String m = t.method().toUpperCase(Locale.ROOT);
            if ("GET".equals(m)) {
                continue;
            }
            assertTrue(READONLY_POST_TOOLS.contains(t.name()),
                    "T1 工具 " + t.name() + " 使用 " + m + " 但未登记为只读 POST 例外"
                            + "（登记表见测试类 javadoc；写工具须降为 T2/T3）");
        }
    }

    @Test
    @DisplayName("场景域白名单工具全部为 T1+GET（与 data_access.rego 名单口径一致）")
    void scenarioWhitelistToolsAreT1Get() {
        java.util.Set<String> opaWhitelist = java.util.Set.of(
                "scenario_list", "scenario_get", "scenario_get_bindings",
                "scenario_binding_options", "scenario_binding_catalog",
                "scenario_list_actions", "scenario_get_forecast_run");
        for (String name : opaWhitelist) {
            CopilotToolCatalog.Tool t = CopilotToolCatalog.all().stream()
                    .filter(x -> x.name().equals(name)).findFirst().orElse(null);
            assertNotNull(t, "OPA 场景白名单工具 " + name + " 不在 CopilotToolCatalog（两表分叉）");
            assertTrue("T1".equals(t.tier()), name + " 在 OPA 白名单但 tier=" + t.tier() + "（白名单只应放只读）");
            assertTrue("GET".equals(t.method().toUpperCase(Locale.ROOT)), name + " 在 OPA 白名单但 method=" + t.method());
        }
    }
}
