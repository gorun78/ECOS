package com.chinacreator.gzcm.engine.cognitive2.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.engine.cognitive.api.CognitiveApiPaths;
import com.chinacreator.gzcm.engine.cognitive2.service.decision.DecisionBasisService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * TASK-009（2026-12-03）：决策依据治理列表端点。
 *
 * <p>此前 {@code governedAssetClasses} 不含 DECISION_BASIS，且唯一端点是按 id 解析，
 * 前端治理列表只能显示「端点未就绪」。本控制器补齐列表面，路径只增不改。</p>
 *
 * <p>为什么不并入 {@code DecisionBasisController}：该类的冻结契约
 * （{@code DecisionBasisEndpointTest#surfaceIsReadOnlyAndConstantDriven}）要求
 * 方法级路径单值等于 {@link CognitiveApiPaths#DECISION_BASIS_REL}，并入会打破单源约定；
 * 故独立控制器、复用同一类级前缀与同一服务。</p>
 */
@RestController("ecosCognitiveDecisionBasisListController")
@RequestMapping(CognitiveApiPaths.COGNITIVE)
public class DecisionBasisListController {

    private final DecisionBasisService decisionBasisService;

    public DecisionBasisListController(DecisionBasisService decisionBasisService) {
        this.decisionBasisService = decisionBasisService;
    }

    @GetMapping("/decision-basis")
    public ApiResponse<List<Map<String, Object>>> listDecisionBasis(
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "pageNum", defaultValue = "1") int pageNum,
            @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        return ApiResponse.success(decisionBasisService.list(category, pageNum, pageSize));
    }
}
