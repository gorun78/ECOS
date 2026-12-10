# ECOS 统一前端入口与路由盘点（阶段 0 产物 1）

> 来源: 《ECOS场景驱动统一前端交互架构改造方案-2026-12-07.md》§11 阶段 0 任务 1/2/6 | 日期: 2026-12-07 | 责任人: 架构与前端盘点
> 版本: v1.1（v1.0 阶段 0 盘点稿；v1.1 按 2026-12-07 二次裁决加效力注记：四模块分组路线未采纳，盘点内容与「保留入口与 URL」方向一致，继续有效）
> 追溯: 主方案 §〇（效力页）、§18（实施方案 v2.0）；`ecos_frontend/src/main.tsx`、`navigation/navConfig.ts`、`__tests__/navConfig.test.ts`（HEAD 61fa264f）

> **效力注记（2026-12-07 二次裁决）**：本册 §一/§二 的「目标模块归属」列出自四顶层模块 IA，该 IA **未采纳**——作为**信息分类视图**保留（便于理解各页职责），**不产生任何导航重排动作**。现行口径：五台并列入口与全部 URL 保留；navConfig 与路由基线零变更。§四存量问题登记与 §三入口分工结论**继续有效**（场景工作台仍是改造主体）。

> 口径：本册登记**当前可达**的全部内容路由（`main.tsx` 74 个 `<Route>`，其中 `index`/wrapper 3 条无 path），逐条给归属、受众、数据来源与迁移结论。迁移结论取值：**保留**（入口与 URL 均不动，现行统一结论）/ ~~保留但降级入口~~ / ~~过渡兼容~~（2026-12-07 二次裁决后两值作废，仅留档）/ **重定向存量**（已存在，维持）/ **待产品定裁**。

---

## 一、导航单源对账（navConfig.ts）

| 项 | 实测 | 门禁 pin | 结论 |
|---|---|---|---|
| `NAV_ENTRIES` 条目 | 48 | — | 单源不变；阶段 1 只**新增元数据字段**（`productModule`/`audience`/`legacyRedirectTo`），不删条目 |
| Sidebar 分组 | 4 组（overview/workspaces/resources/control） | 12 项 / 4 组（`navConfig.test.ts:44-55`） | 阶段 1 改「四顶层模块」分组 ⇒ **该门禁必须同批重钉**（12→新值），属计划内变更 |
| 工作区组五台 | `workbench` / `agent_studio` / `knowledge_view` / `ontology_workbench` / `data-workbench`（navConfig.ts:128-132） | 顺序钉于注释 | 阶段 1 拆入四模块：场景→经营决策；`agent_studio`→AI 工作台；`knowledge_view`/`ontology_workbench`/`data-workbench`→平台管理 |
| `CONTENT_ROUTE_ROOT_BASELINE` | 57 | `navConfig.test.ts:203` | **阶段 1~5 全程不变**（本方案不新增/不删除内容路由根） |
| `REDIRECT_TAB_ALIAS` | 2 条（chatbot_studio/agent_studio → ai-workbench） | — | 保留 |
| `DELIBERATELY_UNLINKED` 白名单 | 15 条 | 每条带理由 | 保留；阶段 2 迁移 `/project_workbench` 后，其白名单理由行需更新（届时同批改） |

### 1.1 白名单 15 条复核

| 根 | 理由摘要 | 阶段 0 复核结论 |
|---|---|---|
| `engine-ai` / `engine-cognitive` / `engine-data` / `engine-knowledge` / `engine-ontology` / `engine-security` | 口径 C 硬孤岛，待产品定档 | 维持；建议阶段 1 收编入「平台管理 > 监控」二级（不改 URL） |
| `case_library` | 仅从认知页跳转 | 维持；目标模块 = AI 工作台（评估/回放邻域） |
| `domain_designer` | 仅剩 Navigate 重定向 | 重定向存量，维持 |
| `domains` | 旧重定向 → ontology_workbench | 重定向存量，维持 |
| `cognitive-workbench` | 重定向 → /decision/cognition | 维持；`/decision/cognition` = Mind 与场景认知入口（目标 IA §4.1） |
| `scenario-sandbox` | 场景详情动作进入 | 维持；迁移台账见《ECOS场景高级视图迁移台账》 |
| `project_workbench` | 首页入口已升级为 /workbench | **保留**（入口与 URL 均不动；整体重定向取消。fusion/git 两能力迁入场景域为增量改动，SMV 自身保留） |
| `knowledge` | 与 knowledge_view 双入口遗留 | 重定向存量（保留 ?page=），维持 |
| `chatbot_studio` | 兼容重定向 → ai-workbench?tab=chatbotStudio | 维持 |
| `alerts` | 旧告警页 | 维持；legacy 待下线（阶段 1 登记） |
| `tenants` | 口径 A 无入口根 | 维持 |

---

## 二、全路由盘点（71 条 path，按目标模块归属）

### 2.1 经营决策（默认入口，主方案 §4.1）

| 路由 | 组件 | 现状归属 | 受众 | 数据来源 | 迁移结论 |
|---|---|---|---|---|---|
| `index`（→/decision） | Navigate | 默认落地 | 全部 | — | 保留 |
| `decision` | `pages/decision/DecisionWorkspace.tsx` | 总览组 | 普通用户 | 真实端点（四任务 forecast/risk/compare/actions） | 保留（任务导向首页） |
| `decision/cognition` | `pages/CognitiveWorkbench.tsx` | 兼容重定向目标 | 普通/专业 | `/api/v1/cognitive/*` Mind 聚合 | 保留（Mind 与场景认知，二级） |
| `decision/mind` / `decision/mind/:mindId` | `DecisionMindList` / `DecisionMindDetail` | 菜单外 tabbable | 专业 | Mind 治理 API | 保留（Mind 治理二级页） |
| `workbench` | `pages/workbench/index.tsx` | 工作区组 | 普通用户 | `WORKSPACE_SCENARIOS_BASE` | 保留（我的场景；阶段 1 显式挂到经营决策二级） |
| `workbench/scenario-engine` | `workbench/scenario-engine/index.tsx` | 菜单外 | 专业 | algorithms/templates/cognitive 三端点 | 保留（场景引擎配置，L1 页头入口进） |
| `workbench/config` / `workbench/templates` | Navigate | 重定向存量 | — | — | 重定向存量，维持 |
| `workbench/:scenarioId`（`?tab=run\|definition\|research`） | `workbench/[scenarioId]/index.tsx` | 工作区组进 L2 | 普通用户 | 场景详情 + definition 聚合 + cognition | **保留为唯一场景工作区**（阶段 2 建 `ScenarioWorkspaceShell`） |
| `workbench/:scenarioId/definition` / `run` | Navigate → `?tab=` | 深链兼容 | — | — | 重定向存量，维持 |
| `workbench/:scenarioId/forecast` | `workbench/[scenarioId]/forecast.tsx` | 深链 | 普通/专业 | cognition + run history | 保留（主方案 §9.1 点名保留） |
| `workbench/:scenarioId/decisions` | `workbench/[scenarioId]/decisions.tsx` | 深链 | 普通/专业 | outcomes/actions 端点 | 保留（决策与行动）；阶段 5 与「决策与行动」视图对齐 |
| `project_workbench` | `pages/ScenarioManagementView.tsx` | 白名单 | 专业 | 场景列表 + 本体提案 + GitPanel | **保留**（URL/入口不动；fusion/git 增量迁入场景域，SMV 不删不重定向） |
| `scenario-sandbox/:scenarioId` | `pages/scenario-sandbox/SandboxCanvas.tsx` | 白名单 | 专业 | `/available/{cat}` 7 类 | 保留（沙盘演练）；阶段 3 适配 ResourcePicker |
| `mission_control` | `pages/CognitiveOperatingSystem.tsx` | 菜单外 tabbable | 专业 | 认知蓝图聚合 | 待产品定裁（不在本方案五阶段内动） |

### 2.2 认知资产中心（专业治理）

| 路由 | 组件 | 现状归属 | 受众 | 数据来源 | 迁移结论 |
|---|---|---|---|---|---|
| `knowledge_view`（`?page=cognitive_asset` 等） | `pages/KnowledgeView.tsx` | 工作区组 | 普通/专业 | 知识域 8 页 | 保留；**认知资产页迁出为独立模块入口需产品裁决**（现状仍在知识台内） |
| `resource-center` | `pages/ResourceCenter.tsx` | 资源概览组 | 普通 | 四域只读计数 | 保留（跨域资源目录候选，主方案 §8 明示「不默认视为唯一权威写入页」） |
| `cognitive-workbench` | Navigate → decision/cognition | 白名单 | — | — | 重定向存量，维持 |

### 2.3 AI 工作台（专业治理）

| 路由 | 组件 | 现状归属 | 受众 | 数据来源 | 迁移结论 |
|---|---|---|---|---|---|
| `ai-workbench`（6 Tab） | `pages/aiworkbench/index.tsx` | 工作区组 | 专业 | `/api/v1/aip/*`（agents/pipelines/evals/models） | 保留（升为一级模块） |
| `agent_studio` | Navigate → ai-workbench | 工作区组（旧 id） | — | — | 重定向存量，维持 |
| `chatbot_studio` | `ChatbotStudioRouterPage` → `?tab=chatbotStudio` | 白名单 | — | — | 重定向存量，维持 |
| `agent_mesh` / `agent-builder/:agentId?` / `agent-test/:agentId` | 对应页 | 菜单外 tabbable | 专业 | agent-mesh API | 保留（AI 模块二级） |
| `case_library` | `CaseLibraryView` | 白名单 | 专业 | 案例库 API | 保留（AI 模块二级候选） |
| `workshop` / `workflow_designer` | `pages/WorkshopView.tsx` | 菜单外 tabbable | 专业 | 编排定义 | 保留；阶段 1 归入 AI 模块二级（逻辑编排邻域） |

### 2.4 平台管理（专业治理，五台中的数据/本体/知识 + 横切）

| 路由 | 组件 | 现状归属 | 受众 | 数据来源 | 迁移结论 |
|---|---|---|---|---|---|
| `data-workbench`（7 Tab） | `pages/DataWorkbenchLayout.tsx` | 工作区组 | 专业 | 数据域（连接/管道/DQ/血缘/资产/事实写入） | **保留**（入口与 URL 均不动；2026-12-07 二次裁决取消降级） |
| `dq_dashboard` | `pages/DataQualityDashboard.tsx` | 菜单外 tabbable | 专业 | DQ 端点 | 保留（平台 > 数据二级） |
| `ontology_workbench`（13 视图） | `pages/OntologyWorkbenchLayout.tsx` | 工作区组 | 专业 | 本体域 | **保留**（入口与 URL 均不动；2026-12-07 二次裁决取消降级） |
| `business-workbench` | `pages/business-workbench/BusinessWorkbenchLayout.tsx` | 菜单外 tabbable | 专业 | 本体/业务视图 | 待产品定裁（与本体台重叠评估） |
| `objects` | `ObjectExplorer` | 菜单外 tabbable | 专业 | 对象实例 | 保留（平台 > 本体二级） |
| `knowledge_view` / `knowledge` | 见 §2.2 | — | — | — | 平台 > 知识 |
| `knowledge_graph` | `GraphExplorerView` | 菜单外 tabbable | 专业 | 图谱 | 保留（平台 > 知识二级） |
| `ontology` / `ontology_designer` / `domains` / `domain_designer` / `glossary` | Navigate → ontology_workbench | 菜单外/白名单 | — | — | 重定向存量，维持 |
| `dict` / `system-config` | `DictManager` / `SystemConfigManager` | 控制面板组 | 管理员 | sysman 配置字典 | 保留（平台 > 配置） |
| `platform-governance` | `PlatformGovernance.tsx` | 控制面板组 | 管理员 | 平台自检 | 保留（平台 > 治理） |
| `security-center` / `guardrails` | 对应页 | 控制面板组/菜单外 | 管理员 | security 域 | 保留（平台 > 安全） |
| `iam` / `tenants` / `tokens` | 对应页 | 菜单外 tabbable | 管理员 | sysman | 保留（平台 > 管理） |
| `monitor` / `telemetry` / `kanban` | 对应页 | 控制面板组/菜单外 | 管理员 | 监控/遥测 | 保留（平台 > 监控） |
| `engine-security` / `-data` / `-ontology` / `-cognitive` / `-knowledge` / `-ai` / `engine-tasks` | EngineMonitor/任务中心 | 白名单/控制面板组 | 专业 | 各引擎健康 | 保留（平台 > 监控二级；engine-* 五条白名单建议收编，不改 URL） |
| `gateway-diagnostics` / `alerts-center` / `alerts` | 对应页 | 菜单外/白名单 | 管理员 | 网关/告警 | 保留（平台 > 运维） |
| `marketplace` | `MarketplaceBrowser` | 菜单外 tabbable | 普通 | 市场 API | 待产品定裁 |
| `world_model` | `WorldModelViewer` | 菜单外 tabbable | 专业 | world-model 引擎 | 待产品定裁 |
| `biz_dashboard` / `project_tracker` / `contract_manager` / `ops_dashboard` / `ops_apps` | 业务仪表页 | 菜单外 tabbable | 业务用户 | 各业务端点 | 待产品定裁（目标模块待定：经营决策 or 平台） |

### 2.5 非导航根

| 路由 | 说明 |
|---|---|
| `login` / `no-access` / `*`（NotFoundWorkbench） | 登录壳/拒绝页/404，`NON_NAV_ROUTE_ROOTS` 登记，维持 |

---

## 三、三入口功能差异结论（阶段 0 任务 2）

| 维度 | `/decision` | `/workbench` | `/project_workbench` |
|---|---|---|---|
| 页面 | DecisionWorkspace（任务导向） | WorkbenchHome（我的场景列表） | ScenarioManagementView（高级视图） |
| 核心动作 | 提问 + 四任务（forecast/risk/compare/actions） | 列表/新建/进入场景 | 融合矩阵 / 本体提案审批 / Git 版本 |
| 写路径 | 无场景写（只读 + 任务发起） | 创建场景（DRAFT） | **第二套创建向导 + 六类绑定写**（与 L2 DefinitionTab 八类绑定双轨） |
| 数据源 | 真实端点 | `WORKSPACE_SCENARIOS_BASE` | 场景列表 + `ONTOLOGY_PROPOSALS_BASE` + GitPanel |
| 结论 | 保留为任务首页 | 保留为场景列表 | 保留；双写路径收口降为待裁决（不改 SMV 自身） |

**分工裁决建议（2026-12-07 二次裁决后）**：`/decision` 不承担场景管理（列表/创建归 `/workbench`）；`/project_workbench` 保留现有入口与 URL，仅其 fusion 链图**增量复制**进场景工作区「概览」、git 体验收敛到 L2 既有历史版本弹窗——两项均为场景域内的增量实现，**不改 SMV 自身、不做整体重定向**。

---

## 四、盘点发现的存量问题登记

| # | 问题 | 证据 | 处置 |
|---|---|---|---|
| P-1 | `scenarioWorkbenchBaseSingleSource` pin 漂移（26 vs 实际 27） | `pages/__tests__/scenarioWorkbenchBaseSingleSource.spec.ts:72` | 阶段 0 收尾时按实跑重钉（禁反向删文件） |
| P-2 | `AGENTS.md` §3 引用已不存在的门禁文件（`ComponentSize.test.ts` / `FrontendStateMatrix.test.tsx`） | 全仓 grep 零命中 | 阶段 1 同批更新文档引用 |
| P-3 | `Topbar` 面包屑是 274 行硬编码 if/else，未派生自 navConfig | `components/Topbar.tsx:215-274` | 阶段 1 评估改为 navConfig 派生（低风险项） |
| P-4 | `ScenarioManagementView` 将场景 id 当 `repoId` 传 `GitPanel` | 该页 :569 | 并入迁移台账（git 能力迁移时修复） |
| P-5 | `OntologyTreePicker` 用 localStorage 记忆选择（30 天） | 该文件 STORAGE_KEY | 阶段 3 ResourcePicker 迁移时裁决（与「URL 为上下文单源」对齐） |
| P-6 | 双写路径：`project-workbench/data.ts` 硬编码演示资源池 vs `bindingOptions.ts` 真实端点 | 两文件并存 | 迁移台账 §3 强制项：演示池不得随迁移进入场景工作区 |
| P-7 | `useWorkbenchStore` 796/800 行，无余量 | `stores/useWorkbenchStore.ts` | 阶段 2~3 若需扩展本体域状态，先拆文件 |

---

## 五、验收对照（主方案 §11 阶段 0）

- [x] 每个可达路由都有归属（§二 71 条 path 全覆盖）、主要用户、数据来源、迁移结论
- [x] 未删除任何页面或测试（本册只读产出）
- [x] 三入口分工差异有代码依据（§三）
- [x] 白名单 15 条逐条复核（§1.1）
- [ ] 产品负责人确认一级导航与三类场景入口分工（**待裁决项，随主方案 §14 一并确认**）
