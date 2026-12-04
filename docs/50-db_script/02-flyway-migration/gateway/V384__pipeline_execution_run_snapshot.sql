-- ============================================================================
-- V384 — 管道执行记录补运行快照列（PMO-75 批2-T2/T3，2026-12-03）
-- ============================================================================
-- 口径（PMO-75 §三 3.4）：一次管道执行只留 status/error_message/rows_processed
-- 不足以回答「这次结果由哪个定义版本、由谁触发、对应哪条 runtime-task 产生」。
-- 本迁移为 ecos_data.ecos_pipeline_execution 补四列最小运行快照：
--   definition_version ：执行时的定义版本号（取 version_no 快照，无版本则定义内容摘要）
--   task_id            ：runtime-task 任务 ID（execute 端点返回的 taskId）
--   error_code         ：失败机读码（与 error_message 人读文案分列，便于统计）
--   triggered_by       ：触发主体（请求线程真实用户；调度腿为 system）
-- 纪律：
--   * IR03 只加不删：ADD COLUMN IF NOT EXISTS，不动既有列（V170 已建表）；
--   * 未知值一律可空（不填 0 / 空串冒充已知，PMO-75 §2.1 同一语义纪律）；
--   * 幂等：IF NOT EXISTS + CREATE INDEX IF NOT EXISTS，重复执行零报错；
--   * 完整 inputSnapshot/configSnapshot/outputManifest 快照表属 R-3 下阶段裁决，
--     本脚本不预建（避免为未裁决 schema 抢占表名）。
-- 状态：仅落文件（Flyway 禁用，迁移由部署流程人工执行；IR02）。
-- ============================================================================

ALTER TABLE ecos_data.ecos_pipeline_execution
    ADD COLUMN IF NOT EXISTS definition_version VARCHAR(64);

ALTER TABLE ecos_data.ecos_pipeline_execution
    ADD COLUMN IF NOT EXISTS task_id VARCHAR(64);

ALTER TABLE ecos_data.ecos_pipeline_execution
    ADD COLUMN IF NOT EXISTS error_code VARCHAR(64);

ALTER TABLE ecos_data.ecos_pipeline_execution
    ADD COLUMN IF NOT EXISTS triggered_by VARCHAR(128);

COMMENT ON COLUMN ecos_data.ecos_pipeline_execution.definition_version IS
    'PMO-75：执行时的定义版本快照（version_no 或定义内容摘要）；未知为 NULL';
COMMENT ON COLUMN ecos_data.ecos_pipeline_execution.task_id IS
    'PMO-75：runtime-task 任务 ID（execute 端点返回，供任务↔执行双向追溯）';
COMMENT ON COLUMN ecos_data.ecos_pipeline_execution.error_code IS
    'PMO-75：失败机读码（ECOS-DATA-xxx 等），与 error_message 人读文案分列';
COMMENT ON COLUMN ecos_data.ecos_pipeline_execution.triggered_by IS
    'PMO-75：触发主体（请求线程真实用户；定时/异步腿无自然人主体时为 system）';

CREATE INDEX IF NOT EXISTS idx_data_pexec_task
    ON ecos_data.ecos_pipeline_execution(task_id);
