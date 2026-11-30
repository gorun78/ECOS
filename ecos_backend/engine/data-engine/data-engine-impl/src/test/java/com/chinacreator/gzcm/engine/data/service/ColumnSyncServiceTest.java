package com.chinacreator.gzcm.engine.data.service;

import com.chinacreator.gzcm.common.data.model.ColumnMetadata;
import com.chinacreator.gzcm.common.data.model.DataField;
import com.chinacreator.gzcm.engine.data.dao.MetadataDao;
import com.chinacreator.gzcm.engine.data.repository.DataResourceRepository;
import com.chinacreator.gzcm.runtime.access.connector.Connector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * E20 回归门禁（2026-11-28）：元数据采集的 {@code td_data_field} 写面。
 *
 * <p>缺陷背景：采集链路（{@code MetadataServiceImpl.collectAll} /
 * {@code MetadataCollectTaskExecutor}）此前只写 {@code td_data_resource}，
 * 全仓无 {@code td_data_field} INSERT ⇒ 字段元数据恒空 ⇒ 抽取 C4 恒拒。
 * 本测试锁定 {@link ColumnSyncService} 的四条行为：
 * <ol>
 *   <li>列面可读 → 先删后插（快照语义）+ 回写 field_count；</li>
 *   <li>{@code ColumnMetadata} 的 null 属性落 {@code DataField} 仍为 null（不伪造 varchar/false）；</li>
 *   <li>连接器不支持列面（UnsupportedOperationException）→ 不清空既有行；</li>
 *   <li>列面取数异常 → 不清空既有行、不抛。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("E20：采集链路 td_data_field 写面（列表同步 + 降级不清空）")
class ColumnSyncServiceTest {

    @Mock
    private MetadataDao metadataDao;
    @Mock
    private DataResourceRepository resourceRepository;
    @Mock
    private Connector connector;

    @InjectMocks
    private ColumnSyncService columnSyncService;

    @Test
    @DisplayName("列面可读 → 先删后插 + 回写 field_count")
    void syncsColumnsAndRewritesFieldCount() {
        when(connector.listColumns("cfg", "public.orders")).thenReturn(List.of(
                new ColumnMetadata("id", "int8", Boolean.TRUE, "主键"),
                new ColumnMetadata("name", null, null, null)));
        when(metadataDao.insertFields(eq("res1"), any())).thenReturn(2);

        ColumnSyncService.Outcome outcome =
                columnSyncService.syncResourceColumns(connector, "cfg", "res1", "public.orders");

        assertEquals(ColumnSyncService.Outcome.OK, outcome);
        verify(metadataDao).deleteFieldsByResource("res1");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DataField>> captor = ArgumentCaptor.forClass(List.class);
        verify(metadataDao).insertFields(eq("res1"), captor.capture());
        List<DataField> written = captor.getValue();
        assertEquals(2, written.size());
        // required=TRUE → nullable=FALSE；未知 null 保持 null（不替驱动说话）
        assertEquals(Boolean.FALSE, written.get(0).getNullable());
        assertEquals("int8", written.get(0).getDataType());
        assertEquals("主键", written.get(0).getDescription());
        assertEquals(1, written.get(0).getSortOrder());
        assertNull(written.get(1).getDataType());
        assertNull(written.get(1).getNullable());
        assertEquals(2, written.get(1).getSortOrder());

        verify(resourceRepository).updateFieldCount("res1", 2);
    }

    @Test
    @DisplayName("连接器不支持列面 → SKIPPED 且不清空既有行")
    void unsupportedColumnSurfaceDoesNotWipeExistingRows() {
        when(connector.listColumns(anyString(), anyString()))
                .thenThrow(new UnsupportedOperationException("REST 无声明式列面"));

        ColumnSyncService.Outcome outcome =
                columnSyncService.syncResourceColumns(connector, "cfg", "res1", "endpoint");

        assertEquals(ColumnSyncService.Outcome.SKIPPED_UNSUPPORTED, outcome);
        verify(metadataDao, never()).deleteFieldsByResource(anyString());
        verify(metadataDao, never()).insertFields(anyString(), any());
        verifyNoInteractions(resourceRepository);
    }

    @Test
    @DisplayName("列面取数异常 → FAILED 且不清空既有行")
    void failedColumnReadDoesNotWipeExistingRows() {
        when(connector.listColumns(anyString(), anyString()))
                .thenThrow(new RuntimeException("连接超时"));

        ColumnSyncService.Outcome outcome =
                columnSyncService.syncResourceColumns(connector, "cfg", "res1", "public.t");

        assertEquals(ColumnSyncService.Outcome.FAILED, outcome);
        verify(metadataDao, never()).deleteFieldsByResource(anyString());
        verifyNoInteractions(resourceRepository);
    }

    @Test
    @DisplayName("objectRef 为空 → FAILED，不触碰 DAO")
    void blankObjectRefIsRejectedWithoutDaoCalls() {
        assertEquals(ColumnSyncService.Outcome.FAILED,
                columnSyncService.syncResourceColumns(connector, "cfg", "res1", " "));
        verifyNoInteractions(metadataDao, resourceRepository, connector);
    }
}
