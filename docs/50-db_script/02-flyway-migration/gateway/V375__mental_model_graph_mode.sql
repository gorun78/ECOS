-- ============================================================================
-- V375 — 心智模型五编排切换 graph 执行模式 + INCENTIVE 审批真阻塞（T-2.8/T-2.6）
-- ============================================================================
-- 背景：
--   T-2.5/T-2.6/T-2.8（2026-12-01）执行器已支持 graph 模式（边路由 + condition 选分支
--   + approval 真阻塞 + resume 恢复），缺省 linear 保持存量行为不变。
--   本脚本把 V374 落地的五条心智模型编排显式切到 graph，并按用户裁决 A
--   （2026-12-01）把 INCENTIVE 的 approval 节点置为真阻塞。
-- 纪律：
--   1) 幂等：UPDATE ... WHERE id='aip-mm-*'；
--   2) steps.executionMode = "graph" 写入 steps 层（AipPipelineExecutionService.executionModeOf 读取）；
--   3) INCENTIVE 的 n_approval.config.approvalBlocking = "true"，timeout 保持 PT24H；
--   4) 其余四条编排不含 approval，无阻塞语义变化。
-- 回滚：UPDATE 去掉 executionMode 键并移除 approvalBlocking 即可回 linear。
-- ============================================================================

UPDATE ecos_ai.ecos_aip_pipeline
   SET definition_json = jsonb_set(definition_json::jsonb, '{steps,executionMode}', '"graph"')::text,
       version_no = (COALESCE(NULLIF(version_no, ''), '0')::int + 1)::text,
       update_time = NOW()
 WHERE id IN ('aip-mm-first-principles', 'aip-mm-invert', 'aip-mm-probabilistic',
              'aip-mm-compound', 'aip-mm-incentive');

-- INCENTIVE 审批真阻塞（用户裁决 A：真阻塞；未决前下游不执行，resume 恢复/终止）
UPDATE ecos_ai.ecos_aip_pipeline
   SET definition_json = jsonb_set(
           jsonb_set(definition_json::jsonb,
                     '{steps,graph,nodes}',
                     (
                       SELECT jsonb_agg(
                                CASE WHEN n->>'id' = 'n_approval'
                                     THEN jsonb_set(n, '{data,config,approvalBlocking}', '"true"')
                                     ELSE n END)
                       FROM jsonb_array_elements(definition_json::jsonb #> '{steps,graph,nodes}') AS n
                     )),
           '{steps,executionMode}', '"graph"')::text,
       version_no = (COALESCE(NULLIF(version_no, ''), '0')::int + 1)::text,
       update_time = NOW()
 WHERE id = 'aip-mm-incentive';
