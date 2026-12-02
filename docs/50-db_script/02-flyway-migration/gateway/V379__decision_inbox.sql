-- ============================================================================
-- V379 — 决策收件箱（T-6.1，REQ-D2）
-- ============================================================================
-- 口径：
--   1) 一行 = 一条待业务人员处理的建议（来源于报表/分析产物）；
--   2) 状态机：PENDING → ACCEPTED | MODIFIED | REJECTED（终态，禁回退）；
--   3) 动作留痕：每次动作同时写 ecos_decision_ledger（decision_id 关联）；
--   4) 排序：priority（0~3，3 最急）× impact（数值越大影响越大）——读面按此排序。
-- 幂等：IF NOT EXISTS；主键应用侧 UUID。
-- ============================================================================

CREATE TABLE IF NOT EXISTS ecos_control.ecos_decision_inbox (
    inbox_id         VARCHAR(36)  PRIMARY KEY,
    title            VARCHAR(200) NOT NULL,
    summary          TEXT,
    suggestion       TEXT,
    priority         SMALLINT     DEFAULT 1 NOT NULL,
    impact           NUMERIC(12,2) DEFAULT 0 NOT NULL,
    status           VARCHAR(16)  DEFAULT 'PENDING' NOT NULL,
    decision_id      VARCHAR(36),
    run_id           VARCHAR(64),
    scenario_id      VARCHAR(64),
    modified_content TEXT,
    rejection_reason TEXT,
    acted_by         VARCHAR(64),
    acted_at         TIMESTAMP,
    tenant_id        VARCHAR(64)  DEFAULT 'default' NOT NULL,
    create_time      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    is_deleted       SMALLINT     DEFAULT 0 NOT NULL,
    CONSTRAINT ck_inbox_status CHECK (status IN ('PENDING','ACCEPTED','MODIFIED','REJECTED'))
);

COMMENT ON TABLE ecos_control.ecos_decision_inbox IS
    '决策收件箱（T-6.1）：建议按紧迫度/影响排序，三态动作（接受/修改/拒绝）留痕进决策台账';

CREATE INDEX IF NOT EXISTS idx_decision_inbox_pending
    ON ecos_control.ecos_decision_inbox (status, priority DESC, impact DESC, create_time DESC);
