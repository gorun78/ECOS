package com.chinacreator.gzcm.workspace.scenario;

import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * T-3.3（2026-12-01）验收：布局↔执行图版本联动。
 *
 * <p>验收断言：A1 版本不一致时保存返回 409 且说明原因（blueprint_version_conflict）；
 * A2 版本一致时保存成功且布局 JSON 写入 blueprintVersion（可回溯配对）；
 * A3 未声明版本（旧客户端）保持原行为（兼容）。</p>
 */
class ScenarioSandboxLayoutBlueprintGuardTest {

    private WorkspaceDataDao dao;
    private ScenarioSandboxLayoutService service;

    @BeforeEach
    void setUp() {
        dao = mock(WorkspaceDataDao.class);
        SandboxWriteGuard guard = mock(SandboxWriteGuard.class);
        service = new ScenarioSandboxLayoutService(dao, new ObjectMapper(), guard);
        // 保存成功的公共桩
        when(dao.updateLayoutVersion(anyString(), anyString(), anyString(), anyInt())).thenReturn(1);
    }

    private SandboxSaveDTO dto(String expectedBlueprint) {
        SandboxSaveDTO d = new SandboxSaveDTO();
        d.setNodes(List.of());
        d.setEdges(List.of());
        d.setViewport(Map.of());
        d.setExpectedVersion(1);
        d.setExpectedBlueprintVersion(expectedBlueprint);
        return d;
    }

    @Test
    @DisplayName("T-3.3-A1: 蓝图版本不一致 ⇒ 409 blueprint_version_conflict")
    void mismatchedBlueprintRejected() {
        when(dao.findDefinitionPointer("sc-1"))
                .thenReturn(List.of(Map.of("definition_version", "3", "definition_digest", "abc")));

        var ex = assertThrows(RuntimeException.class,
                () -> service.saveLayout("sc-1", dto("2")));
        assertTrue(ex.getMessage().contains("blueprint_version_conflict"),
                "拒绝原因必须可读: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("v2") && ex.getMessage().contains("v3"),
                "必须带双方版本: " + ex.getMessage());
        verify(dao, never()).updateLayoutVersion(anyString(), anyString(), anyString(), anyInt());
    }

    @Test
    @DisplayName("T-3.3-A2: 蓝图版本一致 ⇒ 保存成功且 layout_json 携带 blueprintVersion")
    void matchedBlueprintPersistsVersion() {
        when(dao.findDefinitionPointer("sc-1"))
                .thenReturn(List.of(Map.of("definition_version", "3", "definition_digest", "abc")));

        assertDoesNotThrow(() -> service.saveLayout("sc-1", dto("3")));
        verify(dao).updateLayoutVersion(argThat(json -> json.contains("\"blueprintVersion\":\"3\""))
                , anyString(), eq("sc-1"), eq(1));
    }

    @Test
    @DisplayName("T-3.3-A3: 未声明蓝图版本 ⇒ 不校验（旧客户端兼容）")
    void undeclaredBlueprintSkipsGuard() {
        assertDoesNotThrow(() -> service.saveLayout("sc-1", dto(null)));
        verify(dao, never()).findDefinitionPointer(anyString());
        verify(dao).updateLayoutVersion(anyString(), anyString(), eq("sc-1"), eq(1));
    }

    @Test
    @DisplayName("T-3.3-A1': 场景无当前版本（pointer 为空）⇒ 不拒绝（首次建档场景）")
    void missingPointerDoesNotBlock() {
        when(dao.findDefinitionPointer("sc-1")).thenReturn(List.of());
        assertDoesNotThrow(() -> service.saveLayout("sc-1", dto("1")));
    }
}
