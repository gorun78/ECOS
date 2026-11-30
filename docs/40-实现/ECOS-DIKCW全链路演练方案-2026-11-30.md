# ECOS 正式演练方案 v3.0 — 经营会议场景 · 各部门年底预测（DIKCW 全链路）

> 依据：用户指令（2026-11-30）「清除演练数据/文档/测试数据 → 系统初始化 → 以经营会议场景为目标、各部门年底预测为场景任务，按 DIKCW 路径重写演练方案，覆盖全部功能、不漏项、不假绿；全部动作经前端界面执行；详录过程与数据；遇错自修、缺数据自造」
> 前序：v2.0（2026-11-28，功能与缺陷台账见 git 历史与本方案 §七 继承清单）；本轮为**正式演练**，口径比前轮更严：**界面即操作面，API 只作界面背后可验证的证据通道**
> 数据基线：`sys_man` 已按 `_win_tasks/backup/reset-drill-data-round2-2026-11-30.sql` 清理（演练产物全 0，平台基线保留）；企业源库 `enterprise_src`（12 表 / 651,483 行）原样未动

---

## 〇、演练目标与业务故事线

**业务目标（经营会议）**：集团年底经营会议前，需要各部门给出「2026 年底合同额与回款」预测与风险排序，形成会议决策依据；会议决议落到部门行动，行动结果回流事实层，供下次会议复盘。

**场景任务（各部门年底预测）**：以 `enterprise_src`（项目/合同/回款计划/工时/采购/人员）为唯一事实输入，经 D→I→K→C→W 逐层加工，在场景工作台产出一个可运行的「各部门年底业绩预测」场景，最终在决策面板输出「预测 / 实际 / 误差 / 待复审假设」四联视图与行动项。

**为什么是经营会议场景**：它是 ECOS 全部能力（数据接入、本体、知识、认知、决策、行动、监控、治理）在一条业务线上的自然汇合点——每个功能都能在这条线上找到「谁消费它、为什么需要它」，避免为演示而演示。

---

## 一、演练范围（ECOS 全功能覆盖矩阵）

覆盖口径 = 功能结构图七能力域（D/I/K/C/W/A/S）+ 前端 8 个主页面族。**每个功能点必须有一条界面动作 + 一条库内实证，缺一即记漏项。**

| 域 | 功能卡 | 业务落点（经营会议线） | 界面入口（前端路由） |
|----|--------|------------------------|----------------------|
| D1 | 五类事实模型 | 部门年底业绩事实、回款计划事实 | `#/data-workbench` 业务事实登记 |
| D2 | 发布前质量门禁 | 事实写入 `dq_status=PASSED` 校验、列白名单拦截 | 同上（回显区） |
| D3 | 批量导入 | 企业源 12 表元数据采集 + 字段目录 | `#/data-workbench` 连接 › 元数据采集 |
| D4 | 管道与告警 | 采集任务状态与重试 | 同上（任务进度面板） |
| D5 | 湖分层读写边界 | RAW→CURATED 登记、字段回采 | 同上 + `#/dq_dashboard` |
| O1 | 领域包发布 | 项目域发布、对象类型/属性/关系 | `#/ontology_workbench` |
| O2 | 口径元数据 | 口径目录消费（预测六要素含口径） | `#/ontology_workbench` 口径视图 |
| O3 | 映射契约 | 实体→CURATED 表映射（抽取唯一入口） | `#/ontology_workbench` 数据源映射 |
| O4 | 函数沙箱 | 算法池（线性回归等）执行 | `#/workbench/scenario-engine?tab=algorithms` |
| K1~K5 | 知识抽取/图谱/文档/向量/检索 | 事实转图谱节点、文档入湖、语义检索 | `#/knowledge_view?page=extract/graph` |
| C1~C6 | 证据/假设/信念/因果/决策/溯源 | 预测假设登记、偏差归因、会议决策记录 | `#/workbench/scenario-engine?tab=cognitive` + 场景运行结果 |
| W1~W7 | 场景/编排/预测/Agent/行动 | 场景创建、四类绑定、问句运行、预测 run、行动项、Copilot 对话 | `#/workbench`、`#/workbench/:id`、`#/workbench/:id/decisions` |
| A | 场景工作台三层 IA | L1 场景列表 / L2 详情 / L3 预测与决策 | 同上 |
| S1 | 多租户与权限 | 登录、角色（admin）、403 路径 | `#/login`、`#/iam` |
| S2 | 安全八条 | 列白名单、RLS 裁决日志 | `#/security-center` |
| S3 | 审计不可抵赖 | 审计日志增长与检索 | `#/security-center` 审计 Tab |
| S4 | 敏感数据目录 | 密级/脱敏策略展示 | `#/security-center` |
| S5 | 基础设施单通道 | 引擎健康、任务中心 | `#/monitor`、`#/engine-tasks` |
| 经营看板 | BizDashboard（读 ecos_biz_*） | 部门/项目/合同/目标聚合展示 | `#/biz_dashboard`、`#/ops_dashboard` |
| 治理 | 配置/字典/用户/租户 | 配置字典查看（LLM/RAG 参数） | `#/system-config`、`#/dict`、`#/tenants` |

**不纳入本轮界面路径的**（如实登记，不假装覆盖）：wagent 路由族（`/api/v1/wagent` 反向前缀未接）、`*-boot` 独立调试引擎（非生产入口）、移动端专项（桌面视口演练）。

---

## 二、系统初始化（演练前置，均为一次性基线动作）

| # | 动作 | 判据 |
|---|------|------|
| I-0 | 全库备份 `_win_tasks/backup/sys_man-before-drill2-20261130.dump.gz` | 文件存在且 gzip 校验通过 |
| I-1 | 清理脚本 dry-run → 实跑（`-v ecos_commit=1`） | 残留全 0；保留面 sys_config=188 / td_user=18 / datasource=2 / domain=6 / caliber=2 / algo=45 / template=9 |
| I-2 | 服务体检：7 端口 + docker 容器 | `8080/18081-6/18090` 全 200；PG/Neo4j/MinIO/OPA/Kafka/Redis 健康 |
| I-3 | 企业源库连通 | `ENT2-PG` 测试连接成功（界面操作） |
| I-4 | 经营目录初始化（缺数据自造）：`ecos_biz_department / project / contract / metric / target` 按 `enterprise_src` 真实聚合重建 6 个核心部门 | 6 部门 + 12 个月度回款指标 + 6 条年度目标；数值与源库 SQL 核对一致 |
| I-5 | 知识文档准备（缺数据自造） | 《部门年底经营分析口径说明》文档 1 份（含 6 部门合同额/回款口径），经界面入库 |

> I-4 用脚本（`_win_tasks/backup/seed-biz-catalog-2026-11-30.sql`）而非界面：`ecos_biz_*` 是**目录基线**（类似 sys_config），前端无维护入口（BizDashboard 只读）。该动作属初始化，不属于演练动作面。

---

## 三、D 层（土 · data-engine）：事实接入

**准入**：I-2/I-3 满足。

| # | 界面动作 | 判据（界面回显 + 库内） |
|---|----------|------------------------|
| D1 | 数据工作台 → `ENT2-PG` → 测试连接 | 界面「连接成功」；库内 `last_test_result` 更新 |
| D2 | 元数据采集「立即采集」 | 12 表 RAW 登记；`td_data_field` ≥151 行；每表 `field_count>0` |
| D3 | 数据采集（ingest）勾选 3 张核心表执行 | 任务 SUCCEEDED；行数与源库一致（progress_payment_plan 20326 / project_info 2494 / procurement 3041） |
| D4 | 业务事实登记（CURATED）6 部门事实，逐条写入 | `ecos_dw.ecos_biz_stage_fact` 6 行；`department_id` 为真实部门名；`dq_status=PASSED` |
| D5 | 同键重放（界面按钮） | `idempotentReplay=true`，库内行数不增 |

**出口判据**：① RAW 12 行 ② 事实 6 行 ③ 重放不重复 ④ 审计日志增长。

---

## 四、I 层（金 · ontology-engine）：语义建模

**准入**：D 出口满足。

| # | 界面动作 | 判据 |
|---|----------|------|
| I1 | 本体工作台 → 新建对象类型（未归域）→ 重命名为 `DepartmentForecast`（界面属性编辑） | 实体落库，`domain_id` 非 default |
| I2 | 属性定义：`department_id / contract_base / amount / period` 4 个属性 | `ecos_ontology_property` 4 行 |
| I3 | 数据源映射：选 CURATED `ecos_dw.ecos_biz_stage_fact` → 智能映射 → 保存（保存即发布） | `ecos_entity_table_mapping` 1 行，`fieldMappings` 原生数组，status=published |
| I4 | 关系：DepartmentForecast →(HAS_METRIC) 指标对象（若无第二实体则以既有项目域实体建 REFERENCES） | `ecos_ontology_relationship` 1 行 |
| I5 | 域发布：项目域 `dom_proj` 发布 | `ecos_domain.status=Published`；K 层快照可重建 |

---

## 五、K 层（水 · kb-engine）：知识沉淀

**准入**：I 出口满足。

| # | 界面动作 | 判据 |
|---|----------|------|
| K1 | 知识工作台 → 知识抽取 → 「重建本体快照」 | 快照行写入，实体码含 `DepartmentForecast` |
| K2 | 抽取预览（dry-run） | `code=0`，`invalidMappings=0` |
| K3 | 抽取执行（流水线派发，界面按钮） | `graph_node` 由抽取链产生（≥6 节点，节点主键=事实行 id，属性来自事实行） |
| K4 | 文档上传（I-5 的口径文档） | `kb_doc=1`，`chunk≥1`；向量 `vector_dims=1024` |
| K5 | 语义检索「各部门年底回款风险」 | `hits>0`、`vectorDegraded=false` |
| K6 | 假设登记（Govern › 假设库）：`yearend_collection_risk`（情景=2026Q4） | `ecos_kb_assumption`+`assumption_value` 双写一致 |
| K7 | 画像生成（Govern › 历史画像）：metric=`dept_contract_amount` | **取决于 CURATED 观测端点**；若 404/502 → `BLOCKED(E35)` 如实登记 |

---

## 六、C 层（木 · cognitive-engine）：情境推理

**准入**：K1~K3 满足。

| # | 界面动作 | 判据 |
|---|----------|------|
| C1 | 场景引擎配置 › 认知资产 → 登记证据（sourceRef=`ecos_dw.ecos_biz_stage_fact#<事实id>`） | 证据行落 `ecos_control` |
| C2 | 登记假设（evidenceIds 关联 C1） | `status=PROPOSED` |
| C3 | 登记信念（`dept_yearend_growth` 分布） | 信念行落库 |
| C4 | 场景运行页 › 问句「各部门 2026 年底业绩预测…」→ 分析 → 执行（认知算法通道） | run 落库且终态；因果/建议有依据，无伪造回答 |
| C5 | 决策记录（反问场景运行结果中的决策面） | `ecos_decision` + `ecos_provenance_entry` 落行 |

---

## 七、W 层（火 · workspace + ai）：决策与行动

**准入**：C 出口满足。

| # | 界面动作 | 判据 |
|---|----------|------|
| W1 | 场景工作台 → 新建场景「各部门年底业绩预测」（模板：经营预测） | 场景创建，`status=DRAFT` |
| W2 | 场景定义 → 绑定 datasets / objectTypes / knowledgeBases / cognitiveAssets 四类 | `ecos_scenario_binding` 4 行；保存成功 |
| W3 | 场景运行 → 问句全链路（分析→确认假设→执行→历史运行） | `ecos_scenario_query_history` ≥1；结果面板有真实数字与来源 |
| W4 | 预测 run（L3 预测页 / WhatIf 或决策页锚点） | `ecos_application_forecast_run` 1 行 SUCCEEDED |
| W5 | 决策页 › 行动表单（五必填 + forecastRunId 回链）创建行动 | `ecos_application_action_outcome` 或 action 行落库，`fact_id` 可回指 D4 事实 |
| W6 | Copilot 对话（顶部 AIP Copilot）问同一业务问题 | 真实 LLM 回答（无 `Task completed:` 占位串），token 计量非 0 |
| W7 | 行动结果回灌（业务事实登记 APPLICATION 层）→ 闭环回 D | 新事实行 + X4 偏差检测可见 |

---

## 八、A/S 横切与经营看板（全覆盖补面）

| # | 界面动作 | 判据 |
|---|----------|------|
| A1 | 经营看板 `#/biz_dashboard` | 6 部门 + 项目/合同统计来自 I-4 目录；无数据项显示「无数据」而非 0 |
| A2 | 运营看板 `#/ops_dashboard` | 同上聚合口径 |
| A3 | 项目跟踪 `#/project_tracker` | 列表加载或如实空态（依赖对象层数据，空态可接受但需记录） |
| S1 | 安全中心 | 审计日志可见 D/I/K/W 操作痕迹 |
| S2 | 任务中心 `#/engine-tasks` | 采集/抽取/预测任务可检索 |
| S3 | 监控中心 `#/monitor` | 引擎健康卡片全 UP |
| S4 | 系统配置 `#/system-config` | `llm.default-model`、`knowledge.rag.*` 可见 |
| S5 | 数据质量 `#/dq_dashboard` | 质量规则/事实 dq_status 可见 |
| S6 | 知识监管 `#/knowledge_view?page=govern` | 画像/假设/检索调试三子 Tab 可用 |
| S7 | 主题/语言切换（4 主题 × zh/en 抽检 2 主题） | 无结构塌陷（截图留证，不作强断言） |

---

## 九、执行纪律（硬约束）

1. **界面即操作面**：每个演练动作必须在前端页面点击/填写完成；API 直调只允许出现在两类场合——(a) 界面背后的契约核验（同一动作的响应体检查）；(b) 前端无入口的已知缺口（需在本方案显式登记为缺口，而非绕过）。
2. **双证制**：界面回显（截图 + 页面文本证据）+ 库内 SQL，缺一不算通过。
3. **不假绿**：空态/降级/阻塞必须原样呈现并登记，不得用「无数据显示 0」「降级可接受」掩盖。
4. **缺数据自造**：企业侧只读；平台侧缺失的目录/文档按真实口径构造（脚本或界面），并在记录中标注「构造」。
5. **遇错自修**：失败先定位根因（前端/后端/数据/环境），修复后重跑该步；无法修复的登记 `E<编号>`。
6. **记录即产物**：每个动作记录 `时间 / 页面 / 动作 / 界面回显摘要 / 库内 SQL 结果 / 截图路径`，汇入过程记录文档。

---

## 十、验收标识

| 层 | 标识 | 条件 |
|----|------|------|
| 初始化 | `INIT-PASS` | I-0~I-5 全满足 |
| D | `D-PASS` | 出口判据 1~4 |
| I | `I-PASS` | I1~I5 全过 |
| K | `K-PASS` / `K-PARTIAL` | K1~K6 过；K7 阻塞则 PARTIAL |
| C | `C-PASS` | C1~C5 |
| W | `W-PASS` | W1~W7 |
| 横切 | `S-PASS` | A1~A3 + S1~S6 |
| 闭环 | `LOOP-CLOSED` | W7 回流事实可被再抽取/再检测 |

**总判定**：INIT+D+I+K+C+W+S+LOOP 全部 PASS/CLOSED 为通过；任一 PARTIAL/FAIL 记录缺口，不影响其它层结论。

---

## 十一、清理与回滚

- 清理脚本：`_win_tasks/backup/reset-drill-data-round2-2026-11-30.sql`（dry-run 默认，`-v ecos_commit=1` 实跑；含 e2e_target/pipeline 节点/td_audit_log/biz 目录等测试残留）
- 备份：`_win_tasks/backup/sys_man-before-drill2-20261130.dump.gz`（pg_dump -Fc，`gunzip | pg_restore` 可回滚）
- 旧演练文档与旧 DIKCW spec（v1.0/v2.0 三轮）已从仓库删除，历史见 git log
- 企业源库 `enterprise_src` 未受影响

## 十二、环境基线

| 项 | 值 |
|----|-----|
| 服务 | gateway:8080 / sysman:18081 / datanet:18082 / buszhi:18083 / aiming:18084 / dccheng:18086 / workspace:18090 / 前端:3000 |
| 启动 | `_win_tasks/start-backend.ps1 -Modules gateway,sysman,datanet,buszhi,aiming,dccheng,workspace -Profile enterprise` + `start-frontend.ps1` |
| 凭据 | admin/admin123（`.trae/rules/开发环境登录凭据.md`） |
| 嵌入 | bge-large-zh-v1.5 / 1024 维（V373 `vector(1024)`） |
| LLM | `llm.default-model`（sys_config）经内网网关 |
| 演练驱动 | `ecos-tests/tests/drill/official-drill-*.spec.ts`（Playwright 界面驱动，证据落 `docs/80-演练/2026-11-30-正式演练/`） |

> 版本：v3.0 | 2026-11-30 | 状态：待执行
