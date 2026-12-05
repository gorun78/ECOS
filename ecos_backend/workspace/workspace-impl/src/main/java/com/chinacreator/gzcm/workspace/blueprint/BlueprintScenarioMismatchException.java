package com.chinacreator.gzcm.workspace.blueprint;

/**
 * 蓝图与路径父场景不匹配（F-01 整改）。
 *
 * <p>嵌套路径 {@code /business/scenarios/{scenarioId}/blueprints/{id}/...} 的 {@code scenarioId}
 * 必须与蓝图行的 {@code scenario_id} 一致，否则只凭蓝图 UUID 即可跨场景读写（授权脱钩）。
 * 语义 = 目标资源在「该父场景作用域」内不存在：按防枚举口径返回 404（不泄漏蓝图是否存在于他场景），
 * 与 {@link BlueprintNotFoundException} 同构，独立类便于审计与负向测试点名。</p>
 */
public class BlueprintScenarioMismatchException extends BlueprintDomainException {

    public BlueprintScenarioMismatchException(String blueprintId, String pathScenarioId) {
        super(404, "BLUEPRINT_SCENARIO_MISMATCH",
                "场景蓝图不属于该父场景: blueprintId=" + blueprintId + ", scenarioId=" + pathScenarioId);
        putDetail("blueprintId", blueprintId);
        putDetail("scenarioId", pathScenarioId);
    }
}
