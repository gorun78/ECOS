-- ============================================================================
-- V382 — 轨迹语料表（T-7.3，REQ-C8）
-- ============================================================================
CREATE TABLE IF NOT EXISTS ecos_control.ecos_trajectory_corpus (
    corpus_id       VARCHAR(36)  PRIMARY KEY,
    trajectory_id   VARCHAR(36)  NOT NULL,
    payload_json    JSONB        NOT NULL,
    create_time     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    is_deleted      SMALLINT     DEFAULT 0 NOT NULL
);

COMMENT ON TABLE ecos_control.ecos_trajectory_corpus IS
    '轨迹语料（T-7.3）：标准 JSONL 条目回灌沉淀，供 few-shot/训练语料消费';

CREATE UNIQUE INDEX IF NOT EXISTS uq_trajectory_corpus_tid
    ON ecos_control.ecos_trajectory_corpus (trajectory_id);
