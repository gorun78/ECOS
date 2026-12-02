# ECOS 完善方案 · Agent 落地计划（仓库内执行版）

> 来源: `F:\ecos_implementation_plan.md` 源实施计划（51 任务/8 EPIC）经本仓逐条核证后的落地版 | 日期: 2026-12-01 | 责任人: Agent（规划）/ 待 PM 确认
> 版本: v0.1（草稿，待评审）
> 追溯: 源文档 §0~§9；核证基线 = 工作树 2026-12-01（V373 为最新迁移脚本）

## 一、核证结论（口径：✅=本次实测有证据 / ⚠️=文档声称但本次未复核，开工前必须 Read 复核）

| # | 文档证据 | 实测位置 | 判定 |
| --- | --- | --- | --- |
| 1 | RAG 硬编码 relevance 0.92 | `engine/ai-engine/ai-engine-impl/.../oag/KnowledgeRetrieverNode.java:69` | ✅ |
| 2 | PromptCompiler 伪评分 0.85 / documentCount=0 | 同模块 `service/PromptCompilerServiceImpl.java:35,62` | ✅ |
| 3 | （文档漏列）第二处伪 0.85 | 同模块 `service/ActionBridgeServiceImpl.java:71` confidence=0.85 | ✅ 补入 T-1.3 扫描面 |
| 4 | llm 单值取值链 | `service/AgentStudioService.java:594-597` firstNonBlank 链 | ✅ |
| 5 | approval 创建提案即返回 | 同文件 `:664-691`，status=PENDING_APPROVAL 后直接 ok | ✅（T-2.6 已裁 BLOCKED） |
| 6 | condition 只出 branch 不路由 | 同文件 `:693-728`；主循环 `:403-482` 线性串行 | ✅ |
| 7 | V364 五条编排 = 单 llm 节点 + 空 edges，pipeline_id 已回填 | `docs/50-db_script/02-flyway-migration/gateway/V364__mental_model_pipelines.sql` 全文件 | ✅ |
| 8 | 同步阻塞 30s | `workspace-impl/.../config/WorkspaceRestClientConfig.java:85-86` cognitive-ms:30000；`scenario/AipPipelineRunClient.java:25` 同步等终态 | ✅ |
| 9 | 执行预算 60s | `pipeline/AipPipelineExecutionService.java:53` DEFAULT_TIMEOUT_MS=60_000L | ✅ |
| 10 | 前端 runInsight stub | `ecos_frontend/src/pages/scenario-sandbox/useSandbox.ts:603-622` + `SdInsightCard.tsx:6` | ✅ |
| 11 | 三档 profile 不含 engine | 根 `ecos_backend/pom.xml:465-530`（顶层 modules 的 engine 被 profile 覆盖） | ✅ |
| 12 | JaCoCo 默认 skip | 根 pom `jacoco.check.skip=true` / `perModuleCheck.skip=true`（Wave-5.1/5.4 注记） | ✅ |
| 13 | CI 存在 | `.github/workflows/ecos-ci.yml`（push/PR 到 main/master，build job） | ✅ |
| 14 | 网关整包排除 | `gateway/.../GatewayApplication.java:31,56` @ComponentScan + excludeFilters | ✅ |
| 15 | 配置腿白名单 | `gateway/src/test/.../ConfigSingleSourceArchTest.java` LEGITIMATE_ACCESSORS 含 gateway SysConfigController/SysConfigDao 两行 | ✅ |
| 16 | 归档失败仅日志 | `workspace-impl/.../scenario/ScenarioStatusTransitionService.java:101-104` archiveScenarioAfterCommit 经 OptionalArchiver 转 not_available+WARN | ✅（比文档更精确，见 §二.8） |
| 17 | AiModelCatalog endpoint 任意 URL | `ai-engine-impl/.../controller/AiModelCatalogController.java:254` | ✅ |
| 18 | nodeTraces/nodeOrder 已返回 | `ai-engine-impl/.../controller/AIPPipelineController.java:194-195` | ✅ |
| 19 | ReasoningEngineNode 硬编码长 prompt | `oag/ReasoningEngineNode.java:244-252` buildSystemPrompt 字符串拼接 | ✅ |
| 20 | MemoryExtractor 仅关键词正则 | `service/MemoryExtractor.java:37-53` PREFERENCE_KEYWORDS 6 词 | ✅ |
| 21 | ToolRegistry 硬编码工具 | `service/ToolRegistry.java` 实测 `register(` 调用 **9 处**（文档称 7 个，以代码为准） | ✅（数字订正） |
| 22 | 仅 4 家 LLM provider | `runtime/llm-gateway/.../gateway/LLMGatewayImpl.java:50-56` openrouter/deepseek/openai/anthropic | ✅ |
| 23 | 画布无拖拽 | `SandboxCanvas.tsx` onDrop/onDragOver 实测 0 命中 | ✅ |
| 24 | 画布无撤销/评论 | `pages/scenario-sandbox` undo/redo 实测 0 命中 | ✅ |
| 25 | 「无决策台账（P-13）」 | 实测 ai-engine 已有 `security/GuardrailDecisionLedgerDao.java`（护栏拒绝台账）；缺的是**场景级决策台账** | ✅（口径修正，见 §二.7） |
| 26 | E2E 79 spec | `find ecos-tests/tests -name "*.spec.ts" \| wc -l` = **80** | ✅（数字订正） |
| 27 | BlueprintStatus.java:27-44 行级不可变（T-3.4） | 本次未复核 | ⚠️ |
| 28 | T-4.2/T-4.5/T-5.2/T-5.5/T-5.7/T-6.2/T-6.6~6.9/T-7.* 各证据 | 本次未复核 | ⚠️ 开工前必 Read |
| 29 | T-3.6 ai-engine 单节点推理端点存在性 | 本次未复核 | ⚠️ |

## 二、口径订正（落地时以本节为准，源文档相应表述作废）

1. **GitController 路径漂移**：实际在 `ecos_backend/services/datanet/src/main/java/com/chinacreator/gzcm/services/datanet/controller/GitController.java`（非 GW）。四端点 200+not_available 证据 `:285-411`，类注释 `:43-44` 明示"显式声明、禁伪成功"。T-1.1 测试命令改 `mvn -pl services/datanet test -Dtest=Git*Test`。
2. **AiModelCatalogController 路径漂移**：在 `engine/ai-engine/ai-engine-impl/.../controller/`（非 GW）。T-5.6 改此文件。
3. **迁移版本顺延**：当前最新 V373，`gateway/src/test/.../MigrationVersionUniquenessTest.java` 三常量实测 `SCRIPT_COUNT_FLOOR=280`、`MAX_BASELINE_VERSION=373`、`NEXT_FREE_VERSION=374`。每新增一枚迁移脚本必须同批 bump（→281/374/375），否则门禁红。V374 编号恰可用。
4. **伪实现扫描面**：除 `relevance 0.92`/`0.85`/`documentCount=0` 外，把 `ActionBridgeServiceImpl.java:71` 的 confidence 0.85 一并纳入 T-1.3。
5. **ToolRegistry 工具数**：实测 9 处 register 调用，非文档"7 个"；T-4.4 以代码实数登记基线。
6. **E2E spec 实数**：80（文档 79）；T-5.4 冒烟子集选型按 80 全量清单挑。
7. **T-5.1 台账口径**：护栏拒绝台账（GuardrailDecisionLedgerDao）已存在，T-5.1 新建的是**场景决策台账**（decisionId/runId/四元组/policyEvals/actions/outcome），两者不合并、不重复造。
8. **T-3.5 现状**：归档失败已经 OptionalArchiver 统一转 `not_available+WARN`（非纯 log），改造点 = 重试队列 + 告警 + 指标 + UI 可见失败态，工作量小于文档暗示。
9. **脚本落点**：仓库根 `scripts/` 不存在；`ecos_backend/scripts/` 已存生成器（new-controller.sh 等）。T-0.2/T-2.2/T-1.6 新脚本按铁律 #14 落 `_win_tasks/` 并登记根 `AGENTS.md` 脚本清单；`verify-pseudo-impl.ps1` 扫描 `not_available` 时**只匹配「200+not_available 组合」**，避免误红（该字符串在 GitController 属合法在途声明）。

## 三、仓库红线叠加（源文档未覆盖，违反即不合格）

| # | 红线 | 落地要求 |
| --- | --- | --- |
| 1 | 架构铁律 #4 横切收敛 | T-3.1 运行事件**发布**走 `runtime-event`，禁 Controller 直发自建 EventPublisher；不新建 Kafka topic。 |
| 2 | 架构铁律 #14 禁临时脚本 | 新脚本落 `_win_tasks/` 并登记 `AGENTS.md`；不建仓库根 `scripts/`。 |
| 3 | 数据库规范 MC01/MC02 + V350+ 单源 | 新脚本落 `docs/50-db_script/02-flyway-migration/gateway/`；禁 `gen_random_uuid()`（UUID 应用侧生成）；`ecos_aip_pipeline` 在 `ecos_ai` schema（V364 实证）。 |
| 4 | 网关三滤波器 | T-3.1 若在 gateway 挂 SSE 端点：`VersionPrefixRewriteFilter` 映射 + `SecurityConfig permitAll` + `ClearanceInterceptor` 豁免，`/api/v1/` 与 `/api/` 双路径各写一遍；改后跑 `ecos_backend/scripts/check-controller-filter.sh`。 |
| 5 | C-2 裁决咽喉 | T-4.4/T-4.5 验收断言落 `AgentToolPolicyGate`/`AiToolRateLimitGate` 架构守卫测试，不能只写文档。 |
| 6 | 不假绿 | `_win_tasks/db-migration-lint.ps1` 有已知假绿缺陷（D-15 DR04/DR05 恒 0、D-16 DR02 只吃 schema 段，见 `docs/40-实现/DDL迁移脚本落地登记-2026-09-30.md` §13.3/§14.5）：lint PASS 不得单独作为迁移脚本合格证据，必须叠加 `MigrationVersionUniquenessTest` 实跑。 |

## 四、任务总账（51 项全覆盖，每项交代去向与关键改动点）

> 状态列：`READY`=证据已核证可开工；`VERIFY-FIRST`=本次未复核，开工前必须 Read 对应证据文件；`BLOCKED`=待产品决策；`AMBIGUOUS`=需先定义验收口径再开工。
> 优先级与批次沿用源文档；行号均为本次实测，代码改动后可能漂移，开工仍须重核。

### EPIC-0 基线与护栏（2）

| 任务 | 状态 | 落点/关键动作 |
| --- | --- | --- |
| T-0.1 基线快照 | READY | 三档 profile 各 `mvn clean install`；surefire 汇总写入 `docs/40-实现/` 新增台账；基线数据同时回写本文件 §六 |
| T-0.2 脚本模板 | READY | `_win_tasks/verify-pseudo-impl.ps1`（扫描面见 §二.4，两次 diff 为空、违规 exit≠0）+ `_win_tasks/check-pipeline-graph.ps1` 骨架；登记 `AGENTS.md` |

### EPIC-1 祛伪与止血（6）

| 任务 | 状态 | 落点/关键动作 |
| --- | --- | --- |
| T-1.1 四端点 503 | READY | `services/datanet/.../GitController.java:285-411` 改 503+稳定错误码，body 保留 not_available+reason；先 grep 前端全部 git 调用点（`ecos_frontend/src/services/gitService.ts` 等）同批改；改断言 200 即成功的测试（含 `ecos-tests/tests/api/pipeline-git-versions.spec.ts` 需排查） |
| T-1.2 RAG 祛伪 | READY | `KnowledgeRetrieverNode.java:69` 删硬编码；接真实知识检索（先确认 kb 检索接口签名）；空结果返 `{items:[],degraded:true,reason:"无知识支撑"}`；三态单测 |
| T-1.3 PromptCompiler 祛伪 | READY | `PromptCompilerServiceImpl.java:35,62` + `ActionBridgeServiceImpl.java:71`；评分检索驱动或 null |
| T-1.4 runInsight 显式不可用 | READY | `useSandbox.ts:603-622` + `SdInsightCard.tsx`；返 `{available:false,reason:"节点内推理服务未接入"}`；UI 禁用态 |
| T-1.5 配置腿走 sysman | READY | 删 `gateway/dao/SysConfigDao.java`，`gateway/controller/SysConfigController.java` 改调 sysman 门面；`ConfigSingleSourceArchTest.LEGITIMATE_ACCESSORS` 删 gateway 两行；`-pl gateway test -Dtest=ConfigSingleSourceArchTest` |
| T-1.6 AI 性能基线 | READY | `runtime/llm-gateway/.../metrics/LlmUsageMeter.java` 补耗时/token/成败；`_win_tasks/ai-baseline-report.ps1` 输出 P50/P95/token/成功率 |

### EPIC-2 心智模型编排结构化（8）

| 任务 | 状态 | 落点/关键动作 |
| --- | --- | --- |
| T-2.1 V374 五编排重写 | READY | 新增 `MIG/V374__mental_model_pipelines_v2.sql`；**先 bump 三个测试常量**（§二.3）；五模板节点数 5/4/4/4/5 且结构指纹互异；模板 5 n_conclude 文案按用户裁决写「已提交审批」；旧 definition 留注释可回滚 |
| T-2.2 V1-V6 自检 | READY | `_win_tasks/check-pipeline-graph.ps1`；V6 结构指纹是最关键断言（V364 旧态可过 V1-V5）；接 CI |
| T-2.3 数值来源标注 | READY | `workspace-impl/.../analysis/ScenarioQuestionRunService.java:269` 的 `buildModelPrompt`（实测 `:712-732`）；渲染 `[算法:FORECAST] … (来源:algorithmFacts.ev)`；无算法事实显式声明 |
| T-2.4 前端节点轨迹 | READY | `ecos_frontend/src/pages/workbench/[scenarioId]/run/QuestionRunPanel.tsx` 消费 `nodeTraces`（后端 `AIPPipelineController.java:194-195` 已返回）；新增 `NodeTraceList`；无 trace 降级 |
| T-2.5 condition 真路由 | VERIFY-FIRST | 改 `AgentStudioService.java` 主循环 `:403-482` + condition `:693-728`；skipped 标注；前置 T-3.1/T-3.2 观测就绪才开工 |
| T-2.6 approval 真阻塞 | **BLOCKED** | 用户裁决（2026-12-01）选项 B：批次一仅提案 + 诚实文案；真阻塞待产品决策，不动运行状态机 |
| T-2.7 inputKeys 按 key 取值 | READY | `AgentStudioService.java:589-620` 加 `config.inputKeys` 支持；无声明走原链；缺 key 显式「未提供 xxx」 |
| T-2.8 executionMode 开关 | READY | `steps.executionMode: graph\|linear`；linear 原逻辑 / graph 新遍历；**全文档风险最高，必须最后做**，回归对照 T-0.1 基线 |

### EPIC-3 真值统一与运行可观测（8）

| 任务 | 状态 | 落点/关键动作 |
| --- | --- | --- |
| T-3.1 SSE 后端 | READY | 事件模型 `{runId,seq,nodeId,nodeLabel,status,elapsedMs,outputSummary,terminal}`；发布走 runtime-event（§三.2）；`GET /runs/{runId}/events` 支持 Last-Event-ID；连接上限+心跳+幂等键；提交改立即返回 runId |
| T-3.2 前端 SSE | READY | EventSource 客户端 + lastEventId 续传；复用 T-2.4 组件；卸载关闭连接 |
| T-3.3 布局↔执行图版本联动 | READY | `ecos_scenario_canvas_layout` 加 `blueprint_version`；不一致 409；`useSandbox.ts` 乐观锁保存（`:547-622` 待重核） |
| T-3.4 版本清单+回滚 | VERIFY-FIRST | 先 Read `BlueprintStatus.java:27-44` 与 `V361` 主表结构（§一.27 未复核）；回滚=切主表指针+审计；digest 校验 |
| T-3.5 归档失败重试告警 | READY | `ScenarioStatusTransitionService.java:101-132`（已 OptionalArchiver 降级，§二.8）；加重试队列+告警+指标+UI 失败态 |
| T-3.6 runInsight 接真端点 | VERIFY-FIRST | 先确认 ai-engine 单节点推理端点存在性（§一.29）；替换 T-1.4 不可用态；结果带 Citation；失败回落不可用 |
| T-3.7 三档 profile 补 engine | READY | 根 `ecos_backend/pom.xml:465-530` 三处各加 `<module>engine</module>`；CI 加产物时间戳检查 |
| T-3.8 解除整包排除 | READY | `GatewayApplication.java:31,56` excludeFilters 改显式装配；启动自检断言 |

### EPIC-4 AI 能力对齐（8）

| 任务 | 状态 | 落点/关键动作 |
| --- | --- | --- |
| T-4.1 Prompt 版本化 | READY | `oag/ReasoningEngineNode.java:244-252` 硬编码 prompt 迁模板文件 + 版本表（新迁移脚本，编号顺延）；三层拼装 stable→context→volatile；运行记录 prompt 版本号 |
| T-4.2 缓存感知 | VERIFY-FIRST | 前置 T-4.1；稳定段前置可断言 + 同会话 token 对比报告 |
| T-4.3 长期记忆 | READY | `service/MemoryExtractor.java:37-53`；建记忆表（租户隔离）+ LLM 抽取 + 预算整合 + 按 key 清除 |
| T-4.4 工具注册表化 | READY | `service/ToolRegistry.java` 实测 9 处 register；注册表化后必须过 `security/AgentToolPolicyGate`；架构守卫断言 |
| T-4.5 受限流并发 | VERIFY-FIRST | 前置 T-4.4；并发经 `AiToolRateLimitGate`；超阈值排队 |
| T-4.6 国产模型回退链 | READY | `runtime/llm-gateway/.../LLMGatewayImpl.java:50-56` 现 4 家；补通义/智谱/ollama；有序回退+留痕 |
| T-4.7 成本核算+预算 | READY | `LlmUsageMeter.java` 补 cost/budget；按会话/租户归集；超配额拒绝 |
| T-4.8 技能渐进披露 | VERIFY-FIRST | 前置 T-4.1；元数据先行；命中率不降才上线 |

### EPIC-5 治理闭环（7）

| 任务 | 状态 | 落点/关键动作 |
| --- | --- | --- |
| T-5.1 场景决策台账 | READY | 与既有 GuardrailDecisionLedgerDao **分表**（§二.7）；台账模型 `{decisionId,runId,scenarioVersion,pipelineVersion,promptVersion,context,policyEvals[],actions[],outcome}`；前置 T-3.1/T-4.1 |
| T-5.2 策略前置拦截 | VERIFY-FIRST | 前置 T-5.1；三类策略（自动/需审批/禁止）执行前求值；求值入台账 |
| T-5.3 增量覆盖率门禁 | READY | 根 pom `jacoco.check.skip` 改造 + diff coverage 阈值；存量挂账 |
| T-5.4 E2E 冒烟进 CI | READY | `ecos-tests` 实测 80 spec（§二.6）选核心子集；接入 `.github/workflows/ecos-ci.yml`；修通失败用例 |
| T-5.5 首域切流 | AMBIGUOUS | 需先定义「首个域」=哪个 service/路由前缀（本次无法确定，须 PM 指定） |
| T-5.6 endpoint SSRF 白名单 | READY | `ai-engine-impl/.../controller/AiModelCatalogController.java:254`；协议白名单 http/https + 拒私网/169.254.169.254/localhost；单测 |
| T-5.7 前端 API 三态 | VERIFY-FIRST | 先 grep `catch` 返回空数组的 API 客户端清单；统一错误模型；三态可达 |

### EPIC-6 体验与场景覆盖（9，全 P2 除 T-6.1）

| 任务 | 状态 | 落点/关键动作 |
| --- | --- | --- |
| T-6.1 决策收件箱 | VERIFY-FIRST | 前置 T-5.1；建议排序+状态机（待处理→接受/修改/拒绝）+留痕 |
| T-6.2 复盘持久化 | VERIFY-FIRST | `ScenarioRetrospectiveService.java:36-87`（本次未复核）；复盘表+召回加权+previous 重算 |
| T-6.3 NL 建场景 | VERIFY-FIRST | 前置 T-4.1；NL→场景草案+角色视图 |
| T-6.4 画布拖拽 | READY | `SandboxCanvas.tsx` onDrop/onDragOver 实测 0 命中；保留点选备选；不破坏乐观锁 |
| T-6.5 撤销重做+评论 | READY | scenario-sandbox undo/redo 实测 0 命中；历史栈+节点评论留痕 |
| T-6.6 分层预测 | VERIFY-FIRST | forecast 服务现状未复核 |
| T-6.7 Excel-like 公式 | VERIFY-FIRST | 前置 T-6.6；公式版本表+复算 |
| T-6.8 连接器+决策回写 | VERIFY-FIRST | 前置 T-5.2；回写走 data-engine |
| T-6.9 虚拟化+错误边界 | VERIFY-FIRST | 前置 T-5.7；大列表+错误边界 |

### EPIC-7 长效治理（3）

| 任务 | 状态 | 落点/关键动作 |
| --- | --- | --- |
| T-7.1 文档数字校验+ADR 状态 | VERIFY-FIRST | 前置 T-5.4；数字漂移告警脚本 |
| T-7.2 基准集+LLM judge | VERIFY-FIRST | 前置 T-5.4；核心链路通过率 |
| T-7.3 轨迹导出回灌 | VERIFY-FIRST | 前置 T-5.1；标准格式+可回灌 |

## 五、用户已裁与默认裁剪

| 项 | 裁决（2026-12-01） |
| --- | --- |
| 本次会话范围 | 只交付方案文档（本文件），不执行任务 |
| T-2.6 approval 真阻塞 | 不做；批次一仅提案+诚实文案；保持 BLOCKED |
| Aera Ambient 常驻触发 | 不做；trigger 仅手动；EPIC-7 不扩展 |
| EPIC-6/7 默认 | 无资源不动，按源文档 §5.3 裁剪顺序从后往前砍 |

## 六、执行协议（每个任务开工/收工必守）

1. **取证先行**：Read 任务列出的证据文件；行号漂移以本文件 §一/§二为准修正；证据与代码不符 → 停，报 BLOCKED。
2. **最小改动**：只做任务范围内；不顺手重构；不提前实现后续抽象。
3. **自证**：贴真实命令输出；禁放宽断言/跳过测试/注释检查过关。
4. **迁移脚本任务**：完成前必跑 `MigrationVersionUniquenessTest` 实跑 + `db-migration-lint.ps1`（lint 有已知假绿缺陷，见 §三.6，PASS 不可单独作证）。
5. **新端点任务**：跑 `ecos_backend/scripts/check-controller-filter.sh` 三滤波器自检。
6. **回写**：源文档第 9 章台账追加一行（任务 ID/日期/改动文件/验证输出摘要/遗留）+ 本文件对应任务状态列更新。

## 七、验证基线（T-0.1，2026-12-02 实测回填；明细台账见 `docs/40-实现/基线快照-三档构建与单测-2026-12-02.md`）

| 项 | 命令 | 实测 |
| --- | --- | --- |
| 三档 reactor 模块数 | `mvn -o validate -P{standard\|enterprise\|ultimate}` | 三档均 **50 模块含 engine**（engine 在顶层 modules，profile 叠加继承，非覆盖） |
| standard 档全量构建 | `mvn -o -Pstandard clean install -Dmaven.test.skip=true -B` | **打包 BUILD SUCCESS / 27:54 min**，50/50 模块全过；带测试首轮红在 common-api 架构棘轮门禁 25 failures（归因见台账 §五） |
| enterprise/ultimate 打包 | `mvn -o -P{enterprise\|ultimate} clean install -Dmaven.test.skip=true -B` | enterprise **50/50 可构建**（49 主跑 SUCCESS + gateway 补打 46.08s SUCCESS，主跑 gateway 失败系运行中进程锁 JAR）；ultimate 未跑（三档 reactor 相同） |
| 单测汇总 | 见台账 §一/§五 | common-api 365 run / 25 fail（全门禁类）；其余 49 模块因全仓扫描门禁在本机单类 10+ 分钟未跑完（栈实证非死锁） |
| 伪实现扫描 | `_win_tasks/verify-pseudo-impl.ps1` | **PASS**（P1~P4 硬零 0 hit；stub 棘轮 java-main 56 / fe-src 25 保持） |
| 编排图自检 | `_win_tasks/check-pipeline-graph.ps1 -SelfTest` + `-Dir` | **PASS**（四反例均能识别；V374~V382 全 PASS） |
| 模块门禁 | `_win_tasks/check-legacy-modules.ps1` | **PASS**（含新检查 2b：顶层 modules 必含 engine） |
| 文档数字校验 | `_win_tasks/check-doc-numbers.ps1` | **PASS**（9 项一致） |
| 前端类型 | `npx tsc --noEmit` | **0 错** |
| 迁移门禁 | `mvn -pl gateway test -Dtest=MigrationVersionUniquenessTest` | 常量实测 **289/382/383**（计划文档原文 280/373/374 已过时，按实码为准） |
| E2E 全量 | `cd ecos-tests && npx playwright test` | 未跑（需全栈拉起；spec 实数 80） |


## 八、明确不做

- 不执行任何任务（用户裁决）。
- 不新增 Docker 容器、不新增 Maven 模块、不改既有 API 路径与签名（架构铁律）。
- 不新建仓库根 `scripts/` 目录；不动 `ecos_backend/_win_tasks/`（已移出仓库）。
- 不把护栏拒绝台账与场景决策台账合并。
- 不放宽源文档 §5.3 裁剪顺序之外的任何任务。
