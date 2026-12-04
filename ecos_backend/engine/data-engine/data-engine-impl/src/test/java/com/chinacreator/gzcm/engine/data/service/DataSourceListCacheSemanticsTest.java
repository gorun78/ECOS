package com.chinacreator.gzcm.engine.data.service;

import com.chinacreator.gzcm.common.data.dto.DataSourceDTO;
import com.chinacreator.gzcm.engine.data.datasource.entity.DataSourceEntity;
import com.chinacreator.gzcm.runtime.access.connector.ConnectorFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PMO-75 批4-T2（裁决 R-4：单实例接受 ≤5min 最终一致）— 数据源列表缓存语义锁定。
 *
 * <p>锁定三条既有语义（防后续改动静默破坏）：
 * ① 列表缓存命中即免库（第二次 listAll 不再查服务）；
 * ② register/update/remove 后本实例缓存失效（下一次 listAll 必回源）；
 * ③ 缓存的是列表快照本身（引用语义未变）。
 * 跨实例陈旧读上限 = Caffeine expireAfterWrite 5min（README 登记，不在本测试范围）。</p>
 */
class DataSourceListCacheSemanticsTest {

    private DataSourceServiceImpl dataSourceService;
    private DataSourceRegistryService registry;

    @BeforeEach
    void setUp() {
        dataSourceService = mock(DataSourceServiceImpl.class);
        ConnectorFactory factory = mock(ConnectorFactory.class);
        registry = new DataSourceRegistryService(dataSourceService, factory);
    }

    private static DataSourceEntity ds(String id) {
        DataSourceEntity e = new DataSourceEntity();
        e.setDatasourceId(id);
        return e;
    }

    @Test
    @DisplayName("缓存命中免库：连续 listAll 两次只查一次服务")
    void listAllCachesWithinInstance() {
        when(dataSourceService.listAll()).thenReturn(List.of(ds("a")));

        registry.listAll();
        registry.listAll();

        verify(dataSourceService, times(1)).listAll();
    }

    @Test
    @DisplayName("register 后失效：下一次 listAll 回源")
    void registerInvalidatesCache() {
        when(dataSourceService.listAll()).thenReturn(List.of(ds("a")));
        when(dataSourceService.register(any(DataSourceDTO.class))).thenReturn(ds("b"));

        registry.listAll();                       // 填充缓存
        registry.register(new DataSourceDTO());   // 写后失效
        registry.listAll();                       // 必须回源

        verify(dataSourceService, times(2)).listAll();
    }

    @Test
    @DisplayName("update 后失效：下一次 listAll 回源")
    void updateInvalidatesCache() {
        when(dataSourceService.listAll()).thenReturn(List.of(ds("a")));
        when(dataSourceService.updateDataSource(anyString(), any(DataSourceDTO.class))).thenReturn(ds("a"));

        registry.listAll();
        registry.update("a", new DataSourceDTO());
        registry.listAll();

        verify(dataSourceService, times(2)).listAll();
    }

    @Test
    @DisplayName("remove 后失效：下一次 listAll 回源")
    void removeInvalidatesCache() {
        when(dataSourceService.listAll()).thenReturn(List.of(ds("a")));

        registry.listAll();
        registry.remove("a");
        registry.listAll();

        verify(dataSourceService, times(2)).listAll();
    }

    @Test
    @DisplayName("缓存荷载为列表快照本身（引用语义未变）")
    void cacheHoldsSameSnapshot() {
        List<DataSourceEntity> snapshot = List.of(ds("a"));
        when(dataSourceService.listAll()).thenReturn(snapshot);

        assertSame(snapshot, registry.listAll());
        assertSame(snapshot, registry.listAll());
    }
}
