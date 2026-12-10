# ECOS 场景高级视图迁移台账（阶段 0 产物 3）

> 来源: 《ECOS场景驱动统一前端交互架构改造方案-2026-12-07.md》§4.2 + §8 + §11 阶段 0 任务 3 | 日期: 2026-12-07 | 责任人: 架构与前端盘点
> 版本: v1.1（v1.0 阶段 0 盘点稿；v1.1 按 2026-12-07 二次裁决加效力注记：SMV 保留 URL 与入口，仅迁 fusion/git 两能力，向导收口另行裁决）
> 追溯: 主方案 §〇（效力页）、§18.1 批 C；`pages/ScenarioManagementView.tsx`、`pages/project-workbench/**`（HEAD 61fa264f）

> **效力注记（2026-12-07 二次裁决）**：本册盘点内容继续有效；执行口径收窄——① `/project_workbench` **保留 URL 与入口**，整体重定向取消（§四 路线图末行作废）；② `fusion` 链图迁入场景概览、`git` 收敛到既有历史版本弹窗两条**继续执行**（属场景域改造）；③ `decision` 提案审批迁移、创建向导收口**暂缓**（涉 SMV 自身改动，随远期独立立项）；④ M-1（`SimulationResultPanel` 去留）维持待裁决。

> 对象：`#/project_workbench` → `pages/ScenarioManagementView.tsx`（666 行，三 Tab `fusion/decision/git`，`TABS` 常量 + `scenarioIaConvergence.spec.ts` 冻结）。
> 原则（主方案 §2.2/§11）：**迁移真实能力后再重定向**；未迁移功能继续保留；冻结门禁同批更新；演示数据不得随迁移进入新落点。

---

## 一、页面构成实读

| 区块 | 位置 | 说明 |
|---|---|---|
| 场景列表（左栏） | `scenario/ScenarioList`（复用） | 真实 `WORKSPACE_SCENARIOS_BASE`；`tl()` 双语助手待迁移（该页注释已登记） |
| 三 Tab 内容 | `FusionMatrixTab` / `DecisionDeskTab` + `SimulationResultPanel` / `GitPanel` | 见 §二 |
| 创建向导（模态） | `scenario/ScenarioEditor` + 本页 `wizard*` 状态（六类绑定 w*） | **第二套创建/绑定写路径**（与 L2 `DefinitionTab` 八类绑定双轨） |
| Copilot | 全局抽屉 `useCopilot()` | 已收敛，无自有面板 |
| 演示资源池 | `project-workbench/data.ts`（`AVAILABLE_*` 常量，airlines/pilots/PII 等） | **纯假数据**，不得随迁移进入新落点（主方案 §2.2 禁 mock） |

---

## 二、三 Tab 逐项迁移台账（阶段 0 任务 3）

### 2.1 `fusion`（融合矩阵）

| 项 | 实读结论 |
|---|---|
| 组件 | `project-workbench/tabs/FusionMatrixTab.tsx`（239 行） |
| 内容 | 主链 4 节点 `datasets → objectTypes → knowledgeBases → aiAgents`（边 格/致/诚）+ 横切 `SECURITY_POLICY` + 出口 `INTERFACE`；覆盖率读 `activeScenario.coverage`（缺失显「未采集」，无假 0） |
| 数据源 | 场景 bindings + coverage（后端 VO） |
| 写入动作 | 无（只读） |
| 权限 | 无特殊（读场景即可） |
| 目标页面 | **场景工作区「概览」视图**（主方案 §5.2 概览承载「定义完整度/验证摘要」；链路图是该摘要的最佳形态） |
| 迁移结论 | **阶段 2 迁入**（`ScenarioWorkspaceShell` 的概览视图内嵌本组件；SMV 保留链接直至验收） |
| 前置 | 概览视图设计需容纳 239 行组件（概览页目标 <800 行，空间充足） |
| 门禁影响 | `scenarioIaConvergence.spec.ts` 禁止从 L2 重新 import `CognitiveRightPanel`/`MetricsPanel`——本组件不在禁列，可迁；迁入后 SMV 的 fusion 分支与断言同批改 |

### 2.2 `decision`（决策台：提案审批 + 仿真结果）

| 项 | 实读结论 |
|---|---|
| 组件 | `DecisionDeskTab.tsx`（218 行）+ `scenario/SimulationResultPanel`（useCognition 只读订阅 E1~E4，503 不合成 verdict） |
| 内容 | 本体对账提案全局列表：批准（ConfirmDialog 二次确认 + 真实 traceId）/ 驳回（理由必填）；payload 折叠展示 |
| 数据源 | `GET {ONTOLOGY_PROPOSALS_BASE}`；写 `POST /v1/ontology/proposals/{id}/approve\|reject` |
| 写入动作 | **有**（批准=不可逆写回）；权限由后端裁决（零信任，前端不伪造身份） |
| 目标页面 | 提案审批 → **场景工作区「决策与行动」视图**（主方案 §5.2：候选方案/审批/行动记录）；仿真结果（E1~E4 认知订阅）→ 按主方案 §5.2 归「运行/复盘」，**但注意**：E1~E4 认知面板属 2026-11-25 已下线能力（四卡），迁移时**不得恢复四卡**，`SimulationResultPanel` 是否保留需产品裁决 |
| 迁移结论 | 提案审批 **暂缓**（涉 SMV 自身改造，随远期独立立项；场景域「决策与行动」视图先只做场景内数据）；`SimulationResultPanel` **待产品裁决**（默认不迁，避免恢复已下线认知面） |
| 门禁影响 | `scenarioIaConvergence.spec.ts` 冻结 SMV 三 Tab 与禁列——SMV 本轮**零改动**（提案审批不迁），断言不动 |

### 2.3 `git`（版本控制面板）

| 项 | 实读结论 |
|---|---|
| 组件 | `components/data-workbench/GitPanel.tsx`（经 `services/gitService` 单一通道） |
| 内容 | 提交历史/分支/差异（只读为主） |
| 数据源 | gitService（`repositoryId` 参数） |
| **存量缺陷** | `repoId={activeScenario.id}`（SMV:569）——把**场景实例 id 当仓库 id** 传入，属简化方案 §1.1 已登记的「Git 面是工程面板」旧弊 |
| 目标页面 | 场景工作区「定义」视图的**定义版本历史**（L2 已有 `ScenarioHeaderActions` 的「历史版本」弹窗走 `fetchCommits('scenario-def',…)` 按场景 id 过滤——**同一能力的正确实现已存在**） |
| 迁移结论 | **阶段 2 收敛到既有「历史版本」弹窗**（删 SMV git Tab 的 `repoId` 错用，不新建面板） |
| 门禁影响 | gitService 单通道门禁不变；SMV 本轮**零改动**（fusion 链图为增量复制进场景概览，非搬移），三 Tab 断言不动 |

### 2.4 创建向导（非 Tab，但同页并存）

| 项 | 实读结论 |
|---|---|
| 组件 | `scenario/ScenarioEditor`（多步向导）+ 本页 `wizard*` 19 个状态 |
| 写入 | `POST/PUT WORKSPACE_SCENARIOS_BASE`（六类绑定：datasets/objectTypes/knowledgeBases/aiAgents/interfaces/securityPolicies） |
| 问题 | 与 L2 `DefinitionTab`（八类绑定：上述六类 + knowledgeArticles/cognitiveAssets/ruleSets/pipelines 的 8 组 UI）**双写路径**；且向导的候选资源来自 `project-workbench/data.ts` 演示池 |
| 迁移结论 | **阶段 2 收口**：创建入口统一为 `/workbench`（L1 `NewScenarioModal` 已接真实模板端点）；SMV 向导下线前须核对演示池字段无真实业务依赖（当前 `AVAILABLE_*` 为纯假数据，核对应为空） |
| 门禁影响 | `scenario` 目录文件数 pin=4（`ScenarioEditor/ScenarioList/SimulationResultPanel/CognitionStateViews`）——向导删除时同批重钉 |

---

## 三、沙盘入口评估（`/scenario-sandbox/:scenarioId`）

| 项 | 结论 |
|---|---|
| 现状 | `pages/scenario-sandbox/`（7 文件约 1.5k 行，Canvas 764），由 SMV 场景动作进入 |
| 数据源 | `/available/{cat}` 7 类 + layout 持久化 + `runInsight`（DIAGNOSE/FORECAST/SIMULATE/STRATEGY） |
| 结论 | **保留**（主方案 §9.1 未列迁移）；阶段 3 仅适配公共 `ResourcePicker`（`SdResourcePickerModal` 为首批 adapter 之一）；其「沙盘画布」与场景工作区「研究/仿真」关系在产品确认前不动 |
| 备注 | 白名单理由行「由场景详情动作进入」届时若入口改由 L2 提供，理由行同批更新 |

---

## 四、SMV 收口路线图（阶段 2~5 依赖关系）

```text
阶段 2: fusion → 场景概览 ; git → 定义版本历史弹窗 ; 创建向导 → L1 NewScenarioModal
阶段 C: fusion 链图增量复制进场景概览 ; git 体验收敛到 L2 历史版本弹窗
暂缓: decision 提案审批迁移、创建向导收口（随远期独立立项）
取消: ScenarioManagementView 整体重定向（2026-12-07 二次裁决，URL/入口保留）
```

**冻结门禁改动前置条件**（`scenarioIaConvergence.spec.ts`）：
1. 本轮 SMV 零改动（增量复制而非搬移），`scenarioIaConvergence.spec.ts` 三 Tab 断言**不动**；远期若真迁移能力再同批重写断言；
2. `scenario` 目录文件数 pin（4）随向导/面板删除同步重钉；
3. 主方案 §12 禁止项：不得删测试绕过失败——spec 的禁列断言（CognitiveRightPanel/MetricsPanel）**永久保留**，迁移完成后 relocated 到 L2 的对应守卫。

---

## 五、风险与待裁决

| # | 项 | 风险 | 处置 |
|---|---|---|---|
| M-1 | `SimulationResultPanel`（E1~E4 订阅）去留 | 恢复已下线认知面的合规风险 | 产品裁决；默认不迁 |
| M-2 | SMV 向导演示池（`data.ts`） | 假数据迁入即违反无假真理 | 迁移前 grep 全部 `AVAILABLE_*` 引用，确认为纯演示后删除 |
| M-3 | SMV `tl()` 双语助手 | 违反 i18n 单源 | 随列表组件迁移一并清理（`ScenarioList` 迁 i18n） |
| M-4 | Git 能力双实现（SMV GitPanel 错 repoId vs L2 历史版本弹窗） | 用户看到两套不一致的版本视图 | 阶段 2 收敛到 L2 弹窗为唯一实现 |
| M-5 | 门禁断言迁移顺序 | 先删 Tab 后改 spec = 门禁红 | 每 Tab 单提交，spec 与代码同批 |

---

## 六、验收对照（主方案 §11 阶段 0）

- [x] `fusion/decision/git` 逐项盘点：数据源/写入动作/权限/目标页面/迁移结论（§二）
- [x] 沙盘入口评估结论（§三）
- [x] 冻结门禁改动前置条件明确（§四）
- [x] 风险与产品裁决项登记（§五 M-1 需产品拍板）
- [x] 未删除任何页面/测试/演示数据（本册只读产出）
