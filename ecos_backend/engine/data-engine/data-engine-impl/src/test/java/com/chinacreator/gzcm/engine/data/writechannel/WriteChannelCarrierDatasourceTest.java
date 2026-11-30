package com.chinacreator.gzcm.engine.data.writechannel;

import com.chinacreator.gzcm.common.data.model.DataResource;
import com.chinacreator.gzcm.engine.data.dto.WriteChannelRequest;
import com.chinacreator.gzcm.runtime.eventbus.EventBusService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static com.chinacreator.gzcm.engine.data.writechannel.WriteChannelTestFixtures.baseRequest;
import static com.chinacreator.gzcm.engine.data.writechannel.WriteChannelTestFixtures.wire;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * #9 回归门禁（2026-11-28）：写通道载体登记的 {@code datasource_id} 必须有值。
 *
 * <p><b>缺陷背景</b>：{@code td_data_resource.datasource_id} 自 V19 建表即 {@code NOT NULL}，
 * 而 {@code DwWriteChannelService} 登记载体时从不赋值 ⇒ INSERT 500 ⇒ 写通道整体不可用。
 * 演练（第十坑）当时以 {@code ALTER TABLE ... DROP NOT NULL} 作环境适配绕行，代码侧未修。
 *
 * <p><b>锁定的语义</b>：调用方给出 {@code datasourceId} 则原样落库；缺省/空白填
 * {@code "unknown"}（而不是 NULL），使代码在「列 NOT NULL」与「列已放宽可空」两种库态下
 * 都能成功写入，不再依赖环境补丁。
 */
@DisplayName("#9：写通道载体 datasource_id 非空")
class WriteChannelCarrierDatasourceTest {

    @Test
    @DisplayName("调用方显式给出 datasourceId ⇒ 原样落库")
    void usesExplicitDatasourceId() {
        WriteChannelTestFixtures.Ctx ctx = wire(mock(EventBusService.class));
        ctx.buildService();

        WriteChannelRequest req = baseRequest();
        req.setDatasourceId(" ds-his-001 ");
        ctx.service.write(req);

        assertEquals("ds-his-001", captureCarrier(ctx).getDatasourceId());
    }

    @Test
    @DisplayName("datasourceId 缺省 ⇒ 填 unknown（不留 NULL，兼容列 NOT NULL）")
    void defaultsToUnknownWhenAbsent() {
        WriteChannelTestFixtures.Ctx ctx = wire(mock(EventBusService.class));
        ctx.buildService();

        DataResource carrier = null;
        ctx.service.write(baseRequest());
        carrier = captureCarrier(ctx);

        assertNotNull(carrier.getDatasourceId(), "datasource_id 不得为 null（V19 建表即 NOT NULL）");
        assertEquals("unknown", carrier.getDatasourceId());
    }

    @Test
    @DisplayName("datasourceId 为空白串 ⇒ 同样填 unknown")
    void defaultsToUnknownWhenBlank() {
        WriteChannelTestFixtures.Ctx ctx = wire(mock(EventBusService.class));
        ctx.buildService();

        WriteChannelRequest req = baseRequest();
        req.setDatasourceId("   ");
        ctx.service.write(req);

        assertEquals("unknown", captureCarrier(ctx).getDatasourceId());
    }

    private static DataResource captureCarrier(WriteChannelTestFixtures.Ctx ctx) {
        ArgumentCaptor<DataResource> captor = ArgumentCaptor.forClass(DataResource.class);
        verify(ctx.dataResourceRepository).insert(captor.capture());
        return captor.getValue();
    }
}
