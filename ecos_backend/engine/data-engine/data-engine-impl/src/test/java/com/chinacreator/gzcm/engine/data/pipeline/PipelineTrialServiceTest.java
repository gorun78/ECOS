package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.common.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PipelineTrialServiceTest — 单节点试跑（纯内存算子样例验证）。
 *
 * <p>锁四件事：
 * <ol>
 *   <li>FILTER 样例输入 → 输出行/列与 FrameOps 一致；</li>
 *   <li>写节点（SINK/SINK_MINIO/OUTPUT_OBJECT/DOC_PARSE）与源节点显式拒绝；</li>
 *   <li>未知类型显式拒绝；</li>
 *   <li>非法配置抛 ValidationException（信息含配置键，供前端定位）。</li>
 * </ol>
 */
@DisplayName("单节点试跑（PipelineTrialService）")
class PipelineTrialServiceTest {

    private final PipelineTrialService service = new PipelineTrialService();

    private PipelineTrialDTO dto(String type, Map<String, Object> config, List<Map<String, Object>> rows) {
        PipelineTrialDTO d = new PipelineTrialDTO();
        d.setType(type);
        d.setConfig(config);
        d.setInputRows(rows);
        return d;
    }

    @Test
    @DisplayName("TRANSFORM_FILTER：输入样例 → 过滤后行数与列名正确")
    void filterTrial() {
        PipelineTrialVO vo = service.trial(dto("TRANSFORM_FILTER", Map.of("condition", "amount >= 100"),
                List.of(Map.of("id", 1, "amount", 50), Map.of("id", 2, "amount", 150))));

        assertEquals(1, vo.getOutputRows());
        // 列序无契约（输入为 Map，遍历序由实现决定）：只锁列集合
        assertEquals(new java.util.HashSet<>(List.of("id", "amount")), new java.util.HashSet<>(vo.getColumnsOut()));
        assertEquals(1, vo.getSampleRows().size());
        assertEquals(2, vo.getSampleRows().get(0).get("id"));
        assertEquals("TRANSFORM_FILTER", vo.getType());
    }

    @Test
    @DisplayName("TRANSFORM_AGGREGATE：分组聚合（sum/count）试跑与主执行器同口径")
    void aggregateTrial() {
        PipelineTrialVO vo = service.trial(dto("TRANSFORM_AGGREGATE",
                Map.of("groupBy", List.of("region"),
                        "aggregates", List.of(
                                Map.of("fn", "sum", "column", "amount", "alias", "total"),
                                Map.of("fn", "count", "column", "id", "alias", "cnt"))),
                List.of(Map.of("id", 1, "region", "n", "amount", 10),
                        Map.of("id", 2, "region", "n", "amount", 20),
                        Map.of("id", 3, "region", "s", "amount", 5))));

        assertEquals(2, vo.getOutputRows());
        assertTrue(vo.getColumnsOut().contains("total") && vo.getColumnsOut().contains("cnt"));
    }

    @Test
    @DisplayName("写节点 → 显式拒绝（避免试跑污染业务数据）；源节点不在试跑范围")
    void writeAndSourceTypesRejected() {
        for (String t : new String[]{"SINK", "SINK_MINIO", "OUTPUT_OBJECT", "TRANSFORM_DOC_PARSE"}) {
            ValidationException e = assertThrows(ValidationException.class,
                    () -> service.trial(dto(t, Map.of(), List.of())), "写节点应拒绝试跑: " + t);
            assertTrue(e.getMessage().contains("副作用"), "应说明副作用原因，实际: " + e.getMessage());
        }
        ValidationException e2 = assertThrows(ValidationException.class,
                () -> service.trial(dto("SOURCE_JDBC", Map.of(), List.of())));
        assertTrue(e2.getMessage().contains("TRANSFORM_FILTER"),
                "应列出可试跑类型，实际: " + e2.getMessage());
    }

    @Test
    @DisplayName("未知/空类型 → 显式拒绝")
    void unknownTypeRejected() {
        assertThrows(ValidationException.class, () -> service.trial(null));
        assertThrows(ValidationException.class, () -> service.trial(dto("NOT_A_TYPE", Map.of(), List.of())));
        assertThrows(ValidationException.class, () -> service.trial(dto(" ", Map.of(), List.of())));
    }

    @Test
    @DisplayName("非法配置（空 condition）→ ValidationException 信息含 condition")
    void invalidConfigRejected() {
        ValidationException e = assertThrows(ValidationException.class,
                () -> service.trial(dto("TRANSFORM_FILTER", Map.of(), List.of(Map.of("a", 1)))));
        assertTrue(e.getMessage().contains("condition"), "错误信息应含配置键，实际: " + e.getMessage());
    }
}
