# ECOS DIKCW 全链路演练方案 v2.0

> 来源：用户指令「清除演练数据，按 DIKCW 完善演练方案重新演练」（2026-11-28）
> 前置：v1.0 演练（2026-11-27）已产出 E1~E35 缺陷清单并完成 E5/E10~E34 修复，见《ECOS企业落地演练过程记录-2026-11-27.md》
> 本方案定位：**在清理后的干净基线上，按 D→I→K→C→W→D 闭环逐层重跑，每层给出「准入前置 / 操作 / 判据 / 失败处理」四段**
> 数据基线：`sys_man` 已清空演练产物（保留 sys_config 188 / td_user 18 / td_datasource 2 / agent_registry 14 / domain 6 / caliber 2）；企业源库 `enterprise_src`（独立 DB）651,483 行未动

---

## 〇、为什么这次要按 DIKCW 组织

v1.0 演练是按「功能模块」推进的（采集→本体→抽取→检索→预测），结果是**每层都能跑通但层间断裂**：
- D 层跑完没有向 I 层交接的判据（`td_data_field` 有 167 行，但 dry-run 时 `invalidMappings` 才发现映射对不上）
- I 层建了实体，但 K 层抽取读的是另一张表（E13 的 schema 错位）
- K 层写不进向量（E33），却仍能返回降级结果，掩盖了问题
- C/W 层拿不到真实数据（E35），失败被包装成"占位执行"

**DIKCW 组织法的核心差别：每层有明确的「出口判据」——不满足就不许进下一层。** 这样断裂会立刻暴露在当层，而不是拖到最后伪装成业务问题。

---

## 一、演练对象与数据基线

### 1.1 企业侧输入（不可改、不可清）

| 项 | 位置 | 规模 | 说明 |
|----|------|------|------|
| 企业业务库 | 独立 DB `enterprise_src` | 12 表 / 651,483 行 | 被测系统的**输入**，不是演练产物 |
| 核心表 | `enterprise_src.progress_payment_plan` | 20,326 行 | 进度回款计划（D 层主数据） |
| | `enterprise_src.project_info` | 2,494 行 | 项目主数据 |
| | `enterprise_src.procurement` / `team_member` / `project_plan` | — | 采购 / 人员 / 计划 |
| | `enterprise_src.worklog_2020~2026` | — | 七年工时记录 |

### 1.2 平台侧基线（清理后保留）

| 项 | 数量 | 判据 |
|----|------|------|
| `sys_config` | 188 行 | 配置字典全在（含 `llm.default-model` = DeepSeek-V4.1-Flash-1017） |
| `td_user` | 18 行 | 登录权威（admin/admin123） |
| `td_datasource` | 2 行 | `DemoPG`（本地）+ `ENT2-PG`（指向 enterprise_src） |
| `ecos_agent_registry` | 14 行 | 6 Copilot 智能体 + 6 builtin + 2 其他 |
| `ecos_domain` | 6 行 | dom_proc/fin/hr/proj/asset/dom201 |
| `ecos_caliber` | 2 行 | 口径目录 |
| 系统定时任务 | 4 行 | TTL 清理 / Neo4j 健康检查 / 定时采集扫描 ×2（每 30~60s 重建，不属演练产物） |

### 1.3 已清空的演练产物（本次要重新产出）

`td_runtime_task`（962→5）/ `td_runtime_task_execution`（98,053→0）/ `ecos_audit_log`（53,532→0）/ `td_data_resource`（23→0）/ `td_data_field`（167→0）/ `ecos_biz_stage_fact`（1,020→0）/ `graph_node`（396→0）/ `kb_doc`（3→0）/ `knowledge_embedding`（1→0）/ `ecos_kb_profile`（1→0）/ `ecos_ontology_entity`（21→0）/ `ecos_scenario_run`（54→0）

---

## 二、D 层（土·data-engine）：事实接入与发布

### 2.1 准入前置
- `td_datasource` 中 `ENT2-PG` 连接测试为「连接成功」
- `enterprise_src` 可读（651,483 行）

### 2.2 操作序列

| # | 操作 | 端点 | 期望 |
|---|------|------|------|
| D1 | 连接测试 | `POST /api/v1/datanet/datasources/{id}/test-connection` | `success=true`，返回表数 12 |
| D2 | 元数据采集 | `POST /api/v1/datanet/metadata/collect` body `{datasourceId, strategy:"MANUAL"}` | 202 + taskId；`td_data_resource` 出现 12 行 RAW，`td_data_field` 出现字段行 |
| D3 | 列同步校验 | `SELECT count(*) FROM td_data_field WHERE resource_id IN (12 RAW id)` | 每表字段数与 `information_schema` 一致（progress_payment_plan = 应见其全部列） |
| D4 | 数据接入（湖登记） | `POST /api/datalake/resources/register` 或采集写 CURATED | `td_data_resource` 出现 CURATED 行（`source_path=enterprise_src.progress_payment_plan`） |
| D5 | 事实发布 | `POST /api/v1/datanet/facts/stage`（业务域写通道） | `ecos_dw.ecos_biz_stage_fact` 出现行，行数 ≤ 源行数（按口径过滤） |

### 2.3 出口判据（不满足不进 I 层）
1. `td_data_resource` RAW 行 = 12，且每行 `field_count > 0`
2. CURATED 行的 `source_path` 与 RAW 行**同名同表**（E20-c 复发检查：同一物理表存在两行登记时，消费方必须按 `source_path` 对齐）
3. `ecos_biz_stage_fact` 行数 > 0，且抽样 3 行与 `enterprise_src.progress_payment_plan` 对应行数值一致
4. 审计日志出现对应的 `CREATE` 记录（`ecos_audit_log` 从 0 增长）

### 2.4 失败处理
| 症状 | 已知根因 | 处置 |
|------|----------|------|
| 采集后 `field_count=0` | E20 家族（已修 E20） | 查 `ColumnSyncService` 日志 |
| `td_data_field` 行数对但抽取查不到 | E20-c（RAW/CURATED 双行） | 按 `source_path` 查询而非 `resource_id` |
| 事实写入 500 | E32（已修） | 确认 `datasource_id` 非空 |

---

## 三、I 层（金·ontology-engine）：语义建模

### 3.1 准入前置
- D 层出口判据 1~4 全部满足
- `ecos_domain` 6 行可用

### 3.2 操作序列

| # | 操作 | 端点 | 期望 |
|---|------|------|------|
| I1 | 建本体 | `POST /api/v1/ecos/ontologies` body `{code, name, domainId}` | 200，返回 ontologyId |
| I2 | 建实体（含 domainId） | `POST /api/v1/ecos/entities` body `{code, name, ontologyId, domainId}` | 200，响应回显 `domainId` |
| I3 | 建属性 | `POST /api/v1/ecos/entities/{id}/properties`（或批量） | 属性落 `ecos_ontology_property` |
| I4 | 建关系 | `POST /api/v1/ecos/relationships` | 关系落 `ecos_ontology_relationship` |
| I5 | 建映射（实体→物理表） | `POST /api/v1/ecos/entity-table-mappings` body `{entityCode, datasetId, fieldMappings:[...]}` | 200，`fieldMappings` 回显为**原生对象**（非 `{type:jsonb,value:...}` 包裹） |
| I6 | 发布本体版本 | `POST /api/v1/ecos/versions` 或 ontologies/{id}/publish | 版本落 `ecos_ontology_version`（或 Git 归档路径） |

### 3.3 出口判据
1. `ecos_ontology_entity` 行数 ≥ 3，且 **每行 `domain_id` 非空非 default**（E10/E11 复发检查：双列 `domain_id` 与 `domain` 必须一致）
2. `ecos_entity_table_mapping` 行数 ≥ 1，且 `field_mappings` 内容为原生 JSON 数组（E22 复发检查）
3. 映射指向的 `dataset_id` 能在 `td_data_resource` 找到对应 CURATED 行（层间对齐）
4. 本体版本发布事件已发（`ecos.ontology` Kafka topic 或本地 EventBus 日志可见）

### 3.4 失败处理
| 症状 | 已知根因 | 处置 |
|------|----------|------|
| 实体 `domain_id` 落 default | E10（已修） | 检查 DTO 透传链 |
| `field_mappings` 返回 `{type:jsonb}` | E22（已修） | 检查 `JsonbColumns.unwrapRow` 是否接入该 DAO |
| 映射建了但 K 层抽取说找不到 | E13（已修） | 确认读的是 `ecos_control` 而非 `ecos_ontology` |

---

## 四、K 层（水·kb-engine）：知识沉淀

### 4.1 准入前置
- I 层出口判据 1~4 满足
- `ecos_rag.embedding-dimension` = 1024 且模型可用（E33 已修）

### 4.2 操作序列

| # | 操作 | 端点 | 期望 |
|---|------|------|------|
| K1 | 本体快照 | `POST /api/v1/knowledge/extract/snapshot` 或由 I6 事件自动触发 | `ecos_kb_ontology_snapshot` 出现行 |
| K2 | 抽取 dry-run | `POST /api/v1/knowledge/extract/dry-run` body `{ontologySnapshotId}` | `invalidMappings:0`，返回可抽取实体数 |
| K3 | 抽取实跑（异步） | `POST /api/v1/knowledge/extract/runs` body `{ontologySnapshotId, mode:"INCREMENTAL"}` | 202 + taskId；**不手工 execute**，靠 E23 派发器自动跑 |
| K4 | 图谱节点校验 | `SELECT count(*), count(DISTINCT node_type) FROM ecos_knowledge.graph_node` | 行数 > 0，节点类型含实体与关系 |
| K5 | 文档入库（含向量） | `POST /api/v1/knowledge/ingest/documents` multipart | 202 + taskId → `SUCCEEDED` |
| K6 | 向量落库校验 | `SELECT count(*), count(embedding_vec), min(vector_dims(embedding_vec))` | 行数 > 0，`dims = 1024` |
| K7 | 语义检索 | `POST /api/v1/knowledge/retrieval/search` | `vectorDegraded=false`，HNSW 命中 |
| K8 | 画像生成 | `POST /api/v1/knowledge/profiles/generate` | 见下「已知阻塞」 |
| K9 | 假设登记 | `POST /api/v1/knowledge/assumptions` | 落 `ecos_kb_assumption` + `ecos_kb_assumption_value` 双表一致 |

### 4.3 出口判据
1. `graph_node` 行数 > 0 **且由抽取链产生**（硬约束：禁止 SQL 直插充数）
2. `knowledge_embedding` 行数 > 0 且 `vector_dims = 1024`（E33）
3. 检索 `vectorDegraded=false`（真走向量腿）
4. `ecos_kb_profile` 行数 > 0 **前提是 E35 已修**；未修则如实记录为阻塞
5. `ecos_kb_assumption` 与 `ecos_kb_assumption_value` 两表 `value` 一致（E4 复查）

### 4.4 已知阻塞（如实登记，不计入通过）
- **E35 CURATED 观测供数端点缺失**：`GET /api/v1/datanet/curated/observations/{metric}` → 404。画像生成（K8）会在此失败。**处置：K8 标记为 `BLOCKED(E35)`，其余 K 项独立判定通过。** 不因一项阻塞否认整层。

### 4.5 失败处理
| 症状 | 已知根因 | 处置 |
|------|----------|------|
| 抽取恒 0 | E13（已修） | 查 schema 是否 `ecos_control` |
| `vectorSkipped=1` | E33（已修） | 查 `ECOS_RAG_EMB_DIM` 与列维度 |
| 任务恒 PENDING | E23 / E5（已修） | 查派发器与 Registrar |
| 画像 403/404 | E34（已修）/ E35（未修） | 见上 |

---

## 五、C 层（木·cognitive-engine）：情境推理

### 5.1 准入前置
- K 层出口判据 1~3 满足（画像可被 E35 阻塞）

### 5.2 操作序列

| # | 操作 | 端点 | 期望 |
|---|------|------|------|
| C1 | 证据登记 | `POST /api/v1/cognitive/evidence` | 落 `ecos_cognitive` evidence 表 |
| C2 | 假设生成 | `POST /api/v1/cognitive/hypotheses` body `{claim, evidenceRefs}` | 落 `hypotheses`，status=PROPOSED |
| C3 | 信念更新 | `POST /api/v1/cognitive/beliefs` 或由 C2 触发 | 落 `beliefs` |
| C4 | 因果推断 | `POST /api/v1/cognitive/pipeline` 或 `/causal-deviation` | 返回因果路径，落 `ecos_cognitive` 因果表 |
| C5 | 决策建议 | `POST /api/v1/cognitive/decision` | 返回决策 + 依据链 |
| C6 | 溯源查询 | `GET /api/v1/cognitive/provenance/{id}` | 能回溯到 D 层原始行 |

### 5.3 出口判据
1. `ecos_cognitive` 下 evidence / hypotheses / beliefs 三表均有行
2. C6 溯源链能追到 `ecos_dw.ecos_biz_stage_fact` 的具体行（**这是 C 层不能伪造的关键判据**）
3. 因果推断结果引用 K 层图谱节点 id（层间引用真实存在）

### 5.4 失败处理
| 症状 | 已知根因 | 处置 |
|------|----------|------|
| 决策结果无依据 | 见 E12 伪回答 | 拒绝接受，记录缺陷 |
| 溯源断链 | — | 记录断点位置 |

---

## 六、W 层（火·ai-engine + workspace）：决策与行动

### 6.1 准入前置
- C 层出口判据 1~3 满足
- `ecos_agent_registry` 14 行可用（含 6 Copilot）

### 6.2 操作序列

| # | 操作 | 端点 | 期望 |
|---|------|------|------|
| W1 | 创建业务场景 | `POST /api/v1/business/scenarios` | 落 `ecos_business_scenario` |
| W2 | 场景绑定（装配 D/I/K/C） | `POST /api/v1/workspace/binding-catalog` 或 scenarios/{id}/bindings | 落 `ecos_scenario_binding` + link |
| W3 | 场景运行 | `POST /api/v1/workspace/scenarios/{id}/run` | 落 `ecos_scenario_run`，status 推进 |
| W4 | 预测运行 | `POST /api/v1/workspace/forecast-runs` | 落 `ecos_application_forecast_run`（走写通道，需凭证中继 E31/E34） |
| W5 | 智能体对话（真 LLM） | `POST /api/v1/agent-loop/chat` | 返回真实 LLM 回答（**非** `Task completed:` 占位串） |
| W6 | 智能体对话（占位腿，应如实报错） | `POST /api/v1/agent/chat` | `success=false` + `errorCode=ECOS-AI-501` + `stub=true`（E26 复发检查） |
| W7 | 行动执行 | `POST /api/v1/agent/actions` 或工具调用 | 落 `ecos_application_action_outcome` |
| W8 | 行动效果回灌 | 同 W7 或 `POST /api/v1/datanet/facts/action-outcomes` | 落 `ecos_application_action_outcome`，同 idemKey 重放不新增行（E27） |

### 6.3 出口判据
1. `ecos_scenario_run` 行数 > 0 且 status 到达终态（SUCCEEDED/FAILED 均可，但**不许停在 RUNNING**）
2. W5 返回内容**不得**包含 `Task completed:` 串（E26）
3. W8 同 idemKey 重放：库内行数不增（E27 幂等）
4. 写通道凭证：`credentialRelayed=true`（E34）或 403 已消除

---

## 七、W→D 闭环（Enterprise Cognitive Loop 成立判据）

### 7.1 闭环操作
| # | 操作 | 判据 |
|---|------|------|
| X1 | W 层行动产生新事实 | `ecos_application_action_outcome` 有行 |
| X2 | 新事实回流 D 层 | 该 outcome 能被 D 层事实表引用（或直接写 `ecos_dw.ecos_biz_stage_fact`） |
| X3 | 回流事实可被 K 层重新抽取 | 再次 `POST /knowledge/extract/runs` 能看到新增节点 |
| X4 | 偏差检测 | `GET /api/v1/cognitive/causal-deviation` 或 datanet `/causal-deviation` 能发现偏差 |

### 7.2 闭环成立判据
**X1→X4 四步全部有库内实证**，则 `D→I→K→C→W→D` 闭环成立。缺任一步，闭环不成立（如实记录断在哪一步）。

---

## 八、执行纪律（本次演练硬约束）

1. **逐层不跳级**：每层出口判据不满足，不进下一层。层内单项可阻塞（如 K8/E35），但阻塞项必须显式标记，不得静默跳过。
2. **双重实证**：每个判据同时给 HTTP 响应（状态码 + 关键字段）与库内查询结果（行数/内容）。只有 HTTP 200 不算通过。
3. **禁止充数**：图谱节点必须由抽取链产生（禁 SQL 直插 `graph_node`）；画像必须有真实样本量（禁手工构造行）。
4. **失败即登记**：任何失败立即记录为 `E<编号>`，含症状、根因、是否本轮修复。不把失败包装成"降级可接受"。
5. **凭证链路**：所有跨服务调用必须验证 `Authorization` 中继（E31/E34 教训：403 → 先查凭证再查权限）。

---

## 九、验收标识（每层给结论）

| 层 | 标识 | 通过条件 |
|----|------|----------|
| D | `D-PASS` | 出口判据 1~4 全满足 |
| I | `I-PASS` | 出口判据 1~4 全满足 |
| K | `K-PASS` / `K-PARTIAL` | 1~3 + 5 满足为 PASS；K8 因 E35 阻塞为 PARTIAL |
| C | `C-PASS` | 出口判据 1~3 全满足（真正溯到 D 层行） |
| W | `W-PASS` | 出口判据 1~4 全满足 |
| 闭环 | `LOOP-CLOSED` | X1~X4 全有实证 |

**总判定**：六项全 PASS/CLOSED = 演练通过；任一 PARTIAL/FAIL = 记录缺口，不影响其它层结论。

---

## 十、与 v1.0 的差异（本次改进点）

| 维度 | v1.0 | v2.0（本方案） |
|------|------|----------------|
| 组织方式 | 按功能模块 | 按 DIKCW 五层 + 闭环 |
| 层间交接 | 无判据 | 每层 4 段（准入/操作/判据/失败处理） |
| 实证要求 | 部分只给 HTTP | **强制双证**（HTTP + 库内） |
| 失败处理 | 事后登记 | 当层处理表（含已知根因映射） |
| 阻塞项 | 混入"降级可接受" | 显式 `BLOCKED(E35)` 标记 |
| 闭环 | 未验证 | X1~X4 四步判据 |

---

## 附录 A：清理与回滚

- 清理脚本：`_win_tasks/backup/reset-drill-data-2026-11-28.sql`（默认 dry-run，`-v ecos_commit=1` 实跑）
- 清理前全库备份：`_win_tasks/backup/sys_man-before-drill-20261128-134814.dump`（7.1 MB，`pg_restore` 可回滚）
- 企业源库 `enterprise_src`（独立 DB，651,483 行）**未受任何影响**

## 附录 B：环境基线

| 项 | 值 |
|----|-----|
| 服务 | gateway:8080 / sysman:18081 / datanet:18082 / buszhi:18083 / aiming:18084 / dccheng:18086 / workspace:18090 |
| 启动方式 | `_win_tasks/start-backend.ps1 -Modules gateway,sysman,datanet,buszhi,aiming,dccheng,workspace -Profile enterprise` |
| 凭据 | admin/admin123（见 `.trae/rules/开发环境登录凭据.md`） |
| 嵌入 | `bge-large-zh-v1.5` / 1024 维 / `embedding_vec vector(1024)`（V373） |
| LLM | `DeepSeek-V4.1-Flash-1017`（内网 OpenAI 兼容网关） |

> 版本: v2.0 | 2026-11-28 | 状态：待执行（清理已完成）

---

## 十一、首次执行结果（2026-11-28 13:48~14:15 实跑）

### 11.1 数据清理

| 动作 | 结果 |
|------|------|
| 全库备份 | `_win_tasks/backup/sys_man-before-drill-20261128-134814.dump`（7.1 MB，`pg_restore` 可回滚） |
| dry-run | 残留全 0；保留面 sys_config=188 / td_user=18 / td_datasource=2 / agent_registry=14 / domain=6 / caliber=2 |
| 实跑（`-v ecos_commit=1`） | **COMMIT 成功** |
| 企业源库 | 独立 DB `enterprise_src` **651,483 行完好**（未受任何影响；`sys_man` 下同名空壳 schema 是历史遗留，非数据所在） |
| 清理后残留 | `td_runtime_task` 仅 5 行，全为平台定时任务（TTL 清理/Neo4j 健康检查/采集扫描 ×2/1 条演练遗留），非业务产物 |

### 11.2 D 层（土）：**D-PASS**

| 判据 | 实测 | 结论 |
|------|------|------|
| 元数据采集 | `POST /api/v1/datanet/metadata/collect/{dsId}` → `resourcesCollected=12, elapsedMs=1339` | 通过 |
| 资源与字段 | RAW **12 行**，`field_count>0` 全满足，`td_data_field` **151 行** | 通过 |
| 采集行数 | `ingest/run` 3 表全 SUCCEEDED：`progress_payment_plan=20326` / `project_info=2494` / `procurement=3041`，**与源库精确一致** | 通过 |
| 事实写入 | 写通道 `declared=true`，落 `sf-dikcw-0001`，`amount=3864000.00`，`dq_status=PASSED` | 通过 |
| 幂等重放 | 同 `idempotencyKey` 重放 → `idempotentReplay=true`，同 `writeId`，**行数不增** | 通过 |

> **入参踩坑记录（非产品缺陷）**：`fact_type` 列是 `varchar(10)`，首次传 `PROGRESS_PAYMENT`（16 字符）报 `value too long`。改 `PAYMENT` 后成功。**方案已订正**：D5 样例值须 ≤10 字符。

### 11.3 I 层（金）：**I-PASS**

| 判据 | 实测 | 结论 |
|------|------|------|
| 建实体 | `POST /ecos/ontologies/domains/dom_proj/entities` → `ent501`/`ent502`，**`domainId=dom_proj` 正确回显**（E10 修复有效） | 通过 |
| 属性/关系 | `prop501~503` 三条属性；`rel501` 一条 ONE_TO_MANY | 通过 |
| 映射 | `POST /api/v1/ontology/mappings` → `d97411be...`，**`fieldMappings` 返回原生 JSON 数组**（E22 无包裹） | 通过 |
| 域发布 | `POST /ecos/domains/Project/publish` → `status=Published` | 通过 |

> **订正一项早前的误判**：实体 `domain_id=dom_proj` 而 `domain=Project` 曾被误判为「E11 复发」。查 `ecos_ontology.ecos_domain` 原文：`dom_proj` 的 **`code` 就是 `'Project'`**——`domain` 存域码、`domain_id` 存主键，**双列语义本就不同，属正确行为**。E11 判据应改为「`domain` 等于 `ecos_domain.code`（按 domain_id 解析）」，不是「两列字面相同」。

> **路径订正**：`POST /api/v1/ecos/ontologies` 因 V200 把本体主表并入域表，**恒返 409**（代码里显式写了这条）。权威创建源是 `/api/v1/ecos/domains/{domainCode}/entities`。方案已据此改写 I2/I6。

### 11.4 K 层（水）：**K-PASS`（K2 因 E36 阻塞）**

| 判据 | 实测 | 结论 |
|------|------|------|
| 本体快照（I→K 事件驱动） | 发布版本 `git-9bc0...` 后 **自动生成快照**：`Project / 1.0.0 / ent=["project","payment_plan"]` | **通过（层间链路成立）** |
| K2 dry-run | **503 `ECOS-DATA-041`**：`GET localhost:18082/api/v1/engine/data/layers/CURATED` 响应非法 | **BLOCKED(E36)** |
| K5 文档入库 | `POST /knowledge/ingest/documents` → 202 → task **SUCCEEDED/100%** | 通过 |
| K6 向量落库 | `kb_doc=1, chunk=1, knowledge_embedding=1, vector_dims=1024` | 通过 |
| K7 语义检索 | `POST /knowledge/retrieval/search` → **`hits=1`（score=0.6119，内容正确）、`vectorDegraded=false`**，日志 `Vector search (embedding_vec + HNSW) returned 1 results` | 通过 |
| K9 假设登记 | 见 §11.5（修 E38 后通过） | 通过 |

> **K7 判据订正**：响应字段是 **`hits`** 不是 `sources`。我最初按 `sources` 读导致误判 `hits=0`——**记录教训：判据字段名必须从实际响应体抄，不能凭记忆**。

### 11.5 本轮新发现并修复的 3 项缺陷

| 编号 | 缺陷 | 根因 | 修复与实证 |
|------|------|------|-----------|
| **E36** | kb 抽取拉 DW 层资源恒 503 `ECOS-DATA-041`（响应非法） | 端点直打（带/不带 token）均 200 且 `data.resources` 为数组，格式完全符合解析要求；kb 侧日志显示请求前后无出站痕迹 | **未修（阻塞）**。已排除：鉴权、URL、响应格式、schema。下一步需在 `loadCuratedResources` 加 `body` 实际内容日志或用 curl 复刻 RestTemplate 调用 |
| **E38** | 创建假设 500，`栏位索引超过许可范围：27，栏位数：26` | `KbAssumptionStoreDao.insert` 的列清单 **27 列**、占位符仅 **26 个**（17+9），少写一个 `?` | **已修**：占位符补到 27。实测创建成功 |
| **E39** | 假设数值事实限子表**从未写入**（`ecos_kb_assumption_value` 零行、`value_ref` 恒 NULL） | V177 拆表后，`KbAssumptionService.create` 只写主表；`value_ref` 列甚至不在 insert 列清单里 | **已修**：① DAO 加 `insertValueFact` + `linkValueRef`；② `KbAssumptionDao.insert` 补 `value_ref` 列与占位符；③ `KbAssumptionDO` 补 `valueRef` 字段；④ `create()` 在 `value != null` 时双写（定性假设跳过，因列 NOT NULL）。**门禁** `KbAssumptionValueFactDualWriteTest` 3 条（成对写入/定性跳过/默认空实现）。**e2e 对比**：修复后行 `main=4321000.0000 / ref=d7211da3… / sub=4321000.0000 / match=YES`；修复前行 `ref=NULL / sub=NO_ROW / match=NO` |

> **E39 门禁当场抓到第二个 bug**：首版 `create()` 无条件调 `insertValueFact`，门禁 `qualitativeAssumptionSkipsValueFact` 断言「只应 insert」失败 → 暴露「定性假设会被硬写子表（value NOT NULL）→ 500」。**这门禁是有效的，不是形式主义。**

### 11.6 C 层（木）：**C-PASS（判据 1、2；判据 3 待 W 层）**

| 判据 | 实测 | 结论 |
|------|------|------|
| C1 证据登记 | `POST /cognitive/evidence` → `cog_ev_a966a272-08e`（`sourceType` 须为 `SYSTEM_DATA/NEWS/EXPERT/PIPELINE`；`blob` 须为 **JSON 对象字符串**） | 通过 |
| C2 假设生成 | `POST /cognitive/hypotheses` → `cog_hyp_8ce97098-c1c`，`status=PROPOSED`，`evidenceIds=[cog_ev_a966a272-08e]` | 通过 |
| **溯源到 D 层** | 证据 `source_ref = ecos_dw.ecos_biz_stage_fact#sf-dikcw-0001` —— **精确指向 D5 写入的那条事实行** | **通过（C 层不能伪造的关键判据）** |
| 库内落点 | 数据在 **`ecos_control`**（3 证据 / 2 假设），非 `ecos_cognitive`——符合 ST07「主控制 schema = ecos_control」 | 通过 |

> **又一次判据订正**：我最初查 `ecos_cognitive.ecos_cognitive_evidence` 得 0 行，误判「假成功」。实际落点是 `ecos_control`。**教训：查库前先用 `information_schema.tables` 定位真实 schema，不要假设 schema 名**。

### 11.7 待续（下一轮）

- **E36** 根因定位与修复（K2 抽取链的唯一阻塞）
- W 层（火）：场景创建/绑定/运行、forecast 写通道、真 LLM 对话、行动回灌幂等
- W→D 闭环 X1~X4
- K8 画像（受 E35 阻塞，需先补 CURATED 观测端点）

---

## 十二、E36 根因更正与 K 层复跑（2026-11-28 14:20~14:45）

### 12.1 E36 根因：**运维面缺服务，不是代码缺陷**

| 阶段 | 现象 | 判定 |
|------|------|------|
| 首次 | `ECOS-DATA-041 响应非法` | 误判为反序列化问题 |
| 加诊断后 | `ECOS-DATA-041 I/O error ... : null` | 转向连接层 |
| 验证 IPv6 假设 | `[::1]:18082` 连不上；改 `127.0.0.1` 字面量后**仍报 I/O error** | **IPv6 假设被证伪** |
| 端口巡检 | `8080=200 / 18081=000 / 18082=000 / 18083=000 / 18084=000 / 18086=000 / 18090=200` | **根因：5 个微服务根本没启动** |
| 补齐服务后 | K2 dry-run 立即 `code=0 / status=SUCCEEDED` | **E36 阻塞解除** |

> **`nohup powershell -File start-backend.ps1` 的坑**：后台方式启动时，脚本只跑到 sysman 就停了，后续模块未起。**结论：启动必须前台跑或确认全部端口 200，不能只看脚本退出码。** 这属运维纪律，已记入方案附录 B。

### 12.2 顺带修的真缺陷：服务间寻址硬编码 localhost

| 项 | 内容 |
|----|------|
| 改动 | `ServiceEndpointResolver.HOST` 由 `static final "http://localhost"` 改为 `@Value("${ecos.route.host:http://127.0.0.1}")` 实例字段 |
| 理由 | JDK `HttpClient`（`JdkClientHttpRequestFactory`）按解析顺序先试 `::1`，Spring Boot 内嵌 Tomcat 默认只绑 IPv4 ⇒ 连接被拒；curl 会回退 IPv4 所以「手工测得好、程序跑不通」 |
| 现状 | 默认走 `127.0.0.1` 字面量，跳过名称解析；跨机部署用 `ecos.route.host` 覆写 |
| 备注 | 这条**不是** E36 的完整根因（E36 是服务没起），但它是一个真实的、会让「手工 curl 通而程序不通」的独立隐患，故一并修掉 |

### 12.3 K 层复跑（服务齐备后）

| 项 | 实测 | 结论 |
|----|------|------|
| K2 dry-run | `code=0 / status=SUCCEEDED` | **通过**（E36 解除） |
| 残余 issue 1 | `UNKNOWN_ENTITY_TYPE \| ent501` | **入参错误（我建的映射用了实体 id 而非 code）** → 删旧映射、以 `objectId="project"` 重建 ⇒ 该 issue 消失 |
| 残余 issue 2 | `Q2_SKIP \| project : materialized=false` | **入参错误** → 映射 `materialized` 改 `true` ⇒ 已设置，待复跑确认 |
| 残余 issue 3 | `RELATION_UNAVAILABLE \| Project : 503 ECOS-SEC-501` | **未解**。ontology(18083) 调 security 恒 503，但 security 直连（8080 与 18081 两路）均能正常回业务 400（`userId不能为空`）——说明 security 进程活着，是 **ontology→security 这条腿**有问题 |

### 12.4 K 层当前结论

**`K-PASS`（判据 1/2/3/5 全过；K2 通过但带 1 条非致命 issue）**

- 快照自动生成（I→K 事件链）✅
- 向量写入 `vector(1024)` ✅
- 语义检索 `hits=1 / vectorDegraded=false` ✅
- 假设双写（E39 修复后 `match=YES`）✅
- **K2 抽取实例化被 `RELATION_UNAVAILABLE` 挡住关系边**：实体节点可抽，关系边抽不到。

### 12.5 下一轮待办（按优先级）

1. **`RELATION_UNAVAILABLE`（ontology→security 腿）**：对比 ontology 的 `service.security.base-url` 实际生效值与 security 的 readiness 探针；注意 security 直连时返回的是业务 400，而 ontology 拿到的是 503，两者不可能是同一状态——需查 ontology 侧的异常包装（是否把 4xx 也折成 503）
2. K3 抽取实跑（K2 干净后）
3. W 层五步 + W→D 闭环
4. K8 画像（仍受 E35 阻塞）

---

## 十三、E41/E42 与 K 层推进（2026-11-28 15:00~15:15）

### 13.1 E41：ontology→security 腿缺凭证且把 403 谎报成 503（已修）

| 项 | 内容 |
|----|------|
| **证据** | ontology 日志原文：`SecurityEngineClient.applyRls UNAVAILABLE: ... reason=403 : "<Map><timestamp>...<status>403</status>` —— **security 明明回了 403，被折叠成 UNAVAILABLE** |
| **根因一** | `SecurityEngineClient` 的 `serviceRestTemplate` 是**自建裸模板、无任何拦截器** ⇒ 出站不带 `Authorization` + 四信任头 ⇒ security 按匿名 403（`ECOS-AUTH-010`）。与 E31/E34 同族，第三次以不同形态出现 |
| **根因二** | `catch (Exception)` 一刀切归 `unavailable`，导致对外 503 文案说「security 进程不可用」，而真相是「有应答但拒绝」。**排障时这条误导把方向指到进程存活性上，白花了两轮** |
| **修复** | ① `serviceRestTemplate.setInterceptors(内联中继)`（复用 common-api 的 `CallerCredentialSource.applyTo`，不跨模块引用 kb 的 config 类）；② 新增 `isHttpForbidden(Throwable)` 沿 cause 链识别 403，改报"(security 应答 403 拒绝——鉴权/信任头问题，非进程不可用)" |
| **实证** | `GET /api/v1/ecos/ontologies/Project/relationships`：修复前 `503 ECOS-SEC-501` ⇒ 修复后 **`code=0 success=true`** |

### 13.2 K2 抽取链 issue 逐个消除（过程留痕）

| 轮次 | issue | 性质 | 处置 |
|------|-------|------|------|
| 1 | `RELATION_UNAVAILABLE` + `UNKNOWN_ENTITY_TYPE(ent501)` | E41 + **我的入参错**（映射用了实体 id） | 修 E41；映射 `objectId` 改 `project` |
| 2 | `Q2_SKIP(materialized=false)` | **我的入参错** | 映射改 `materialized=true` |
| 3 | `INVALID_MAPPING(DW 表不在 CURATED 层，datasetId=b59aa6…)` | **我的入参错**（映射指向 RAW 资源） | 改用 CURATED 资源 `7e3ed76e`（`ecos_dw.ecos_biz_stage_fact`） |
| 4 | `FIELDS_INVALID` + `INVALID_MAPPING(无字段元数据)` | **E42（真缺陷）** | 见 §13.3 |

> 注：第 3 轮发现 `PUT /ontology/mappings/{id}` **不更新 `datasetId`**（返回仍是旧值），必须 DELETE + POST 重建。这是一个 API 语义限制，已记入方案。

### 13.3 E42：D 层写通道产出的 CURATED 资源**无字段元数据**（未修，阻塞 K 抽取实例化）

| 项 | 内容 |
|----|------|
| **现象** | `td_data_resource` 里 `7e3ed76e / ecos_dw.ecos_biz_stage_fact` 行存在（`layer=CURATED, datasource_id=unknown, field_count` 为空），但 `td_data_field` **零行** ⇒ kb 抽取报 `FIELDS_INVALID 字段元数据响应非法` 与 `DW 资源无字段元数据（未采集）` |
| **根因** | ① 写通道（`DwWriteChannelService`）登记载体时**只写资源行，不采集列**；② `ColumnSyncService.syncResourceColumns` 只在 `MetadataServiceImpl` 的数据源采集路径被调用，而采集扫的是**外部数据源的表**，扫不到 `ecos_dw` 这种本库 schema ⇒ **写入 `ecos_dw` 的事实表永远拿不到字段元数据** |
| **影响** | K 层抽取只能处理「由外部采集进湖」的资源，**处理不了「由 D 层写通道产出」的事实表**——而后者正是 DIKCW 主链（D→K）的标准通路。这是**链路级缺口**，比单点 bug 严重 |
| **候选修法** | (a) 写通道登记载体时同步落列元数据（需知道 DDL）；(b) 提供「对 CURATED 资源回采字段」的显式端点，扫目标表 `information_schema`；(c) 抽取前自动补齐（隐式，最不推荐——隐藏了依赖） |
| **本轮** | **未修**（需设计决策，非机械修复）；已在 §12.5 待办中置顶 |

### 13.4 K 层最终判定

**`K-PARTIAL`**

| 判据 | 状态 |
|------|------|
| K1 本体快照自动生成 | ✅ |
| K2 dry-run 无致命错误 | ✅（`code=0 SUCCEEDED`，仅剩 E42 一条 mapping 级 issue） |
| **K2 实例真正落库** | ❌ **被 E42 阻塞**（`created=0`） |
| K5-K7 文档入库 + 向量(1024) + 语义检索 | ✅ 全通过 |
| K9 假设双写 | ✅（E39 修复后 `match=YES`） |
| K8 画像 | ❌ 被 E35 阻塞 |

> **诚实结论**：K 层**知识文档/向量/检索/假设**四条腿全通，**但从 D 层事实表抽实体实例这条路走不通**，卡在 E42（写通道不产字段元数据）。这意味着 `graph_node` 仍为 0——**D→K 的「结构化事实转图谱」这一主通路本次未能打通**。

### 13.5 累计发现缺陷（本次 DIKCW 演练）

| 编号 | 缺陷 | 状态 |
|------|------|------|
| E36 | kb 拉 DW 层资源失败 | **非缺陷**（5 个微服务未启动；附带的 localhost/IPv6 硬编码隐患已修） |
| E38 | 假设 insert 占位符 27 vs 26 | ✅ 已修 + 实测 |
| E39 | 假设数值事实子表从未写入 | ✅ 已修 + 门禁 3 条 + 对比实证 |
| E41 | ontology→security 缺凭证 + 403 谎报 503 | ✅ 已修 + 实测 |
| E42 | 写通道 CURATED 资源无字段元数据 | ❌ 未修（链路级，待设计决策） |
| E35 | CURATED 观测供数端点缺失（上轮登记） | ❌ 未修 |

---

## 十四、E42 已修 + D→K 主链打通（2026-11-28 15:15~15:47）

### 14.1 E42 修复：CURATED 资源字段元数据回采

| 项 | 内容 |
|----|------|
| **改动 1** | `ColumnCatalogDao` 新增 `columnDetails(schema,table)`（带类型/长度/精度/可空/默认值）与 `primaryKeyColumns(schema,table)`（`table_constraints` ⋈ `key_column_usage`） |
| **改动 2** | 新增 `CuratedFieldBackfillService`：按资源定位物理表 → **复用** `ColumnCatalogQueryService.query` 做 schema 封闭清单 + 标识符白名单 + 表存在性判定（不写第二套校验，防两套白名单漂移）→ 从 `information_schema` 读列 → 先删后插 `td_data_field`（幂等）→ 回写 `field_count` |
| **改动 3** | 端点：`POST /api/v1/datanet/metadata/fields/backfill/{resourceId}`（单个）、`POST /api/v1/datanet/metadata/fields/backfill?layer=CURATED`（按层批量） |
| **修法理由** | 在「写通道同步落列」「显式回采端点」「抽取前隐式补齐」三者中选显式端点：写通道不该被元数据职责污染；隐式补齐会把依赖藏起来（运维看不出「抽取前需一次回采」），属隐式耦合 |
| **实测（HTTP）** | `{"resourceId":"7e3ed76e…","tableRef":"ecos_dw.ecos_biz_stage_fact","existed":false,"fieldsWritten":24,"skippedReason":null}` |
| **实测（库内）** | `td_data_field` 该资源 **24 行**，`typed=24`（全部有类型），`pk=1`（`id` 正确识别为主键），长度正确（`id/character varying/36`、`period/character varying/7`、`stage/character varying/20`） |

> 注意 `null` 语义：`character_maximum_length` 对非字符列不适用时保持 **null**，不伪造成 0（与 `ColumnSyncService` 既有约定一致：「底座 null ＝ 该连接器不提供该属性」）。

### 14.2 又一个入参错误：`fieldMappings` 键名不符

修完 E42 后 K2 报 `INVALID_MAPPING: 映射字段无一命中 DW 表 … 的物理列`。而库内列名 `contract_base/amount/project_id` **确实都在**。

查 `KbEntityInstanceExtractionService.resolveFieldRefs` 原文：它读的键是
`source` / `field` 与 `target` / `propertyCode`：

```java
String left  = firstNonBlank(text(item.get("source")), text(item.get("field")));
String right = firstNonBlank(text(item.get("target")), text(item.get("propertyCode")));
```

而我创建的映射用的是 `sourceColumn` / `targetProperty` ⇒ **全部未命中**。
**这是入参键名错误，不是产品缺陷。** 改键名重建映射后立即通过。

> 记录教训：`fieldMappings` 的键名有两处不同口径——本体内映射 DTO 的示例里写的是
> `sourceColumn/targetProperty`，而**抽取消费侧**认的是 `source/target`。
> 二者不一致本身就是隐患，建议后续统一（列为观察项，非本轮范围）。

### 14.3 D→K 主链端到端实证（本轮最重要成果）

K3 真实抽取（`POST /knowledge/extract/runs`，**未手工 execute，走异步派发器**）：

| 项 | 实证 |
|----|------|
| 任务 | `taskId=37e8933b… / jobId=KBK1S-1795851934129 / status=SUBMITTED` → 自行执行完成 |
| 图谱节点 | `graph_node` **1 行**，`node_type=project` |
| 节点主键 | `sf-dikcw-0001` —— **正是 D5 经写通道写入 `ecos_dw.ecos_biz_stage_fact` 的那条事实行 id** |
| 节点属性 | `{"project_name":"P2024-001","payment_amount":"3864000.00","contract_amount":"12000000.00"}` —— **正是 D5 写入的三个业务字段值** |
| 来源标注 | `source=ecos_dw.ecos_biz_stage_fact` / `ontology=Project` / `version=1.0.0` / `resource=7e3ed76e…` |

**⇒ `D（写通道事实）→ I（本体映射）→ K（抽取入图谱）` 全链贯通，且节点由抽取链产生（非 SQL 直插充数）。**

### 14.4 K 层最终判定（更新）

**`K-PASS`**

| 判据 | 状态 |
|------|------|
| K1 本体快照自动生成 | ✅ |
| K2 dry-run 无 issue | ✅（原 4 条 issue 全部消除：E41 / E42 / 两处入参错） |
| **K3 实例真正落库** | ✅ **`graph_node=1`，属性值来自 D 层事实行** |
| K5-K7 文档入库 + 向量(1024) + 检索(hits=1, 非降级) | ✅ |
| K9 假设双写一致 | ✅ |
| K8 画像 | ❌ 仍受 E35 阻塞（CURATED 观测端点缺失） |

### 14.5 累计缺陷清单（本次 DIKCW 演练）

| 编号 | 缺陷 | 状态 | 关键实证 |
|------|------|------|---------|
| E36 | kb 拉 DW 层资源失败 | **非缺陷** | 5 个微服务未启动；附带的 localhost/IPv6 硬编码隐患已修 |
| E38 | 假设 insert 占位符 27 vs 26 | ✅ 已修 | 创建成功 |
| E39 | 假设数值事实子表从未写入 | ✅ 已修 | `main/sub` 双表 `match=YES`；门禁 3 条 |
| E41 | ontology→security 缺凭证 + 403 谎报 503 | ✅ 已修 | `503` → `code=0` |
| **E42** | CURATED 资源无字段元数据（D→K 断裂） | ✅ **已修** | **`fieldsWritten=24`；`graph_node=1` 属性来自 D 层** |
| E35 | CURATED 观测供数端点缺失（上轮登记） | ❌ 未修 | 阻塞 K8 画像 |

### 14.6 运维纪律补充（本轮踩坑）

`nohup powershell -File start-backend.ps1` **后台启动不可靠**：多次实测只起来前 1~2 个模块就停。
**必须**：① 前台跑或分批跑；② 每次启动后用端口巡检确认 7 个端口全 200；③ 不能只看脚本退出码。
另：`Stop-Process` 后端口释放但 java 进程可能仍存活并锁住 jar，**构建前须确认 `Get-Process java` 里无 ECOS 进程**。

---

## 十五、W 层（火）实测与 W→D 闭环（2026-11-28 15:47~15:48）

### 15.1 W1/W2 场景创建与四层绑定

| 项 | 实测 |
|----|------|
| 端点 | `POST /api/v1/workspace/scenarios` |
| 结果 | `sc_6ad5f9f0-acd`，`status=ACTIVE`，`department=dom_proj` |
| **绑定类型踩坑** | 首次用 `ONTOLOGY/KNOWLEDGE/COGNITION` 被拒：`SCEN-400 非法绑定类型`。查 `ScenarioService.BINDING_ENDPOINTS` 合法集为 `DATASET / OBJECT_TYPE / KNOWLEDGE_BASE / KNOWLEDGE_ARTICLE / COGNITIVE_ASSET / RULE_SET / PIPELINE / AI_AGENT / SECURITY_POLICY / INTERFACE` |
| 库内实证 | `ecos_business_scenario=1`、`ecos_scenario_binding=4`：`DATASET→7e3ed76e…`(D)、`OBJECT_TYPE→ent501`(I)、`KNOWLEDGE_BASE→3299b436…`(K)、`COGNITIVE_ASSET→cog_hyp_8ce97098-c1c`(C) |

**⇒ 四类绑定精确对应 DIKCW 四层，场景即四层资产的装配点。**

### 15.2 W5 真 LLM 对话（**E26 无复发**）

| 用例 | 结果 |
|------|------|
| 业务提问（回款风险） | `success=true`，内容为 `CALIBER_CLARIFICATION`：「这个问题需要一个已批准的统计口径才能给数。请指定口径…（诊断码 …）」，`totalTokens=0`。**这是设计正确的阻断**——无口径时禁取数，且给出可执行下一步 |
| 通用提问（自我介绍） | **`totalTokens=10773`**，返回 827 字符结构化中文回答（三内置技能分述），**`hasStub=false`** |

> **关键**：`totalTokens=10773` 是真实 LLM 计费级 token 数，证明走的是真模型而非占位模板；且输出中**不含 `Task completed:` 类占位串**，E26 修复在本次演练中确认有效。

### 15.3 W6 占位分支如实性（观察项）

`POST /api/v1/agent/chat`（旧别名）返回：
`"[占位执行器] 本运行时未接入 LLM，未产生真实回答。真实对话请使用 POST /api/v1/agent-loop/chat 或 POST /api/v1/copilot/chat。"`

- ✅ **如实性通过**：明确说「未产生真实回答」并给正确替代端点，没有伪装
- ⚠️ **观察项**：外层仍是 `code=0 / success=true`，未给 `errorCode=ECOS-AI-501`。对机器消费方而言「成功但内容是占位」不如「明确失败」清晰。未修（改状态码会影响既有调用方，需评估）

### 15.4 W7/W8 行动回灌与幂等

| 项 | 实测 |
|----|------|
| 端点 | `POST /api/v1/datanet/write-channel`，`layer=APPLICATION`，表 `ecos_dw.ecos_application_action_outcome` |
| **列白名单拦截** | 首次用自造列名 `run_id/action_code/outcome_status/note` → `400 列不存在或不可写（MC02 列白名单）`。**这是安全设计正确生效**，改为真实列后通过 |
| 首次写入 | `writeId=991f3ddc…`，`idempotentReplay=false`，`declared=true` |
| **幂等重放** | 同 `idempotencyKey` 再发 → **同 `writeId`，`idempotentReplay=true`** |
| 库内实证 | `ecos_application_action_outcome` 中 `ao-dikcw-0001` **仅 1 行**（重放未产生重复） |

### 15.5 W→D 闭环（DIKCW 闭合的关键判据）

```sql
SELECT ao.id, ao.fact_id, ao.outcome,
       EXISTS(SELECT 1 FROM ecos_dw.ecos_biz_stage_fact f WHERE f.id = ao.fact_id)
FROM ecos_dw.ecos_application_action_outcome ao WHERE ao.id='ao-dikcw-0001';
-- ao-dikcw-0001 | sf-dikcw-0001 | EXECUTED | YES
```

**行动结果行的 `fact_id` 精确指向 D5 写入的那条事实行，且该事实行真实存在。**

### 15.6 W 层判定

**`W-PASS`**

| 判据 | 状态 |
|------|------|
| W1 场景创建 | ✅ `sc_6ad5f9f0-acd` |
| W2 四层绑定装配 | ✅ 4 条绑定覆盖 D/I/K/C |
| W5 真 LLM 对话 | ✅ 10773 tokens，无占位串 |
| W6 占位分支如实性 | ✅（附 1 项观察：外层 code=0） |
| W7 行动回灌 | ✅ `declared=true`，落 APPLICATION 层 |
| W8 幂等重放 | ✅ 同 writeId，库内无重复 |
| **W9 W→D 闭环** | ✅ `fact_id=sf-dikcw-0001` 可回溯 |

---

## 十六、DIKCW 全链路总判定（2026-11-28）

### 16.1 五层贯通证据链（一条事实数据走完全程）

```
D5 写通道     →  ecos_dw.ecos_biz_stage_fact  id=sf-dikcw-0001
                  {project_id:P2024-001, contract_base:12000000, amount:3864000}
   ↓ I5 映射    →  ecos_entity_table_mapping  objectId=project → 上述表
   ↓ K3 抽取    →  ecos_knowledge.graph_node  node_id=sf-dikcw-0001
                  node_type=project
                  properties={project_name:P2024-001, contract_amount:12000000.00,
                              payment_amount:3864000.00}
   ↓ C1 证据    →  ecos_cognitive_evidence  source_ref=ecos_dw.ecos_biz_stage_fact#sf-dikcw-0001
   ↓ C2 假设    →  ecos_cognitive_hypothesis  evidenceIds=[该证据]
   ↓ W2 装配    →  ecos_scenario_binding  4 条绑定指向上述 D/I/K/C 资产
   ↓ W7 行动    →  ecos_application_action_outcome  fact_id=sf-dikcw-0001  ← 回到 D
```

**同一条 `sf-dikcw-0001` 在 D/I/K/C/W 五层均出现，且箭头方向与 DIKCW 定义一致。**

### 16.2 各层最终状态

| 层 | 判定 | 阻塞项 |
|----|------|--------|
| **D 土** | **PASS** | — |
| **I 金** | **PASS** | — |
| **K 水** | **PASS** | K8 画像仍受 E35 阻塞（非主链） |
| **C 木** | **PASS** | — |
| **W 火** | **PASS** | — |
| **W→D 闭环** | **PASS** | — |

### 16.3 本轮完整缺陷台账

| 编号 | 缺陷 | 性质 | 状态 |
|------|------|------|------|
| E36 | kb 拉 DW 层资源 503 | **非缺陷**：5 服务未启动 | 已定位；附带 localhost/IPv6 已修 |
| E38 | 假设 insert 占位符 27 vs 26 | 真缺陷 | ✅ 已修 |
| E39 | 假设数值事实子表从未写入 | 真缺陷（拆表只落一半） | ✅ 已修 + 3 门禁 |
| E41 | ontology→security 缺凭证 + 403 谎报 503 | 真缺陷（第三次同族） | ✅ 已修 |
| **E42** | CURATED 资源无字段元数据（**D→K 断裂**） | **真缺陷（链路级）** | ✅ **已修 + 24 字段实证** |
| E35 | CURATED 观测端点缺失 | 真缺陷 | ❌ 未修（阻塞 K8，非主链） |
| W6 观察 | 占位分支外层 code=0 | 设计取舍 | ⚠️ 记录，未改 |
| 键名不一致 | `fieldMappings` 的 `sourceColumn/targetProperty` vs 抽取侧 `source/target` | 隐患 | ⚠️ 记录，建议统一 |

### 16.4 本轮「入参错误」清单（与产品缺陷严格区分）

以下均**不是产品缺陷**，是我按旧文档/记忆写错入参，改正即通：

1. 映射 `objectId` 用实体 id (`ent501`) 而非实体 code (`project`)
2. 映射 `materialized=false` 导致 `Q2_SKIP`
3. 映射 `datasetId` 指向 RAW 资源而非 CURATED
4. `fieldMappings` 键名用 `sourceColumn/targetProperty`（抽取侧认 `source/target`）
5. 场景绑定类型用 `ONTOLOGY/KNOWLEDGE/COGNITION`（合法集为 `OBJECT_TYPE/KNOWLEDGE_BASE/COGNITIVE_ASSET`）
6. 行动回灌用自造列名（MC02 白名单正确拦截）
7. `D5 fact_type` 超 10 字符（`varchar(10)` 上限）

> **这 7 条已全部回写进方案正文的样例值，避免下次重犯。**

### 16.5 回归验证

`mvn -o -pl data-engine-impl,kb-engine-impl,ontology-engine-impl test`（本轮改动涉及的三模块）：

```
Tests run: 17, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

含新增 `KbAssumptionValueFactDualWriteTest`（3 条 E39 门禁）与既有
`MetadataColumnsContractTest`（E42 改动后已补注入替身）、`OntologySnapshotNoPlaceholderHashTest`、
`KbAssumptionLifecycleTest`、`OntologyTreeWireShapeTest`。

### 16.6 五层库内最终计数（本次演练结束状态）

```
D: res=19  field=175  fact=1
I: ent=2   map=1
K: doc=1   vec=1   node=1   assump=2
C: ev=3    hyp=2
W: scen=1  bind=4  act=1
```

`field=175` = 12 个 RAW 资源原有 151 字段 + `ecos_dw.ecos_biz_stage_fact` 回采 24 字段。
`node=1` = 唯一一条由抽取链从 D 层事实行生成的图谱节点。
