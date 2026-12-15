package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.common.exception.ValidationException;

import java.util.Locale;
import java.util.Set;

/**
 * 写入分层合规门禁（数据湖存储分层规范 §三 / §五 / 数据库访问规范 ST08）。
 *
 * <p>主执行器与调试执行器共用同一门禁，保证两条执行链的写入合规口径一致：
 * <ul>
 *   <li>{@code SINK_MINIO}：显式 objectName 必须落在 {@code raw/{zone}/...} 前缀（规范 §三：禁止新增
 *       {@code lake/}、{@code ods/}、{@code datalake/} 等其他前缀写新对象）；</li>
 *   <li>{@code OUTPUT_OBJECT} / {@code SINK}：目标表不得落在控制域 schema（{@code ecos_control} 及
 *       ST07 kindsLegacy 服务 schema 只停写不迁移 —— 管道作为业务域写通道，写入即违规）。</li>
 * </ul>
 *
 * <p>RT02 口径：{@code schema.table} 未带 schema 时按数据库默认 search_path 解析（不强制前缀）。
 */
final class WriteLayerCompliance {

    /** 近源层结构化 key 前缀（分层规范 §三） */
    private static final String RAW_STRUCTURED = "raw/structured/";

    /** 近源层非结构化 key 前缀（分层规范 §三） */
    private static final String RAW_UNSTRUCTURED = "raw/unstructured/";

    /** 旧前缀：保留可读，禁止新写（分层规范 §三） */
    private static final Set<String> LEGACY_READ_ONLY_PREFIXES = Set.of("datalake/", "lake/", "ods/");

    /** 控制域与 knownLegacy 服务 schema —— 业务域写通道禁入（ST07 / ST08） */
    private static final Set<String> CONTROL_DOMAIN_SCHEMAS = Set.of(
            "public", "ecos_control",
            "ecos_sysman", "ecos_datanet", "ecos_buszhi", "ecos_dccheng", "ecos_aiming");

    private WriteLayerCompliance() {
    }

    /**
     * 校验 SINK_MINIO 的显式 objectName 前缀合规。
     *
     * <p>未显式指定 objectName 时由 {@code LakeObjectKeys} 组装，天然合规，无需过此门禁。
     *
     * @param objectName 节点显式配置的对象名（已通过 {@code LakeObjectKeys.requireExplicitObjectKey}）
     * @throws ValidationException 前缀不在 {@code raw/{zone}/} 之下
     */
    static void requireRawPrefix(String objectName) {
        if (objectName == null || objectName.isBlank()) {
            return;
        }
        String key = objectName.trim().toLowerCase(Locale.ROOT);
        if (key.startsWith(RAW_STRUCTURED) || key.startsWith(RAW_UNSTRUCTURED)) {
            return;
        }
        for (String legacy : LEGACY_READ_ONLY_PREFIXES) {
            if (key.startsWith(legacy)) {
                throw new ValidationException("objectName",
                        "SINK_MINIO: 旧前缀 " + legacy + " 仅保留读取、禁止新写（分层规范 §三），"
                                + "请使用 raw/structured/ 或 raw/unstructured/ 前缀，实际: " + objectName);
            }
        }
        throw new ValidationException("objectName",
                "SINK_MINIO: 显式 objectName 必须落在 raw/structured/ 或 raw/unstructured/ 之下"
                        + "（分层规范 §三），实际: " + objectName);
    }

    /**
     * 校验写目标表不落在控制域 schema。
     *
     * @param nodeType  节点类型（错误信息定位用）
     * @param targetTable 目标表（{@code table} 或 {@code schema.table}）
     * @throws ValidationException 目标 schema 属控制域/knownLegacy
     */
    static void requireBusinessDomainTarget(String nodeType, String targetTable) {
        if (targetTable == null || targetTable.isBlank()) {
            return;
        }
        String table = targetTable.trim();
        int dot = table.indexOf('.');
        if (dot <= 0) {
            return; // 无 schema 限定：按 search_path 解析，不越权判定
        }
        String schema = unquote(table.substring(0, dot)).toLowerCase(Locale.ROOT);
        if (CONTROL_DOMAIN_SCHEMAS.contains(schema)) {
            throw new ValidationException("targetTable",
                    nodeType + ": 目标表 schema=" + schema + " 属控制域/遗留服务 schema，业务域写通道禁入"
                            + "（数据库访问规范 ST07/ST08），请写入 ecos_dw 业务 schema，实际: " + targetTable);
        }
    }

    /** 去掉 SQL 标识符两侧可能的双引号。 */
    private static String unquote(String ident) {
        String s = ident.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
}
