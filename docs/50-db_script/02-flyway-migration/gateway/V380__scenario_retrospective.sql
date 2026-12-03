-- ============================================================================
-- V380 — 复盘持久化（T-6.2，REQ-D3）
-- ============================================================================
CREATE TABLE IF NOT EXISTS ecos_control.ecos_scenario_retrospective (
    retro_id        VARCHAR(36)  PRIMARY KEY,
    scenario_id     VARCHAR(64)  NOT NULL,
    run_id          VARCHAR(64)  NOT NULL,
    question        TEXT,
    conclusion      TEXT,
    importance      SMALLINT     DEFAULT 1 NOT NULL,
    metrics_json    JSONB,
    tenant_id       VARCHAR(64)  DEFAULT 'default' NOT NULL,
    create_time     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    is_deleted      SMALLINT     DEFAULT 0 NOT NULL
);

COMMENT ON TABLE ecos_control.ecos_scenario_retrospective IS
    '场景复盘持久化（T-6.2）：结论落表，支持重要性×近因召回与跨运行对比重算';

CREATE UNIQUE INDEX IF NOT EXISTS uq_retro_run
    ON ecos_control.ecos_scenario_retrospective (run_id);
CREATE INDEX IF NOT EXISTS idx_retro_scenario_question
    ON ecos_control.ecos_scenario_retrospective (scenario_id, create_time DESC);
