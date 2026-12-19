package com.chinacreator.gzcm.engine.kb.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.common.exception.ValidationException;
import com.chinacreator.gzcm.engine.kb.service.KnowledgeAssetRegistryService;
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
 * TASK-004/012 — 统一知识资产注册与血缘。
 *
 * <ul>
 *   <li>POST /api/v1/knowledge/registry/assets                  — 注册资产（幂等）</li>
 *   <li>GET  /api/v1/knowledge/registry/assets                  — 分页列表</li>
 *   <li>GET  /api/v1/knowledge/registry/assets/{assetId}        — 详情</li>
 *   <li>POST /api/v1/knowledge/registry/assets/{assetId}/links  — 登记血缘</li>
 *   <li>GET  /api/v1/knowledge/registry/assets/{assetId}/impact — 影响分析</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/knowledge/registry")
public class KnowledgeAssetRegistryController {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeAssetRegistryController.class);

    private final KnowledgeAssetRegistryService registryService;

    public KnowledgeAssetRegistryController(KnowledgeAssetRegistryService registryService) {
        this.registryService = registryService;
    }

    @PostMapping("/assets")
    public ApiResponse<Map<String, Object>> register(@RequestBody Map<String, Object> body) {
        try {
            return ApiResponse.success(registryService.register(
                    str(body, "assetType"), str(body, "assetName"), str(body, "domain"),
                    str(body, "sourceType"), str(body, "sourceId"), str(body, "ownerId")));
        } catch (ValidationException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("资产注册失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("注册失败");
        }
    }

    @GetMapping("/assets")
    public ApiResponse<List<Map<String, Object>>> list(
            @RequestParam(value = "assetType", required = false) String assetType,
            @RequestParam(value = "domain", required = false) String domain,
            @RequestParam(value = "pageNum", defaultValue = "1") int pageNum,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        try {
            return ApiResponse.success(registryService.list(assetType, domain, pageNum, pageSize));
        } catch (Exception e) {
            log.error("资产列表查询失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("查询失败");
        }
    }

    @GetMapping("/assets/{assetId}")
    public ApiResponse<Map<String, Object>> get(@PathVariable String assetId) {
        try {
            return ApiResponse.success(registryService.get(assetId));
        } catch (ValidationException e) {
            return ApiResponse.notFound(e.getMessage());
        } catch (Exception e) {
            log.error("资产详情查询失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("查询失败");
        }
    }

    @PostMapping("/assets/{assetId}/links")
    public ApiResponse<Map<String, Object>> link(
            @PathVariable String assetId, @RequestBody Map<String, Object> body) {
        try {
            return ApiResponse.success(registryService.link(
                    assetId, str(body, "downstreamId"), str(body, "relationType")));
        } catch (ValidationException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("资产血缘登记失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("登记失败");
        }
    }

    @GetMapping("/assets/{assetId}/impact")
    public ApiResponse<Map<String, Object>> impact(
            @PathVariable String assetId,
            @RequestParam(value = "maxDepth", defaultValue = "3") int maxDepth) {
        try {
            return ApiResponse.success(registryService.impact(assetId, maxDepth));
        } catch (ValidationException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("影响分析失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("分析失败");
        }
    }

    /**
     * TASK-010 验收②：按来源反查派生资产（如 DOCUMENT + docId → 该文档派生的图谱/规则/认知资产登记行）。
     * 只读；不存在即空列表（不伪造派生关系）。
     */
    @GetMapping("/assets/by-source")
    public ApiResponse<List<Map<String, Object>>> listBySource(
            @RequestParam(value = "sourceType") String sourceType,
            @RequestParam(value = "sourceId") String sourceId) {
        try {
            return ApiResponse.success(registryService.listBySource(sourceType, sourceId));
        } catch (ValidationException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("按来源查询资产失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("查询失败");
        }
    }

    /** TASK-005：资产生命周期（事件流 + 历史版本，按时间/版本倒序）。 */
    @GetMapping("/assets/{assetId}/lifecycle")
    public ApiResponse<Map<String, Object>> lifecycle(
            @PathVariable String assetId,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        try {
            return ApiResponse.success(registryService.lifecycle(assetId, limit));
        } catch (ValidationException e) {
            return ApiResponse.notFound(e.getMessage());
        } catch (Exception e) {
            log.error("生命周期查询失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("查询失败");
        }
    }

    /** V394：记录资产版本快照（版本号 +1，旧版本保留）。 */
    @PostMapping("/assets/{assetId}/versions")
    public ApiResponse<Map<String, Object>> recordVersion(
            @PathVariable String assetId,
            @RequestBody Map<String, Object> body) {
        try {
            return ApiResponse.success(registryService.recordVersion(assetId,
                    str(body, "snapshot"), str(body, "changeNote"), str(body, "operatorId")));
        } catch (ValidationException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("版本记录失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("版本记录失败");
        }
    }

    /** V394：资产生命周期迁移（写 _event 留痕 + 更新状态）。 */
    @PostMapping("/assets/{assetId}/transition")
    public ApiResponse<Map<String, Object>> transition(
            @PathVariable String assetId,
            @RequestBody Map<String, Object> body) {
        try {
            return ApiResponse.success(registryService.transition(assetId,
                    str(body, "toStatus"), str(body, "reason"), str(body, "operatorId")));
        } catch (ValidationException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("生命周期迁移失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("迁移失败");
        }
    }

    private static String str(Map<String, Object> body, String key) {
        if (body == null || body.get(key) == null) {
            return null;
        }
        String v = String.valueOf(body.get(key));
        return v.isBlank() ? null : v;
    }
}
