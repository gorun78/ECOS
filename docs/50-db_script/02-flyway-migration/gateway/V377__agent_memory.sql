-- ============================================================================
-- V377 — Agent 长期记忆表（T-4.3，REQ-A7）
-- ============================================================================
-- 口径：
--   1) 租户隔离：tenant_id + agent_id + user_id 三维（缺省 default/default/anonymous）；
--   2) 只存结论不存原始对话（A4）：content 是抽取后的短事实（≤500 字符），
--      禁回写对话原文；source_run_id 仅做溯源锚点；
--   3) 字符预算：budget_chars 列允许按 agent 覆盖全局默认（2000）；
--   4) 清除：物理删除行（按 key = agent_id+user_id+memory_key）；历史运行的可复现
--      不依赖本表（运行记录内的快照在 run 侧，见 V361 定义版本口径）。
-- 幂等：IF NOT EXISTS；唯一键 (tenant_id, agent_id, user_id, memory_key)。
-- ============================================================================

CREATE TABLE IF NOT EXISTS ecos_ai.ecos_agent_memory (
    id             VARCHAR(36)   PRIMARY KEY,
    tenant_id      VARCHAR(64)   DEFAULT 'default' NOT NULL,
    agent_id       VARCHAR(64)   DEFAULT 'default' NOT NULL,
    user_id        VARCHAR(64)   DEFAULT 'anonymous' NOT NULL,
    memory_key     VARCHAR(120)  NOT NULL,
    content        VARCHAR(500)  NOT NULL,
    budget_chars   INTEGER       DEFAULT 2000 NOT NULL,
    source_run_id  VARCHAR(64),
    hit_count      INTEGER       DEFAULT 1 NOT NULL,
    create_time    TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_time    TIMESTAMP     DEFAULT CURRENT_TIMESTAMP NOT NULL,
    is_deleted     SMALLINT      DEFAULT 0 NOT NULL,
    CONSTRAINT uq_agent_memory_key UNIQUE (tenant_id, agent_id, user_id, memory_key)
);

COMMENT ON TABLE ecos_ai.ecos_agent_memory IS
    'Agent 长期记忆（T-4.3）：只存抽取结论不存对话原文；租户隔离；字符预算整合；按 key 可清除';

CREATE INDEX IF NOT EXISTS idx_agent_memory_lookup
    ON ecos_ai.ecos_agent_memory (tenant_id, agent_id, user_id, is_deleted);
