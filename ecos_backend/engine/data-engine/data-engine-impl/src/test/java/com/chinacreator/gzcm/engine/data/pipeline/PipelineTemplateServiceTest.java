package com.chinacreator.gzcm.engine.data.pipeline;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PipelineTemplateServiceTest — 模板目录与算子目录一致性。
 *
 * <p>锁三件事：
 * <ol>
 *   <li>四套模板齐备且 id/名称唯一；</li>
 *   <li>模板内节点类型全部在 {@link PipelineNodeTypesCatalog#SUPPORTED} 内（防模板引用未实现算子）；</li>
 *   <li>各模板 dependsOn 引用的节点在模板内存在（DAG 结构性）。</li>
 * </ol>
 */
@DisplayName("管道模板目录（PipelineTemplateService）")
class PipelineTemplateServiceTest {

    private final PipelineTemplateService service = new PipelineTemplateService();

    @Test
    @DisplayName("四套模板 id 唯一，覆盖 RAW/CURATED/APPLICATION 三档目标层")
    void templatesPresentAndUnique() {
        List<PipelineTemplateVO> templates = service.listTemplates();
        assertEquals(4, templates.size(), "模板目录应有 4 套");
        Set<String> ids = new HashSet<>();
        Set<String> layers = new HashSet<>();
        for (PipelineTemplateVO t : templates) {
            assertTrue(ids.add(t.getId()), "模板 id 应唯一: " + t.getId());
            assertTrue(t.getNodes() != null && !t.getNodes().isEmpty(), "模板节点不应为空: " + t.getId());
            layers.add(t.getTargetLayer());
        }
        assertTrue(layers.containsAll(List.of("RAW", "CURATED", "APPLICATION")),
                "应覆盖 RAW/CURATED/APPLICATION 三档目标层，实际: " + layers);
    }

    @Test
    @DisplayName("模板节点类型全部在算子目录 SUPPORTED 内（H13 单源一致性）")
    void allTemplateNodeTypesSupported() {
        for (PipelineTemplateVO t : service.listTemplates()) {
            for (PipelineTemplateVO.TemplateNode n : t.getNodes()) {
                assertTrue(PipelineNodeTypesCatalog.SUPPORTED.contains(n.getType()),
                        "模板 " + t.getId() + " 引用未登记算子: " + n.getType());
            }
        }
    }

    @Test
    @DisplayName("模板 dependsOn 引用模板内既有节点（DAG 无悬空边）")
    void dependsOnResolvesWithinTemplate() {
        for (PipelineTemplateVO t : service.listTemplates()) {
            Set<String> nodeIds = new HashSet<>();
            for (PipelineTemplateVO.TemplateNode n : t.getNodes()) {
                nodeIds.add(n.getNodeId());
            }
            for (PipelineTemplateVO.TemplateNode n : t.getNodes()) {
                for (String dep : n.getDependsOn()) {
                    assertTrue(nodeIds.contains(dep),
                            "模板 " + t.getId() + " 节点 " + n.getNodeId() + " 依赖悬空: " + dep);
                }
            }
        }
    }
}
