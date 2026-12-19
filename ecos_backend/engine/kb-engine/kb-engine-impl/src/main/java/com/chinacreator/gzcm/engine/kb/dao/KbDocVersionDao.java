package com.chinacreator.gzcm.engine.kb.dao;

import java.util.List;
import java.util.Map;

import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.stereotype.Repository;

/**
 * TASK-006（2026-12-03）：文档版本生命周期 DAO（{@code ecos_knowledge.kb_doc_version}）。
 *
 * <p>职责：文档与版本分离 —— 每次重新上传/解析登记新版本，旧版本行保留；
 * 同文档仅一行 {@code is_current = TRUE}（newVersion 事务内切换）。</p>
 *
 * <p>另提供失效向量识别：{@code knowledge_embedding} 的 chunk 属于旧版本
 * （{@code kb_doc_chunk.doc_version < 当前版本}）或向量早于最新解析时间。</p>
 */
@Repository
public class KbDocVersionDao extends JdbcTemplateDaoSupport {

    private static final String T = "ecos_knowledge.kb_doc_version";

    /** 登记新版本：旧当前行置 FALSE，新行 is_current=TRUE（同一事务）。 */
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void registerVersion(String id, String docId, int versionNo, String objectKey,
                                String originalFileName, String contentHash, String domain, String operator) {
        jdbcTemplate.update("UPDATE " + T + " SET is_current = FALSE WHERE doc_id = ? AND is_current = TRUE", docId);
        jdbcTemplate.update(
                "INSERT INTO " + T + " (id, doc_id, version_no, object_key, original_file_name, content_hash, "
                        + "domain, is_current, create_time, create_by) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, TRUE, now(), ?)",
                id, docId, versionNo, objectKey, originalFileName, contentHash, domain, operator);
    }

    /** 当前版本号（无版本行返回 0）。 */
    public int currentVersionNo(String docId) {
        List<Integer> rows = jdbcTemplate.queryForList(
                "SELECT version_no FROM " + T + " WHERE doc_id = ? AND is_current = TRUE ORDER BY version_no DESC LIMIT 1",
                Integer.class, docId);
        return rows.isEmpty() ? 0 : rows.get(0);
    }

    /** 文档全部版本（倒序）。 */
    public List<Map<String, Object>> listVersions(String docId, int limit) {
        return jdbcTemplate.queryForList(
                "SELECT id, doc_id, version_no, object_key, original_file_name, content_hash, parse_status, "
                        + "chunk_count, vector_count, is_current, create_time, create_by "
                        + "FROM " + T + " WHERE doc_id = ? ORDER BY version_no DESC LIMIT ?",
                docId, limit);
    }

    /** 按版本查切块数 / 向量数（回填统计口径）。 */
    public int countChunks(String docId, int versionNo) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM ecos_knowledge.kb_doc_chunk WHERE doc_id = ? AND doc_version = ?",
                Integer.class, docId, versionNo);
        return n == null ? 0 : n;
    }

    /** 当前版本的切块正文（按 chunk_index 升序；预览回放用）。 */
    public List<Map<String, Object>> currentVersionChunks(String docId) {
        // V394 前入库的文档可能无版本行：回落到 chunk 表自身的最大 doc_version，
        // 避免对存量文档恒返回空（预览假空态）。
        return jdbcTemplate.queryForList(
                "SELECT chunk_index, content, char_start, char_end, doc_version "
                        + "FROM ecos_knowledge.kb_doc_chunk WHERE doc_id = ? AND doc_version = COALESCE("
                        + "  (SELECT MAX(v.version_no) FROM " + T + " v WHERE v.doc_id = ?),"
                        + "  (SELECT MAX(c2.doc_version) FROM ecos_knowledge.kb_doc_chunk c2 WHERE c2.doc_id = ?)) "
                        + "ORDER BY chunk_index ASC",
                docId, docId, docId);
    }

    /** 失效向量：向量所属 chunk 属于旧版本（doc_version &lt; 当前版本）。 */
    public List<Map<String, Object>> findStaleEmbeddings(String docId) {
        return jdbcTemplate.queryForList(
                "SELECT e.id AS embedding_id, e.chunk_id, c.id AS chunk_id_resolved, c.doc_version "
                        + "FROM ecos_knowledge.knowledge_embedding e "
                        + "JOIN ecos_knowledge.kb_doc_chunk c ON c.id = COALESCE(e.chunk_id, "
                        + "  (SELECT c2.id FROM ecos_knowledge.kb_doc_chunk c2 "
                        + "   WHERE c2.doc_id = e.document_id AND c2.chunk_index = e.chunk_index LIMIT 1)) "
                        + "WHERE c.doc_id = ? AND c.doc_version < ("
                        + "  SELECT MAX(v.version_no) FROM " + T + " v WHERE v.doc_id = ?)",
                docId, docId);
    }
}
