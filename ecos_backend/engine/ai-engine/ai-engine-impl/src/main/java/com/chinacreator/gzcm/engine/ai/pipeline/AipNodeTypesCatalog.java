package com.chinacreator.gzcm.engine.ai.pipeline;

import java.util.Set;

/**
 * AipNodeTypesCatalog — AIP 逻辑编排节点类型目录唯一权威来源（2026-12-21 属性面板重构批）。
 *
 * <p>与数据治理侧 {@code PipelineNodeTypesCatalog} 同型：目录是能力声明，执行器是事实。
 * 维护纪律：{@code AgentStudioService.executeNode} 的 switch 分支增删必须同步本集合，
 * 否则 {@code AipNodeTypesCatalogParityTest} 源码扫描对账 FAIL。</p>
 *
 * <p>前端同源：{@code ecos_frontend/src/pages/aiworkbench/logic-canvas/nodeSchema.ts}
 * 的 NODE_SCHEMAS 键集合必须与本目录一致（前端门禁 nodeContract.spec.ts 钉六类）。</p>
 */
public final class AipNodeTypesCatalog {

    /** 节点类型全集（执行器 switch 分支 + 前端画布 palette 同源）。 */
    public static final Set<String> SUPPORTED = Set.of(
            "llm", "tool", "ontology", "approval", "condition", "trigger"
    );

    private AipNodeTypesCatalog() {
    }
}
