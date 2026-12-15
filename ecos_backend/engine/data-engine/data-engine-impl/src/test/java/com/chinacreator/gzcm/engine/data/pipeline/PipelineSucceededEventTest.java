package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.common.event.PipelineEvent;
import com.chinacreator.gzcm.engine.data.DataSourceService;
import com.chinacreator.gzcm.engine.data.UdfService;
import com.chinacreator.gzcm.engine.data.dao.PipelineExecutionDao;
import com.chinacreator.gzcm.engine.data.service.DataLakeResourceService;
import com.chinacreator.gzcm.runtime.access.connector.ConnectorFactory;
import com.chinacreator.gzcm.runtime.access.storage.MinioStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * PipelineSucceededEventTest — F02-11 血缘派生 producer 端回归。
 *
 * <p>验收两件事：
 * <ol>
 *   <li>管道执行成功后确实发布 {@link PipelineEvent}（改前 producer 端缺失 → 监听器永不触发）；</li>
 *   <li>事件 {@code pipelineId} 携带 definitionId、类型落在监听器白名单（COLLECTION_COMPLETED），
 *       否则血缘派生拿不到派生键。</li>
 * </ol>
 * 并锁「未注入 publisher 时静默跳过」——测试/无事件容器环境下不得 NPE。
 */
@DisplayName("F02-11：管道成功 → 发布血缘派生事件（producer 端）")
class PipelineSucceededEventTest {

    private PipelineRepository repository;
    private PipelineExecutionDao executionDao;
    private PipelineExecutionService service;

    @BeforeEach
    void setUp() {
        this.repository = mock(PipelineRepository.class);
        this.executionDao = mock(PipelineExecutionDao.class);
        this.service = new PipelineExecutionService(
                repository, mock(ConnectorFactory.class), executionDao,
                mock(DataSourceService.class), mock(UdfService.class),
                mock(MinioStorageService.class), mock(DataLakeResourceService.class));
    }

    private static final class RecordingPublisher implements ApplicationEventPublisher {
        PipelineEvent captured;

        @Override
        public void publishEvent(Object event) {
            if (event instanceof PipelineEvent pe) {
                captured = pe;
            }
        }
    }

    @Test
    @DisplayName("执行成功 → 发布 COLLECTION_COMPLETED 且 pipelineId=definitionId")
    void publishesCollectionCompletedOnSuccess() {
        whenDef("def-evt");
        whenNodes(List.of(node("src", "TRANSFORM_SQL", "{\"sql\":\"SELECT 1 AS v\"}")));
        when(executionDao.transformQuery("SELECT 1 AS v")).thenReturn(List.of(Map.of("v", 1L)));

        RecordingPublisher publisher = new RecordingPublisher();
        setPublisher(publisher);

        PipelineExecution exec = service.executePipeline("def-evt");

        assertEquals("COMPLETED", exec.getStatus());
        assertTrue(publisher.captured != null, "成功分支必须发布 PipelineEvent（F02-11 producer 端）");
        assertEquals(PipelineEvent.EventType.COLLECTION_COMPLETED, publisher.captured.getEventType(),
                "类型须在 LineagePipelineEventListener 白名单内");
        assertEquals("def-evt", publisher.captured.getPipelineId(),
                "pipelineId 必须携带 definitionId（监听器派生键）");
        assertEquals(exec.getId(), publisher.captured.getMetadata().get("executionId"));
    }

    @Test
    @DisplayName("执行失败 → 不发布成功事件（禁把失败当派生输入）")
    void doesNotPublishOnFailure() {
        whenDef("def-fail");
        whenNodes(List.of(node("src", "TRANSFORM_SQL", "{\"sql\":\"SELECT 1\"}")));
        when(executionDao.transformQuery("SELECT 1")).thenThrow(new RuntimeException("boom"));

        RecordingPublisher publisher = new RecordingPublisher();
        setPublisher(publisher);

        PipelineExecution exec = service.executePipeline("def-fail");

        assertEquals("FAILED", exec.getStatus());
        assertNull(publisher.captured, "失败分支不得发布成功事件");
    }

    @Test
    @DisplayName("未注入 publisher（测试容器）→ 执行照常完成，不 NPE")
    void skipsWhenPublisherAbsent() {
        whenDef("def-nopub");
        whenNodes(List.of(node("src", "TRANSFORM_SQL", "{\"sql\":\"SELECT 1 AS v\"}")));
        when(executionDao.transformQuery("SELECT 1 AS v")).thenReturn(List.of(Map.of("v", 1L)));

        PipelineExecution exec = service.executePipeline("def-nopub");

        assertEquals("COMPLETED", exec.getStatus(), "无 publisher 时必须静默跳过、不影响执行");
    }

    /** 纯 JDK 反射注入（本模块测试类路径无 spring-test）。 */
    private void setPublisher(ApplicationEventPublisher publisher) {
        try {
            java.lang.reflect.Field f = PipelineExecutionService.class.getDeclaredField("eventPublisher");
            f.setAccessible(true);
            f.set(service, publisher);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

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
        org.mockito.Mockito.doReturn(rec).when(repository).insertExecution(any(PipelineExecution.class));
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
