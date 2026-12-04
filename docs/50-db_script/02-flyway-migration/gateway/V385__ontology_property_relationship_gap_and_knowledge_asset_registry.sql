-- V385__ontology_property_relationship_gap_and_knowledge_asset_registry.sql
-- 批次：本体工作台 OW-003/004/007/010 + 知识工作台 TASK-002/004/005/007 整改
-- 依据：docs/20-需求 任务书（I.txt/K.txt）；数据库访问规范 IR03 只加不删
-- 状态：dev PG 已实跑（2026-12-03），幂等重跑零 ERROR
--
-- 内容：
--   1) ecos_control.ecos_ontology_property 补齐 DTO 已声明但无列的属性元字段（OW-003/OW-007）
--   2) ecos_control.ecos_ontology_relationship 补 description / source_key / target_key（OW-004）
--   3) ecos_knowledge.expert_rule 补 source_rule_id（TASK-002 双模型血缘）
--   4) ecos_knowledge.rule_execution_log 规则执行台账（TASK-002⑤⑥）
--   5) ecos_knowledge.ecos_knowledge_asset / _version / _event / _relation 统一资产注册（TASK-004/005/012）
--   6) ecos_knowledge.graph_node / graph_edge 补 source_doc_id / quality_status（TASK-007）
--   7) ecos_knowledge.kb_doc_chunk 补 doc_version（TASK-006 文档版本分离）
--
-- 回滚：DROP 属 IR03 禁项；回滚方案 = 停止新写 + 前向修复（列可空/有默认值，旧代码不受影响）
-- 注意：全部语句幂等（IF NOT EXISTS / CREATE TABLE IF NOT EXISTS）

-- ═══════════ 1. 属性元模型补列（OW-003/OW-007）═══════════
ALTER TABLE ecos_control.ecos_ontology_property ADD COLUMN IF NOT EXISTS enum_values text;
ALTER TABLE ecos_control.ecos_ontology_property ADD COLUMN IF NOT EXISTS default_value text;
ALTER TABLE ecos_control.ecos_ontology_property ADD COLUMN IF NOT EXISTS validation_rule text;
ALTER TABLE ecos_control.ecos_ontology_property ADD COLUMN IF NOT EXISTS ref_entity_code varchar(255);
ALTER TABLE ecos_control.ecos_ontology_property ADD COLUMN IF NOT EXISTS max_length integer;
ALTER TABLE ecos_control.ecos_ontology_property ADD COLUMN IF NOT EXISTS min_value numeric(18,4);
ALTER TABLE ecos_control.ecos_ontology_property ADD COLUMN IF NOT EXISTS max_value numeric(18,4);
ALTER TABLE ecos_control.ecos_ontology_property ADD COLUMN IF NOT EXISTS primary_key_flag integer NOT NULL DEFAULT 0;

COMMENT ON COLUMN ecos_control.ecos_ontology_property.enum_values IS 'V385(OW-003): 枚举值 JSON 数组文本';
COMMENT ON COLUMN ecos_control.ecos_ontology_property.default_value IS 'V385(OW-003): 属性默认值';
COMMENT ON COLUMN ecos_control.ecos_ontology_property.validation_rule IS 'V385(OW-003): 校验规则（结构化文本/正则/JSON）';
COMMENT ON COLUMN ecos_control.ecos_ontology_property.ref_entity_code IS 'V385(OW-003): 引用实体编码（关联/外键语义）';
COMMENT ON COLUMN ecos_control.ecos_ontology_property.max_length IS 'V385(OW-007): 字符串最大长度';
COMMENT ON COLUMN ecos_control.ecos_ontology_property.min_value IS 'V385(OW-007): 数值下界';
COMMENT ON COLUMN ecos_control.ecos_ontology_property.max_value IS 'V385(OW-007): 数值上界';
COMMENT ON COLUMN ecos_control.ecos_ontology_property.primary_key_flag IS 'V385(OW-003): 主键标志（与 unique_flag 唯一性正交，禁互相转换）';

-- unique_flag 历史列已存在（V200 时代），此处仅补语义注释（DROP/改类型属 IR03 禁项）
COMMENT ON COLUMN ecos_control.ecos_ontology_property.unique_flag IS 'V385(OW-003): 唯一性标志（≠主键；主键为 primary_key_flag）';
COMMENT ON COLUMN ecos_control.ecos_ontology_property.description IS 'V385(OW-003): 属性业务含义（此前 DAO 未持久化，本批修复）';

-- ═══════════ 2. 关系补列（OW-004）═══════════
ALTER TABLE ecos_control.ecos_ontology_relationship ADD COLUMN IF NOT EXISTS description text;
ALTER TABLE ecos_control.ecos_ontology_relationship ADD COLUMN IF NOT EXISTS source_key varchar(255);
ALTER TABLE ecos_control.ecos_ontology_relationship ADD COLUMN IF NOT EXISTS target_key varchar(255);

COMMENT ON COLUMN ecos_control.ecos_ontology_relationship.description IS 'V385(OW-004): 关系描述（此前前端固定空串，本批落库）';
COMMENT ON COLUMN ecos_control.ecos_ontology_relationship.source_key IS 'V385(OW-004): 源实体关联字段（映射键）';
COMMENT ON COLUMN ecos_control.ecos_ontology_relationship.target_key IS 'V385(OW-004): 目标实体关联字段（映射键）';

-- ═══════════ 3. expert_rule 血缘列（TASK-002）═══════════
ALTER TABLE ecos_knowledge.expert_rule ADD COLUMN IF NOT EXISTS source_rule_id varchar(64);
COMMENT ON COLUMN ecos_knowledge.expert_rule.source_rule_id IS 'V385(TASK-002): 关联权威规则 ecos_ontology.ecos_ontology_rule.id（空=专家规则独立定义）';

-- ═══════════ 4. 规则执行台账（TASK-002⑤⑥）═══════════
CREATE TABLE IF NOT EXISTS ecos_knowledge.rule_execution_log (
    execution_id   varchar(64) NOT NULL,
    rule_id        varchar(64) NOT NULL,
    rule_name      varchar(255),
    rule_version   varchar(64) NOT NULL,
    input_summary  varchar(1024),
    is_fired       boolean NOT NULL DEFAULT false,
    status         varchar(32) NOT NULL,
    error_code     varchar(64),
    error_message  text,
    elapsed_ms     bigint NOT NULL DEFAULT 0,
    executed_at    timestamp without time zone NOT NULL DEFAULT now(),
    CONSTRAINT rule_execution_log_pkey PRIMARY KEY (execution_id)
);
CREATE INDEX IF NOT EXISTS idx_rule_execution_rule ON ecos_knowledge.rule_execution_log (rule_id, executed_at DESC);
COMMENT ON TABLE ecos_knowledge.rule_execution_log IS 'V385(TASK-002): 规则执行台账——记录规则版本、输入摘要、命中/失败、耗时；删除规则不删台账';

-- ═══════════ 5. 统一知识资产注册（TASK-004/005/012）═══════════
CREATE TABLE IF NOT EXISTS ecos_knowledge.ecos_knowledge_asset (
    asset_id         varchar(64) NOT NULL,
    asset_type       varchar(32) NOT NULL,
    asset_name       varchar(512) NOT NULL DEFAULT '',
    domain           varchar(64) NOT NULL DEFAULT 'default',
    source_type      varchar(64),
    source_id        varchar(128),
    current_version  integer NOT NULL DEFAULT 1,
    lifecycle_status varchar(32) NOT NULL DEFAULT 'DRAFT',
    quality_status   varchar(32) NOT NULL DEFAULT 'NOT_EVALUATED',
    publish_status   varchar(32) NOT NULL DEFAULT 'UNPUBLISHED',
    owner_id         varchar(64),
    create_time      timestamp without time zone NOT NULL DEFAULT now(),
    update_time      timestamp without time zone NOT NULL DEFAULT now(),
    is_deleted       smallint NOT NULL DEFAULT 0,
    CONSTRAINT ecos_knowledge_asset_pkey PRIMARY KEY (asset_id)
);
CREATE INDEX IF NOT EXISTS idx_kasset_type_domain ON ecos_knowledge.ecos_knowledge_asset (asset_type, domain);
CREATE INDEX IF NOT EXISTS idx_kasset_source ON ecos_knowledge.ecos_knowledge_asset (source_type, source_id);
COMMENT ON TABLE ecos_knowledge.ecos_knowledge_asset IS 'V385(TASK-004): 统一资产注册主表——只存公共属性，专业内容留在各自业务表';

CREATE TABLE IF NOT EXISTS ecos_knowledge.ecos_knowledge_asset_version (
    id           varchar(64) NOT NULL,
    asset_id     varchar(64) NOT NULL,
    version_no   integer NOT NULL,
    snapshot     text,
    change_note  text,
    operator_id  varchar(64),
    create_time  timestamp without time zone NOT NULL DEFAULT now(),
    CONSTRAINT ecos_knowledge_asset_version_pkey PRIMARY KEY (id),
    CONSTRAINT uk_kasset_version UNIQUE (asset_id, version_no)
);
COMMENT ON TABLE ecos_knowledge.ecos_knowledge_asset_version IS 'V385(TASK-005): 资产版本快照——历史版本不可覆盖';

CREATE TABLE IF NOT EXISTS ecos_knowledge.ecos_knowledge_asset_event (
    event_id     varchar(64) NOT NULL,
    asset_id     varchar(64) NOT NULL,
    asset_type   varchar(32) NOT NULL,
    event_type   varchar(32) NOT NULL,
    from_status  varchar(32),
    to_status    varchar(32),
    operator_id  varchar(64),
    reason       text,
    evidence_ref varchar(512),
    version_no   integer,
    trigger_source varchar(32) NOT NULL DEFAULT 'API',
    run_id       varchar(64),
    event_time   timestamp without time zone NOT NULL DEFAULT now(),
    CONSTRAINT ecos_knowledge_asset_event_pkey PRIMARY KEY (event_id)
);
CREATE INDEX IF NOT EXISTS idx_kasset_event_asset ON ecos_knowledge.ecos_knowledge_asset_event (asset_id, event_time DESC);
COMMENT ON TABLE ecos_knowledge.ecos_knowledge_asset_event IS 'V385(TASK-005): 生命周期事件——所有状态迁移必须留痕（操作者/原因/触发源）';

CREATE TABLE IF NOT EXISTS ecos_knowledge.ecos_knowledge_asset_relation (
    id            varchar(64) NOT NULL,
    upstream_id   varchar(64) NOT NULL,
    downstream_id varchar(64) NOT NULL,
    relation_type varchar(32) NOT NULL,
    create_time   timestamp without time zone NOT NULL DEFAULT now(),
    CONSTRAINT ecos_knowledge_asset_relation_pkey PRIMARY KEY (id),
    CONSTRAINT uk_kasset_relation UNIQUE (upstream_id, downstream_id, relation_type)
);
CREATE INDEX IF NOT EXISTS idx_kasset_rel_down ON ecos_knowledge.ecos_knowledge_asset_relation (downstream_id);
COMMENT ON TABLE ecos_knowledge.ecos_knowledge_asset_relation IS 'V385(TASK-004/012): 资产血缘——DERIVED_FROM/REFERENCES/DEPENDS_ON';

-- ═══════════ 6. 图谱溯源与质量列（TASK-007）═══════════
ALTER TABLE ecos_knowledge.graph_node ADD COLUMN IF NOT EXISTS source_doc_id varchar(64);
ALTER TABLE ecos_knowledge.graph_node ADD COLUMN IF NOT EXISTS quality_status varchar(32) NOT NULL DEFAULT 'UNCHECKED';
ALTER TABLE ecos_knowledge.graph_edge ADD COLUMN IF NOT EXISTS source_doc_id varchar(64);
ALTER TABLE ecos_knowledge.graph_edge ADD COLUMN IF NOT EXISTS quality_status varchar(32) NOT NULL DEFAULT 'UNCHECKED';
COMMENT ON COLUMN ecos_knowledge.graph_node.source_doc_id IS 'V385(TASK-007): 抽取来源文档 kb_doc.doc_id';
COMMENT ON COLUMN ecos_knowledge.graph_edge.source_doc_id IS 'V385(TASK-007): 抽取来源文档 kb_doc.doc_id';

-- ═══════════ 7. 文档切块版本分离（TASK-006）═══════════
ALTER TABLE ecos_knowledge.kb_doc_chunk ADD COLUMN IF NOT EXISTS doc_version integer NOT NULL DEFAULT 1;
COMMENT ON COLUMN ecos_knowledge.kb_doc_chunk.doc_version IS 'V385(TASK-006): 切块所属文档版本（文档更新后旧版本分块保留可追踪）';
