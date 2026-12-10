-- ============================================================================
-- V393 — 场景运行上下文锚定（2026-12-09 场景上下文方案批次 A）
-- ============================================================================
-- 口径（docs/30-设计/ECOS场景上下文与运行交互重构方案-2026-12-09.md §4.5）：
--   运行记录须能回答「这次运行用的是哪一份场景上下文」⇒ 每行 run 记录
--   绑定 context_digest（构建期 SHA-256，可复现比对）与 context_artifact_id
--   （CONTEXT_PACK_SNAPSHOT 产物引用，复盘可回放）。两列均可空：
--   功能上线前的历史运行如实为 NULL，复盘面显式标注「未留存」，禁补造。
-- 纪律：
--   * ST07 归属 ecos_control；只加不删（ADD COLUMN IF NOT EXISTS）；
--   * 不加 FK（ST09）；不新建表（设计册 §5.2「不新建 cognitive_context 表」）；
--   * 幂等：重复执行无副作用。
-- 回滚策略：ALTER TABLE ... DROP COLUMN IF EXISTS（仅回滚时人工执行，常态禁止）。
-- 状态：待实跑（活单源 V393）。
-- ============================================================================

ALTER TABLE ecos_control.ecos_scenario_run
    ADD COLUMN IF NOT EXISTS context_digest VARCHAR(80);

ALTER TABLE ecos_control.ecos_scenario_run
    ADD COLUMN IF NOT EXISTS context_artifact_id VARCHAR(36);

COMMENT ON COLUMN ecos_control.ecos_scenario_run.context_digest IS
    '场景上下文包摘要（sha256:...；构建期生成，复盘比对用；功能上线前为 NULL）';
COMMENT ON COLUMN ecos_control.ecos_scenario_run.context_artifact_id IS
    'CONTEXT_PACK_SNAPSHOT 产物 id（ecos_scenario_run_artifact.id；复盘回放用）';
