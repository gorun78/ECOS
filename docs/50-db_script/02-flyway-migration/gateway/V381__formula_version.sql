-- ============================================================================
-- V381 — 公式版本表（T-6.7，REQ-D6）
-- ============================================================================
CREATE TABLE IF NOT EXISTS ecos_control.ecos_formula_version (
    formula_id      VARCHAR(36)  NOT NULL,
    revision        INTEGER      NOT NULL,
    formula_text    TEXT         NOT NULL,
    last_result     NUMERIC(20,6),
    result_inputs_json JSONB,
    edited_by       VARCHAR(64),
    create_time     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    is_deleted      SMALLINT     DEFAULT 0 NOT NULL,
    PRIMARY KEY (formula_id, revision)
);

COMMENT ON TABLE ecos_control.ecos_formula_version IS
    '公式版本（T-6.7）：每次保存追加 revision，回滚=取历史 revision，复算=同公式+同输入';
