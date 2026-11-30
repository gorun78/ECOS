-- ============================================================================
-- V373 — 知识向量列维度对齐部署嵌入模型（2026-11-28 · 演练 #16 活体修复）
-- ============================================================================
-- 问题（活体取证，演练记录 §十一 #16）：`ecos_knowledge.knowledge_embedding.embedding_vec`
--   由 V137 建为 `vector(1536)`（当时按 OpenAI text-embedding-3-small 规划），而本仓
--   部署形态的嵌入由内网 OpenAI 兼容网关提供（`llm.gateway.base-url`），其模型目录
--   （`GET /v1/models` 实测）中可用嵌入模型 `bge-large-zh-v1.5` / `Qwen3-Embedding-0.6B` /
--   `C2-Embedding` **一律输出 1024 维**，且均不支持 matryoshka 降/升维
--   （`dimensions=1536` 实测被上游 400 拒绝："does not support matryoshka representation"）。
--   写入侧 `KnowledgeVectorWriteService` 有维度门禁（不一致即跳过整条），
--   于是「配好网关也写不进向量」——这是 #16「向量化恒跳过」的第二层根因。
--
-- 处置：将 `embedding_vec` 维度对齐到 1024（与当前部署嵌入模型一致），并重建 HNSW 索引。
--   表内**零行**（实测 `count(*)=0`，`embedding_vec` 全 NULL），无数据损失、无需回填。
--   配对约束：`ecos.rag.embedding-dimension` 必须同批设为 1024（`ECOS_RAG_EMB_DIM`），
--   写入侧维度门禁才会放行；两侧不一致时写入侧仍按设计跳过并 log.warn，不会静默错位。
--
-- 回滚条件：若改回 1536 维模型（如公有云 text-embedding-3-small），须同时新增一枚
--   `ALTER COLUMN embedding_vec TYPE vector(1536)` 并清理既有 1024 维行（维度不可比），
--   且 `ECOS_RAG_EMB_DIM` 同步改回 1536。切勿只改一侧。
--
-- 纪律：IR03 只加不删（本脚本 ALTER TYPE，不 DROP 列/表；先例 V369 同型）；
--       ST07 归属 ecos_knowledge（水·K 引擎 schema）；
--       MC01/MC02/MC03 无关（无主键生成、无类型白名单新增、无 :: cast 取值）；
--       幂等：维度已是 1024 时 ALTER 无副作用；索引 IF NOT EXISTS / 先 DROP IF EXISTS 重建。
-- ============================================================================

-- 1) 维度对齐：vector(1536) → vector(1024)
ALTER TABLE ecos_knowledge.knowledge_embedding
    ALTER COLUMN embedding_vec TYPE vector(1024);

COMMENT ON COLUMN ecos_knowledge.knowledge_embedding.embedding_vec
    IS '向量列（V137 建 1536；V373 对齐部署嵌入模型改为 1024）。须与 ecos.rag.embedding-dimension 一致；不一致写入侧跳过并告警。';

-- 2) HNSW 索引随列维度重建（旧索引绑 1536 维表达式，改列后不可用）
DROP INDEX IF EXISTS ecos_knowledge.idx_knowledge_embedding_vec_hnsw;

CREATE INDEX IF NOT EXISTS idx_knowledge_embedding_vec_hnsw
    ON ecos_knowledge.knowledge_embedding
    USING hnsw (embedding_vec vector_cosine_ops);
