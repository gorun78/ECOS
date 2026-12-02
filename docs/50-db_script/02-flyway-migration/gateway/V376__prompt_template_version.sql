-- ============================================================================
-- V376 — Prompt 模板版本表（T-4.1，REQ-A6）
-- ============================================================================
-- 口径（架构铁律 v2.5「历史版本走 Git」的落点）：
--   1) 本表存**在用版本登记**：每个模板名（template_name）当前启用的版本记录；
--      历史版本正文走 Git 归档（ecos-design 单仓 prompts/ 目录），表内只留
--      版本号 + 内容摘要（content_digest）用于复现校验；
--   2) 渲染器（PromptTemplateRenderer）从 classpath 模板渲染，版本号 =
--      name@sha256[:12]（模板全文摘要）；本表登记「哪个版本被启用/审计」，
--      不存正文（防双源漂移）；
--   3) 启用/停用变更必须留审计（audit 表经 security-engine 出口，非本表）。
-- 幂等：ON CONFLICT DO NOTHING（template_name+version_no 唯一）。
-- ============================================================================

CREATE TABLE IF NOT EXISTS ecos_ai.ecos_prompt_template_version (
    id                VARCHAR(36)  PRIMARY KEY,
    template_name     VARCHAR(100) NOT NULL,
    version_no        VARCHAR(120) NOT NULL,
    content_digest    VARCHAR(80)  NOT NULL,
    active            SMALLINT     DEFAULT 1 NOT NULL,
    layer_spec        VARCHAR(40)  DEFAULT 'stable>context>volatile' NOT NULL,
    note              VARCHAR(500),
    create_by         VARCHAR(64)  DEFAULT 'system' NOT NULL,
    create_time       TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_time       TIMESTAMP    DEFAULT CURRENT_TIMESTAMP NOT NULL,
    is_deleted        SMALLINT     DEFAULT 0 NOT NULL,
    CONSTRAINT uq_prompt_tpl_ver UNIQUE (template_name, version_no)
);

COMMENT ON TABLE ecos_ai.ecos_prompt_template_version IS
    'Prompt 模板在用版本登记（T-4.1）：正文单源在 classpath/Git，本表只登记版本号+摘要+启用态，防双源漂移';

CREATE INDEX IF NOT EXISTS idx_prompt_tpl_ver_name_active
    ON ecos_ai.ecos_prompt_template_version (template_name, active);

-- 种子：登记当前 reasoning-system 模板版本（digest 与 PromptTemplateRenderer 同算法，
-- 由部署校验脚本比对；此处先占位为运行期自注册前的手工登记行）
INSERT INTO ecos_ai.ecos_prompt_template_version
    (id, template_name, version_no, content_digest, active, note)
VALUES
    ('ptv-reasoning-system-v1', 'reasoning-system', 'reasoning-system@bootstrap',
     'sha256:bootstrap', 1, 'V376 种子：实际版本号由渲染器启动自注册覆盖（同名唯一约束）')
ON CONFLICT (template_name, version_no) DO NOTHING;
