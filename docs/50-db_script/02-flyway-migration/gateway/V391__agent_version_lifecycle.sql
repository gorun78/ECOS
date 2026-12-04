-- ============================================================================
-- V391 — Agent 版本化生命周期（P0-05，2026-12-04）
-- ============================================================================
-- 口径（任务书 P0-05）：此前 Agent 只有 metadata.publish 布尔态，无版本快照、
--   无回滚、运行不固定版本（改配置即影响在途调用）。本迁移建版本表：
--     ecos_ai.ecos_agent_version —— 每次发布生成不可变快照（config_json 全量 + version_no + hash）
--   发布语义：
--     1) 发布 = 对当时 agent 配置生成新 version_no（v1/v2/...，按 agent 递增）并置 ACTIVE；
--     2) 同 agent 旧 ACTIVE 版被置 SUPERSEDED（不删，可回滚）；
--     3) 回滚 = 把指定历史版本重新置 ACTIVE（同时产生一条 ROLLBACK 事件行，payload 记 from/to）；
--     4) 运行（Run/invoke）在启动时固定 version_no + config_hash（写入 Run 的 definition_version/hash），
--        后续编辑不影响在途运行（快照不可变依据）。
-- 纪律：
--   * ST07 归属 ecos_ai；ST09 无 FK；MC01 主键 VARCHAR(36) 应用侧 UUID；MC02 JSON 语义 TEXT；
--   * DR05~DR08 通用列齐；唯一索引非 partial（含 is_deleted）；
--   * 不可变：版本行只 INSERT + status 列 UPDATE，禁改写 config_json（应用侧纪律）。
-- 回滚策略：本脚本只建新表；回滚 = 停止写入后部署窗口人工 DROP（前置：Run 无引用）。
-- 状态：已对 dev PG（sys_man）实跑 + 幂等复跑验证。
-- ============================================================================

CREATE TABLE IF NOT EXISTS ecos_ai.ecos_agent_version (
    id             VARCHAR(36) PRIMARY KEY,
    tenant_id      VARCHAR(64) NOT NULL,
    agent_id       VARCHAR(36) NOT NULL,
    version_no     INTEGER     NOT NULL,
    config_json    TEXT        NOT NULL,
    config_hash    VARCHAR(64) NOT NULL,
    status         VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    release_note   VARCHAR(500),
    published_by   VARCHAR(100),
    published_at   TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    superseded_at  TIMESTAMP,
    rollback_from  INTEGER,
    create_time    TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    create_by      VARCHAR(100),
    update_by      VARCHAR(100),
    is_deleted     SMALLINT    NOT NULL DEFAULT 0,
    CONSTRAINT ck_agent_version_status CHECK (status IN ('ACTIVE','SUPERSEDED','ROLLED_BACK'))
);
COMMENT ON TABLE ecos_ai.ecos_agent_version IS
    'Agent 版本化（P0-05）：发布生成不可变快照；ACTIVE=当前生效，SUPERSEDED=被新发布取代，ROLLED_BACK=回滚痕迹';
COMMENT ON COLUMN ecos_ai.ecos_agent_version.config_json IS
    '发布时的 agent 全量配置快照（JSON 语义 TEXT，MC02）；运行固定 version_no+config_hash 读取本列';

CREATE UNIQUE INDEX IF NOT EXISTS uniq_agent_version_no
    ON ecos_ai.ecos_agent_version(tenant_id, agent_id, version_no, is_deleted);
CREATE INDEX IF NOT EXISTS idx_agent_version_active
    ON ecos_ai.ecos_agent_version(tenant_id, agent_id, status);

-- ── DDL Lint Self-audit ──────────────────────────────────────
-- [ST07] ecos_ai ✓  [ST09] 无 FK ✓  [MC01] 应用侧 UUID ✓  [MC02] config_json TEXT ✓
-- [DR05~08] 通用列齐 ✓  [唯一索引] 非 partial、含 is_deleted ✓  [IR03] 只建新表 ✓  [幂等] IF NOT EXISTS ✓
