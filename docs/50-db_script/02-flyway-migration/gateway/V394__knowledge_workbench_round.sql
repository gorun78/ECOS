-- ============================================================================
-- V394 — 知识工作台重组（2026-12-18）
-- ============================================================================
-- 依据：知识工作台重组方案（四类知识全生命周期管理 · 6 平铺页）
--   * kb_doc 软删列（企业知识库删除 = 软删 + 向量清理，不物理删文档行）
--   * knowledge 组配置键扩容（自动草稿开关 / 检索缓存 TTL / RAG 缺省参数）
--
-- 口径：
--   * 播种值必须是真实消费方缺省（对齐 KnowledgeDocIngestService /
--     KnowledgeRetrievalServiceImpl / QueryEmbeddingHelper 的 @Value 缺省），
--     禁抄他类默认（V354/V356 教训）。
--   * sys_config 播种用逐行 INSERT...SELECT WHERE NOT EXISTS（同 V354/V306），
--     不用 ON CONFLICT（避免增长 Mc03TimeFormTest 的 PG 专有语法名录）。
--   * 存储类配置键（ontology.graph.neo4j.* / dw.storage.minio.*）已在
--     10_system_seed.sql 播种，本脚本不重复播种，仅由前端配置页只读展示。
--
-- 幂等：全部语句可重跑（ADD COLUMN IF NOT EXISTS / WHERE NOT EXISTS）。
-- 纪律：IR03 只加不删；MC01 主键应用侧指定；禁 DROP。
-- ============================================================================

-- ── 1. kb_doc 软删列（企业知识库删除语义） ──
ALTER TABLE ecos_knowledge.kb_doc ADD COLUMN IF NOT EXISTS is_deleted smallint NOT NULL DEFAULT 0;
ALTER TABLE ecos_knowledge.kb_doc ADD COLUMN IF NOT EXISTS deleted_at timestamp without time zone;

COMMENT ON COLUMN ecos_knowledge.kb_doc.is_deleted IS 'V394: 软删标志（1=已删；列表/检索/解析须过滤；行保留可追溯）';
COMMENT ON COLUMN ecos_knowledge.kb_doc.deleted_at IS 'V394: 软删时间（is_deleted=1 时非空）';

CREATE INDEX IF NOT EXISTS idx_kb_doc_not_deleted ON ecos_knowledge.kb_doc (parse_status) WHERE is_deleted = 0;

-- ── 2. knowledge 组配置键（4 键） ──
-- kb.cognitive.autodraft.enabled：场景运行成功自动生成认知资产草稿（默认关闭）
INSERT INTO sys_config (id, config_group, config_key, config_value, config_type, config_label, config_label_en, description, sort_order, status, default_value)
SELECT 'cfg-kb-cognitive-autodraft', 'knowledge', 'kb.cognitive.autodraft.enabled', 'false', 'boolean',
       '知识·认知资产自动草稿', 'Knowledge Cognitive Autodraft',
       '场景运行成功后自动生成认知资产 DRAFT 草稿（关闭时仅支持手动一键沉淀）。写入通道仍走认知域 12 态机，自动只到草稿态', 10, 'active', 'false'
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'kb.cognitive.autodraft.enabled');

-- kb.rag.cache-ttl-seconds：RAG 检索结果缓存 TTL（对齐 KnowledgeRetrievalServiceImpl 现行 30s）
INSERT INTO sys_config (id, config_group, config_key, config_value, config_type, config_label, config_label_en, description, sort_order, status, default_value)
SELECT 'cfg-kb-rag-cache-ttl', 'knowledge', 'kb.rag.cache-ttl-seconds', '30', 'int',
       '知识·RAG 缓存 TTL（秒）', 'Knowledge RAG Cache TTL (sec)',
       '对外检索结果缓存有效期（秒），经 runtime CacheKey 规范管理；standard 档进程内兜底，enterprise/ultimate 档走 Redis（归 runtime 底座）', 11, 'active', '30'
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'kb.rag.cache-ttl-seconds');

-- kb.retrieval.top-k：RAG 检索缺省 topK（对齐 KnowledgeRetrievalServiceImpl @Value 缺省 5）
INSERT INTO sys_config (id, config_group, config_key, config_value, config_type, config_label, config_label_en, description, sort_order, status, default_value)
SELECT 'cfg-kb-retrieval-topk', 'knowledge', 'kb.retrieval.top-k', '5', 'int',
       '知识·检索缺省 TopK', 'Knowledge Retrieval TopK',
       '语义检索缺省返回条数（请求未显式指定时生效）；受 embedding 模型与向量列维度约束', 12, 'active', '5'
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'kb.retrieval.top-k');

-- kb.retrieval.threshold：RAG 检索缺省相似度阈值（对齐 @Value 缺省 0.7）
INSERT INTO sys_config (id, config_group, config_key, config_value, config_type, config_label, config_label_en, description, sort_order, status, default_value)
SELECT 'cfg-kb-retrieval-threshold', 'knowledge', 'kb.retrieval.threshold', '0.7', 'float',
       '知识·检索相似度阈值', 'Knowledge Retrieval Threshold',
       '语义检索缺省相似度阈值（0~1，低于阈值不返回）；请求可显式覆盖', 13, 'active', '0.7'
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'kb.retrieval.threshold');
