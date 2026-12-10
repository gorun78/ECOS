# ECOS 跨域资源选择器 API 映射（阶段 0 产物 2）

> 来源: 《ECOS场景驱动统一前端交互架构改造方案-2026-12-07.md》§6 + §11 阶段 0 任务 4/5 | 日期: 2026-12-07 | 责任人: 架构与前端盘点
> 版本: v1.1（v1.0 阶段 0 盘点稿；v1.1 按 2026-12-07 二次裁决加效力注记：改造面收敛为场景域绑定选择器，其余选择器仅登记不动）
> 追溯: 主方案 §〇（效力页）、§18.1 批 B/Picker 化；主方案 §6.1（ResourceKind/ResourceReference 概念契约）、§10.2（组件责任）；`ecos_frontend/src`（HEAD 61fa264f）

> **效力注记（2026-12-07 二次裁决）**：本册全量盘点**继续有效**；但「适配顺序建议」（§三 末段）按新裁决收窄——**只改造场景定义绑定下拉（十类 → AssetPickerDialog）**，`SdResourcePickerModal`/`DataResourcePickerModal`/`OntologyTreePicker`/`AgentSelector` 四套选择器**本轮不动**（仅作 adapter 设计参考与二期登记）。试点域建议（DATA_ASSET）继续有效，作用于场景绑定选择器内部。

> 口径：主方案 §6.1 的 `ResourceKind`/`ResourceReference` 是**前端交互层概念契约**，不是后端契约。本册给出「概念契约 ↔ 真实端点/DTO」映射，缺失字段一律标 `unavailable`（主方案 §6.2 末条）。

---

## 一、现存选择器逐一盘点（阶段 0 任务 4）

### 1.1 `DataResourcePickerModal`（本体台 · 数据资源映射）

| 项 | 实读结论 |
|---|---|
| 位置 | `components/ontology-workbench/modals/DataResourcePickerModal.tsx` |
| 端点 | `GET /api/v1/datanet/metadata/resources/all`（`services/dataCatalogClient.fetchAllResources`，基址 `DATANET_METADATA_BASE`） |
| DTO | `BulkResource`（`types/workbench.ts:166`）：`resourceId / resourceName / resourceType(TABLE\|VIEW) / sourcePath / datasourceName / datasourceType / fieldCount` |
| 服务端过滤 | 无（全量返回，前端过滤） |
| 前端能力 | 关键字搜索（名称+数据源名）、数据源筛选、类型筛选、网格多选、`excludeIds` 已映射项禁选 |
| 可用性语义 | 无；错误统一 `DATA_CATALOG_UNAVAILABLE`（「数据底座暂不可用」+ 原始 message） |
| 预览 | 无 |
| 缺口 | 无版本/发布态/字段数以外的元数据；无法区分「无权限」与「服务不可用」 |

### 1.2 `SdResourcePickerModal`（场景沙盘 · 7 类资源）

| 项 | 实读结论 |
|---|---|
| 位置 | `pages/scenario-sandbox/SdResourcePickerModal.tsx` + `pages/scenario-sandbox/api.ts` |
| 端点 | `GET /api/v1/workspace/scenarios/available/{cat}`，cat ∈ `datasets/objects/knowledge/agents/wagents/security/interfaces`（`CATEGORY_TO_ENDPOINT` 7 项映射） |
| DTO | `SdResourceItem{ id, name, childCount?, status?: SdBResourceStatus }`（`pages/scenario-sandbox/types.ts:190`） |
| 服务端过滤 | 支持 query 参数透传（`params?: Record<string,string>`），后端实现未核验 |
| 前端能力 | 本地名称过滤 + 单选 |
| 可用性语义 | `status` 状态点（枚举未在盘点范围展开）；空列表无原因字段 |
| 缺口 | 无分页；错误只透 `error` 字符串；无版本 |
| 备注 | **该端点族（`ScenarioOptionsController`）是后端文档指定的跨服务聚合探针单点**（`ecos_backend/workspace/AGENTS.md` §1），是公共 `ResourcePicker` 最自然的 adapter 起点之一 |

### 1.3 `OntologyTreePicker`（知识台 · 本体树勾选）

| 项 | 实读结论 |
|---|---|
| 位置 | `pages/knowledge/tabs/components/OntologyTreePicker.tsx` |
| 端点 | `kbFetchOntologyTree` → `GET {KNOWLEDGE_BASE}/extract/ontology-tree`（`pages/knowledge/services/extract.ts:458`） |
| DTO | `OntologyTreeVo{ domain, ontologies[{ id, name, entityCodes[], entities?[EntityBrief], domainBreakdown? }] }`（`extract.ts:46`） |
| 前端能力 | 全部/按域两视图、域头批量勾选、叶子勾选、对象类型只读明细 |
| 可用性语义 | 无 |
| 缺口 | **localStorage 30 天记忆选型**（`ecos_kb_ontology_picker`）与「URL 为上下文单源」方向相悖，迁移时须裁决；无搜索框 |

### 1.4 `AgentSelector`（AI 台 · 智能体选择）

| 项 | 实读结论 |
|---|---|
| 位置 | `components/aiworkbench/chatbot/AgentSelector.tsx` |
| 端点 | 父级传入 `AIPAgent[]`（来源 `GET /api/v1/aip/agents`，`pages/aiworkbench/api.ts`） |
| DTO | `AIPAgent{ id, name, avatar, role, description, modelId, systemPrompt, assignedTools, guardrailIds, status('active'\|'development'), lastModified }`（`types/aiworkbench.ts:39`） |
| 前端能力 | 搜索（名称/角色/模型）+ 状态筛选 + 键盘导航 |
| 可用性语义 | `status` 枚举可用（active/development） |
| 缺口 | 仅 AI 台内可用；无来源工作台标识；`systemPrompt` 等全量下发（选择场景下应裁剪） |

### 1.5 场景定义绑定下拉（十类，跨四台的核心消费面）

| 项 | 实读结论 |
|---|---|
| 位置 | `pages/workbench/[scenarioId]/definition/bindingOptions.ts:115-214`（`loadBindingOptions`，`Promise.allSettled` 各独立失败）+ `DefinitionTab.tsx:33-42` 八组 UI |
| 交互 | 裸 `<select>`（加载/错误/空因文字展示已具备） |
| 端点/DTO 明细 | 见下表 |

| BindingGroupKey | 加载器 | 端点 | 来源工作台 | 真实字段（选择器用） |
|---|---|---|---|---|
| `datasets` | `fetchDwDatasets`（`services/ontology/ontologyMappingApi.ts:128`） | `GET /api/v1/engine/data/layers/CURATED` | 数据 | `id / name / path` |
| `objectTypes` | `fetchOntologyDataObjects`（`ontologyDataApi.ts:39`） | `GET /api/v1/ontology/data/objects` | 本体 | `id / name / code / entityType`（**必须存 id**：Context Builder 按 id 解析，code 404） |
| `knowledgeBases` | `fetchKnowledgeBases`（`services/agentConfig.ts:217`） | `GET /api/knowledge-bases` | 知识 | `id / name` |
| `knowledgeArticles` | `fetchKnowledgeArticleOptions`（`scenarioContextAssetsClient.ts:16`） | `GET /api/v1/workspace/scenarios/available/knowledge-articles` | 知识 | `id / name` |
| `cognitiveAssets` | `fetchCognitiveAssetOptions`（同上 :22） | `.../available/cognitive-assets` | 认知 | `id / name / type` |
| `ruleSets` | `fetchScenarioRuleOptions`（`scenarioRulesClient`） | `.../available/rules`（workspace 代理 buszhi） | 知识（规则中心） | `id / name / code / ruleType` |
| `pipelines` | `fetchPipelineDefinitions`（`pages/aiworkbench/api.ts:181`） | `GET /api/v1/aip/pipelines` | AI | `id / name` |
| `aiAgents` | `fetchManagedAgents`（同上 :408） | `GET /api/v1/aip/agents` | AI | `id / name / role` |
| `securityPolicies` | `fetchGuardrailPolicies`（`cognitiveEngineApi`） | 护栏策略端点 | 安全 | `id\|policyId / name\|policyName` |
| `interfaces` | 硬编码 `[]`（`bindingOptions.ts:209-213`） | **后端无端点（404）** | —（集成） | 不可选，如实原因 |

---

## 二、ResourceKind ↔ 真实端点映射（阶段 0 任务 5）

> 主方案 §6.1 `ResourceKind` 十类 vs 现有端点。原则：**能落真实端点的才进一期**；缺端点的标 `NOT_AVAILABLE`。

| ResourceKind（概念） | 一期可用端点 | ownerDomain | versionRef 可得性 | 结论 |
|---|---|---|---|---|
| `DATA_ASSET` | `.../available/datasets`（沙盘）或 `resources/all`（本体映射，BulkResource） | data | `unavailable`（两处 DTO 均无版本） | **可做**（试点候选） |
| `ONTOLOGY_OBJECT` | `.../available/objects` 或 `/ontology/data/objects` | ontology | `unavailable`（需问 Context Builder 的实体端点） | **可做**（试点候选） |
| `ONTOLOGY_RELATION` | 无独立列表端点（盘点范围未发现） | ontology | `unavailable` | 一期不做 |
| `METRIC_DEFINITION` | 口径库端点存在（`/workspace/calibers`），但列表形状未核验 | ontology | 待核验 | 二期 |
| `KNOWLEDGE_ASSET` | `.../available/knowledge` / `knowledge-articles` / `/api/knowledge-bases` | knowledge | `unavailable` | 可做 |
| `COGNITIVE_MIND` | `GET /api/v1/cognitive/minds`（既有） | cognitive | 待核验 | 二期 |
| `COGNITIVE_MODEL` | `.../available/cognitive-assets` | cognitive | `unavailable` | 可做（现状已可用） |
| `AGENT` | `.../available/agents` / `/aip/agents` | ai | `unavailable`（`AIPAgent` 无版本字段；`AIPAgentVersion` 独立接口） | 可做（版本二期） |
| `TOOL` | 盘点范围未发现独立工具列表端点 | ai | `unavailable` | 一期不做 |
| `SECURITY_POLICY` | `.../available/security` / guardrails | security | `unavailable` | 可做 |

**ResourceReference 最小公共字段 vs 真实 DTO**（主方案 §6.1 interface）：

| 字段 | 现有可取性 | 说明 |
|---|---|---|
| `kind` | ✅ 前端赋值 | 由 BindingGroupKey/ResourceCategory 映射 |
| `resourceId` | ✅ 全部端点有 `id` | 注意 objectTypes 必须用 id 非 code |
| `displayName` | ✅ 全部端点有 `name`（BulkResource 为 `resourceName`） | adapter 归一 |
| `ownerDomain` | ✅ 前端静态映射 | 本册 §一 表格即映射表 |
| `versionRef` | ❌ 现端点均不返回 | 一期显示「未提供」；`scenarioSourceVersion.ts` 已按源侧真值取版本→二期的现成通道 |
| `publishedState` | ❌（仅 Agent 有 `status`） | 显示「无法确认」，不合成 |
| `availability` | 部分（沙盘 `status` 点） | 一期=`AVAILABLE`/`UNKNOWN` 两值，BLOCKED 由门禁响应推导（二期） |
| `purpose` | ❌ | 一期不做 |

---

## 三、试点建议（阶段 3 任务 2 输入）

**推荐试点：`DATA_ASSET`（数据资产）**，理由：
1. 两个现存选择器（`DataResourcePickerModal` - BulkResource 全量 + `SdResourcePickerModal` - available/datasets 聚合）已提供两种真实 DTO，可先行验证 adapter 归一；
2. `BulkResource` 字段最全（源路径/数据源/字段数），最能检验 `ResourceReference` 公共字段设计的伸缩性；
3. 沙盘端点族 `ScenarioOptionsController` 是后端文档指定的跨服务聚合单点，后续扩展成本最低。

次选：`ONTOLOGY_OBJECT`（注意 id/code 语义，`bindingOptions.ts:138-140` 有实证注释）。

**适配顺序建议**：场景定义绑定下拉（最高频消费面）→ 沙盘 `SdResourcePickerModal` → 本体 `DataResourcePickerModal` → 知识 `OntologyTreePicker`（最后，因需先裁决 localStorage 记忆）。

---

## 四、缺口与待裁决登记

| # | 项 | 影响 | 处置 |
|---|---|---|---|
| G-1 | `interfaces` 绑定后端无端点 | 该组恒空 | 主方案 §2.2 非目标：不改后端；如实空态维持 |
| G-2 | 全端点无版本字段 | `versionRef` 一期不可得 | 「未提供」展示；二期接 `scenarioSourceVersion.ts` 通道 |
| G-3 | 错误语义未区分 403/404/503/网络 | §13 体验验收「空数据/权限拒绝/服务不可用语义不同」不满足 | 阶段 3 `ResourcePicker` 必须逐态实现；`httpClient` 已带 status |
| G-4 | `OntologyTreePicker` localStorage 记忆 | 与上下文单源方向冲突 | 阶段 3 裁决：建议改 URL 或会话内存，删 30 天记忆 |
| G-5 | `AgentSelector` 全量下发 `systemPrompt` | 选择场景信息过量 | adapter 层裁剪，不改原组件 |
| G-6 | 沙盘端点服务端过滤能力未核验 | 大数据量分页未知 | 阶段 3 试点时以真实响应核验后登记 |

---

## 五、验收对照（主方案 §11 阶段 0）

- [x] 4 套选择器 + 10 类绑定全部登记（DTO/端点/过滤/可用性/缺口）
- [x] `ResourceKind` 十类逐项给出「一期可做/二期/不做」结论
- [x] 最小公共字段与真实 DTO 差异逐字段标注（缺失标 unavailable）
- [x] 试点领域已建议（DATA_ASSET），有可核验理由
- [ ] 产品裁决：试点域确认 + G-4 记忆选型（**待裁决项**）
