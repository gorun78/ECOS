package com.chinacreator.gzcm.engine.kb.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.chinacreator.gzcm.engine.kb.dao.KbDocVersionDao;
import org.springframework.stereotype.Service;

/**
 * TASK-006（2026-12-03）：文档版本生命周期服务。
 *
 * <p>能力：登记新版本（旧版本自动退位）、版本列表、失效向量识别。
 * 端点见 {@code KnowledgeDocVersionController}。</p>
 */
@Service
public class KnowledgeDocVersionService {

    private final KbDocVersionDao dao;

    public KnowledgeDocVersionService(KbDocVersionDao dao) {
        this.dao = dao;
    }

    /** 登记新版本并回填切块统计；返回新旧版本对照。 */
    public Map<String, Object> registerNewVersion(String docId, String objectKey, String originalFileName,
                                                  String contentHash, String domain, String operator) {
        int prev = dao.currentVersionNo(docId);
        int next = prev + 1;
        String id = "kdv-" + UUID.randomUUID().toString().substring(0, 18);
        dao.registerVersion(id, docId, next, objectKey, originalFileName, contentHash, domain, operator);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("docId", docId);
        out.put("previousVersion", prev);
        out.put("currentVersion", next);
        return out;
    }

    public List<Map<String, Object>> versions(String docId, int limit) {
        return dao.listVersions(docId, Math.min(Math.max(limit, 1), 100));
    }

    /** 失效向量识别（旧版本 chunk 上的向量）。 */
    public Map<String, Object> staleEmbeddings(String docId) {
        List<Map<String, Object>> stale = dao.findStaleEmbeddings(docId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("docId", docId);
        out.put("currentVersion", dao.currentVersionNo(docId));
        out.put("staleCount", stale.size());
        out.put("items", stale);
        return out;
    }

    /**
     * 当前版本文档正文（切块按 chunk_index 升序拼接，供 Wiki 预览回放）。
     *
     * @return {docId, versionNo, chunkCount, content}；无任何切块时 content 为空串、
     *         chunkCount=0（调用方据此渲染「尚未解析出正文」而非编造内容）
     */
    public Map<String, Object> docContent(String docId) {
        List<Map<String, Object>> chunks = dao.currentVersionChunks(docId);
        StringBuilder sb = new StringBuilder();
        Object version = null;
        for (Map<String, Object> c : chunks) {
            if (version == null) {
                version = c.get("doc_version");
            }
            Object text = c.get("content");
            if (text != null) {
                if (sb.length() > 0) {
                    sb.append("\n\n");
                }
                sb.append(text);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("docId", docId);
        out.put("versionNo", version == null ? dao.currentVersionNo(docId) : version);
        out.put("chunkCount", chunks.size());
        out.put("content", sb.toString());
        return out;
    }
}
