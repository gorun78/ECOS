package com.chinacreator.gzcm.workspace.controller;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.workspace.security.ScenarioReadGuard;
import com.chinacreator.gzcm.workspace.service.DecisionLedgerQueryService;

/**
 * 决策台账读端点（T-5.1，2026-12-01；REQ-C1）：
 * <ul>
 *   <li>{@code GET /api/v1/workspace/question-runs/{runId}/decisions} —— 按运行还原决策链；</li>
 *   <li>{@code GET /api/v1/workspace/decisions/{decisionId}} —— 单条四元组核对。</li>
 * </ul>
 * 读守卫复用已登记实体键 {@code scenario_analyses}（同族分析读面；未知键 fail-closed）。
 */
@RestController
@RequestMapping("/api/v1/workspace")
public class DecisionLedgerController {

    private final DecisionLedgerQueryService service;
    private final ScenarioReadGuard readGuard;

    public DecisionLedgerController(DecisionLedgerQueryService service, ScenarioReadGuard readGuard) {
        this.service = service;
        this.readGuard = readGuard;
    }

    @GetMapping("/question-runs/{runId}/decisions")
    public ApiResponse<List<Map<String, Object>>> byRun(@PathVariable("runId") String runId) {
        readGuard.assertReadable("scenario_analyses");
        return ApiResponse.success(service.byRun(runId));
    }

    @GetMapping("/decisions/{decisionId}")
    public ApiResponse<Map<String, Object>> byId(@PathVariable("decisionId") String decisionId) {
        readGuard.assertReadable("scenario_analyses");
        Map<String, Object> row = service.byId(decisionId);
        return row == null ? ApiResponse.notFound("决策 " + decisionId + " 不存在")
                : ApiResponse.success(row);
    }
}
