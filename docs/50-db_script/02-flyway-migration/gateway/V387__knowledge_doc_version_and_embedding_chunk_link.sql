-- V387__knowledge_doc_version_and_embedding_chunk_link.sql
-- TASK-006（2026-12-03）：文档向量知识生命周期。
--
-- 链路：Document → DocumentVersion → Chunk → Embedding → ExtractionRun → Candidate → PublishedKnowledge
--
-- 依据：
--   * kb_doc_chunk.doc_version 已在 V385 补齐（切块所属文档版本）；
--   * 本脚本补两处缺口：
--     1) 文档版本表 ecos_knowledge.kb_doc_version —— 文档与版本分离，
--        文档更新（重新上传/重新解析）登记新版本，旧版本行保留可追踪；
--     2) knowledge_embedding.chunk_id —— 向量可反查 Chunk（此前只有 document_id + chunk_index）。

CREATE TABLE IF NOT EXISTS ecos_knowledge.kb_doc_version (
    id              VARCHAR(36)  NOT NULL PRIMARY KEY,
    doc_id          VARCHAR(36)  NOT NULL,
    version_no      INTEGER      NOT NULL,
    object_key      VARCHAR(512),
    original_file_name VARCHAR(512),
    content_hash    VARCHAR(64),
    parse_status    VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    chunk_count     INTEGER      NOT NULL DEFAULT 0,
    vector_count    INTEGER      NOT NULL DEFAULT 0,
    domain          VARCHAR(64),
    is_current      BOOLEAN      NOT NULL DEFAULT TRUE,
    create_time     TIMESTAMP    NOT NULL DEFAULT now(),
    create_by       VARCHAR(64),
    CONSTRAINT uq_kb_doc_version UNIQUE (doc_id, version_no)
);

COMMENT ON TABLE  ecos_knowledge.kb_doc_version IS 'V387(TASK-006): 文档版本（文档与版本分离；旧版本保留可追踪）';
COMMENT ON COLUMN ecos_knowledge.kb_doc_version.is_current IS '是否当前版本；新版本登记时旧行置 FALSE';
COMMENT ON COLUMN ecos_knowledge.kb_doc_version.content_hash IS '原文内容哈希（重新解析判定是否同一内容）';

CREATE INDEX IF NOT EXISTS idx_kb_doc_version_doc ON ecos_knowledge.kb_doc_version (doc_id, version_no DESC);

ALTER TABLE ecos_knowledge.knowledge_embedding ADD COLUMN IF NOT EXISTS chunk_id VARCHAR(36);
COMMENT ON COLUMN ecos_knowledge.knowledge_embedding.chunk_id IS 'V387(TASK-006): 所属切块 ID（可反查 Chunk→文档版本；历史行 NULL 表示迁移前数据）';
COMMENT ON COLUMN ecos_knowledge.knowledge_embedding.embedding_model IS 'V387(TASK-006): 向量模型版本（Embedding 必须可反查模型版本）';

CREATE INDEX IF NOT EXISTS idx_kbe_chunk ON ecos_knowledge.knowledge_embedding (chunk_id);
