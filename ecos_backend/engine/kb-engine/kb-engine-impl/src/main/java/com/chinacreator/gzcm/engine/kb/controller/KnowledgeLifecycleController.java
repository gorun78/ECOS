package com.chinacreator.gzcm.engine.kb.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.common.exception.ValidationException;
import com.chinacreator.gzcm.engine.kb.dto.LifecycleAssetVO;
import com.chinacreator.gzcm.engine.kb.dto.LifecycleAuditEntryVO;
import com.chinacreator.gzcm.engine.kb.service.KnowledgeLifecycleService;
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
 * 知识资产生命周期控制器 — {@code GET /api/v1/knowledge/assets} 与
 * {@code GET /api/v1/knowledge/lifecycle/audit}（方案 §6.2 K6 知识治理 / 附录 B lifecycle Tab，B5-2 D6）。
 *
 * <p>数据全部来自真实表（knowledge_article / kg_sync_log），无 DEMO 假数据；
 * 支持 {@code pageNum}/{@code pageSize} 分页，资产支持 {@code status} 过滤。</p>
 *
 * @group GOVERN
 */
@RestController
@RequestMapping("/api/v1/knowledge")
public class KnowledgeLifecycleController {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeLifecycleController.class);

    private final KnowledgeLifecycleService lifecycleService;

    public KnowledgeLifecycleController(KnowledgeLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    /**
     * 知识资产生命周期列表。
     *
     * @param status   生命周期状态过滤（可空；draft/active/deprecated/archived）
     * @param pageNum  页码（默认 1）
     * @param pageSize 每页条数（默认 20）
     */
    @GetMapping("/assets")
    public ApiResponse<List<LifecycleAssetVO>> listAssets(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "pageNum", defaultValue = "1") int pageNum,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        try {
            return ApiResponse.success(lifecycleService.listAssets(status, pageNum, pageSize));
        } catch (ValidationException e) {
            log.warn("生命周期资产查询入参非法: {}", e.getMessage());
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("生命周期资产查询失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("查询失败");
        }
    }

    /**
     * 生命周期审计列表（kg_sync_log 真实台账投影）。
     *
     * @param pageNum  页码（默认 1）
     * @param pageSize 每页条数（默认 20）
     */
    @GetMapping("/lifecycle/audit")
    public ApiResponse<List<LifecycleAuditEntryVO>> listAudit(
            @RequestParam(value = "pageNum", defaultValue = "1") int pageNum,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        try {
            return ApiResponse.success(lifecycleService.listAudit(pageNum, pageSize));
        } catch (Exception e) {
            log.error("生命周期审计查询失败: {}", e.getMessage(), e);
            return ApiResponse.internalError("查询失败");
        }
    }

    /**
     * TASK-005：生命周期状态迁移（前端此前调用即 404）。
     *
     * <p>迁移合法性由服务端状态机裁决；每次迁移写 {@code ecos_knowledge_asset_event}
     * （操作者/原因/触发源取自请求，缺失显式 null，不伪造）。</p>
     *
     * <p>请求体：{@code {"targetState": "deprecated", "reason": "...", "evidenceRef": "..."}}</p>
     */
    @PostMapping("/assets/{assetId}/transition")
    public ApiResponse<Map<String, Object>> transitionAsset(
            @PathVariable String assetId,
            @RequestBody Map<String, Object> body) {
        try {
            String target = body == null ? null : String.valueOf(body.get("targetState"));
            String reason = body == null || body.get("reason") == null ? null : String.valueOf(body.get("reason"));
            String evidenceRef = body == null || body.get("evidenceRef") == null
                    ? null : String.valueOf(body.get("evidenceRef"));
            return ApiResponse.success(lifecycleService.transitionAsset(assetId, target, reason, evidenceRef));
        } catch (ValidationException e) {
            return ApiResponse.badRequest(e.getMessage());
        } catch (Exception e) {
            log.error("生命周期迁移失败 asset={}: {}", assetId, e.getMessage(), e);
            return ApiResponse.internalError("迁移失败");
        }
    }
}
