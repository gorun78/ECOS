-- ============================================================================
-- V383 — 任务↔领域运行结构化关联列（S6-0 方案 a，2026-12-03）
-- ============================================================================
-- 口径（审查 S6 结论）：决策首页「提交任务 → 预测运行 → 结果回显」闭环中，
-- 任务与领域业务对象（如 forecastRunId / scenarioId）的关联此前只能塞进
-- PARAMETERS 自由 JSON —— 弱关联不可查、不可幂等去重、不可门禁校验。
-- 本迁移给 td_runtime_task 补两列结构化关联：
--   BUSINESS_REF_TYPE：领域对象类型（如 FORECAST_RUN / SCENARIO），VARCHAR(32)
--   BUSINESS_REF     ：领域对象业务键（如 forecastRunId），VARCHAR(64)
-- 纪律：
--   * IR03 只加不删：ALTER ADD COLUMN IF NOT EXISTS，不动既有列；
--   * 应用侧写入（DAO 参数化），DDL 无默认值语义（MC01/02）；
--   * 幂等：IF NOT EXISTS + CREATE INDEX IF NOT EXISTS，重复执行零报错；
--   * 关联唯一性：同一 (BUSINESS_REF_TYPE, BUSINESS_REF) 只允许一个未删任务，
--     支撑「重复提交不产生重复任务」的幂等验收（S6-1）。
-- 状态：仅落文件（Flyway 禁用，迁移由部署流程人工执行；IR02）。
-- ============================================================================

ALTER TABLE public.td_runtime_task
    ADD COLUMN IF NOT EXISTS "BUSINESS_REF_TYPE" VARCHAR(32);

ALTER TABLE public.td_runtime_task
    ADD COLUMN IF NOT EXISTS "BUSINESS_REF" VARCHAR(64);

COMMENT ON COLUMN public.td_runtime_task."BUSINESS_REF_TYPE" IS
    'S6（2026-12-03）：领域业务对象类型（FORECAST_RUN/SCENARIO），首页任务↔运行闭环的结构化关联';
COMMENT ON COLUMN public.td_runtime_task."BUSINESS_REF" IS
    'S6（2026-12-03）：领域业务对象业务键（如 forecastRunId）；与 BUSINESS_REF_TYPE 组成幂等关联键';

CREATE INDEX IF NOT EXISTS idx_td_runtime_task_business_ref
    ON public.td_runtime_task ("BUSINESS_REF_TYPE", "BUSINESS_REF");
