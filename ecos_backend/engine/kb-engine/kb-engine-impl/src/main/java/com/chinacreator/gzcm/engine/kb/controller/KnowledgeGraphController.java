package com.chinacreator.gzcm.engine.kb.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.engine.kb.KnowledgeGraphService;
import com.chinacreator.gzcm.engine.kb.model.KnowledgeNode;
import com.chinacreator.gzcm.engine.kb.model.KnowledgeEdge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * 知识图谱查询 + 节点/关系 CRUD Controller（{@code /api/v1/knowledge/*g*}）。
 *
 * @group GRAPH
 */
@RestController
@RequestMapping("/api/v1/knowledge")
public class KnowledgeGraphController {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGraphController.class);

    @Autowired
    private KnowledgeGraphService kgService;

    /** TASK-007：图谱质量检查服务（只读治理端点）。 */
    @Autowired
    private com.chinacreator.gzcm.engine.kb.dao.KnowledgeGraphQualityDao graphQualityService;

    @GetMapping("/graph")
    public ApiResponse<Map<String, Object>> getGraph(
            @RequestParam(required = false) String domain,
            @RequestParam(required = false) List<String> categoryIds,
            @RequestParam(required = false) Integer limit) {
        try {
            // PMO-C T3: categoryIds 为空 = 全量（与既有行为一致）；非空 = 按分类白名单过滤
            // TASK-003：limit 节点上限（≤0/null = 全量；硬上限 2000，服务端截断 + 悬空边裁剪）
            Map<String, Object> graph = kgService.getGraph(domain, categoryIds, limit);
            return ApiResponse.success(graph);
        } catch (Exception e) {
            log.error("Failed to fetch knowledge graph: {}", e.getMessage(), e);
            return ApiResponse.internalError("图谱数据获取失败");
        }
    }

    @GetMapping("/nodes/{id}")
    public ApiResponse<Map<String, Object>> getNode(@PathVariable String id) {
        Map<String, Object> detail = kgService.getNodeDetail(id);
        if (detail == null) return ApiResponse.notFound("Node " + id + " not found");
        return ApiResponse.success(detail);
    }

    @GetMapping("/search")
    public ApiResponse<List<KnowledgeNode>> search(@RequestParam String q) {
        return ApiResponse.success(kgService.search(q));
    }

    @GetMapping("/path")
    public ApiResponse<Map<String, Object>> getShortestPath(
            @RequestParam("s") String sourceNodeId,
            @RequestParam("t") String targetNodeId) {
        if (sourceNodeId == null || sourceNodeId.isEmpty()) {
            return ApiResponse.badRequest("Missing param s (sourceNodeId)");
        }
        if (targetNodeId == null || targetNodeId.isEmpty()) {
            return ApiResponse.badRequest("Missing param t (targetNodeId)");
        }
        return ApiResponse.success(kgService.getShortestPath(sourceNodeId, targetNodeId));
    }

    @GetMapping("/neighbors/{id}")
    public ApiResponse<Map<String, Object>> getNeighbors(
            @PathVariable String id,
            @RequestParam(defaultValue = "1") int d) {
        if (d < 1) d = 1;
        if (d > 5) d = 5;
        return ApiResponse.success(kgService.getNeighbors(id, d));
    }

    @PostMapping("/nodes")
    public ApiResponse<KnowledgeNode> createNode(@RequestBody Map<String, Object> body) {
        if (body == null) {
            return ApiResponse.badRequest("请求体不能为空");
        }
        String label = body.get("label") instanceof String s ? s.trim() : "";
        if (label.isEmpty()) {
            return ApiResponse.badRequest("label 不能为空");
        }
        String nodeType = (String) body.getOrDefault("nodeType", "Concept");
        String description = (String) body.getOrDefault("description", "");
        String propertiesJson = body.containsKey("properties") ? body.get("properties").toString() : "{}";
        KnowledgeNode node = kgService.createNode(label, nodeType, description, propertiesJson);
        log.info("Knowledge node created: {} [{}]", node.getId(), label);
        return ApiResponse.success(node);
    }

    @PostMapping("/edges")
    public ApiResponse<KnowledgeEdge> createEdge(@RequestBody Map<String, Object> body) {
        if (body == null) {
            return ApiResponse.badRequest("请求体不能为空");
        }
        String sourceNodeId = body.get("sourceNodeId") instanceof String s ? s.trim() : null;
        String targetNodeId = body.get("targetNodeId") instanceof String s ? s.trim() : null;
        if (sourceNodeId == null || sourceNodeId.isEmpty()) {
            return ApiResponse.badRequest("sourceNodeId 不能为空");
        }
        if (targetNodeId == null || targetNodeId.isEmpty()) {
            return ApiResponse.badRequest("targetNodeId 不能为空");
        }
        String relationship = (String) body.getOrDefault("relationship", "related_to");
        Double weight = body.containsKey("weight") && body.get("weight") instanceof Number n
                ? n.doubleValue() : 1.0;
        KnowledgeEdge edge = kgService.createEdge(sourceNodeId, targetNodeId, relationship, weight);
        log.info("Knowledge edge created: {} [{}]-[{}]->[{}]", edge.getId(), sourceNodeId, relationship, targetNodeId);
        return ApiResponse.success(edge);
    }

    @GetMapping("/source")
    public ApiResponse<Map<String, Object>> getDataSource() {
        Map<String, Object> info = new LinkedHashMap<>();
        String source = kgService.getDataSource();
        info.put("source", source);
        info.put("status", source.startsWith("PostgreSQL") ? "ok" : "degraded");
        return ApiResponse.success(info);
    }

    /**
     * TASK-007（2026-12-03）：图谱质量检查（孤立节点/悬空边/未挂类型/重复标签/
     * 版本落后/不可追溯），返回逐项计数与样本（只读治理端点）。
     */
    @GetMapping("/graph/quality")
    public ApiResponse<Map<String, Object>> graphQuality(
            @RequestParam(required = false) String domain) {
        try {
            return ApiResponse.success(graphQualityService.check(domain));
        } catch (Exception e) {
            log.error("图谱质量检查失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("图谱质量检查失败");
        }
    }

    /** TASK-007：本体版本变化影响识别（版本落后的图实例清单）。 */
    @GetMapping("/graph/ontology-impact")
    public ApiResponse<Map<String, Object>> ontologyVersionImpact(
            @RequestParam String ontologyId) {
        try {
            return ApiResponse.success(graphQualityService.ontologyVersionImpact(ontologyId));
        } catch (Exception e) {
            log.error("本体版本影响识别失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("本体版本影响识别失败");
        }
    }
}