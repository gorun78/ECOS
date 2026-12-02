package com.chinacreator.gzcm.workspace.analysis;

import com.chinacreator.gzcm.common.service.IObjectStorageService;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * T-3.5（2026-12-01）验收：Git/对象存储归档失败重试与告警。
 *
 * <p>验收断言：A1 首次失败后自动重试并可成功；A2 重试耗尽 ⇒ 告警可查（带 run/type/error/attempts）；
 * A3 归档失败不影响运行主链路（writeJson 不抛）。</p>
 */
class ScenarioRunArtifactWriterRetryTest {

    private WorkspaceDataDao dao;
    private IObjectStorageService storage;
    private ObjectProvider<IObjectStorageService> provider;
    private ScenarioRunArtifactWriter writer;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        dao = mock(WorkspaceDataDao.class);
        storage = mock(IObjectStorageService.class);
        provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(storage);
        writer = new ScenarioRunArtifactWriter(dao, provider);
        writer.setRetryBackoffMsForTest(1L); // 测试退避 1ms
    }

    @Test
    @DisplayName("T-3.5-A1: 首次失败后重试成功（attempt=2），无告警")
    void retriesThenSucceeds() {
        // putObject 有返回值：首调抛异常、次调正常返回（doThrow().doReturn() 链）
        doThrow(new RuntimeException("minio down"))
                .doReturn(null)
                .when(storage).putObject(anyString(), any(byte[].class), anyString());

        assertDoesNotThrow(() -> writer.writeJson("run-1", "sc-1", "TRACE", Map.of("a", 1)));
        verify(storage, times(2)).putObject(anyString(), any(byte[].class), anyString());
        // 签名：id, runId, scenarioId, artifactType, storageRef, digest, sizeBytes(long)
        verify(dao, times(1)).insertRunArtifact(anyString(), eq("run-1"), eq("sc-1"),
                eq("TRACE"), anyString(), anyString(), anyLong());
        assertTrue(writer.alertsOf("run-1").isEmpty(), "重试成功不应有告警");
    }

    @Test
    @DisplayName("T-3.5-A2/A3: 重试耗尽 ⇒ 告警可查且不抛（主链路不受影响）")
    void exhaustedRaisesAlert() {
        doThrow(new RuntimeException("minio down"))
                .when(storage).putObject(anyString(), any(byte[].class), anyString());

        assertDoesNotThrow(() -> writer.writeJson("run-2", "sc-1", "ADVICE", Map.of("b", 2)),
                "A3: 归档失败不得打断运行");

        verify(storage, times(ScenarioRunArtifactWriter.MAX_ATTEMPTS))
                .putObject(anyString(), any(byte[].class), anyString());
        verify(dao, never()).insertRunArtifact(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyLong());

        List<Map<String, Object>> alerts = writer.alertsOf("run-2");
        assertEquals(1, alerts.size());
        assertEquals("run-2", alerts.get(0).get("runId"));
        assertEquals("ADVICE", alerts.get(0).get("artifactType"));
        assertEquals(ScenarioRunArtifactWriter.MAX_ATTEMPTS, alerts.get(0).get("attempts"));
        assertTrue(String.valueOf(alerts.get(0).get("error")).contains("minio down"));
        // 跨 run 隔离
        assertTrue(writer.alertsOf("run-other").isEmpty());
    }

    @Test
    @DisplayName("T-3.5: 存储未装配 ⇒ 跳过（保持既有行为，不误报告警）")
    void missingStorageSkips() {
        when(provider.getIfAvailable()).thenReturn(null);
        assertDoesNotThrow(() -> writer.writeJson("run-3", "sc-1", "TRACE", Map.of()));
        assertTrue(writer.alertsOf("run-3").isEmpty());
        verifyNoInteractions(dao);
    }
}
