package com.chinacreator.gzcm.engine.cognitive.api;

/**
 * 认知域接口路径常量单源（详细设计-05 F05-01 / D.1 / C103/C104 定版）。
 *
 * <p>铁律：所有 cognitive Controller 的字面路径只许引用本类常量；
 * {@code CognitiveContractSingleSourceTest#noInlineCognitivePathLiterals} 以源码扫描为门禁。</p>
 *
 * <p>契约端点族（v2.0；R-14 ① 定版属主 = cognitive；workspace 场景层只编排不生产）：</p>
 * <ul>
 *   <li>E1 GET {@link #SCENARIO_COGNITION_DETECT} {@code /api/v1/business/scenarios/{id}/cognition/detect}</li>
 *   <li>E2 GET {@link #SCENARIO_COGNITION_OPERATION_EVAL} {@code /api/v1/business/scenarios/{id}/cognition/operation-eval?mind=&amp;limit=}</li>
 *   <li>E3 GET {@link #SCENARIO_COGNITION_HYPOTHESES}   {@code /api/v1/business/scenarios/{id}/cognition/hypotheses?mind=}</li>
 *   <li>E4 GET {@link #SCENARIO_COGNITION_BELIEFS}     {@code /api/v1/business/scenarios/{id}/cognition/beliefs?mind=}</li>
 * </ul>
 */
public final class CognitiveApiPaths {

    private CognitiveApiPaths() {}

    /** 场景认知契约前缀模板（%s = scenarioId）。 */
    public static final String SCENARIO_COGNITION_TEMPLATE = "/api/v1/business/scenarios/%s/cognition";

    public static final String SCENARIO_COGNITION_DETECT         = "/detect";
    public static final String SCENARIO_COGNITION_OPERATION_EVAL = "/operation-eval";
    public static final String SCENARIO_COGNITION_HYPOTHESES     = "/hypotheses";
    public static final String SCENARIO_COGNITION_BELIEFS        = "/beliefs";

    /** 场景认知前缀模板：拼接 {@code String.format(SCENARIO_COGNITION_PREFIX_TEMPLATE, id)} → {@code /api/v1/business/scenarios/{id}/cognition}。 */
    public static final String SCENARIO_COGNITION_PREFIX_TEMPLATE = "/api/v1/business/scenarios/%s/cognition";

    /** Spring 映射专用 URI 模板（{@code {scenarioId}} 占位，供 {@code @GetMapping}/{@code @PathVariable} 绑定；禁在 Controller 出现字面量）。 */
    public static final String SCENARIO_COGNITION_URI_TEMPLATE = "/api/v1/business/scenarios/{scenarioId}/cognition";

    /** 归属 cognitive 的健康端点族（F05-01：属主从 ai 迁至 cognitive；ai 侧旧路径走 Deprecation 别名）。 */
    public static final String ENGINE_COGNITIVE = "/api/v1/engine/cognitive";
    public static final String ENGINE_COGNITIVE_HEALTH = ENGINE_COGNITIVE + "/health";

    /** 认知诊断（F05-09；REQ-COG-02）。 */
    public static final String COGNITIVE = "/api/v1/cognitive";
    public static final String COGNITIVE_DIAGNOSE = COGNITIVE + "/diagnose";
    public static final String COGNITIVE_DIAGNOSE_HISTORY = COGNITIVE_DIAGNOSE + "/history";
    public static final String COGNITIVE_SIMULATE  = COGNITIVE + "/simulate";
    public static final String COGNITIVE_FORECAST  = COGNITIVE + "/forecast";

    /** 认知模型注册中心（REQ-COG-07；PMO-51 既有 /models 列表族之上只增不改的新端点族）。 */
    public static final String COGNITIVE_MODELS = COGNITIVE + "/models";
    /** 注册中心新端点相对路径（挂在 ForecastController 既有 {@code COGNITIVE} 类前缀下）。 */
    public static final String MODELS_REGISTRY_REL = "/models/registry";
    public static final String MODELS_HASH_REL = "/models/{id}/content-hash";
    public static final String MODELS_GATES_REL = "/models/{id}/gates";
    public static final String MODELS_PUBLISH_REL = "/models/{id}/publish";

    /**
     * C 层对象目录只读端点相对路径（详设-05 §8.1 接缝义务「提供对象目录与只读解析端点」，
     * 挂在 {@code COGNITIVE} 类前缀下，REQ-COG-06）。
     */
    public static final String PARAM_OBJECT_KEY = "objectKey";
    public static final String OBJECTS_REL = "/objects";
    public static final String OBJECTS_ITEM_REL = OBJECTS_REL + "/{" + PARAM_OBJECT_KEY + "}";

    // ── 《认知域与智能域补充详细设计 v1.0》增量端点族（§13 单源登记；只增不改，禁改写上方既有常量）──

    /** §5 Context Builder（请求态 Context Pack，不建认知上下文表；聚合装配见 impl）。 */
    public static final String CONTEXT_BUILD = COGNITIVE + "/context/build";

    /**
     * V367 批次 A：认知算法通用执行面（workspace 场景运行按登记 id 调用）。
     * 数值唯一来源；LLM 只解释，不参与计算。
     */
    public static final String ALGORITHMS = COGNITIVE + "/algorithms";
    public static final String PARAM_ALGORITHM_CODE = "code";
    public static final String ALGORITHM_EXECUTE_REL = "/{" + PARAM_ALGORITHM_CODE + "}/execute";

    /** §8 认知资产目录 / 只读解析 / 受控提案（属主 cognitive，只增子路径）。 */
    public static final String PARAM_ASSET_ID   = "assetId";
    public static final String ASSETS_CATALOG   = COGNITIVE + "/assets/catalog";
    /** V367 批次 E：可绑定认知资产实例（bel/hyp/mod），供场景上下文选择。 */
    public static final String ASSETS_INSTANCES_REL = "/assets/instances";
    public static final String ASSETS_RESOLVE   = COGNITIVE + "/assets/{" + PARAM_ASSET_ID + "}/resolve";
    public static final String ASSETS_PROPOSALS = COGNITIVE + "/assets/{" + PARAM_ASSET_ID + "}/proposals";

    /** §9 W→D 结果评估（预测 vs 实际偏差诊断；数值只来自确定性计算，LLM 零参与数值）。 */
    public static final String OUTCOMES_EVALUATE = COGNITIVE + "/outcomes/evaluate";

    /** E2 相关查询参数名（防前后端字段漂移）。 */
    public static final String PARAM_MIND   = "mind";
    public static final String PARAM_LIMIT  = "limit";
    public static final int    E2_LIMIT_DEFAULT = 10;
    public static final int    E2_LIMIT_MAX     = 50;

    // ── SUP-C 追加（只许追加在本类末尾，禁改写上方既有行）──

    /** §8.4 认知资产受控状态迁移（治理操作者通道；非法迁移 ⇒ 409 ECOS-COG-409S 原行不变）。 */
    public static final String ASSETS_TRANSITION = COGNITIVE + "/assets/{" + PARAM_ASSET_ID + "}/transitions";

    /** V394（知识工作台重组）：场景运行结果沉淀为认知资产草稿（幂等 sourceRunId+resultType）。 */
    public static final String ASSETS_FROM_RUN = COGNITIVE + "/assets/from-run";
    public static final String ASSETS_FROM_RUN_REL = "/assets/from-run";

    // ── SUP-D 修补（2026-10-11，只追加本段，上方行零改写）──

    /**
     * ASSETS_* 族的相对子路径（与上方绝对常量逐字同源，绝对 = COGNITIVE + REL）。
     * <p>背景：{@code CognitiveAssetCatalogController} 类级前缀为 {@link #COGNITIVE}，
     * Spring 会把方法级映射值与类前缀<b>拼接</b>——方法级直接引用绝对常量会注册成
     * 双前缀路径（{@code /api/v1/cognitive/api/v1/cognitive/assets/catalog}），
     * 与 §13 登记契约不符（实测 gateway 单前缀 404 / 双前缀 200）。
     * 修正为方法级用 {@code *_REL}（对齐 {@link #MODELS_REGISTRY_REL} 既有先例）。</p>
     */
    public static final String ASSETS_CATALOG_REL     = "/assets/catalog";
    public static final String ASSETS_RESOLVE_REL     = "/assets/{" + PARAM_ASSET_ID + "}/resolve";
    public static final String ASSETS_PROPOSALS_REL   = "/assets/{" + PARAM_ASSET_ID + "}/proposals";
    public static final String ASSETS_TRANSITION_REL  = "/assets/{" + PARAM_ASSET_ID + "}/transitions";

    // ── 详设-09 v1.2 §十一 H-4 追加（2026-10-12，只追加本段，上方行零改写）──

    /**
     * 回测面（H-4：三指标 + {@code LOW_SAMPLE} 守卫 + 复审任务路由）。
     *
     * <p>绝对路径 = {@link #COGNITIVE} + 下列相对段，挂在 §9 既有 {@code /outcomes} 族之下
     * <b>只增子路径</b>；既有四端点（{@code POST /outcomes/evaluate}、{@code GET /outcomes/{id}}、
     * {@code GET /outcomes}、{@code GET /outcomes/by-run/{runId}}）的路径、参数签名与响应语义零改动。</p>
     */
    public static final String PARAM_EVALUATION_ID = "evaluationId";
    /** 回测指标面（只读视图，复用 {@code OutcomeEvaluateResult} 承载，新增可空 {@code backtest} 段）。 */
    public static final String OUTCOMES_BACKTEST_REL = "/outcomes/{" + PARAM_EVALUATION_ID + "}/backtest";
    /** 复审任务路由（越限 ⇒ 经 runtime-task 建复审任务；角色只来自 security-engine 裁决）。 */
    public static final String OUTCOMES_REVIEW_TASKS_REL = "/outcomes/{" + PARAM_EVALUATION_ID + "}/review-tasks";
    /** 绝对形态（供文档/契约面引用；Controller 侧用上面的相对段）。 */
    public static final String OUTCOMES_BACKTEST = COGNITIVE + "/outcomes/{evaluationId}/backtest";
    public static final String OUTCOMES_REVIEW_TASKS = COGNITIVE + "/outcomes/{evaluationId}/review-tasks";

    // ── 差距分析 P0-4（详设-09 §十一 H-5 认知侧半区，2026-10-14 追加，只追加本段，上方行零改写）──

    /**
     * 预测 run 计算与读回端点族（{@code ForecastRunGateway} SPI 的认知域真实落地）。
     *
     * <p>正典前缀 = {@link #COGNITIVE} + {@link #FORECAST_RUNS_REL} = {@code /api/v1/cognitive/forecast-runs}；
     * 与既有 {@code POST /forecast}（时序预测，无 run 语义）严格分族，不复用其路径。
     * 网关侧<b>无正向 rewrite 条目</b>（对齐 {@code /api/v1/dq/}、{@code /api/v1/pipeline/} 的 KEEP 教训：
     * 全库无 {@code /api/cognitive/forecast-runs} 的 legacy Controller，重写会把正典改到空目标）。</p>
     */
    public static final String PARAM_FORECAST_RUN_ID = "forecastRunId";
    public static final String PARAM_IDEMPOTENCY_KEY = "idempotencyKey";
    /** 类级前缀下的相对段（Controller 侧只用相对段，绝对常量供契约/文档面引用）。 */
    public static final String FORECAST_RUNS_REL = "/forecast-runs";
    public static final String FORECAST_RUNS_COMPUTE_REL = FORECAST_RUNS_REL + "/compute";
    public static final String FORECAST_RUNS_ITEM_REL = FORECAST_RUNS_REL + "/{" + PARAM_FORECAST_RUN_ID + "}";
    public static final String FORECAST_RUNS_BY_KEY_REL =
            FORECAST_RUNS_REL + "/by-idempotency-key/{" + PARAM_IDEMPOTENCY_KEY + "}";
    public static final String FORECAST_RUNS_RESULTS_REL = FORECAST_RUNS_ITEM_REL + "/results";
    public static final String FORECAST_RUNS_EVIDENCE_REL = FORECAST_RUNS_ITEM_REL + "/evidence";
    /** 绝对形态（文档/契约引用）。 */
    public static final String FORECAST_RUNS = COGNITIVE + FORECAST_RUNS_REL;
    public static final String FORECAST_RUNS_COMPUTE = COGNITIVE + FORECAST_RUNS_COMPUTE_REL;
    public static final String FORECAST_RUNS_ITEM = COGNITIVE + FORECAST_RUNS_ITEM_REL;
    public static final String FORECAST_RUNS_BY_KEY = COGNITIVE + FORECAST_RUNS_BY_KEY_REL;
    public static final String FORECAST_RUNS_RESULTS = COGNITIVE + FORECAST_RUNS_RESULTS_REL;
    public static final String FORECAST_RUNS_EVIDENCE = COGNITIVE + FORECAST_RUNS_EVIDENCE_REL;

    // ── 差距分析 P0-6 / R4 Mind 聚合根（V292 + 候选更新闸门；只追加本段，上方行零改写，2026-10-27 #141/B3）──

    /**
     * Mind 治理与候选更新闸门端点族（R4 §8.4.2 / §8.5.3；属主 cognitive）。
     *
     * <p>绝对前缀 = {@link #COGNITIVE} + {@link #MINDS_REL} = {@code /api/v1/cognitive/minds}；
     * 候选闸门 V292 表 {@code ecos_cognitive.ecos_cognitive_mind_update}：
     * 提交恒 PROPOSED（W Agent 通道等价字面），受理/驳回只经受控端点置终态。
     * 网关侧<b>无正向 rewrite 条目</b>（对齐 {@code /api/v1/cognitive/forecast-runs} KEEP 教训）。
     * 拦截面上列按认知域字母序部署在同族命名器之外——此处命名刻意以 {@code *_MIND*} 区别于
     * 既有 {@code COGNITIVE_MODELS}（那是认知<b>模型资产</b>注册中心，与 Mind 聚合根两个词、两张表）。</p>
     */
    public static final String PARAM_MIND_ID    = "mindId";
    public static final String PARAM_UPDATE_ID  = "updateId";
    public static final String MINDS_REL                         = "/minds";
    public static final String MINDS_SUBMIT_REL                  = MINDS_REL + "/{" + PARAM_MIND_ID + "}/proposals";
    public static final String MINDS_PROPOSED_REL                = MINDS_REL + "/proposals";
    public static final String MINDS_ITEM_REL                    = MINDS_REL + "/proposals/{" + PARAM_UPDATE_ID + "}";
    public static final String MINDS_ITEM_STATUS_REL             = MINDS_REL + "/proposals/{" + PARAM_UPDATE_ID + "}/status";
    /** 绝对形态（文档/契约引用）。 */
    public static final String MINDS_SUBMIT = COGNITIVE + MINDS_SUBMIT_REL;
    public static final String MINDS_PROPOSED = COGNITIVE + MINDS_PROPOSED_REL;
    public static final String MINDS_ITEM = COGNITIVE + MINDS_ITEM_REL;
    public static final String MINDS_ITEM_STATUS = COGNITIVE + MINDS_ITEM_STATUS_REL;

    // ── 差距分析附录A 第 18 条（2026-10-28 #146t 追加，只追加本段，上方行零改写）──

    /**
     * C 层对象目录契约名别名（{@code GET /api/v1/cognitive/object-catalog}）。
     *
     * <p>《详细设计说明书-从零实施版》第 5416 行接口总表定名 {@code object-catalog}
     * （{@code getCognitiveObjectCatalog}，载荷 {@code {items:[{cClass,carrier,readOnlyResolvePath?}]}}），
     * 实现侧既有端点名为 {@link #OBJECTS_REL}。此处补的是<b>契约名别名</b>，
     * 既有 {@code /objects} 与 {@code /objects/{objectKey}} 路径、载荷一字未动（只增不改）。</p>
     */
    public static final String OBJECT_CATALOG_REL = "/object-catalog";

    // ── 差距分析附录A 第 19 条（2026-10-28 #146v 追加，只追加本段，上方行零改写）──

    /**
     * Decision Basis 只读解析端点（详设接口总表第 5416 行 {@code getDecisionBasis}）。
     *
     * <p>绝对形态 = {@link #COGNITIVE} + {@link #DECISION_BASIS_REL} =
     * {@code /api/v1/cognitive/decision-basis/{decisionId}}；请求三要素 = 路径段
     * {@code decisionId} + 查询段 {@code version} / {@code hash}（契约原文"Agent 引用
     * id+version+hash"，两查询段可缺省，缺省 = 不做 pinned 版本锚定的当前态解析）。</p>
     *
     * <p>{@code PARAM_VERSION} / {@code PARAM_HASH} 命名与既有 {@code PARAM_*} 同族，
     * 供 Controller 侧 {@code @RequestParam} 绑定，禁前端字段漂移。响应面只读、零写回
     * （Decision Basis 是跨域<b>契约</b>而非新表 —— 补充设计 §10.2.9，铁律 REQ-COG-05
     * "认知不新增 DB 表"）；网关侧无正向 rewrite 条目（{@code /api/v1/cognitive/} 族 KEEP）。</p>
     */
    public static final String PARAM_DECISION_ID = "decisionId";
    public static final String PARAM_VERSION = "version";
    public static final String PARAM_HASH = "hash";
    /** 类级前缀下的相对段（Controller 侧只用相对段，绝对常量供契约/文档面引用）。 */
    public static final String DECISION_BASIS_REL = "/decision-basis/{" + PARAM_DECISION_ID + "}";
    /** 绝对形态（文档/契约引用）。 */
    public static final String DECISION_BASIS = COGNITIVE + DECISION_BASIS_REL;

    // ── 差距分析附录A 第 17 条（2026-10-28 #146w 追加，只追加本段，上方行零改写）──

    /**
     * 世界模型四段只读契约路径（{@code GET /api/v1/cognitive/world-model/{entities|relations|traces|rules}}）。
     *
     * <p>契约行单源 = 《ECOS详细设计说明书-从零实施版》第 5415 行（{@code getWorldModelEntities /
     * getWorldModelRelations / getWorldModelTraces / getWorldModelRules}）与第 10194 行第 8 篇机读码行
     * {@code ECOS-COG-503（501 + stub）}；处置口径单源 = 详细设计-05 <b>DG-9</b>／X-43／W136（M0）
     * 「世界模型未实现，禁固定值与硬编码因果边 ⇒ 有真实存储返列表，否则 {@code 501 + stub=true}」。</p>
     *
     * <p><b>本族只补承流面，不补能力</b>：四路径按契约逐字可达、回真实 HTTP 501，
     * 前端据 {@code data.stub=true} 渲染"未实现"占位（与既有 legacy 面
     * {@code /api/v1/world-model/**} 同法）。差距台账对第 17 条的判定<b>不因本批翻转</b>——
     * 端点载体在位 ≠ 世界模型能力成立。</p>
     *
     * <p>四段名以 {@link WorldModelSegment} 为枚举单源，路径段字面量在本类单源，
     * 两侧由构造参数绑定（禁 Controller／测试各写一套段名）。段名字面量刻意不叫
     * {@code state}／{@code causal-graph}——那是 legacy 面 {@code WorldModelController}
     * 的四个不同词，两套契约不可互替（附录A 第 17 条正是登记该偏差）。</p>
     *
     * <p>网关侧无正向 rewrite 条目（{@link #COGNITIVE} 族 KEEP），25 条重写表基线不动。</p>
     */
    public static final String WORLD_MODEL_REL = "/world-model";
    public static final String WORLD_MODEL_SEGMENT_ENTITIES = "entities";
    public static final String WORLD_MODEL_SEGMENT_RELATIONS = "relations";
    public static final String WORLD_MODEL_SEGMENT_TRACES = "traces";
    public static final String WORLD_MODEL_SEGMENT_RULES = "rules";
    /** 类级前缀下的相对段（Controller 侧只用相对段）。 */
    public static final String WORLD_MODEL_ENTITIES_REL = WORLD_MODEL_REL + "/" + WORLD_MODEL_SEGMENT_ENTITIES;
    public static final String WORLD_MODEL_RELATIONS_REL = WORLD_MODEL_REL + "/" + WORLD_MODEL_SEGMENT_RELATIONS;
    public static final String WORLD_MODEL_TRACES_REL = WORLD_MODEL_REL + "/" + WORLD_MODEL_SEGMENT_TRACES;
    public static final String WORLD_MODEL_RULES_REL = WORLD_MODEL_REL + "/" + WORLD_MODEL_SEGMENT_RULES;
    /** 绝对形态（文档/契约引用，亦作 {@code data.path} 定位串的拼装单源）。 */
    public static final String WORLD_MODEL_ENTITIES = COGNITIVE + WORLD_MODEL_ENTITIES_REL;
    public static final String WORLD_MODEL_RELATIONS = COGNITIVE + WORLD_MODEL_RELATIONS_REL;
    public static final String WORLD_MODEL_TRACES = COGNITIVE + WORLD_MODEL_TRACES_REL;
    public static final String WORLD_MODEL_RULES = COGNITIVE + WORLD_MODEL_RULES_REL;

    // ── 差距分析附录A 第 16 条（2026-10-30 #146al 追加，只追加本段，上方行零改写）──

    /**
     * run 级运行回放契约端点（{@code GET /api/v1/cognitive/replay}）。
     *
     * <p>契约行单源 = 《ECOS详细设计说明书-从零实施版》第 5415 行（{@code replayCognitiveRun}，
     * 档位 C，备注「两种互斥签名定版一种，另一种不建映射」；「回放不落盘」）与第 10194 行第 8 篇
     * 机读码行 {@code ECOS-COG-503（501 + stub）}。2026-10-30 用户二值裁决定版 = <b>无参纯 stub
     * 形态</b>：正典路径 {@link #COGNITIVE} + {@link #REPLAY_REL}，0 入参，回真实 HTTP 501 +
     * {@code stub=true}（与详设 5415 行「否则 501 + stub=true」同法，与 #146w 第 17 条承流面
     * 同一工厂 {@code CognitiveStubResponses} 出口）。定版另一种（run 级取数回放，回放载体缺位
     * —— F05-12 守护项 1 推理结果不落盘）<b>不建映射</b>，两种互斥签名不得并存（X-48）。</p>
     *
     * <p>与信念版本回放（{@code /api/v1/cognitive/beliefs/{variable}/{version}/replay}）是
     * <b>不同物、不同前缀</b>：本常量不参与其路径拼装，两签名由
     * {@code RouteUniquenessTest#cognitiveReplaySingleSignature} 双签白名单钉住不互替。
     * 网关侧无正向 rewrite 条目（{@link #COGNITIVE} 族 KEEP），25 条重写表基线不动。</p>
     */
    public static final String REPLAY_REL = "/replay";
    public static final String REPLAY = COGNITIVE + REPLAY_REL;

    // ── 详细设计-认知引擎 v1.0 §5/§6/§7 追加（2026-11-03，只追加本段，上方行零改写）──

    /** Framework Registry（§5.1/§9.1）：定义/版本/注册/发布/启停/适用范围。 */
    public static final String PARAM_FRAMEWORK_ID = "frameworkId";
    public static final String PARAM_FRAMEWORK_VERSION = "version";
    public static final String FRAMEWORKS_REL = "/frameworks";
    public static final String FRAMEWORK_ITEM_REL =
            FRAMEWORKS_REL + "/{" + PARAM_FRAMEWORK_ID + "}/{" + PARAM_FRAMEWORK_VERSION + "}";
    public static final String FRAMEWORK_PUBLISH_REL = FRAMEWORK_ITEM_REL + "/publish";
    public static final String FRAMEWORK_STATUS_REL = FRAMEWORK_ITEM_REL + "/status";
    /** 策略选择（§6.2：硬约束过滤 → 确定性排序 → 计划 DAG）。 */
    public static final String FRAMEWORK_SELECT_REL = FRAMEWORKS_REL + "/select";
    /** 计划校验（§6.2 第四阶段：环/契约/能力/预算/权限）。 */
    public static final String PLANS_VALIDATE_REL = "/plans/validate";

    /** 认知方法目录（§1.1：方法与框架职责区分；只读字典 + 已发布框架 usedBy）。 */
    public static final String PARAM_METHOD_ID = "methodId";
    public static final String METHODS_REL = "/methods";
    public static final String METHOD_ITEM_REL = METHODS_REL + "/{" + PARAM_METHOD_ID + "}";

    /** 认知执行状态机（§7.2；记录为请求态，不新增执行表）。 */
    public static final String PARAM_EXECUTION_ID = "executionId";
    public static final String EXECUTIONS_REL = "/executions";
    public static final String EXECUTION_ITEM_REL = EXECUTIONS_REL + "/{" + PARAM_EXECUTION_ID + "}";
    public static final String EXECUTION_TRANSITIONS_REL = EXECUTION_ITEM_REL + "/transitions";

    /** 绝对形态（文档/契约引用）。 */
    public static final String FRAMEWORKS = COGNITIVE + FRAMEWORKS_REL;
    public static final String FRAMEWORK_SELECT = COGNITIVE + FRAMEWORK_SELECT_REL;
    public static final String PLANS_VALIDATE = COGNITIVE + PLANS_VALIDATE_REL;
    public static final String EXECUTIONS = COGNITIVE + EXECUTIONS_REL;
}
