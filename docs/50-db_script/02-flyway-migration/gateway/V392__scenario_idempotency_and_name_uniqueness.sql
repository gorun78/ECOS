-- ============================================================================
-- V392 — 场景创建幂等与业务唯一性（F-02，2026-12-04）
-- ============================================================================
-- 口径（任务书 F-02 + 关键场景 5）：
--   1) 同域（未删除行）内场景名称唯一 —— 业务身份第一要素。**用部分唯一索引**
--      （WHERE is_deleted = 0）：保留「软删除后允许重建同名」语义，且不让历史软删行
--      阻塞新数据。并发下由数据库保证唯一，杜绝「先查后插」在并发窗口内双写。
--   2) 请求重放幂等：新增幂等键登记表 ecos_control.ecos_idempotency_key，
--      (scope, idem_key) 唯一；创建命中已有键时返回首建结果（返回同一 id），
--      不重复插入场景、不重复发事件/初始化副作用。
-- 纪律：
--   * ST07 归属 ecos_control；ST09 无 FK；MC01 主键 VARCHAR(36) 应用侧 UUID；
--   * 只加不删（新增索引/新表；不 DROP 任何既有列）；
--   * 唯一索引为普通（非 partial 版本仅对幂等表；场景名为 partial 显式 WHERE is_deleted = 0，
--     与 uk_v271_bp_scen_ver 同「is_deleted 纳入唯一键」形态的等价安全实现）。
-- 回滚策略：DROP INDEX IF EXISTS uk_biz_scenario_name_alive; DROP TABLE IF EXISTS ecos_control.ecos_idempotency_key;
--   前置：应用侧先回退创建幂等逻辑；本脚本不触碰存量数据。
-- 状态：dev PG（sys_man）实跑 + 幂等复跑验证（见 docs/40-实现 场景工作台整改-迁移验证-2026-12-04.md）。
-- ============================================================================

-- ① 存量重名数据先行清点保护：若存在同域重名（is_deleted=0）则建唯一索引会失败，
--    脚本显式报错中断，要求人工先归并列别名（不静默改数据）。
DO $$
DECLARE
    dup_count INTEGER;
BEGIN
    SELECT count(*) INTO dup_count FROM (
        SELECT name FROM ecos_control.ecos_business_scenario
        WHERE is_deleted = 0 GROUP BY name HAVING count(*) > 1
    ) t;
    IF dup_count > 0 THEN
        RAISE EXCEPTION 'V392 前置检查失败：存在 % 组同域重名场景，请先人工归并（禁止自动改数据）', dup_count;
    END IF;
END $$;

-- ② 场景名业务唯一（未删除域内），并发创建由数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_biz_scenario_name_alive
    ON ecos_control.ecos_business_scenario (name)
    WHERE is_deleted = 0;

-- ③ 创建幂等键登记（请求重放 / 网络重试）
CREATE TABLE IF NOT EXISTS ecos_control.ecos_idempotency_key (
    id             VARCHAR(36)  PRIMARY KEY,
    scope          VARCHAR(64)  NOT NULL,
    idem_key       VARCHAR(128) NOT NULL,
    result_ref_id  VARCHAR(64)  NOT NULL,
    tenant_id      VARCHAR(64),
    create_by      VARCHAR(64),
    create_time    TIMESTAMP    NOT NULL DEFAULT NOW(),
    is_deleted     SMALLINT     NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_idem_scope_key
    ON ecos_control.ecos_idempotency_key (scope, idem_key);
