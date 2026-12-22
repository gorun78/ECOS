package com.chinacreator.gzcm.engine.ai.pipeline;

import com.chinacreator.gzcm.engine.ai.pipeline.AipGraphValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AipGraphValidatorTest — 保存期图校验（2026-12-21 属性面板重构批）。
 *
 * <p>钉住三条口径：①无 graph 不拦（兼容老 blocks 行）；②未知类型拒绝；
 * ③必填字段与前端 nodeSchema required 同源（tool.toolName / condition.conditionExpr）。</p>
 */
class AipGraphValidatorTest {

    private static String def(String nodesJson) {
        return "{\"steps\":{\"graph\":{\"nodes\":" + nodesJson + ",\"edges\":[]}}}";
    }

    @Test
    @DisplayName("无 graph（legacy blocks 行）⇒ 不拦")
    void legacyWithoutGraphPasses() {
        assertTrue(AipGraphValidator.validate("{\"steps\":{\"blocks\":[]}}").isEmpty());
        assertTrue(AipGraphValidator.validate("{}").isEmpty());
        assertTrue(AipGraphValidator.validate(null).isEmpty());
    }

    @Test
    @DisplayName("合法六类节点图 ⇒ 通过")
    void validGraphPasses() {
        String nodes = "["
                + "{\"id\":\"trigger-1\",\"type\":\"trigger\",\"data\":{\"type\":\"trigger\",\"config\":{}}},"
                + "{\"id\":\"llm-1\",\"type\":\"llm\",\"data\":{\"type\":\"llm\",\"config\":{\"model\":\"m\"}}},"
                + "{\"id\":\"tool-1\",\"type\":\"tool\",\"data\":{\"type\":\"tool\",\"config\":{\"toolName\":\"t\"}}},"
                + "{\"id\":\"condition-1\",\"type\":\"condition\",\"data\":{\"type\":\"condition\",\"config\":{\"conditionExpr\":\"$.a == 1\"}}}"
                + "]";
        assertTrue(AipGraphValidator.validate(def(nodes)).isEmpty());
    }

    @Test
    @DisplayName("未知类型 ⇒ AIP-VAL-01")
    void unknownTypeRejected() {
        String nodes = "[{\"id\":\"x-1\",\"type\":\"mystery\",\"data\":{\"type\":\"mystery\"}}]";
        List<String> issues = AipGraphValidator.validate(def(nodes));
        assertEquals(1, issues.size());
        assertTrue(issues.get(0).contains(AipGraphValidator.CODE));
        assertTrue(issues.get(0).contains("mystery"));
    }

    @Test
    @DisplayName("tool 缺 toolName ⇒ 必填报错；condition 缺 conditionExpr ⇒ 必填报错")
    void requiredFieldsEnforced() {
        String nodes = "["
                + "{\"id\":\"tool-1\",\"type\":\"tool\",\"data\":{\"type\":\"tool\",\"config\":{}}},"
                + "{\"id\":\"cond-1\",\"type\":\"condition\",\"data\":{\"type\":\"condition\",\"config\":{}}}"
                + "]";
        List<String> issues = AipGraphValidator.validate(def(nodes));
        assertEquals(2, issues.size());
        assertTrue(issues.stream().anyMatch(s -> s.contains("toolName")));
        assertTrue(issues.stream().anyMatch(s -> s.contains("conditionExpr")));
    }

    @Test
    @DisplayName("type 落顶层（画布快照容忍形态）同样识别")
    void topLevelTypeTolerated() {
        String nodes = "[{\"id\":\"tool-1\",\"type\":\"tool\",\"config\":{\"toolName\":\"t\"}}]";
        assertTrue(AipGraphValidator.validate(def(nodes)).isEmpty());
    }
}
