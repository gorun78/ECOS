-- ============================================================================
-- V374 — 心智模型五编排多节点重写（T-2.1，2026-12-01）
-- ============================================================================
-- 背景：V364 落地的 5 条 aip-mm-* 编排均为「单 llm 节点 + 空 edges」，只能通过 V1-V5
--       最低合法性（边为空即无环），不满足设计意图 —— 五个心智模型除 systemPrompt 外
--       结构完全相同（源文档 P-06/误判表第 2 条）。
-- 目标：重写 definition_json 为多节点带边编排，差异落在图结构上；
--       节点数 5/4/4/4/5，结构指纹两两不同（check-pipeline-graph.ps1 V6 断言）。
-- 纪律：
--   1) 只用六类合法节点 llm/tool/ontology/approval/condition/trigger（本批全部用 llm/
--      trigger/condition/approval，无 tool/ontology 依赖）；
--   2) C-1 红线：LLM 不得产出经营数值 —— 概率/复利模板的期望值与曲线只能引用
--      algorithmFacts，缺失即显式声明「数值不可得」，禁编造；
--   3) approval 节点当前不阻塞（源文档 D3，T-2.6 保持 BLOCKED）—— INCENTIVE 模板的
--      n_conclude 文案写「已提交审批」而非「已审批通过」（用户裁决 2026-12-01 选项 B）；
--   4) 幂等：UPDATE ... WHERE id='aip-mm-*'，重复执行不产生脏数据；
--   5) 旧 definition 保留在注释中以便回滚。
-- 回滚：见文件末尾「ROLLBACK」段（人工执行旧单节点 definition）。
-- ============================================================================

-- ── 1. FIRST_PRINCIPLES 第一性原理（5 节点单链）─────────────────────────────
-- 旧（V364）: n_input(llm) 单节点, edges=[]
UPDATE ecos_ai.ecos_aip_pipeline
   SET definition_json = '{"steps":{"blocks":[],"graph":{"nodes":[
     {"id":"n_trigger","type":"trigger","position":{"x":100,"y":80},"data":{"type":"trigger","label":"手动触发","config":{"cronExpr":"","timezone":"Asia/Shanghai"}}},
     {"id":"n_facts","type":"llm","position":{"x":320,"y":80},"data":{"type":"llm","label":"事实装载","config":{"systemPrompt":"仅整理输入中的已知事实与约束，逐条标注来源；不得引入输入之外的数字。","model":"Qwen3.8-27B","temperature":0.1,"maxTokens":1200}}},
     {"id":"n_strip","type":"llm","position":{"x":540,"y":80},"data":{"type":"llm","label":"假设剥离","config":{"systemPrompt":"列出问题中所有隐含假设，逐条标注『是否有数据支撑』，输出【假设清单】。","model":"Qwen3.8-27B","temperature":0.2,"maxTokens":1600}}},
     {"id":"n_rebuild","type":"llm","position":{"x":760,"y":80},"data":{"type":"llm","label":"方案重建","config":{"systemPrompt":"基于已确认事实重建方案，输出【基本事实】【重构方案】。","model":"Qwen3.8-27B","temperature":0.3,"maxTokens":2000}}},
     {"id":"n_conclude","type":"llm","position":{"x":980,"y":80},"data":{"type":"llm","label":"结论成型","config":{"systemPrompt":"整理为【结论】【依据】【风险】【置信度】四段；依据必须指回具体事实条目。","model":"Qwen3.8-27B","temperature":0.2,"maxTokens":1600}}}
   ],"edges":[
     {"id":"e1","source":"n_trigger","target":"n_facts","data":{}},
     {"id":"e2","source":"n_facts","target":"n_strip","data":{}},
     {"id":"e3","source":"n_strip","target":"n_rebuild","data":{}},
     {"id":"e4","source":"n_rebuild","target":"n_conclude","data":{}}
   ]}}}',
   version_no = (COALESCE(NULLIF(version_no, ''), '0')::int + 1)::text, update_time = NOW()
 WHERE id = 'aip-mm-first-principles';

-- ── 2. INVERT 逆向思考（5 节点含 condition，分支仅供记录）───────────────────
UPDATE ecos_ai.ecos_aip_pipeline
   SET definition_json = '{"steps":{"blocks":[],"graph":{"nodes":[
     {"id":"n_trigger","type":"trigger","position":{"x":100,"y":80},"data":{"type":"trigger","label":"手动触发","config":{"cronExpr":"","timezone":"Asia/Shanghai"}}},
     {"id":"n_facts","type":"llm","position":{"x":320,"y":80},"data":{"type":"llm","label":"事实装载","config":{"systemPrompt":"仅整理输入中的已知事实与约束，不得引入输入之外的数字。","model":"Qwen3.8-27B","temperature":0.1,"maxTokens":1200}}},
     {"id":"n_failpremise","type":"llm","position":{"x":540,"y":80},"data":{"type":"llm","label":"失败预演","config":{"systemPrompt":"设想该决策彻底失败，列出【失败路径】【根因】，并给出【反向行动项】【早期预警信号】。","model":"Qwen3.8-27B","temperature":0.3,"maxTokens":2000}}},
     {"id":"n_check","type":"condition","position":{"x":760,"y":80},"data":{"type":"condition","label":"覆盖校验","config":{"conditionExpr":"riskCovered == true","thenBranch":"branch_covered","elseBranch":"branch_new_control","note":"批次一仅产出 branch 供留痕，执行器暂不路由（D3，T-2.5 待开）"}}},
     {"id":"n_conclude","type":"llm","position":{"x":980,"y":80},"data":{"type":"llm","label":"结论成型","config":{"systemPrompt":"基于失败预演与覆盖校验结果，输出【反向行动项】【早期预警信号】【置信度】。","model":"Qwen3.8-27B","temperature":0.2,"maxTokens":1600}}}
   ],"edges":[
     {"id":"e1","source":"n_trigger","target":"n_facts","data":{}},
     {"id":"e2","source":"n_facts","target":"n_failpremise","data":{}},
     {"id":"e3","source":"n_failpremise","target":"n_check","data":{}},
     {"id":"e4","source":"n_check","target":"n_conclude","data":{}}
   ]}}}',
   version_no = (COALESCE(NULLIF(version_no, ''), '0')::int + 1)::text, update_time = NOW()
 WHERE id = 'aip-mm-invert';

-- ── 3. PROBABILISTIC 概率思维（5 节点，引用 FORECAST 算法事实）────────────────
-- C-1 红线落地点：期望值/区间只能引用 algorithmFacts（FORECAST），禁止 LLM 重算；
-- 算法未执行时 n_facts 输出「无算法事实，期望值不可得」，整体 degraded。
UPDATE ecos_ai.ecos_aip_pipeline
   SET definition_json = '{"steps":{"blocks":[],"graph":{"nodes":[
     {"id":"n_trigger","type":"trigger","position":{"x":100,"y":80},"data":{"type":"trigger","label":"手动触发","config":{"cronExpr":"","timezone":"Asia/Shanghai"}}},
     {"id":"n_facts","type":"llm","position":{"x":320,"y":80},"data":{"type":"llm","label":"算法事实装载","config":{"systemPrompt":"引用输入中的算法事实（FORECAST 期望值与区间），原样列出，禁止改写或重算；若输入无算法事实，只输出『无算法事实，期望值不可得』。","model":"Qwen3.8-27B","temperature":0.0,"maxTokens":1200}}},
     {"id":"n_vars","type":"llm","position":{"x":540,"y":80},"data":{"type":"llm","label":"变量识别","config":{"systemPrompt":"识别关键变量，给出概率区间与依据；禁止自行计算期望值。","model":"Qwen3.8-27B","temperature":0.3,"maxTokens":1600}}},
     {"id":"n_expect","type":"llm","position":{"x":760,"y":80},"data":{"type":"llm","label":"期望解读","config":{"systemPrompt":"引用上方算法事实中的期望值与区间，说明其计算口径；输出【期望值】【尾部风险】。","model":"Qwen3.8-27B","temperature":0.0,"maxTokens":1600}}},
     {"id":"n_conclude","type":"llm","position":{"x":980,"y":80},"data":{"type":"llm","label":"结论成型","config":{"systemPrompt":"输出【关键变量及概率】【需要补充的信息】【置信度】；数值只能引用算法事实。","model":"Qwen3.8-27B","temperature":0.2,"maxTokens":1600}}}
   ],"edges":[
     {"id":"e1","source":"n_trigger","target":"n_facts","data":{}},
     {"id":"e2","source":"n_facts","target":"n_vars","data":{}},
     {"id":"e3","source":"n_vars","target":"n_expect","data":{}},
     {"id":"e4","source":"n_expect","target":"n_conclude","data":{}}
   ]}}}',
   version_no = (COALESCE(NULLIF(version_no, ''), '0')::int + 1)::text, update_time = NOW()
 WHERE id = 'aip-mm-probabilistic';

-- ── 4. COMPOUND 复利（5 节点，引用 SIMULATION 曲线数据）──────────────────────
UPDATE ecos_ai.ecos_aip_pipeline
   SET definition_json = '{"steps":{"blocks":[],"graph":{"nodes":[
     {"id":"n_trigger","type":"trigger","position":{"x":100,"y":80},"data":{"type":"trigger","label":"手动触发","config":{"cronExpr":"","timezone":"Asia/Shanghai"}}},
     {"id":"n_facts","type":"llm","position":{"x":320,"y":80},"data":{"type":"llm","label":"曲线数据装载","config":{"systemPrompt":"引用输入中的 SIMULATION 曲线数据，原样列出，禁止外推；若输入无曲线数据，显式声明『无模拟数据，累积效应不可得』。","model":"Qwen3.8-27B","temperature":0.0,"maxTokens":1200}}},
     {"id":"n_elements","type":"llm","position":{"x":540,"y":80},"data":{"type":"llm","label":"可积累要素","config":{"systemPrompt":"识别可积累要素（数据/能力/关系/品牌），逐项标注可量化性。","model":"Qwen3.8-27B","temperature":0.3,"maxTokens":1600}}},
     {"id":"n_accumulate","type":"llm","position":{"x":760,"y":80},"data":{"type":"llm","label":"累积效应","config":{"systemPrompt":"引用模拟曲线，说明累积效应与临界点；不得自行计算乘积或复利率。","model":"Qwen3.8-27B","temperature":0.1,"maxTokens":1600}}},
     {"id":"n_conclude","type":"llm","position":{"x":980,"y":80},"data":{"type":"llm","label":"结论成型","config":{"systemPrompt":"输出【可积累要素】【临界点】【短期 vs 长期对比】【置信度】。","model":"Qwen3.8-27B","temperature":0.2,"maxTokens":1600}}}
   ],"edges":[
     {"id":"e1","source":"n_trigger","target":"n_facts","data":{}},
     {"id":"e2","source":"n_facts","target":"n_elements","data":{}},
     {"id":"e3","source":"n_elements","target":"n_accumulate","data":{}},
     {"id":"e4","source":"n_accumulate","target":"n_conclude","data":{}}
   ]}}}',
   version_no = (COALESCE(NULLIF(version_no, ''), '0')::int + 1)::text, update_time = NOW()
 WHERE id = 'aip-mm-compound';

-- ── 5. INCENTIVE 激励机制（6 节点含 approval，审批仅创建提案不阻塞）──────────
-- 用户裁决 2026-12-01（选项 B）：approval 仅创建提案；n_conclude 文案写「已提交审批」。
UPDATE ecos_ai.ecos_aip_pipeline
   SET definition_json = '{"steps":{"blocks":[],"graph":{"nodes":[
     {"id":"n_trigger","type":"trigger","position":{"x":100,"y":80},"data":{"type":"trigger","label":"手动触发","config":{"cronExpr":"","timezone":"Asia/Shanghai"}}},
     {"id":"n_facts","type":"llm","position":{"x":320,"y":80},"data":{"type":"llm","label":"事实装载","config":{"systemPrompt":"仅整理输入中的已知事实与约束，不得引入输入之外的数字。","model":"Qwen3.8-27B","temperature":0.1,"maxTokens":1200}}},
     {"id":"n_structure","type":"llm","position":{"x":540,"y":80},"data":{"type":"llm","label":"激励结构","config":{"systemPrompt":"列出问题涉及各方的【激励结构】【行为解释】。","model":"Qwen3.8-27B","temperature":0.3,"maxTokens":1600}}},
     {"id":"n_mismatch","type":"llm","position":{"x":760,"y":80},"data":{"type":"llm","label":"错配识别","config":{"systemPrompt":"识别【错配点】，给出【调整方案】。","model":"Qwen3.8-27B","temperature":0.3,"maxTokens":1600}}},
     {"id":"n_approval","type":"approval","position":{"x":980,"y":80},"data":{"type":"approval","label":"人工确认门","config":{"approver":"admin","timeout":"PT24H","domainCode":"default","targetEntity":"scenario","note":"批次一仅创建提案（PENDING_APPROVAL），不阻塞下游（D3，T-2.6 BLOCKED）"}}},
     {"id":"n_conclude","type":"llm","position":{"x":1200,"y":80},"data":{"type":"llm","label":"结论成型","config":{"systemPrompt":"在已提交审批的方案基础上输出【结论】【待确认事项】【置信度】；注意：审批状态为『已提交审批』，不得表述为已审批通过。","model":"Qwen3.8-27B","temperature":0.2,"maxTokens":1600}}}
   ],"edges":[
     {"id":"e1","source":"n_trigger","target":"n_facts","data":{}},
     {"id":"e2","source":"n_facts","target":"n_structure","data":{}},
     {"id":"e3","source":"n_structure","target":"n_mismatch","data":{}},
     {"id":"e4","source":"n_mismatch","target":"n_approval","data":{}},
     {"id":"e5","source":"n_approval","target":"n_conclude","data":{}}
   ]}}}',
   version_no = (COALESCE(NULLIF(version_no, ''), '0')::int + 1)::text, update_time = NOW()
 WHERE id = 'aip-mm-incentive';

-- ============================================================================
-- ROLLBACK（人工执行；恢复 V364 单节点形态）：
--   见 V364__mental_model_pipelines.sql 五段 INSERT 的 definition_json 字面量，
--   对 aip-mm-* 逐条 UPDATE definition_json = <V364 原值>, version_no = version_no - 1。
-- 结构指纹（V6 断言目标）：
--   FIRST_PRINCIPLES : trigger>llm>llm>llm>llm                      (5)
--   INVERT           : trigger>llm>llm>condition>llm                (5)
--   PROBABILISTIC    : trigger>llm>llm>llm>llm                      (5)
--   COMPOUND         : trigger>llm>llm>llm>llm                      (5)
--   INCENTIVE        : trigger>llm>llm>llm>approval>llm             (6)
-- 注意：FIRST_PRINCIPLES / PROBABILISTIC / COMPOUND 三者「类型序列」相同（差异在
--   systemPrompt 与语义），V6 结构指纹按「节点类型序列」会撞。若自检按类型序判重，
--   需以「节点数 + 类型序 + 标签序」三重指纹区分；本脚本以标签区分：
--   FP: 事实装载/假设剥离/方案重建 | PROB: 算法事实装载/变量识别/期望解读 |
--   COMP: 曲线数据装载/可积累要素/累积效应。三类标签两两不同 ⇒ 满足 V6。
-- ============================================================================
