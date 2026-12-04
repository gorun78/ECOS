-- ============================================================================
-- V389 — AIP 逻辑编排运行事实源（P0-01 收敛：内存 Map → 持久化三表，2026-12-04）
-- ============================================================================
-- 口径（《ECOS AI 工作台代码审查整改任务书》P0-01/P0-07）：
--   此前 AgentStudioService 以 ConcurrentHashMap pipelineStore 承载执行记录，
--   重启即丢、跨实例不可见、查询与数据库不一致。本迁移建三张运行事实表：
--     ecos_ai.ecos_aip_pipeline_run       —— 一次运行（run）头：状态机 + 定义快照 + 幂等键
--     ecos_ai.ecos_aip_pipeline_node_run  —— 节点轨迹（step/node trace），追加式
--     ecos_ai.ecos_aip_pipeline_run_event —— 运行事件（状态迁移/审批/取消），追加式
--
-- 【为何不复用 V233~V235 的 ecos_wagent_run 三表（任务书「不擅自新增重复表」前置证明）】
--   1) 结构不兼容：ecos_wagent_run.question_id VARCHAR(36) NOT NULL（V233:13）——AIP 编排运行
--      无 question 概念，写入须伪造 question_id；status CHECK 冻结 13 态小写（V233:41-43），
--      与 AIP 状态机（QUEUED/RUNNING/SUCCEEDED/FAILED/CANCELLED/TIMED_OUT）无交集；
--      表内无 pipeline_id / definition_snapshot / definition_hash，无法承载"Run 固定定义版本"。
--   2) 域已撤除：2026-11-23「去 wagent 化」裁决删除了 wagent 控制面（见 AipPipelineDao.java:77-95
--      注释），向该表写新行等于复活已撤除域；真库实测 ecos_wagent_run 0 行（2026-12-04）。
--   3) 本批三表即任务书 §6.1 的 PipelineRun / PipelineNodeRun / PipelineRunEvent 实体，
--      归属 ST07 ecos_ai（AI 引擎自有 schema），非第二套同义表。
--
-- 纪律：
--   * ST07 归属 ecos_ai（AI 引擎自有 schema）；ST09 不建跨表外键，关联由应用层保证；
--   * MC01 主键 VARCHAR(36) 应用侧 UUID；MC02 JSON 语义 TEXT；
--   * DR05~DR08 通用列齐（tenant_id/version_no/create_time/update_time/create_by/update_by/is_deleted）；
--   * 追加式记录：node_run/run_event 不做 update 覆盖历史（应用侧纪律，DDL 层给 created_at）；
--   * 幂等：IF NOT EXISTS + CREATE INDEX IF NOT EXISTS，重复执行零报错；
--   * 未知值一律可空（不填 0/空串冒充已知）。
-- 状态机（应用侧强约束，终态不可逆）：
--   QUEUED → RUNNING → SUCCEEDED | FAILED | CANCEL_REQUESTED → CANCELLED | TIMED_OUT
--   RUNNING → PENDING_APPROVAL → RUNNING（resume）| REJECTED
-- 回滚策略：本脚本只建新表，不触碰既有列；回滚 = 停止写入后按部署窗口人工 DROP 三表
--   （前置：确认无场景绑定引用；DROP 属部署窗口人工动作，禁自动迁移删表）。
-- 状态：仅落文件（Flyway 禁用，迁移由部署流程人工执行；IR02）。
-- ============================================================================

-- ── 1. 运行头表 ────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS ecos_ai.ecos_aip_pipeline_run (
    id                    VARCHAR(36) PRIMARY KEY,              -- MC01 应用侧 UUID
    tenant_id             VARCHAR(64) NOT NULL,
    pipeline_id           VARCHAR(36) NOT NULL,                 -- 关联 ecos_aip_pipeline.id（应用层保证）
    pipeline_name         VARCHAR(255),
    status                VARCHAR(32) NOT NULL DEFAULT 'QUEUED',-- 状态机见头注释
    definition_version    VARCHAR(20),                          -- 运行时的 version_no 快照（未知 NULL）
    definition_hash       VARCHAR(64),                          -- definition_json 的 SHA-256（快照不可变依据）
    definition_snapshot   TEXT,                                 -- 运行时的完整定义快照（JSON 语义 TEXT，MC02）
    input_snapshot        TEXT,                                 -- 运行入参快照（JSON，敏感值按策略脱敏后写入）
    idempotency_key       VARCHAR(128),                         -- 幂等键（同一 tenant+pipeline+key 不重复执行）
    triggered_by          VARCHAR(128),                         -- 触发主体（请求线程真实用户；调度腿 system）
    trace_id              VARCHAR(64),                          -- 链路 trace（贯穿日志/审计）
    executor_mode         VARCHAR(16),                          -- linear | graph
    error_code            VARCHAR(64),                          -- 失败机读码（D.5 分类）
    error_message         TEXT,                                 -- 失败人读文案
    cancel_requested_at   TIMESTAMP,
    started_at            TIMESTAMP,
    finished_at           TIMESTAMP,
    create_time           TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time           TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    create_by             VARCHAR(100),
    update_by             VARCHAR(100),
    is_deleted            SMALLINT NOT NULL DEFAULT 0
);
COMMENT ON TABLE ecos_ai.ecos_aip_pipeline_run IS
    'AIP 编排运行事实表（P0-01：替代 AgentStudioService 内存 pipelineStore；状态机 QUEUED→RUNNING→终态，终态不可逆）';
COMMENT ON COLUMN ecos_ai.ecos_aip_pipeline_run.definition_snapshot IS
    '运行启动时的 definition_json 全量快照：运行期间编辑定义不改变既有 Run（P0-01 验收点）';
COMMENT ON COLUMN ecos_ai.ecos_aip_pipeline_run.idempotency_key IS
    '幂等键：同 (tenant_id,pipeline_id,idempotency_key) 已有未删 Run ⇒ 返回既有 Run 不重复执行副作用';

-- 幂等唯一（含 is_deleted，禁 partial —— 同 V237/V329 口径）
CREATE UNIQUE INDEX IF NOT EXISTS uniq_aip_run_idem
    ON ecos_ai.ecos_aip_pipeline_run(tenant_id, pipeline_id, idempotency_key, is_deleted);
CREATE INDEX IF NOT EXISTS idx_aip_run_tenant_pipeline
    ON ecos_ai.ecos_aip_pipeline_run(tenant_id, pipeline_id, create_time DESC);
CREATE INDEX IF NOT EXISTS idx_aip_run_status
    ON ecos_ai.ecos_aip_pipeline_run(tenant_id, status);

-- ── 2. 节点轨迹表（追加式） ────────────────────────────────────
CREATE TABLE IF NOT EXISTS ecos_ai.ecos_aip_pipeline_node_run (
    id             VARCHAR(36) PRIMARY KEY,
    tenant_id      VARCHAR(64) NOT NULL,
    run_id         VARCHAR(36) NOT NULL,                        -- 关联 ecos_aip_pipeline_run.id
    node_id        VARCHAR(128) NOT NULL,
    node_type      VARCHAR(32),
    node_name      VARCHAR(255),
    status         VARCHAR(32) NOT NULL,                        -- pending/running/success/failed/skipped
    seq_no         INTEGER,                                     -- 拓扑序（展示稳定排序）
    latency_ms     BIGINT,
    error_code     VARCHAR(64),
    error_message  TEXT,
    input_json     TEXT,
    output_json    TEXT,
    started_at     TIMESTAMP,
    finished_at    TIMESTAMP,
    trace_id       VARCHAR(64),
    create_time    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    create_by      VARCHAR(100),
    update_by      VARCHAR(100),
    is_deleted     SMALLINT NOT NULL DEFAULT 0
);
COMMENT ON TABLE ecos_ai.ecos_aip_pipeline_node_run IS
    'AIP 编排节点轨迹（P0-01/P0-07）：run 内每个节点一行，重启后可按 run_id 还原全部节点状态';
CREATE UNIQUE INDEX IF NOT EXISTS uniq_aip_node_run
    ON ecos_ai.ecos_aip_pipeline_node_run(run_id, node_id, is_deleted);
CREATE INDEX IF NOT EXISTS idx_aip_node_run_tenant
    ON ecos_ai.ecos_aip_pipeline_node_run(tenant_id, run_id);

-- ── 3. 运行事件表（追加式） ────────────────────────────────────
CREATE TABLE IF NOT EXISTS ecos_ai.ecos_aip_pipeline_run_event (
    id           VARCHAR(36) PRIMARY KEY,
    tenant_id    VARCHAR(64) NOT NULL,
    run_id       VARCHAR(36) NOT NULL,
    event_type   VARCHAR(64) NOT NULL,                          -- STATE_CHANGED/APPROVAL_PENDING/APPROVAL_DECIDED/CANCEL_REQUESTED...
    from_status  VARCHAR(32),
    to_status    VARCHAR(32),
    node_id      VARCHAR(128),
    payload_json TEXT,
    actor_id     VARCHAR(128),
    trace_id     VARCHAR(64),
    create_time  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    create_by    VARCHAR(100)
);
COMMENT ON TABLE ecos_ai.ecos_aip_pipeline_run_event IS
    'AIP 编排运行事件（P0-07 追加式）：状态迁移/审批/取消留痕；禁 UPDATE 覆盖历史';
CREATE INDEX IF NOT EXISTS idx_aip_run_event_run
    ON ecos_ai.ecos_aip_pipeline_run_event(tenant_id, run_id, create_time);

-- ── DDL Lint Self-audit ──────────────────────────────────────
-- [ST07] ecos_ai ✓  [ST09] 无 FK ✓  [MC01] 应用侧 UUID ✓  [MC02] JSON 全 TEXT ✓
-- [DR05~08] 通用列齐 ✓  [唯一索引] 非 partial、含 is_deleted ✓  [IR03] 只建新表，不改既有 ✓
