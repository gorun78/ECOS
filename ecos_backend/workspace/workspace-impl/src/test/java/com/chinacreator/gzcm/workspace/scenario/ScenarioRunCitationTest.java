package com.chinacreator.gzcm.workspace.scenario;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-3.6（2026-12-01）验收：运行结果带 Citation（由真实执行事实派生）。
 *
 * <p>验收断言：A1 有引擎结果时 citation 含 RUN + 对应引擎项；A2 detail 取引擎名而非伪造；
 * A3 无引擎结果时不产生虚假引用（只有 RUN 锚点）；A4 runId 为空则整体为空。</p>
 */
class ScenarioRunCitationTest {

    @Test
    @DisplayName("T-3.6-A1/A2: citation 由真实引擎结果派生")
    void citationsFromRealEngines() {
        Map<String, Object> diagnosis = Map.of("engine", "dccheng-diagnose-v2", "confidence", 0.8);
        Map<String, Object> forecast = Map.of("engine", "dccheng-forecast-v1");
        List<Map<String, Object>> c = ScenarioRunService.buildCitations(
                "run-1", diagnosis, forecast, Map.of(), Map.of());

        assertEquals(3, c.size());
        assertEquals("RUN", c.get(0).get("sourceType"));
        assertEquals("run-1", c.get(0).get("sourceRef"));
        assertEquals("DIAGNOSIS", c.get(1).get("sourceType"));
        assertEquals("dccheng-diagnose-v2", c.get(1).get("detail"));
        assertEquals("FORECAST", c.get(2).get("sourceType"));
        assertEquals("dccheng-forecast-v1", c.get(2).get("detail"));
    }

    @Test
    @DisplayName("T-3.6-A3: 无引擎结果 ⇒ 只有 RUN 锚点（禁伪造）")
    void noEnginesNoFakeCitations() {
        List<Map<String, Object>> c = ScenarioRunService.buildCitations(
                "run-2", null, Map.of(), Map.of(), Map.of());
        assertEquals(1, c.size());
        assertEquals("RUN", c.get(0).get("sourceType"));
    }

    @Test
    @DisplayName("T-3.6-A4: runId 为空 ⇒ 无 RUN 锚点")
    void blankRunIdNoAnchor() {
        List<Map<String, Object>> c = ScenarioRunService.buildCitations(
                null, null, null, null, null);
        assertTrue(c.isEmpty());
    }
}
