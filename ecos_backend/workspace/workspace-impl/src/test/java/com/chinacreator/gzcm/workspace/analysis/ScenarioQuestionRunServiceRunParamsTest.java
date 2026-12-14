package com.chinacreator.gzcm.workspace.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import com.chinacreator.gzcm.workspace.scenario.AipPipelineRunClient;
import com.chinacreator.gzcm.workspace.scenario.ScenarioRuleEvaluator;
import com.chinacreator.gzcm.workspace.scenario.WorkspaceSecurityAudit;

/**
 * 新增场景向导 B1-2：runParams 合并与呈现的单元门禁。
 *
 * <p>断言口径：①定义 runParams（{@code {name:{value,description}}} 形态）被解包取 value；
 * ②显式入参覆盖定义值；③引擎保留键被剔除；④scope 读取异常时降级为空、不阻断；
 * ⑤prompt 场景参数段空参数不产段、有参数逐条呈现。</p>
 */
class ScenarioQuestionRunServiceRunParamsTest {

    private WorkspaceDataDao dao;
    private ScenarioQuestionRunService service;

    @BeforeEach
    void setUp() {
        dao = mock(WorkspaceDataDao.class);
        service = new ScenarioQuestionRunService(
                dao,
                mock(AipPipelineRunClient.class),
                mock(AlgorithmExecutionService.class),
                mock(ScenarioRuleEvaluator.class),
                mock(ScenarioRunArtifactWriter.class),
                mock(WorkspaceSecurityAudit.class),
                mock(RestTemplate.class),
                null);
    }

    @Test
    @DisplayName("B1-2-1: 定义 runParams 解包 value，显式入参覆盖，保留键剔除")
    void mergesDefinitionExplicitAndStripsReserved() throws Exception {
        when(dao.selectLatestBlueprintScopeJson("sc-1")).thenReturn(
                "{\"contextConfig\":{\"runParams\":{"
                        + "\"year\":{\"value\":\"2027\",\"description\":\"核算年度\"},"
                        + "\"branch\":\"总公司\","
                        + "\"prompt\":\"伪造提示词\"}}}");

        Map<String, Object> explicit = new LinkedHashMap<>();
        explicit.put("year", "2028");
        explicit.put("scenarioId", "伪造场景");

        Map<String, Object> merged = invokeMerge("sc-1", explicit);

        assertEquals("2028", merged.get("year"), "显式入参必须覆盖定义值");
        assertEquals("总公司", merged.get("branch"), "扁平形态原样保留");
        assertFalse(merged.containsKey("prompt"), "保留键必须剔除: prompt");
        assertFalse(merged.containsKey("scenarioId"), "保留键必须剔除: scenarioId");
    }

    @Test
    @DisplayName("B1-2-2: 无蓝图/scope 读取异常如实降级为空 Map，不阻断运行")
    void degradesToEmptyWhenScopeMissingOrBroken() throws Exception {
        when(dao.selectLatestBlueprintScopeJson("sc-2")).thenReturn(null);
        assertTrue(invokeMerge("sc-2", null).isEmpty());

        when(dao.selectLatestBlueprintScopeJson("sc-3")).thenThrow(new RuntimeException("db down"));
        assertTrue(invokeMerge("sc-3", null).isEmpty(), "读取异常必须降级为空而非抛出");
    }

    @Test
    @DisplayName("B1-2-3: prompt 场景参数段——空参数不产段，有参数逐条呈现")
    void runParamsSectionRendering() {
        assertNull(ContextPromptRenderer.renderRunParamsSection(Map.of()));
        assertNull(ContextPromptRenderer.renderRunParamsSection(null));

        String section = ContextPromptRenderer.renderRunParamsSection(Map.of("year", "2027"));
        assertNotNull(section);
        assertTrue(section.contains("场景参数"));
        assertTrue(section.contains("year = 2027"));
    }

    /** 反射桥：mergeRunParams 为 private（同既有 ValueProvenance 测试口径）。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> invokeMerge(String scenarioId, Map<String, Object> explicit) throws Exception {
        Method m = ScenarioQuestionRunService.class.getDeclaredMethod(
                "mergeRunParams", String.class, Map.class);
        m.setAccessible(true);
        return (Map<String, Object>) m.invoke(service, scenarioId, explicit);
    }
}
