package com.chinacreator.gzcm.engine.data.service;

import com.chinacreator.gzcm.common.data.model.DataField;
import com.chinacreator.gzcm.engine.data.DataSourceService;
import com.chinacreator.gzcm.engine.data.dao.MetadataDao;
import com.chinacreator.gzcm.engine.data.repository.DataSourceRepository;
import com.chinacreator.gzcm.runtime.access.connector.ConnectorFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * E20 回落腿回归门禁：{@code getFields(CURATED 行)} 必须能取到采集写进 RAW 行的
 * 同路径字段（同一物理表两条登记行，resource_id 不同、source_path 相同）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("E20：getFields 沿 source_path 回落")
class MetadataServiceGetFieldsFallbackTest {

    @Mock
    private MetadataDao metadataDao;
    @Mock
    private DataSourceRepository dataSourceRepository;
    @Mock
    private ConnectorFactory connectorFactory;
    @Mock
    private ResourceSyncService resourceSyncService;
    @Mock
    private ColumnSyncService columnSyncService;
    @Mock
    private DataSourceService dataSourceService;

    @InjectMocks
    private MetadataServiceImpl metadataService;

    @Test
    @DisplayName("自身空 → 回落同路径字段（抽取链读 CURATED 行可命中）")
    void fallsBackToSameSourcePathFields() {
        DataField f = new DataField();
        f.setFieldName("project_id");
        when(metadataDao.getFields("res-curated")).thenReturn(List.of());
        when(metadataDao.findFieldsBySameSourcePath("res-curated")).thenReturn(List.of(f));

        List<DataField> got = metadataService.getFields("res-curated");

        assertEquals(1, got.size());
        assertEquals("project_id", got.get(0).getFieldName());
    }

    @Test
    @DisplayName("自身有字段 → 直接返回，不触发回落")
    void doesNotFallBackWhenOwnFieldsExist() {
        DataField own = new DataField();
        own.setFieldName("own_col");
        when(metadataDao.getFields("res-raw")).thenReturn(List.of(own));

        List<DataField> got = metadataService.getFields("res-raw");

        assertEquals(1, got.size());
        assertEquals("own_col", got.get(0).getFieldName());
    }

    @Test
    @DisplayName("自身空且同路径也空 → 返回空（拿不到就是空，不伪造）")
    void returnsEmptyWhenBothEmpty() {
        when(metadataDao.getFields("res-x")).thenReturn(List.of());
        when(metadataDao.findFieldsBySameSourcePath("res-x")).thenReturn(List.of());

        assertTrue(metadataService.getFields("res-x").isEmpty());
    }
}
