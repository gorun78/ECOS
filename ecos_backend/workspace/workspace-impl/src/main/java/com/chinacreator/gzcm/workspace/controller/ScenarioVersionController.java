package com.chinacreator.gzcm.workspace.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.workspace.scenario.ScenarioVersionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 场景版本清单 + 指针回滚（T-3.4，2026-12-01；REQ-B2）。
 *
 * <ul>
 *   <li>{@code GET  /api/v1/workspace/scenarios/{id}/versions} — 版本清单（含 isCurrent 指针标记）</li>
 *   <li>{@code POST /api/v1/workspace/scenarios/{id}/versions/{version}/rollback} — 指针回滚（留审计）</li>
 * </ul>
 *
 * @license Apache-2.0
 */
@RestController
@RequestMapping("/api/v1/workspace")
public class ScenarioVersionController {

    private final ScenarioVersionService versionService;

    public ScenarioVersionController(ScenarioVersionService versionService) {
        this.versionService = versionService;
    }

    /** 版本清单。 */
    @GetMapping("/scenarios/{id}/versions")
    public ApiResponse<Map<String, Object>> listVersions(@PathVariable String id) {
        return ApiResponse.success(versionService.listVersions(id));
    }

    /** 指针回滚（body 可空；操作人取请求主体，缺省 system）。 */
    @PostMapping("/scenarios/{id}/versions/{version}/rollback")
    public ApiResponse<Map<String, Object>> rollback(@PathVariable String id,
                                                     @PathVariable int version,
                                                     @RequestBody(required = false) Map<String, Object> body) {
        String operator = body != null && body.get("operator") != null
                ? String.valueOf(body.get("operator")) : "system";
        return ApiResponse.success(versionService.rollbackTo(id, version, operator));
    }
}
