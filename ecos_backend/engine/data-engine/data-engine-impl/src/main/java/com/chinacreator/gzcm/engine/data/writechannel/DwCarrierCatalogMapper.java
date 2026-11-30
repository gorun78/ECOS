package com.chinacreator.gzcm.engine.data.writechannel;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * F02-05 / MC02 · 载体列元数据查询 Mapper。
 * <p>唯一写通道对 WHERE 列做「类型判」时需知列类型；本 Mapper 经
 * {@code information_schema} 取 PG 载体列类型（只读元数据，无业务写）。
 * 表/schema 不存在或列不存在 → 返回 {@code null}，守卫退化为保守命名判。
 */
@Mapper
public interface DwCarrierCatalogMapper {

    /**
     * @param schema  目标 schema（MC06 解析后）
     * @param table   目标表名（不含 schema）
     * @param column  列名
     * @return 列类型（大写，如 VARCHAR / TIMESTAMP / JSON）；元数据不可得返回 null
     */
    String columnTypeOf(@Param("schema") String schema,
                        @Param("table") String table,
                        @Param("column") String column);

    /**
     * E50（2026-11-28 DIKCW 界面演练实证）：列清单。
     *
     * <p>写通道登记载体后，前端「本体映射」要按列做自动映射，而
     * {@code GET /api/v1/datanet/metadata/fields/{resourceId}} 读的是
     * {@code td_data_field}；此前只登记载体不登记列 ⇒ 映射下拉有表无列、智能映射 0 命中。
     * 本方法只读 information_schema，无业务写。表不存在返回空列表。</p>
     *
     * @param schema 目标 schema
     * @param table  目标表名
     * @return 列元数据（column_name / data_type / is_nullable / ordinal_position）
     */
    java.util.List<java.util.Map<String, Object>> listColumns(@Param("schema") String schema,
                                                              @Param("table") String table);
}
