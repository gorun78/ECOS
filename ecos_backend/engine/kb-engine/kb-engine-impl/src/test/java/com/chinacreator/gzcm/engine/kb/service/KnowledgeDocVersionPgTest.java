package com.chinacreator.gzcm.engine.kb.service;

import com.chinacreator.gzcm.engine.kb.dao.KbDocVersionDao;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TASK-006 验收测试 — 文档版本生命周期（真实 PG）。
 *
 * 断言：A1 版本登记/退位（同文档仅一行 is_current）；A2 失效向量识别
 * （旧版本 chunk 上的向量被列出，当前版本不误报）；A3 历史向量无 chunk_id
 * 时按 (document_id, chunk_index) 解析归属（迁移前数据兼容）。
 * 每个用例独立 docId（零共享状态）。
 */
class KnowledgeDocVersionPgTest {

    private static JdbcTemplate jdbc;

    static boolean pgAvailable() {
        try (var c = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres")) {
            return c.isValid(2);
        } catch (Exception e) {
            System.out.println("[KnowledgeDocVersionPgTest] PG 不可达，整类跳过: " + e.getMessage());
            return false;
        }
    }

    static class RealDaoTest extends KbDocVersionDao {
        RealDaoTest(JdbcTemplate jt) {
            this.jdbcTemplate = jt;
        }
    }

    static KnowledgeDocVersionService service() {
        return new KnowledgeDocVersionService(new RealDaoTest(jdbc));
    }

    private static String newDocId() {
        return "kdoc-t006-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static void cleanup(String doc) {
        jdbc.update("DELETE FROM ecos_knowledge.knowledge_embedding WHERE document_id = ?", doc);
        jdbc.update("DELETE FROM ecos_knowledge.kb_doc_chunk WHERE doc_id = ?", doc);
        jdbc.update("DELETE FROM ecos_knowledge.kb_doc_version WHERE doc_id = ?", doc);
    }

    @BeforeAll
    static void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:postgresql://127.0.0.1:5432/sys_man", "postgres", "postgres"));
    }

    @AfterAll
    static void tearDown() {
        if (jdbc != null) {
            jdbc.update("DELETE FROM ecos_knowledge.knowledge_embedding WHERE document_id LIKE 'kdoc-t006-%'");
            jdbc.update("DELETE FROM ecos_knowledge.kb_doc_chunk WHERE doc_id LIKE 'kdoc-t006-%'");
            jdbc.update("DELETE FROM ecos_knowledge.kb_doc_version WHERE doc_id LIKE 'kdoc-t006-%'");
        }
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("版本登记/退位：v1→v2 后仅 v2 为 is_current（旧版本保留）")
    void registerVersionDemotesPrevious() {
        String doc = newDocId();
        try {
            KnowledgeDocVersionService svc = service();
            Map<String, Object> r1 = svc.registerNewVersion(doc, "obj/a.pdf", "a.pdf", "hash-1", "legal", "admin");
            assertEquals(0, r1.get("previousVersion"));
            assertEquals(1, r1.get("currentVersion"));

            Map<String, Object> r2 = svc.registerNewVersion(doc, "obj/a-v2.pdf", "a.pdf", "hash-2", "legal", "admin");
            assertEquals(1, r2.get("previousVersion"));
            assertEquals(2, r2.get("currentVersion"));

            var versions = svc.versions(doc, 10);
            assertEquals(2, versions.size(), "旧版本必须保留可追踪");
            long currentCount = versions.stream().filter(v -> Boolean.TRUE.equals(v.get("is_current"))).count();
            assertEquals(1, currentCount, "同文档必须只有一行 is_current");
            assertEquals(2, ((Number) versions.get(0).get("version_no")).intValue(), "倒序首行 = 最新版本");
        } finally {
            cleanup(doc);
        }
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("失效向量识别：旧版本 chunk 的向量被列出，当前版本的向量不误报")
    void staleEmbeddingDetection() {
        String doc = newDocId();
        try {
            KnowledgeDocVersionService svc = service();
            svc.registerNewVersion(doc, "obj/b.pdf", "b.pdf", "h1", "legal", "admin");
            jdbc.update("INSERT INTO ecos_knowledge.kb_doc_chunk (id, doc_id, source, chunk_index, content, doc_version, created_at) "
                    + "VALUES (?, ?, 'upload', 0, 'v1 content A', 1, now())", doc + "-c1", doc);
            jdbc.update("INSERT INTO ecos_knowledge.kb_doc_chunk (id, doc_id, source, chunk_index, content, doc_version, created_at) "
                    + "VALUES (?, ?, 'upload', 1, 'v1 content B', 1, now())", doc + "-c2", doc);
            jdbc.update("INSERT INTO ecos_knowledge.knowledge_embedding (id, document_id, chunk_id, chunk_index, content, embedding_model, created_at) "
                    + "VALUES (?, ?, ?, 0, 'v1 content A', 'text-embedding-v1', now())", doc + "-e1", doc, doc + "-c1");

            svc.registerNewVersion(doc, "obj/b-v2.pdf", "b.pdf", "h2", "legal", "admin");
            Map<String, Object> stale = svc.staleEmbeddings(doc);
            assertEquals(2, stale.get("currentVersion"));
            assertEquals(1, ((Number) stale.get("staleCount")).intValue(), "v1 vector must be stale");
            assertEquals(doc + "-e1",
                    ((Map<?, ?>) ((java.util.List<?>) stale.get("items")).get(0)).get("embedding_id"));

            jdbc.update("INSERT INTO ecos_knowledge.kb_doc_chunk (id, doc_id, source, chunk_index, content, doc_version, created_at) "
                    + "VALUES (?, ?, 'upload', 0, 'v2 content A', 2, now())", doc + "-c3", doc);
            jdbc.update("INSERT INTO ecos_knowledge.knowledge_embedding (id, document_id, chunk_id, chunk_index, content, embedding_model, created_at) "
                    + "VALUES (?, ?, ?, 0, 'v2 content A', 'text-embedding-v2', now())", doc + "-e2", doc, doc + "-c3");
            Map<String, Object> stale2 = svc.staleEmbeddings(doc);
            assertEquals(1, ((Number) stale2.get("staleCount")).intValue(),
                    "current version vector must not be flagged");
        } finally {
            cleanup(doc);
        }
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("历史向量无 chunk_id 时退按 (document_id, chunk_index) 解析归属（迁移前数据兼容）")
    void legacyEmbeddingWithoutChunkIdResolved() {
        String doc = newDocId();
        try {
            KnowledgeDocVersionService svc = service();
            svc.registerNewVersion(doc, "obj/c.pdf", "c.pdf", "h1", "legal", "admin");
            jdbc.update("INSERT INTO ecos_knowledge.kb_doc_chunk (id, doc_id, source, chunk_index, content, doc_version, created_at) "
                    + "VALUES (?, ?, 'upload', 0, 'legacy', 1, now())", doc + "-c1", doc);
            jdbc.update("INSERT INTO ecos_knowledge.knowledge_embedding (id, document_id, chunk_index, content, embedding_model, created_at) "
                    + "VALUES (?, ?, 0, 'legacy', 'text-embedding-v1', now())", doc + "-e1", doc);
            svc.registerNewVersion(doc, "obj/c-v2.pdf", "c.pdf", "h2", "legal", "admin");
            Map<String, Object> stale = svc.staleEmbeddings(doc);
            assertEquals(1, ((Number) stale.get("staleCount")).intValue(),
                    "legacy embedding without chunk_id must be resolved by (doc, chunk_index)");
        } finally {
            cleanup(doc);
        }
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("正文回放：当前版本 chunk 按 chunk_index 升序拼接，旧版本正文不混入")
    void docContentJoinsCurrentVersionChunks() {
        String doc = newDocId();
        try {
            KnowledgeDocVersionService svc = service();
            svc.registerNewVersion(doc, "obj/d.pdf", "d.pdf", "h1", "legal", "admin");
            jdbc.update("INSERT INTO ecos_knowledge.kb_doc_chunk (id, doc_id, source, chunk_index, content, doc_version, created_at) "
                    + "VALUES (?, ?, 'upload', 1, 'SECOND', 1, now())", doc + "-c2", doc);
            jdbc.update("INSERT INTO ecos_knowledge.kb_doc_chunk (id, doc_id, source, chunk_index, content, doc_version, created_at) "
                    + "VALUES (?, ?, 'upload', 0, 'FIRST', 1, now())", doc + "-c1", doc);
            svc.registerNewVersion(doc, "obj/d-v2.pdf", "d.pdf", "h2", "legal", "admin");
            jdbc.update("INSERT INTO ecos_knowledge.kb_doc_chunk (id, doc_id, source, chunk_index, content, doc_version, created_at) "
                    + "VALUES (?, ?, 'upload', 0, 'V2-A', 2, now())", doc + "-c3", doc);

            Map<String, Object> content = svc.docContent(doc);
            assertEquals(2, ((Number) content.get("versionNo")).intValue());
            assertEquals(1, ((Number) content.get("chunkCount")).intValue(), "旧版本 chunk 不混入正文");
            assertEquals("V2-A", content.get("content"));
        } finally {
            cleanup(doc);
        }
    }

    @Test
    @EnabledIf("pgAvailable")
    @DisplayName("正文回放：无版本行的存量文档回落 chunk 表最大版本，不返回假空")
    void docContentFallsBackWithoutVersionRows() {
        String doc = newDocId();
        try {
            jdbc.update("INSERT INTO ecos_knowledge.kb_doc_chunk (id, doc_id, source, chunk_index, content, doc_version, created_at) "
                    + "VALUES (?, ?, 'upload', 0, 'LEGACY-BODY', 1, now())", doc + "-c1", doc);
            jdbc.update("INSERT INTO ecos_knowledge.kb_doc_chunk (id, doc_id, source, chunk_index, content, doc_version, created_at) "
                    + "VALUES (?, ?, 'upload', 1, '+MORE', 1, now())", doc + "-c2", doc);

            Map<String, Object> content = service().docContent(doc);
            assertEquals(2, ((Number) content.get("chunkCount")).intValue());
            assertEquals("LEGACY-BODY\n\n+MORE", content.get("content"));
        } finally {
            cleanup(doc);
        }
    }
}
