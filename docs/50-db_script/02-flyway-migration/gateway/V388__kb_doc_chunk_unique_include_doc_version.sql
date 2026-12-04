-- V388__kb_doc_chunk_unique_include_doc_version.sql
-- TASK-006（2026-12-03）：切块唯一约束补 doc_version。
--
-- 缺陷实查（KnowledgeDocVersionPgTest 真实 PG 复现）：
--   原唯一约束 uniq_kb_doc_chunk_doc_idx 仅含 (doc_id, chunk_index)，
--   文档登记 v2 后无法插入同为 chunk_index=0 的新版本切块（DuplicateKey），
--   「文档与版本分离」在结构上不可实现。
-- 修复：唯一键扩为 (doc_id, doc_version, chunk_index)。

DROP INDEX IF EXISTS ecos_knowledge.uniq_kb_doc_chunk_doc_idx;

CREATE UNIQUE INDEX IF NOT EXISTS uniq_kb_doc_chunk_doc_ver_idx
    ON ecos_knowledge.kb_doc_chunk (doc_id, doc_version, chunk_index);

COMMENT ON INDEX ecos_knowledge.uniq_kb_doc_chunk_doc_ver_idx IS
    'V388(TASK-006): 切块唯一键含文档版本（同文档不同版本可同 chunk_index 共存）';
