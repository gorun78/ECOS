package com.chinacreator.gzcm.engine.data.service;

import com.chinacreator.gzcm.common.data.model.DataResource;
import com.chinacreator.gzcm.engine.data.repository.DataResourceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * E20 回归门禁：{@link ResourceSyncService#syncResource} 的<b>返回值语义</b>。
 *
 * <p>缺陷：update 分支曾返回 {@code resource.getResourceId()}——Connector 每轮
 * {@code listResources} 新生成的随机 UUID，<b>从未落库</b>。采集链路拿它去写
 * {@code td_data_field} 会挂成孤儿行（字段行存在但按真实资源 id 查恒 0），
 * 回写 {@code td_data_resource.field_count} 也恒 {@code Updates: 0}。
 * 本测试锁定：update 分支必须返回库内既有行 ID。</p>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("E20：syncResource update 分支返回库内既有行 ID")
class ResourceSyncServiceReturnIdTest {

    @Mock
    private DataResourceRepository resourceRepository;

    @InjectMocks
    private ResourceSyncService resourceSyncService;

    @Test
    @DisplayName("既有行命中 → 返回既有 resource_id（非 Connector 新 UUID）")
    void updateBranchReturnsPersistedResourceId() {
        DataResource stored = new DataResource();
        stored.setResourceId("db-row-id-001");
        stored.setResourceName("progress_payment_plan");
        stored.setSourcePath("enterprise_src.progress_payment_plan");
        when(resourceRepository.findByDatasource("ds1")).thenReturn(List.of(stored));

        DataResource incoming = new DataResource();
        incoming.setResourceId("connector-fresh-uuid");   // Connector 每轮新生成的，库里没有
        incoming.setResourceName("progress_payment_plan");
        incoming.setSourcePath("enterprise_src.progress_payment_plan");

        String returned = resourceSyncService.syncResource("ds1", incoming, null);

        assertEquals("db-row-id-001", returned,
                "update 分支必须返回库内既有行 ID，否则 td_data_field 会挂孤儿行");
        verify(resourceRepository).update(stored);
    }

    @Test
    @DisplayName("新行插入 → 返回本次生成的 resource_id")
    void insertBranchReturnsNewResourceId() {
        when(resourceRepository.findByDatasource("ds1")).thenReturn(List.of());

        DataResource incoming = new DataResource();
        incoming.setResourceId("brand-new-id");
        incoming.setResourceName("t1");
        incoming.setSourcePath("public.t1");

        assertEquals("brand-new-id", resourceSyncService.syncResource("ds1", incoming, null));
        verify(resourceRepository).insert(incoming);
    }
}
