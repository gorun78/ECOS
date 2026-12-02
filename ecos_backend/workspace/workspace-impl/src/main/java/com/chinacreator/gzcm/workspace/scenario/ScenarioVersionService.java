package com.chinacreator.gzcm.workspace.scenario;

import com.chinacreator.gzcm.workspace.blueprint.ScenarioBlueprint;
import com.chinacreator.gzcm.workspace.blueprint.ScenarioBlueprintDao;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import com.chinacreator.gzcm.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 场景版本清单 + 指针回滚（T-3.4，2026-12-01；REQ-B2）。
 *
 * <p>口径（V361 注释「主表仅持当前版本指针，历史版本走 Git」的落地形态）：</p>
 * <ul>
 *   <li><b>清单</b>：聚合 ecos_scenario_blueprint 全部版本行（version 升序），
 *       附当前指针（ecos_business_scenario.definition_version）标记 isCurrent；</li>
 *   <li><b>回滚</b>：把场景主表指针切到目标版本的 version 与 artifactDigest，
 *       写审计（操作人/时间/源版本/目标版本）后返回新指针；</li>
 *   <li>回滚后运行引用新指针 ⇒ 运行使用的是目标版本（A2）；</li>
 *   <li>目标版本不存在 ⇒ 404；目标版本缺 artifactDigest ⇒ 400（不允许指针指向无摘要版本）。</li>
 * </ul>
 *
 * @license Apache-2.0
 */
@Service
public class ScenarioVersionService {

    private static final Logger log = LoggerFactory.getLogger(ScenarioVersionService.class);

    private final ScenarioBlueprintDao blueprintDao;
    private final WorkspaceDataDao workspaceDao;
    private final WorkspaceSecurityAudit audit;

    public ScenarioVersionService(ScenarioBlueprintDao blueprintDao, WorkspaceDataDao workspaceDao,
                                  WorkspaceSecurityAudit audit) {
        this.blueprintDao = blueprintDao;
        this.workspaceDao = workspaceDao;
        this.audit = audit;
    }

    /**
     * 版本清单（蓝图历史行 + 当前指针）。
     */
    public Map<String, Object> listVersions(String scenarioId) {
        requireScenarioId(scenarioId);
        List<ScenarioBlueprint> rows = blueprintDao.listByScenario(scenarioId);

        String currentVersion = currentPointerVersion(scenarioId);

        List<Map<String, Object>> versions = new ArrayList<>();
        for (ScenarioBlueprint b : rows) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", b.getId());
            v.put("version", b.getVersion());
            v.put("status", b.getStatus());
            v.put("artifactDigest", b.getArtifactDigest());
            v.put("releaseArtifactRef", b.getReleaseArtifactRef());
            v.put("releasedTime", b.getReleasedTime());
            v.put("isCurrent", currentVersion != null
                    && String.valueOf(b.getVersion()).equals(currentVersion));
            versions.add(v);
        }
        versions.sort((x, y) -> Integer.compare((Integer) x.get("version"), (Integer) y.get("version")));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scenarioId", scenarioId);
        out.put("currentVersion", currentVersion);
        out.put("versions", versions);
        out.put("total", versions.size());
        return out;
    }

    /**
     * 指针回滚到指定版本（A2 回滚后运行使用目标版本；A3 留审计）。
     *
     * @param scenarioId 场景
     * @param targetVersion 目标蓝图版本号
     * @param operator   操作人（审计）
     * @return 回滚后的指针快照
     */
    @Transactional
    public Map<String, Object> rollbackTo(String scenarioId, int targetVersion, String operator) {
        requireScenarioId(scenarioId);
        List<ScenarioBlueprint> targets = blueprintDao.findByScenarioAndVersion(scenarioId, targetVersion);
        if (targets.isEmpty()) {
            throw new BusinessException(404, 404,
                    "blueprint_version_not_found: 场景 " + scenarioId + " 不存在版本 v" + targetVersion);
        }
        ScenarioBlueprint target = targets.get(0);
        if (target.getArtifactDigest() == null || target.getArtifactDigest().isBlank()) {
            throw new BusinessException(400, 400,
                    "blueprint_version_no_digest: 版本 v" + targetVersion + " 无产物摘要，不允许指针指向");
        }
        String sourceVersion = currentPointerVersion(scenarioId);

        int updated = workspaceDao.updateScenarioDefinitionPointer(
                String.valueOf(targetVersion), target.getArtifactDigest(), operator, scenarioId);
        if (updated == 0) {
            throw new BusinessException(404, 404, "blueprint_rollback_scenario_missing: 场景不存在: " + scenarioId);
        }

        // A3：审计（操作人/源版本/目标版本，禁带蓝图正文）
        try {
            audit.record("SCENARIO_BLUEPRINT_ROLLBACK", scenarioId,
                    Map.of("sourceVersion", sourceVersion == null ? "-" : sourceVersion,
                            "targetVersion", String.valueOf(targetVersion),
                            "operator", operator == null ? "-" : operator));
        } catch (RuntimeException e) {
            // 审计出口故障不阻断业务（与既有 WorkspaceSecurityAudit 纪律一致），但必须留日志
            log.warn("回滚审计写入失败 scenario={} target={} err={}", scenarioId, targetVersion, e.getMessage());
        }

        log.info("场景蓝图指针回滚 scenario={} {} → v{} by={}", scenarioId, sourceVersion, targetVersion, operator);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scenarioId", scenarioId);
        out.put("sourceVersion", sourceVersion);
        out.put("currentVersion", String.valueOf(targetVersion));
        out.put("artifactDigest", target.getArtifactDigest());
        out.put("operator", operator);
        return out;
    }

    private String currentPointerVersion(String scenarioId) {
        List<Map<String, Object>> pointer = workspaceDao.findDefinitionPointer(scenarioId);
        if (pointer.isEmpty() || pointer.get(0).get("definition_version") == null) {
            return null;
        }
        return String.valueOf(pointer.get(0).get("definition_version"));
    }

    private static void requireScenarioId(String scenarioId) {
        if (scenarioId == null || scenarioId.isBlank()) {
            throw new BusinessException(400, 400, "SCENARIO-VER-400: scenarioId 必填");
        }
    }
}
