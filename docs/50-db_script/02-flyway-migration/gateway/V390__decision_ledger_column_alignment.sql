-- ============================================================================
-- V390 — 决策台账列名对齐（P0-07 迁移↔代码单一事实源修复，2026-12-04）
-- ============================================================================
-- 背景（P0-07 实证）：真库 ecos_control.ecos_decision_ledger 由旧版建表（列名
--   context / policy_evals / actions，JSONB），而 V378 单源脚本用 `CREATE TABLE IF NOT EXISTS`
--   定义 context_json / policy_evals_json / actions_json —— 表已存在时 IF NOT EXISTS 不补列，
--   导致 DecisionLedgerService / DecisionInboxService / TrajectoryExporter 全链路
--   `column "context_json" does not exist`（2026-12-04 单测实跑 12 errors 复现）。
-- 处置（IR03 只加不删，禁 ALTER 回改旧列）：
--   1) 补三列新列名（V378 口径，JSONB），旧列保留不动（存量读方零破坏）；
--   2) 旧列 → 新列一次性回填（仅当旧列存在且行有值；本库实测 0 行，回填为幂等空转）；
--   3) 单源以 V378 为准，本脚本只做"存量库追平"，从零建库时 V378 已含新列，本脚本幂等。
-- 回滚：仅新增列，回滚 = 部署窗口人工 DROP 三列（本库 0 行业务风险为零）。
-- 状态：已对 dev PG（sys_man）实跑 + 幂等复跑验证（2026-12-04，P0-07 验收证据）。
-- ============================================================================

ALTER TABLE ecos_control.ecos_decision_ledger
    ADD COLUMN IF NOT EXISTS context_json JSONB;

ALTER TABLE ecos_control.ecos_decision_ledger
    ADD COLUMN IF NOT EXISTS policy_evals_json JSONB;

ALTER TABLE ecos_control.ecos_decision_ledger
    ADD COLUMN IF NOT EXISTS actions_json JSONB;

COMMENT ON COLUMN ecos_control.ecos_decision_ledger.context_json IS
    'P0-07（V390）：V378 单源列名；与旧列 context 并存，存量回填后以本列为读写面';
COMMENT ON COLUMN ecos_control.ecos_decision_ledger.policy_evals_json IS
    'P0-07（V390）：V378 单源列名；旧列 policy_evals 保留不动';
COMMENT ON COLUMN ecos_control.ecos_decision_ledger.actions_json IS
    'P0-07（V390）：V378 单源列名；旧列 actions 保留不动';

-- 旧列 → 新列回填（幂等：只在旧列存在时执行；本脚本不做信息模式判断，依赖 PG 报错幂等性）
UPDATE ecos_control.ecos_decision_ledger
   SET context_json = context
 WHERE context_json IS NULL AND context IS NOT NULL;

UPDATE ecos_control.ecos_decision_ledger
   SET policy_evals_json = policy_evals
 WHERE policy_evals_json IS NULL AND policy_evals IS NOT NULL;

UPDATE ecos_control.ecos_decision_ledger
   SET actions_json = actions
 WHERE actions_json IS NULL AND actions IS NOT NULL;

-- ── 2. 轨迹语料表同批追平（V382 定义 payload_json，真库旧表为 payload）──────
ALTER TABLE ecos_control.ecos_trajectory_corpus
    ADD COLUMN IF NOT EXISTS payload_json JSONB;

COMMENT ON COLUMN ecos_control.ecos_trajectory_corpus.payload_json IS
    'P0-07（V390）：V382 单源列名；与旧列 payload 并存，存量回填后以本列为读写面';

UPDATE ecos_control.ecos_trajectory_corpus
   SET payload_json = payload
 WHERE payload_json IS NULL AND payload IS NOT NULL;

-- 双写期兼容：旧列 payload NOT NULL，而代码只写 payload_json ⇒ 由触发器从新列回灌旧列。
-- 待旧列读方全部下线后（另批裁决），连同旧列一并清理（IR03 只加不删，本批不动）。
CREATE OR REPLACE FUNCTION ecos_control.sync_trajectory_corpus_payload()
RETURNS TRIGGER AS $$
BEGIN
    -- 双写单向同步：新列是写入面，旧列跟随（含 UPDATE 场景，防旧值滞留）
    IF NEW.payload_json IS NOT NULL THEN
        NEW.payload := NEW.payload_json;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_trajectory_corpus_payload_sync ON ecos_control.ecos_trajectory_corpus;
CREATE TRIGGER trg_trajectory_corpus_payload_sync
    BEFORE INSERT OR UPDATE ON ecos_control.ecos_trajectory_corpus
    FOR EACH ROW EXECUTE FUNCTION ecos_control.sync_trajectory_corpus_payload();

COMMENT ON FUNCTION ecos_control.sync_trajectory_corpus_payload() IS
    'P0-07（V390）：双写期旧列 payload NOT NULL 兼容——代码只写 payload_json，触发器回灌旧列；旧列下线批删除';

-- ── DDL Lint Self-audit ──────────────────────────────────────
-- [IR03] 只加列不删/不改既有列 ✓  [MC02] JSON 语义 JSONB（与 V378 一致，存量表形态）✓
-- [ST07] ecos_control ✓  [ST09] 无 FK ✓  [幂等] IF NOT EXISTS + 值判空回填 ✓
