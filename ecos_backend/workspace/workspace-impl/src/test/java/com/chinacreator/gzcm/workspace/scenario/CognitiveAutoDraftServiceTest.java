package com.chinacreator.gzcm.workspace.scenario;

import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * V394 自动草稿开关门禁：开关读取（sys_config 单源）、关闭零动作、幂等命中不登记、
 * 失败留痕不抛出（不阻断运行主流程）。
 */
class CognitiveAutoDraftServiceTest {

    private WorkspaceDataDao dao;
    private TaskExecutor executor;
    private RestTemplate cognitiveRest;
    private RestTemplate kbRest;
    private CognitiveAutoDraftService service;

    @BeforeEach
    void setUp() {
        dao = mock(WorkspaceDataDao.class);
        executor = Runnable::run; // 同步执行，便于断言
        cognitiveRest = mock(RestTemplate.class);
        kbRest = mock(RestTemplate.class);
        service = new CognitiveAutoDraftService(dao, executor, cognitiveRest, kbRest);
    }

    private static Map<String, Object> cfgRow(String key, String value) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("config_key", key);
        row.put("config_value", value);
        return row;
    }

    private static Map<String, Object> envelope(Map<String, Object> data) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("data", data);
        return body;
    }

    @Test
    void disabledByDefault_noRestCalls() {
        when(dao.listSysConfigByGroup("knowledge"))
                .thenReturn(List.of(cfgRow(CognitiveAutoDraftService.SWITCH_KEY, "false")));

        service.maybeDraftFromRun("run-1", "sc-1", "DIAGNOSE", "t");

        verifyNoInteractions(cognitiveRest, kbRest);
    }

    @Test
    void enabled_createsDraftAndRegisters() {
        when(dao.listSysConfigByGroup("knowledge"))
                .thenReturn(List.of(cfgRow(CognitiveAutoDraftService.SWITCH_KEY, "true")));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("assetId", "hyp-1");
        data.put("idempotent", false);
        when(cognitiveRest.postForEntity(eq("/cognitive/assets/from-run"), any(), eq(Map.class)))
                .thenReturn(new ResponseEntity<>(envelope(data), HttpStatus.OK));
        when(kbRest.postForEntity(eq("/knowledge/registry/assets"), any(), eq(Map.class)))
                .thenReturn(new ResponseEntity<>(envelope(new LinkedHashMap<>()), HttpStatus.OK));

        service.maybeDraftFromRun("run-2", "sc-2", "FORECAST", "标题");

        verify(cognitiveRest).postForEntity(eq("/cognitive/assets/from-run"), any(), eq(Map.class));
        verify(kbRest).postForEntity(eq("/knowledge/registry/assets"), any(), eq(Map.class));
    }

    @Test
    void idempotentHit_doesNotRegister() {
        when(dao.listSysConfigByGroup("knowledge"))
                .thenReturn(List.of(cfgRow(CognitiveAutoDraftService.SWITCH_KEY, "true")));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("assetId", null);
        data.put("idempotent", true);
        when(cognitiveRest.postForEntity(eq("/cognitive/assets/from-run"), any(), eq(Map.class)))
                .thenReturn(new ResponseEntity<>(envelope(data), HttpStatus.OK));

        service.maybeDraftFromRun("run-3", "sc-3", "DIAGNOSE", "t");

        verify(kbRest, never()).postForEntity(anyString(), any(), eq(Map.class));
    }

    @Test
    void restFailure_isSwallowed() {
        when(dao.listSysConfigByGroup("knowledge"))
                .thenReturn(List.of(cfgRow(CognitiveAutoDraftService.SWITCH_KEY, "true")));
        when(cognitiveRest.postForEntity(anyString(), any(), eq(Map.class)))
                .thenThrow(new RuntimeException("down"));

        assertDoesNotThrow(() ->
                service.maybeDraftFromRun("run-4", "sc-4", "SIMULATE", "t"));
        verify(kbRest, never()).postForEntity(anyString(), any(), eq(Map.class));
    }

    @Test
    void blankRunOrTitle_noop() {
        assertDoesNotThrow(() -> service.maybeDraftFromRun(" ", null, "DIAGNOSE", "t"));
        assertDoesNotThrow(() -> service.maybeDraftFromRun("run-5", null, "DIAGNOSE", " "));
        verifyNoInteractions(cognitiveRest, kbRest);
    }

    @Test
    void daoFailure_defaultsToDisabled() throws Exception {
        when(dao.listSysConfigByGroup("knowledge")).thenThrow(new RuntimeException("db down"));
        Field f = CognitiveAutoDraftService.class.getDeclaredField("switchCached");
        f.setAccessible(true);
        assertNull(f.get(service));

        assertFalse(service.enabled());
        verifyNoInteractions(cognitiveRest, kbRest);
    }
}
