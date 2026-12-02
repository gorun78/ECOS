-- ============================================================================
-- V378 — 决策台账（T-5.1，REQ-C1）
-- ============================================================================
-- 口径（Aera Decision Ledger 对应物）：
--   1) 一行 = 一次决策的四元组复现信息 + 过程证据：
--      decision_id / run_id(场景运行锚) / scenario_version / pipeline_version /
--      prompt_version（T-4.1 渲染产物）/ context(JSONB) / policy_evals(JSONB[] 语义) /
--      actions(JSONB) / outcome / status；
--   2) 过程字段全 JSONB：策略求值逐条留（tool/sql 裁决、限流、沙箱），动作与结果
--      在同一行的 actions/outcome 中顺序关联（A2/A3）；追加写为主，禁 UPDATE 已结案行；
--   3) 审计出口沿用 security-engine（本表只承载「可查」证据面，A4）。
-- 幂等：IF NOT EXISTS；主键 decision_id（应用侧 UUID，MC01/02）。
-- ============================================================================

CREATE TABLE IF NOT EXISTS ecos_control.ecos_decision_ledger (
    decision_id       VARCHAR(36)  PRIMARY KEY,
    run_id            VARCHAR(64),
    scenario_id       VARCHAR(64),
    scenario_version  VARCHAR(64),
    pipeline_version  VARCHAR(64),
    prompt_version    VARCHAR(160),
    context           JSONB,
    policy_evals      JSONB,
    actions           JSONB,
    outcome           VARCHAR(32),
    status            VARCHAR(24) DEFAULT 'OPEN' NOT NULL,
    tenant_id         VARCHAR(64) DEFAULT 'default' NOT NULL,
    actor_id          VARCHAR(64),
    create_time       TIMESTAMP   DEFAULT CURRENT_TIMESTAMP NOT NULL,
    close_time        TIMESTAMP,
    is_deleted        SMALLINT    DEFAULT 0 NOT NULL
);

COMMENT ON TABLE ecos_control.ecos_decision_ledger IS
    '决策台账（T-5.1）：四元组复现信息 + 策略求值/动作/结果过程证据，支撑审计还原决策链';

CREATE INDEX IF NOT EXISTS idx_decision_ledger_run
    ON ecos_control.ecos_decision_ledger (run_id, create_time);
CREATE INDEX IF NOT EXISTS idx_decision_ledger_scenario
    ON ecos_control.ecos_decision_ledger (scenario_id, create_time DESC);
