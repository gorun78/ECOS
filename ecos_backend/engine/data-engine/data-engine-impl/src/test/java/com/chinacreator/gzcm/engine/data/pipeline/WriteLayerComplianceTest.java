package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.common.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * WriteLayerComplianceTest — 写入分层合规门禁（分层规范 §三 / ST08）。
 *
 * <p>锁三件事：
 * <ol>
 *   <li>SINK_MINIO 显式 objectName 必须 raw/{zone}/ 前缀；旧前缀 datalake/ 等禁新写（错误信息指出前缀）；</li>
 *   <li>OUTPUT_OBJECT / SINK 目标表禁落控制域 schema（public/ecos_control/ecos_sysman…），业务 schema 放行；</li>
 *   <li>无 schema 限定的裸表名按 search_path 解析，不越权判定。</li>
 * </ol>
 */
@DisplayName("写入分层合规门禁（分层规范 §三 / ST08）")
class WriteLayerComplianceTest {

    // ── SINK_MINIO objectName 前缀 ──

    @Test
    @DisplayName("raw/structured/ 与 raw/unstructured/ 前缀 → 放行；空值 → 放行（组装路径不过门禁）")
    void rawPrefixesAllowed() {
        assertDoesNotThrow(() -> WriteLayerCompliance.requireRawPrefix(
                "raw/structured/ds1/orders/dt=2026-12-14/orders_20261214120000.csv"));
        assertDoesNotThrow(() -> WriteLayerCompliance.requireRawPrefix(
                "raw/unstructured/kb/doc-1/manual.pdf"));
        assertDoesNotThrow(() -> WriteLayerCompliance.requireRawPrefix(null));
        assertDoesNotThrow(() -> WriteLayerCompliance.requireRawPrefix("  "));
    }

    @Test
    @DisplayName("旧前缀 datalake/ 与任意非 raw/{zone}/ 前缀 → 拒绝且信息指出规范前缀")
    void legacyAndOtherPrefixesRejected() {
        ValidationException e1 = assertThrows(ValidationException.class,
                () -> WriteLayerCompliance.requireRawPrefix("datalake/ds1/orders_20260101.csv"));
        org.junit.jupiter.api.Assertions.assertTrue(e1.getMessage().contains("datalake/"),
                "应指出命中的旧前缀，实际: " + e1.getMessage());
        org.junit.jupiter.api.Assertions.assertTrue(e1.getMessage().contains("raw/structured/"),
                "应给出规范前缀指引，实际: " + e1.getMessage());

        ValidationException e2 = assertThrows(ValidationException.class,
                () -> WriteLayerCompliance.requireRawPrefix("lake/anything.csv"));
        org.junit.jupiter.api.Assertions.assertTrue(e2.getMessage().contains("lake/"));

        ValidationException e3 = assertThrows(ValidationException.class,
                () -> WriteLayerCompliance.requireRawPrefix("mydata/orders.csv"));
        org.junit.jupiter.api.Assertions.assertTrue(e3.getMessage().contains("raw/structured/"));
    }

    // ── 目标表 schema 域判定 ──

    @Test
    @DisplayName("控制域/遗留服务 schema → 拒绝；ecos_dw 与裸表名 → 放行")
    void controlSchemaRejectedBusinessAllowed() {
        for (String t : new String[]{"public.sys_config", "ecos_control.t_x", "ecos_sysman.t_y",
                "ecos_datanet.t_z", "\"public\".t_q"}) {
            ValidationException e = assertThrows(ValidationException.class,
                    () -> WriteLayerCompliance.requireBusinessDomainTarget("OUTPUT_OBJECT", t),
                    "应拒绝控制域目标表: " + t);
            org.junit.jupiter.api.Assertions.assertTrue(e.getMessage().contains("ST07/ST08"),
                    "错误信息应引用规范条款，实际: " + e.getMessage());
        }
        assertDoesNotThrow(() -> WriteLayerCompliance.requireBusinessDomainTarget("OUTPUT_OBJECT", "ecos_dw.t_ok"));
        assertDoesNotThrow(() -> WriteLayerCompliance.requireBusinessDomainTarget("SINK", "bare_table"));
        assertDoesNotThrow(() -> WriteLayerCompliance.requireBusinessDomainTarget("SINK", null));
    }
}
