package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.engine.data.DataSourceService;
import com.chinacreator.gzcm.engine.data.UdfService;
import com.chinacreator.gzcm.engine.data.dao.PipelineExecutionDao;
import com.chinacreator.gzcm.engine.data.service.DataLakeResourceService;
import com.chinacreator.gzcm.runtime.access.connector.ConnectorFactory;
import com.chinacreator.gzcm.runtime.access.connector.CsvConnector;
import com.chinacreator.gzcm.runtime.access.storage.MinioStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PipelineTransformChainTest — P0 链路回归（2026-12-14 数据管道算子整理）：
 * <ul>
 *   <li>TRANSFORM_SQL 配置键兼容：{@code transformSql}（前端历史键）必须可执行</li>
 *   <li>TRANSFORM_SQL 携带上游输入执行（{@code ${input}} 占位符走临时表装载腿）</li>
 *   <li>OUTPUT_OBJECT 消费上游产出行（不再只读 config.rows 假成功）</li>
 *   <li>OUTPUT_OBJECT 无任何数据来源时显式失败（不再 skip 0 行报 COMPLETED）</li>
 * </ul>
 * 不涉及 PG / 网络：repository / connectorFactory / DAO 全部 mock。
 */
class PipelineTransformChainTest {

    private PipelineRepository repository;
    private ConnectorFactory connectorFactory;
    private PipelineExecutionDao executionDao;
    private DataLakeResourceService dataLakeResourceService;
    private PipelineExecutionService service;

    @BeforeEach
    void setUp() {
        this.repository = mock(PipelineRepository.class);
        this.connectorFactory = mock(ConnectorFactory.class);
        this.executionDao = mock(PipelineExecutionDao.class);
        DataSourceService dataSourceService = mock(DataSourceService.class);
        UdfService udfService = mock(UdfService.class);
        this.dataLakeResourceService = mock(DataLakeResourceService.class);
        this.service = new PipelineExecutionService(
                repository, connectorFactory, executionDao, dataSourceService, udfService,
                mock(MinioStorageService.class), dataLakeResourceService);
    }

    @Test
    @DisplayName("TRANSFORM_SQL 仅配历史键 transformSql → 可执行（键兼容，不再误报 sql 必填）")
    void transformSqlLegacyKeyAccepted() {
        whenDef("p-legacy");
        whenNodes(List.of(node("t1", "TRANSFORM_SQL", "{\"transformSql\":\"SELECT 1 AS v\"}")));
        when(executionDao.transformQuery(anyString())).thenReturn(List.of(Map.of("v", 1L)));

        PipelineExecution exec = service.executePipeline("p-legacy");

        assertEquals("COMPLETED", exec.getStatus(),
                "历史键 transformSql 应被 TRANSFORM_SQL 接受，实际 error=" + exec.getErrorMessage());
        verify(executionDao).transformQuery("SELECT 1 AS v");
    }

    @Test
    @DisplayName("SOURCE_CSV → TRANSFORM_SQL(${input}) → OUTPUT_OBJECT 全链路：上游行集被消费并落表")
    void fullChainConsumesUpstreamRows() throws Exception {
        whenDef("p-chain");
        PipelineNode src = node("src", "SOURCE_CSV", "{\"filePath\":\"/tmp/a.csv\"}");
        PipelineNode tr = node("tr", "TRANSFORM_SQL", "{\"sql\":\"SELECT * FROM ${input}\"}");
        tr.setDependsOn("[\"src\"]");
        PipelineNode out = node("out", "OUTPUT_OBJECT", "{\"targetTable\":\"ecos_dw.t_chain\"}");
        out.setDependsOn("[\"tr\"]");
        whenNodes(List.of(src, tr, out));

        CsvConnector csv = mock(CsvConnector.class);
        when(connectorFactory.getConnector("SOURCE_CSV")).thenReturn(csv);
        List<Map<String, Object>> srcRows = List.of(Map.of("id", "1", "name", "a"));
        when(csv.readRows(anyString(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(srcRows);
        // 临时表装载腿：查询腿返回上游行（按占位符替换后执行）
        when(executionDao.transformQueryOnRows(anyString(), any())).thenReturn(srcRows);
        when(executionDao.insertRows(eq("ecos_dw.t_chain"), any())).thenReturn(1L);

        PipelineExecution exec = service.executePipeline("p-chain");

        assertEquals("COMPLETED", exec.getStatus(),
                "全链路应成功，实际 error=" + exec.getErrorMessage());
        // 占位符 SQL 走带上游的装载腿
        verify(executionDao).transformQueryOnRows(eq("SELECT * FROM ${input}"), any());
        // OUTPUT_OBJECT 消费上游行并真正写入
        verify(executionDao).insertRows(eq("ecos_dw.t_chain"), any());
        assertTrue(exec.getRowsProcessed() > 0,
                "OUTPUT_OBJECT 落表行数应计入总行数，实际=" + exec.getRowsProcessed());
    }

    @Test
    @DisplayName("OUTPUT_OBJECT 无 config.rows 也无上游行 → 显式失败（不假成功）")
    void outputObjectWithoutAnyRowsFails() {
        whenDef("p-norows");
        PipelineNode out = node("out", "OUTPUT_OBJECT", "{\"targetTable\":\"ecos_dw.t_x\"}");
        whenNodes(List.of(out));

        PipelineExecution exec = service.executePipeline("p-norows");

        assertEquals("FAILED", exec.getStatus(), "无数据来源应失败，实际 status=" + exec.getStatus());
        assertFalse(exec.getErrorMessage() == null || exec.getErrorMessage().isEmpty(),
                "失败必须带原因（点名 rows 缺失）");
    }

    // ─── helpers ──

    private void whenDef(String defId) {
        PipelineDefinition d = new PipelineDefinition();
        d.setId(defId);
        d.setName("def-" + defId);
        d.setStatus("ACTIVE");
        when(repository.findDefinitionById(defId)).thenReturn(d);
    }

    private void whenNodes(List<PipelineNode> nodes) {
        when(repository.findNodesByDefinitionId(anyString())).thenReturn(nodes);
        PipelineExecution rec = new PipelineExecution();
        rec.setId("e-" + System.nanoTime());
        rec.setStatus("PENDING");
        org.mockito.Mockito.doReturn(rec).when(repository)
                .insertExecution(any(PipelineExecution.class));
    }

    private PipelineNode node(String id, String type, String configJson) {
        PipelineNode n = new PipelineNode();
        n.setId(id);
        n.setNodeId(id);
        n.setDefinitionId("p-x-" + id);
        n.setType(type);
        n.setConfig(configJson);
        n.setDependsOn("[]");
        return n;
    }
}
