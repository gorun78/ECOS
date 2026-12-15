package com.chinacreator.gzcm.engine.data.dao;

import com.chinacreator.gzcm.common.exception.BusinessException;
import com.chinacreator.gzcm.common.exception.ValidationException;
import com.chinacreator.gzcm.runtime.access.document.DocumentChunk;
import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Data-access for the pipeline execution domain:
 * DW-layer doc/doc_chunk upsert and status, TRANSFORM_SQL execution, OUTPUT_OBJECT batch insert.
 */
@Repository
public class PipelineExecutionDao extends JdbcTemplateDaoSupport {

    public static final String DW_DOC_TABLE = "ecos_dw.doc";
    public static final String DW_DOC_CHUNK_TABLE = "ecos_dw.doc_chunk";
    public static final String DW_ACTOR = "pipeline";

    /** 文档行 upsert（queued）：同 doc_id 重解析走 ON CONFLICT，不产生重复行。 */
    public void upsertDocQueued(String docId, String source, String fileName, String objectKey,
                                String contentType, long sizeBytes) {
        jdbcTemplate.update(
                "INSERT INTO " + DW_DOC_TABLE + " (id, doc_id, source, original_file_name, object_key, "
                        + "content_type, size_bytes, parse_status, chunk_count, create_time, update_time, "
                        + "create_by, update_by, is_deleted) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, 'queued', 0, NOW(), NOW(), ?, ?, FALSE) "
                        + "ON CONFLICT (doc_id) DO UPDATE SET source = EXCLUDED.source, "
                        + "original_file_name = EXCLUDED.original_file_name, object_key = EXCLUDED.object_key, "
                        + "content_type = EXCLUDED.content_type, size_bytes = EXCLUDED.size_bytes, "
                        + "parse_status = 'queued', error_message = NULL, chunk_count = 0, "
                        + "update_time = NOW(), update_by = EXCLUDED.update_by, is_deleted = FALSE",
                newId(), docId, source, fileName, objectKey, contentType, sizeBytes, DW_ACTOR, DW_ACTOR);
    }

    /** 文档状态流转（parsing/extracting）。 */
    public void updateDocStatus(String docId, String status) {
        jdbcTemplate.update("UPDATE " + DW_DOC_TABLE + " SET parse_status = ?, error_message = NULL, "
                + "update_time = NOW(), update_by = ? WHERE doc_id = ? AND is_deleted = FALSE",
                status, DW_ACTOR, docId);
    }

    /** 文档终态 done（记录分块数与解析完成时间）。 */
    public void markDocDone(String docId, int chunkCount) {
        jdbcTemplate.update("UPDATE " + DW_DOC_TABLE + " SET parse_status = 'done', chunk_count = ?, "
                + "parsed_at = NOW(), error_message = NULL, update_time = NOW(), update_by = ? "
                + "WHERE doc_id = ? AND is_deleted = FALSE",
                chunkCount, DW_ACTOR, docId);
    }

    /** 文档落 failed 终态；此处失败仅告警，不覆盖原始异常。 */
    public void markDocFailed(String docId, String errorMessage) {
        jdbcTemplate.update("UPDATE " + DW_DOC_TABLE + " SET parse_status = 'failed', error_message = ?, "
                + "update_time = NOW(), update_by = ? WHERE doc_id = ? AND is_deleted = FALSE",
                truncateForColumn(errorMessage, 2000), DW_ACTOR, docId);
    }

    /** 批量 upsert 分块（同 (doc_id, chunk_index) 走 ON CONFLICT，重解析不产生重复行）。 */
    public void insertDocChunks(String docId, List<DocumentChunk> chunks) {
        String sql = "INSERT INTO " + DW_DOC_CHUNK_TABLE + " (id, chunk_id, doc_id, chunk_index, content, "
                + "char_start, char_end, metadata, status, create_time, update_time, create_by, update_by, is_deleted) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, '{}'::jsonb, 'active', NOW(), NOW(), ?, ?, FALSE) "
                + "ON CONFLICT (doc_id, chunk_index) DO UPDATE SET content = EXCLUDED.content, "
                + "char_start = EXCLUDED.char_start, char_end = EXCLUDED.char_end, status = 'active', "
                + "update_time = NOW(), update_by = EXCLUDED.update_by, is_deleted = FALSE";
        List<Object[]> batchArgs = new ArrayList<>(chunks.size());
        for (DocumentChunk chunk : chunks) {
            batchArgs.add(new Object[]{
                    newId(), deterministicChunkId(docId, chunk.chunkIndex()), docId, chunk.chunkIndex(),
                    chunk.content(), chunk.charStart(), chunk.charEnd(), DW_ACTOR, DW_ACTOR});
        }
        jdbcTemplate.batchUpdate(sql, batchArgs);
    }

    // ==================== TRANSFORM_SQL ====================

    /** TRANSFORM_SQL 查询类执行：返回结果行（服务层按行数回写）。 */
    public List<Map<String, Object>> transformQuery(String sql) {
        return jdbcTemplate.queryForList(sql);
    }

    /** TRANSFORM_SQL DML/DDL 类执行：返回受影响行数。 */
    public long transformUpdate(String sql) {
        return jdbcTemplate.update(sql);
    }

    /** `${input}` 占位符：TRANSFORM_SQL 引用上游行集时替换为会话临时表名。 */
    public static final String INPUT_PLACEHOLDER = "${input}";

    /**
     * TRANSFORM_SQL 带上游输入执行：上游行集装载进会话临时表，SQL 中的
     * {@code ${input}} 替换为该表名后执行，返回结果行。
     *
     * <p>全程在同一 JDBC 连接内完成（CREATE TEMP TABLE → 批量 INSERT → 查询 → DROP）：
     * 临时表是会话级的，跨连接不可见；连接池下若两步走不同连接会直接报「表不存在」。
     * 临时表不加 {@code ON COMMIT DROP}（autocommit 下建表语句自身提交即触发丢弃），
     * 由 finally 显式清理。
     */
    public List<Map<String, Object>> transformQueryOnRows(String sql, List<Map<String, Object>> inputRows) {
        if (!sql.contains(INPUT_PLACEHOLDER)) {
            return transformQuery(sql);
        }
        String tempTable = "tmp_pipe_input_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Set<String> columns = requireInputColumns(inputRows);
        String finalSql = sql.replace(INPUT_PLACEHOLDER, quoteIdent(tempTable));
        List<Map<String, Object>> out = jdbcTemplate.execute(
                (org.springframework.jdbc.core.ConnectionCallback<List<Map<String, Object>>>) con -> {
                    createAndFillTempTable(con, tempTable, columns, inputRows);
                    try (java.sql.Statement st = con.createStatement();
                         java.sql.ResultSet rs = st.executeQuery(finalSql)) {
                        return readRows(rs);
                    } finally {
                        dropTempTableQuietly(con, tempTable);
                    }
                });
        return out == null ? List.of() : out;
    }

    /**
     * TRANSFORM_SQL 带上游的 DML/DDL 执行（{@code ${input}} 未出现时与裸 update 等价）。
     */
    public long transformUpdateOnRows(String sql, List<Map<String, Object>> inputRows) {
        if (!sql.contains(INPUT_PLACEHOLDER)) {
            return transformUpdate(sql);
        }
        String tempTable = "tmp_pipe_input_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Set<String> columns = requireInputColumns(inputRows);
        String finalSql = sql.replace(INPUT_PLACEHOLDER, quoteIdent(tempTable));
        Integer affected = jdbcTemplate.execute(
                (org.springframework.jdbc.core.ConnectionCallback<Integer>) con -> {
                    createAndFillTempTable(con, tempTable, columns, inputRows);
                    try (java.sql.Statement st = con.createStatement()) {
                        return st.executeUpdate(finalSql);
                    } finally {
                        dropTempTableQuietly(con, tempTable);
                    }
                });
        return affected == null ? 0L : affected;
    }

    /** 占位符 SQL 必须有上游行，且行集列集非空（无列无法建表）。 */
    private static Set<String> requireInputColumns(List<Map<String, Object>> inputRows) {
        if (inputRows == null || inputRows.isEmpty()) {
            throw new ValidationException("sql",
                    "TRANSFORM_SQL: SQL 引用了 " + INPUT_PLACEHOLDER + " 但上游无数据行");
        }
        Set<String> columns = new LinkedHashSet<>(inputRows.get(0).keySet());
        if (columns.isEmpty()) {
            throw new ValidationException("sql",
                    "TRANSFORM_SQL: 上游行集无列（无法建立临时输入表）");
        }
        return columns;
    }

    /**
     * 按上游行集 Java 值类型推断临时表列类型（全列 TEXT 会让 `WHERE id = 1`
     * 报 `operator does not exist: text = integer`）。
     *
     * <p>推断规则：取该列所有非 null 值中「最具体」的 Java 类型 —— 全部 Number →
     * BIGINT（存在浮点则 DOUBLE PRECISION）；全部 Boolean → BOOLEAN；其余 → TEXT。
     */
    private static String inferColumnType(List<Map<String, Object>> rows, String column) {
        boolean seen = false;
        boolean allNumber = true;
        boolean hasFloating = false;
        boolean allBoolean = true;
        for (Map<String, Object> row : rows) {
            Object v = row.get(column);
            if (v == null) {
                continue;
            }
            seen = true;
            if (v instanceof Number) {
                allBoolean = false;
                if (v instanceof Float || v instanceof Double
                        || v instanceof java.math.BigDecimal) {
                    hasFloating = true;
                }
            } else if (v instanceof Boolean) {
                allNumber = false;
            } else {
                allNumber = false;
                allBoolean = false;
                break;
            }
        }
        if (!seen) {
            return "TEXT";
        }
        if (allNumber) {
            return hasFloating ? "DOUBLE PRECISION" : "BIGINT";
        }
        if (allBoolean) {
            return "BOOLEAN";
        }
        return "TEXT";
    }

    /** 单连接内建临时表并批量装载上游行（列类型按值推断，保留数值/布尔语义）。 */
    private static void createAndFillTempTable(java.sql.Connection con, String tempTable,
                                               Set<String> columns, List<Map<String, Object>> rows)
            throws java.sql.SQLException {
        String createSql = "CREATE TEMP TABLE " + quoteIdent(tempTable) + " ("
                + String.join(", ", columns.stream()
                        .map(c -> quoteIdent(c) + " " + inferColumnType(rows, c)).toList())
                + ")";
        try (java.sql.Statement st = con.createStatement()) {
            st.execute(createSql);
        }
        String insertSql = "INSERT INTO " + quoteIdent(tempTable) + " ("
                + String.join(", ", columns.stream().map(PipelineExecutionDao::quoteIdent).toList())
                + ") VALUES (" + String.join(", ", java.util.Collections.nCopies(columns.size(), "?")) + ")";
        try (java.sql.PreparedStatement ps = con.prepareStatement(insertSql)) {
            for (Map<String, Object> row : rows) {
                int i = 1;
                for (String c : columns) {
                    // setObject 保留原生类型（Number/Boolean/文本各归其位）
                    ps.setObject(i++, row.get(c));
                }
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** 显式清理临时表（失败不遮蔽主流程；表随会话回收兜底）。 */
    private static void dropTempTableQuietly(java.sql.Connection con, String tempTable) {
        try (java.sql.Statement st = con.createStatement()) {
            st.execute("DROP TABLE IF EXISTS " + quoteIdent(tempTable));
        } catch (Exception ignored) {
            // 会话结束时临时表自动回收，清理失败不影响主流程结果
        }
    }

    /** ResultSet → 行列表（列名取 label，值取原生对象）。 */
    private static List<Map<String, Object>> readRows(java.sql.ResultSet rs) throws java.sql.SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        java.sql.ResultSetMetaData md = rs.getMetaData();
        int n = md.getColumnCount();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= n; i++) {
                row.put(md.getColumnLabel(i), rs.getObject(i));
            }
            out.add(row);
        }
        return out;
    }

    // ==================== OUTPUT_OBJECT ====================

    /**
     * OUTPUT_OBJECT: 将 rows 列表逐行 INSERT 到目标表（列名取自 row 的 key）。
     *
     * <p>表名支持 {@code table} 或 {@code schema.table}（各段白名单校验后分别加引号）；
     * 列名一律白名单校验 + 加引号，防 SQL 注入（与 SINK 的 buildInsertSql 同口径）。
     */
    public long insertRows(String targetTable, List<Map<String, Object>> rows) {
        String safeTable = quoteQualifiedName(targetTable);
        long count = 0;
        for (Map<String, Object> row : rows) {
            StringBuilder cols = new StringBuilder();
            StringBuilder vals = new StringBuilder();
            List<Object> params = new ArrayList<>();
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                if (!cols.isEmpty()) {
                    cols.append(", ");
                    vals.append(", ");
                }
                cols.append(quoteIdent(entry.getKey()));
                vals.append("?");
                params.add(entry.getValue());
            }
            String sql = "INSERT INTO " + safeTable + " (" + cols + ") VALUES (" + vals + ")";
            jdbcTemplate.update(sql, params.toArray());
            count++;
        }
        return count;
    }

    /** 表名白名单：单段或 schema.table，各段 [A-Za-z_][A-Za-z0-9_]*，输出加引号后的限定名。 */
    private static String quoteQualifiedName(String qualified) {
        if (qualified == null || qualified.isBlank()) {
            throw new ValidationException("table", "目标表名不能为空");
        }
        String[] parts = qualified.split("\\.");
        if (parts.length > 2) {
            throw new BusinessException("非法表名（最多 schema.table 两段）: " + qualified);
        }
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (!part.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                throw new BusinessException("非法表名: " + qualified);
            }
            if (!sb.isEmpty()) {
                sb.append('.');
            }
            sb.append('"').append(part.toLowerCase(Locale.ROOT)).append('"');
        }
        return sb.toString();
    }

    /** 标识符加引号（内部双引号转义）。 */
    private static String quoteIdent(String ident) {
        return "\"" + ident.replace("\"", "\"\"") + "\"";
    }

    // ──────────────────────────────────────────────────────────────────
    // helpers
    // ──────────────────────────────────────────────────────────────────

    private static String newId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String deterministicChunkId(String docId, int chunkIndex) {
        return UUID.nameUUIDFromBytes((docId + "#" + chunkIndex).getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "");
    }

    /** 段落截断（防超列长）。 */
    private static String truncateForColumn(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
