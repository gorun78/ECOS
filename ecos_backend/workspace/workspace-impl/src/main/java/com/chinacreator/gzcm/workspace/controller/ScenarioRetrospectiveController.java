package com.chinacreator.gzcm.workspace.controller;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.workspace.analysis.ScenarioRetroPersistService;
import com.chinacreator.gzcm.workspace.analysis.ScenarioRetrospectiveService;
import com.chinacreator.gzcm.workspace.security.ScenarioReadGuard;

/**
 * 场景复盘端点（V367 批次 C）：{@code GET /api/v1/workspace/scenarios/{id}/question-runs/{runId}/retrospective}。
 *
 * <p>读守卫复用已登记实体键 {@code scenario_analyses}（未知键会 fail-closed 403）。</p>
 */
@RestController
@RequestMapping("/api/v1/workspace")
public class ScenarioRetrospectiveController {

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(ScenarioRetrospectiveController.class);

    private final ScenarioRetrospectiveService service;
    private final ScenarioReadGuard readGuard;
    /** T-6.2：复盘持久化/召回/previous 重算（可选装配）。 */
    private final ScenarioRetroPersistService persistService;

    /** 旧两参构造（既有单测兼容）。 */
    public ScenarioRetrospectiveController(ScenarioRetrospectiveService service, ScenarioReadGuard readGuard) {
        this(service, readGuard, (ScenarioRetroPersistService) null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ScenarioRetrospectiveController(ScenarioRetrospectiveService service, ScenarioReadGuard readGuard,
                                           org.springframework.beans.factory.ObjectProvider<ScenarioRetroPersistService> persistProvider) {
        this(service, readGuard, persistProvider.getIfAvailable());
    }

    private ScenarioRetrospectiveController(ScenarioRetrospectiveService service, ScenarioReadGuard readGuard,
                                            ScenarioRetroPersistService persistService) {
        this.service = service;
        this.readGuard = readGuard;
        this.persistService = persistService;
    }

    @GetMapping("/scenarios/{id}/question-runs/{runId}/retrospective")
    public ApiResponse<Map<String, Object>> retrospective(@PathVariable("id") String scenarioId,
                                                          @PathVariable("runId") String runId) {
        readGuard.assertReadable("scenario_analyses");
        Map<String, Object> out = service.build(scenarioId, runId);
        // T-6.2：结论落表 + previous 重算（台账失败不影响读面）
        if (persistService != null) {
            try {
                Object q = out.get("run") instanceof Map<?, ?> r ? r.get("question") : null;
                Object alg = out.get("algorithm");
                persistService.persist(scenarioId, runId, q == null ? null : String.valueOf(q),
                        null, 1, alg instanceof Map<?, ?> m ? (Map<String, Object>) m : null);
                Map<String, Object> re = persistService.comparePrevious(scenarioId, runId);
                if (!re.isEmpty()) {
                    out.put("previousRecompute", re);
                }
            } catch (RuntimeException e) {
                log.warn("复盘持久化失败（读面不受影响）: {}", e.getMessage());
            }
        }
        return ApiResponse.success(out);
    }

    /** T-6.2-A2：重要性×近因加权召回（score 与分项可解释）。 */
    @GetMapping("/scenarios/{id}/retrospectives/recall")
    public ApiResponse<java.util.List<Map<String, Object>>> recall(
            @PathVariable("id") String scenarioId,
            @org.springframework.web.bind.annotation.RequestParam(name = "limit", defaultValue = "10") int limit) {
        readGuard.assertReadable("scenario_analyses");
        return ApiResponse.success(persistService == null
                ? java.util.List.of() : persistService.recall(scenarioId, limit));
    }
}
