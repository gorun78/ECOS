package com.chinacreator.gzcm.engine.kb.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.engine.kb.service.KnowledgeDocVersionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * TASK-006（2026-12-03）— 文档版本生命周期端点。
 *
 * <ul>
 *   <li>POST /api/v1/knowledge/docs/{docId}/versions                  — 登记新版本（旧版本退位）</li>
 *   <li>GET  /api/v1/knowledge/docs/{docId}/versions                  — 版本列表（倒序）</li>
 *   <li>GET  /api/v1/knowledge/docs/{docId}/stale-embeddings          — 失效向量识别</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/knowledge/docs")
public class KnowledgeDocVersionController {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeDocVersionController.class);

    private final KnowledgeDocVersionService service;

    public KnowledgeDocVersionController(KnowledgeDocVersionService service) {
        this.service = service;
    }

    @PostMapping("/{docId}/versions")
    public ApiResponse<Map<String, Object>> registerVersion(
            @PathVariable String docId, @RequestBody(required = false) Map<String, Object> body) {
        try {
            Map<String, Object> b = body == null ? Map.of() : body;
            return ApiResponse.success(service.registerNewVersion(
                    docId,
                    str(b.get("objectKey")),
                    str(b.get("originalFileName")),
                    str(b.get("contentHash")),
                    str(b.get("domain")),
                    str(b.get("operator"))));
        } catch (Exception e) {
            log.error("文档版本登记失败: docId={}, {}", docId, e.getMessage(), e);
            return ApiResponse.internalError("版本登记失败");
        }
    }

    @GetMapping("/{docId}/versions")
    public ApiResponse<List<Map<String, Object>>> listVersions(
            @PathVariable String docId, @RequestParam(value = "limit", defaultValue = "20") int limit) {
        try {
            return ApiResponse.success(service.versions(docId, limit));
        } catch (Exception e) {
            log.error("版本列表失败: docId={}, {}", docId, e.getMessage(), e);
            return ApiResponse.internalError("版本列表失败");
        }
    }

    @GetMapping("/{docId}/stale-embeddings")
    public ApiResponse<Map<String, Object>> staleEmbeddings(@PathVariable String docId) {
        try {
            return ApiResponse.success(service.staleEmbeddings(docId));
        } catch (Exception e) {
            log.error("失效向量识别失败: docId={}, {}", docId, e.getMessage(), e);
            return ApiResponse.internalError("失效向量识别失败");
        }
    }

    /**
     * 当前版本文档正文（V394 补接：Wiki 预览正文源）。
     *
     * <p>数据源 = {@code kb_doc_chunk} 当前版本切块拼接（解析管道产物，非再次调用解析器）。
     * 无切块 ⇒ content 空串 + chunkCount=0，调用方按「尚未解析出正文」渲染，禁编造。</p>
     */
    @GetMapping("/{docId}/content")
    public ApiResponse<Map<String, Object>> content(@PathVariable String docId) {
        try {
            return ApiResponse.success(service.docContent(docId));
        } catch (Exception e) {
            log.error("文档正文读取失败: docId={}, {}", docId, e.getMessage(), e);
            return ApiResponse.internalError("文档正文读取失败");
        }
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
