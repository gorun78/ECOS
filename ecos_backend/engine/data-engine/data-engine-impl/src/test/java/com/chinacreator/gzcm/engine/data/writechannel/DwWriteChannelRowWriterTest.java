package com.chinacreator.gzcm.engine.data.writechannel;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * #10 写通道行载荷落表器（2026-11-28）——最小安全面单测。
 *
 * <p>只验「校验是否生效」与「SQL 是否参数化」，不连库（JdbcTemplate 为 mock）。</p>
 */
@ExtendWith(MockitoExtension.class)
class DwWriteChannelRowWriterTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private DwCarrierCatalogMapper catalogMapper;

    private DwWriteChannelRowWriter writer() {
        return new DwWriteChannelRowWriter(jdbcTemplate, catalogMapper);
    }

    @Test
    @DisplayName("rows 为空 / null ⇒ 0 行且不发任何 SQL")
    void emptyRowsIsNoOp() {
        assertEquals(0, writer().insertOne("ecos_dw", "t", null));
        assertEquals(0, writer().insertOne("ecos_dw", "t", Map.of()));
        verify(jdbcTemplate, never()).update(anyString(), (Object[]) org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("列不存在（columnTypeOf 返回 null）⇒ 拒绝，不执行 INSERT")
    void unknownColumnRejected() {
        when(catalogMapper.columnTypeOf("ecos_dw", "t", "ghost")).thenReturn(null);

        Map<String, Object> rows = new LinkedHashMap<>();
        rows.put("ghost", "x");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> writer().insertOne("ecos_dw", "t", rows));
        assertTrue(ex.getMessage().contains("列不存在"), ex.getMessage());
        verify(jdbcTemplate, never()).update(anyString(), (Object[]) org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("非法标识符（引号/分号注入）⇒ 拒绝")
    void unsafeIdentifierRejected() {
        Map<String, Object> rows = new LinkedHashMap<>();
        rows.put("ok", 1);
        assertThrows(IllegalArgumentException.class,
                () -> writer().insertOne("ecos_dw", "t; DROP TABLE x", rows));

        Map<String, Object> rows2 = new LinkedHashMap<>();
        rows2.put("a\"b", 1);
        assertThrows(IllegalArgumentException.class,
                () -> writer().insertOne("ecos_dw", "t", rows2));
    }

    @Test
    @DisplayName("合法列 ⇒ 参数化 INSERT（列名双引号包裹，值走 ? 占位）")
    void validRowInsertsParametrized() {
        when(catalogMapper.columnTypeOf("ecos_dw", "t", "a")).thenReturn("integer");
        when(catalogMapper.columnTypeOf("ecos_dw", "t", "b")).thenReturn("text");
        when(jdbcTemplate.update(anyString(), eq(new Object[]{1, "x"}))).thenReturn(1);

        Map<String, Object> rows = new LinkedHashMap<>();
        rows.put("a", 1);
        rows.put("b", "x");

        assertEquals(1, writer().insertOne("ecos_dw", "t", rows));
        verify(jdbcTemplate).update(
                eq("INSERT INTO \"ecos_dw\".\"t\" (\"a\", \"b\") VALUES (?, ?)"),
                eq(new Object[]{1, "x"}));
    }
}
