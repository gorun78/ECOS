package com.chinacreator.gzcm.workspace.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;

/**
 * 新建场景向导 B1-1：{@code GET /available/mental-models} 投影契约门禁。
 *
 * <p>断言：DAO 的蛇形列（pipeline_id）必须投影成 camelCase（pipelineId）——
 * 前端 {@code StepMentalModel} 只认 pipelineId，投影漏键会让所有模型被误判「未接线」；
 * 描述为 null 时原样透出 null（不造占位文案）；DAO 异常时返 503 而非空列表假成功。</p>
 */
class ScenarioOptionsMentalModelsTest {

    private ScenarioOptionsController controller(WorkspaceDataDao dao) {
        return new ScenarioOptionsController(
                mock(RestTemplate.class), mock(RestTemplate.class), mock(RestTemplate.class),
                mock(RestTemplate.class), mock(RestTemplate.class), dao);
    }

    @Test
    @DisplayName("B1-1-1: 蛇形列 → camelCase 投影，字段逐一不丢")
    void projectsSnakeToCamel() {
        WorkspaceDataDao dao = mock(WorkspaceDataDao.class);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", "mm-first-principles");
        row.put("code", "FIRST_PRINCIPLES");
        row.put("name", "第一性原理");
        row.put("description", "拆到不可再分");
        row.put("pipeline_id", "aip-mm-first-principles");
        row.put("sort_order", 1);
        when(dao.listActiveMentalModels()).thenReturn(List.of(row));

        ApiResponse<?> resp = controller(dao).availableMentalModels();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) resp.getData();
        assertEquals(1, items.size());
        Map<String, Object> item = items.get(0);
        assertEquals("mm-first-principles", item.get("id"));
        assertEquals("FIRST_PRINCIPLES", item.get("code"));
        assertEquals("第一性原理", item.get("name"));
        assertEquals("aip-mm-first-principles", item.get("pipelineId"), "pipeline_id 必须投影为 pipelineId");
        // 投影白名单：sort_order 属内部排序键，不外泄
        assertEquals(false, item.containsKey("sort_order"));
        assertEquals(false, item.containsKey("pipeline_id"));
    }

    @Test
    @DisplayName("B1-1-2: 描述缺失原样 null，不造占位文案")
    void nullDescriptionStaysNull() {
        WorkspaceDataDao dao = mock(WorkspaceDataDao.class);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", "mm-x");
        row.put("code", "X");
        row.put("name", "X 模型");
        row.put("description", null);
        row.put("pipeline_id", null);
        when(dao.listActiveMentalModels()).thenReturn(List.of(row));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) controller(dao).availableMentalModels().getData();

        assertNull(items.get(0).get("description"));
        assertNull(items.get(0).get("pipelineId"), "未接线模型的 pipelineId 必须为 null（前端据此置灰）");
    }

    @Test
    @DisplayName("B1-1-3: DAO 异常如实 503，不折成空列表假成功")
    void daoFailureSurfacesAsError() {
        WorkspaceDataDao dao = mock(WorkspaceDataDao.class);
        when(dao.listActiveMentalModels()).thenThrow(new RuntimeException("db down"));

        ApiResponse<?> resp = controller(dao).availableMentalModels();

        assertEquals(false, resp.isSuccess(), "读取失败不得返回空列表假成功");
        assertEquals(503, resp.getCode());
    }
}
