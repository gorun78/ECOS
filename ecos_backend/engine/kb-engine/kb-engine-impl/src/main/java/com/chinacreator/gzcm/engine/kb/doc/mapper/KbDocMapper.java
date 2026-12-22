package com.chinacreator.gzcm.engine.kb.doc.mapper;

import com.chinacreator.gzcm.engine.kb.doc.model.KbDoc;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 非结构化文档过渡表 Mapper（A3，表 {@code ecos_knowledge.kb_doc}）。
 */
@Mapper
public interface KbDocMapper {

    /**
     * 幂等 upsert 文档行（按 doc_id 主键；重复 ingest 不产生重复行）。
     */
    @Insert("INSERT INTO ecos_knowledge.kb_doc "
            + "(doc_id, source, original_file_name, object_key, content_type, size_bytes, "
            + " parse_status, chunk_size, chunk_overlap, chunk_count, created_at, updated_at) "
            + "VALUES (#{docId}, #{source}, #{originalFileName}, #{objectKey}, #{contentType}, #{sizeBytes}, "
            + " #{parseStatus}, #{chunkSize}, #{chunkOverlap}, #{chunkCount}, NOW(), NOW()) "
            + "ON CONFLICT (doc_id) DO UPDATE SET "
            + " source = EXCLUDED.source, original_file_name = EXCLUDED.original_file_name, "
            + " object_key = EXCLUDED.object_key, content_type = EXCLUDED.content_type, "
            + " size_bytes = EXCLUDED.size_bytes, parse_status = EXCLUDED.parse_status, "
            + " chunk_size = EXCLUDED.chunk_size, chunk_overlap = EXCLUDED.chunk_overlap, "
            + " chunk_count = EXCLUDED.chunk_count, updated_at = NOW()")
    int upsert(KbDoc doc);

    /**
     * 更新状态机字段（含失败原因与解析文本资源定位）。
     */
    @Update("UPDATE ecos_knowledge.kb_doc SET parse_status = #{parseStatus}, "
            + " chunk_count = #{chunkCount}, text_source_path = #{textSourcePath}, "
            + " error_message = #{errorMessage}, updated_at = NOW() "
            + "WHERE doc_id = #{docId}")
    int updateStatus(@Param("docId") String docId,
                     @Param("parseStatus") String parseStatus,
                     @Param("chunkCount") Integer chunkCount,
                     @Param("textSourcePath") String textSourcePath,
                     @Param("errorMessage") String errorMessage);

    /**
     * 按 doc_id 查询文档（含状态）。V394：软删行不可见（重放腿据此 404）。
     *
     * <p>列显式 {@code AS "camelCase"} 别名：runtime-core 的 MyBatisConfig 手工构造
     * Configuration 时未开启 mapUnderscoreToCamelCase（yml 配置在该工厂下不生效），
     * 依赖自动驼峰映射会使 KbDoc 字段全读成 null（GET /ingest/documents 实测复现）。
     * 与 MasterDataCompletenessMapper 同型处置，不全局改配置以避老实体回归。</p>
     */
    @Select("SELECT doc_id AS \"docId\", source, original_file_name AS \"originalFileName\", "
            + " object_key AS \"objectKey\", content_type AS \"contentType\", size_bytes AS \"sizeBytes\", "
            + " parse_status AS \"parseStatus\", chunk_size AS \"chunkSize\", chunk_overlap AS \"chunkOverlap\", "
            + " chunk_count AS \"chunkCount\", text_source_path AS \"textSourcePath\", "
            + " error_message AS \"errorMessage\", created_at AS \"createdAt\", updated_at AS \"updatedAt\" "
            + "FROM ecos_knowledge.kb_doc WHERE doc_id = #{docId} AND is_deleted = 0")
    KbDoc findById(@Param("docId") String docId);

    /** 接入记录分页列表（#146z 契约行 {@code GET /api/v1/knowledge/ingest/documents}）。
     *
     * <p>{@code status} 为真谓词（null/空 = 全部状态），按 {@code updated_at} 倒序；
     * 只读 {@code ecos_knowledge.kb_doc} 在册列，不合成字段。列别名理由见 {@link #findById}。</p>
     */
    @Select("<script>"
            + "SELECT doc_id AS \"docId\", source, original_file_name AS \"originalFileName\", "
            + " object_key AS \"objectKey\", content_type AS \"contentType\", size_bytes AS \"sizeBytes\", "
            + " parse_status AS \"parseStatus\", chunk_size AS \"chunkSize\", chunk_overlap AS \"chunkOverlap\", "
            + " chunk_count AS \"chunkCount\", text_source_path AS \"textSourcePath\", "
            + " error_message AS \"errorMessage\", created_at AS \"createdAt\", updated_at AS \"updatedAt\" "
            + "FROM ecos_knowledge.kb_doc "
            + "<where>"
            + "  is_deleted = 0"
            + "  <if test=\"status != null and status != ''\"> AND parse_status = #{status} </if>"
            + "</where>"
            + "ORDER BY updated_at DESC, doc_id ASC "
            + "LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    List<KbDoc> listByStatus(@Param("status") String status,
                             @Param("limit") int limit,
                             @Param("offset") int offset);

    /** 接入记录总数（与 {@link #listByStatus} 同谓词口径，供分页 {@code total}）。 */
    @Select("<script>"
            + "SELECT COUNT(*) FROM ecos_knowledge.kb_doc "
            + "<where>"
            + "  is_deleted = 0"
            + "  <if test=\"status != null and status != ''\"> AND parse_status = #{status} </if>"
            + "</where>"
            + "</script>")
    long countByStatus(@Param("status") String status);

    /** V394：软删文档行（is_deleted=1 + deleted_at；行保留可追溯）。 */
    @Update("UPDATE ecos_knowledge.kb_doc SET is_deleted = 1, deleted_at = NOW(), updated_at = NOW() "
            + "WHERE doc_id = #{docId} AND is_deleted = 0")
    int softDelete(@Param("docId") String docId);

    /** V394：删除文档全部分块（向量由 embedding 清理腿同批执行）。 */
    @Delete("DELETE FROM ecos_knowledge.kb_doc_chunk WHERE doc_id = #{docId}")
    int deleteChunksByDocId(@Param("docId") String docId);

    /**
     * 按知识库（{@code domain} 列）聚合的真实统计行（Context Builder KNOWLEDGE_BASE reader 用）。
     *
     * <p>只读在册列，不合成字段：{@code base_id}=domain；{@code doc_count} 文档数；
     * {@code chunk_total} 已产出的分块总数；{@code last_updated} 该库内最新一次更新时间
     * （作用域版本口径，与其它 reader 的 updatedAt 语义一致）。</p>
     *
     * <p>返回 {@code domain} 为空串/空值的历史行归入 {@code default} 库，与库列表端点口径一致。</p>
     */
    @Select("SELECT COALESCE(NULLIF(TRIM(domain), ''), 'default') AS base_id, "
            + " COUNT(*) AS doc_count, "
            + " COALESCE(SUM(chunk_count), 0) AS chunk_total, "
            + " MAX(updated_at) AS last_updated "
            + "FROM ecos_knowledge.kb_doc "
            + "GROUP BY COALESCE(NULLIF(TRIM(domain), ''), 'default') "
            + "ORDER BY base_id")
    List<java.util.Map<String, Object>> groupByBase();

    /**
     * 单个知识库（{@code domain} 列）的真实统计；库内无文档时返回 {@code null}（调用方据 404 语义处理）。
     */
    @Select("SELECT COALESCE(NULLIF(TRIM(domain), ''), 'default') AS base_id, "
            + " COUNT(*) AS doc_count, "
            + " COALESCE(SUM(chunk_count), 0) AS chunk_total, "
            + " MAX(updated_at) AS last_updated "
            + "FROM ecos_knowledge.kb_doc "
            + "WHERE COALESCE(NULLIF(TRIM(domain), ''), 'default') = #{baseId} "
            + "GROUP BY COALESCE(NULLIF(TRIM(domain), ''), 'default')")
    java.util.Map<String, Object> statByBase(@Param("baseId") String baseId);
}
