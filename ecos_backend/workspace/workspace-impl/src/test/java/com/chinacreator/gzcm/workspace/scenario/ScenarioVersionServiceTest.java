package com.chinacreator.gzcm.workspace.scenario;

import com.chinacreator.gzcm.common.exception.BusinessException;
import com.chinacreator.gzcm.workspace.blueprint.ScenarioBlueprint;
import com.chinacreator.gzcm.workspace.blueprint.ScenarioBlueprintDao;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * T-3.4（2026-12-01）验收：场景版本清单 + 指针回滚。
 *
 * <p>验收断言：A1 可列出历史版本并标出当前指针；A2 回滚后主表指针切到目标版本
 * （运行引用随后即目标版本）；A3 回滚留审计（源版本/目标版本/操作人）；
 * 目标版本不存在 ⇒ 404；无摘要版本 ⇒ 400。</p>
 */
class ScenarioVersionServiceTest {

    private ScenarioBlueprintDao blueprintDao;
    private WorkspaceDataDao workspaceDao;
    private WorkspaceSecurityAudit audit;
    private ScenarioVersionService service;

    @BeforeEach
    void setUp() {
        blueprintDao = mock(ScenarioBlueprintDao.class);
        workspaceDao = mock(WorkspaceDataDao.class);
        audit = mock(WorkspaceSecurityAudit.class);
        service = new ScenarioVersionService(blueprintDao, workspaceDao, audit);
    }

    private static ScenarioBlueprint bp(int version, String digest) {
        ScenarioBlueprint b = new ScenarioBlueprint();
        b.setId("bp-v" + version);
        b.setVersion(version);
        b.setStatus("RELEASED");
        b.setArtifactDigest(digest);
        return b;
    }

    @Test
    @DisplayName("T-3.4-A1: 版本清单按版本升序且标出 isCurrent")
    void listVersionsMarksCurrent() {
        when(blueprintDao.listByScenario("sc-1"))
                .thenReturn(List.of(bp(2, "d2"), bp(1, "d1"), bp(3, "d3")));
        when(workspaceDao.findDefinitionPointer("sc-1"))
                .thenReturn(List.of(Map.of("definition_version", "2", "definition_digest", "d2")));

        Map<String, Object> out = service.listVersions("sc-1");
        assertEquals(3, out.get("total"));
        assertEquals("2", out.get("currentVersion"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> versions = (List<Map<String, Object>>) out.get("versions");
        assertEquals(1, versions.get(0).get("version"));
        assertEquals(3, versions.get(2).get("version"));
        assertEquals(true, versions.get(1).get("isCurrent"), "v2 是当前指针");
        assertEquals(false, versions.get(0).get("isCurrent"));
    }

    @Test
    @DisplayName("T-3.4-A2/A3: 回滚切指针到目标版本并留审计")
    void rollbackSwitchesPointerAndAudits() {
        when(blueprintDao.findByScenarioAndVersion("sc-1", 1)).thenReturn(List.of(bp(1, "d1")));
        when(workspaceDao.findDefinitionPointer("sc-1"))
                .thenReturn(List.of(Map.of("definition_version", "2", "definition_digest", "d2")));
        when(workspaceDao.updateScenarioDefinitionPointer("1", "d1", "alice", "sc-1")).thenReturn(1);

        Map<String, Object> out = service.rollbackTo("sc-1", 1, "alice");
        assertEquals("2", out.get("sourceVersion"));
        assertEquals("1", out.get("currentVersion"));
        assertEquals("d1", out.get("artifactDigest"));

        verify(workspaceDao).updateScenarioDefinitionPointer("1", "d1", "alice", "sc-1");
        verify(audit).record(eq("SCENARIO_BLUEPRINT_ROLLBACK"), eq("sc-1"),
                argThat((Object r) -> r instanceof Map<?, ?> m
                        && "2".equals(m.get("sourceVersion"))
                        && "1".equals(m.get("targetVersion"))
                        && "alice".equals(m.get("operator"))));
    }

    @Test
    @DisplayName("T-3.4: 目标版本不存在 ⇒ 404 且不动指针")
    void missingTargetRejected() {
        when(blueprintDao.findByScenarioAndVersion("sc-1", 9)).thenReturn(List.of());
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.rollbackTo("sc-1", 9, "alice"));
        assertTrue(ex.getMessage().contains("blueprint_version_not_found"));
        verify(workspaceDao, never()).updateScenarioDefinitionPointer(any(), any(), any(), any());
    }

    @Test
    @DisplayName("T-3.4: 无摘要版本 ⇒ 400（指针不指向无摘要版本）")
    void missingDigestRejected() {
        when(blueprintDao.findByScenarioAndVersion("sc-1", 1)).thenReturn(List.of(bp(1, null)));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.rollbackTo("sc-1", 1, "alice"));
        assertTrue(ex.getMessage().contains("blueprint_version_no_digest"));
    }
}
