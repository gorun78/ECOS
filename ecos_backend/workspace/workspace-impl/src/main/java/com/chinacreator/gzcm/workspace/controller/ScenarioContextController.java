package com.chinacreator.gzcm.workspace.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.workspace.scenario.ScenarioContextService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 场景上下文端点（2026-12-09 场景上下文方案批次 C，用户要求 ①③）。
 *
 * <pre>
 * POST /api/v1/workspace/scenarios/{id}/context/prewarm — 运行前预加载上下文到缓存（幂等）
 * POST /api/v1/workspace/scenarios/{id}/context/resolve  — 解析当前上下文（缓存→快照→现场构建）
 * POST /api/v1/workspace/scenarios/{id}/context/invalidate — 定义变更后失效（内部/管理用）
 * </pre>
 *
 * <p>失败语义：prewarm 构建不可用 → 503 显式失败（不返回空包冒充成功）；
 * resolve 不可用时返回 available=false 的如实降级标记（运行链路有自己的兜底）。</p>
 */
@RestController
@RequestMapping("/api/v1/workspace/scenarios")
public class ScenarioContextController {

    private final ScenarioContextService contextService;

    public ScenarioContextController(ScenarioContextService contextService) {
        this.contextService = contextService;
    }

    /** 运行前预加载：构建 pack 并写缓存；返回 digest 与缓存命中信息。 */
    @PostMapping("/{id}/context/prewarm")
    public ApiResponse<Map<String, Object>> prewarm(@PathVariable("id") String scenarioId,
                                                    @RequestBody(required = false) Map<String, Object> body) {
        String tenantId = body == null ? null : text(body.get("tenantId"));
        try {
            return ApiResponse.success(contextService.prewarm(scenarioId, tenantId));
        } catch (IllegalStateException e) {
            return ApiResponse.error(503, e.getMessage());
        }
    }

    /** 解析当前上下文（三级）：供运行页预检/复盘比对。 */
    @PostMapping("/{id}/context/resolve")
    public ApiResponse<Map<String, Object>> resolve(@PathVariable("id") String scenarioId,
                                                    @RequestBody(required = false) Map<String, Object> body) {
        String tenantId = body == null ? null : text(body.get("tenantId"));
        ScenarioContextService.ResolvedContext ctx = contextService.resolve(scenarioId, tenantId);
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("available", ctx.available());
        out.put("contextDigest", ctx.contextDigest());
        out.put("resolvedFrom", ctx.resolvedFrom());
        out.put("definitionVersion", ctx.definitionVersion());
        return ApiResponse.success(out);
    }

    /** 定义变更后失效（幂等；失效失败不阻断）。 */
    @PostMapping("/{id}/context/invalidate")
    public ApiResponse<Map<String, Object>> invalidate(@PathVariable("id") String scenarioId) {
        contextService.invalidate(scenarioId);
        return ApiResponse.success(Map.of("scenarioId", scenarioId, "invalidated", true));
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
