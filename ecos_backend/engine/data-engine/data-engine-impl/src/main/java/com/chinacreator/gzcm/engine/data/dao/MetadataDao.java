package com.chinacreator.gzcm.engine.data.dao;

import com.chinacreator.gzcm.common.data.model.DataField;
import com.chinacreator.gzcm.runtime.core.database.support.JdbcTemplateDaoSupport;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * MetadataServiceImpl 的 JDBC 数据访问层。
 * <p>td_data_field 字段清单查询与采集落库都走本 DAO（E20：写面曾整体缺失）。</p>
 */
@Repository
public class MetadataDao extends JdbcTemplateDaoSupport {

    public List<DataField> getFields(String resourceId) {
        return jdbcTemplate.query(
            "SELECT * FROM td_data_field WHERE resource_id = ? ORDER BY field_order",
            (rs, i) -> {
                DataField f = new DataField();
                f.setFieldId(rs.getString("field_id"));
                f.setResourceId(rs.getString("resource_id"));
                f.setFieldName(rs.getString("field_name"));
                f.setFieldAlias(rs.getString("field_alias"));
                f.setDataType(rs.getString("field_type"));
                f.setDataLength(rs.getInt("field_length"));
                f.setDataPrecision(rs.getInt("data_precision"));
                Boolean nullable = rs.getBoolean("nullable");
                f.setNullable(nullable);
                Boolean pk = rs.getBoolean("is_primary_key");
                f.setPrimaryKey(pk);
                f.setDefaultValue(rs.getString("default_value"));
                f.setDescription(rs.getString("description"));
                f.setSortOrder(rs.getInt("field_order"));
                return f;
            },
            resourceId
        );
    }

    /**
     * 按资源 ID 的<b>物理路径</b>回溯字段行（E20 回落腿）。
     *
     * <p>场景：同一张物理表在 {@code td_data_resource} 里可能有多条登记行（采集写
     * {@code datasource_id=<ds>}/RAW，数据湖登记写 {@code data-lake}/CURATED），
     * {@code resource_id} 不同但 {@code source_path} 相同。采集只写 RAW 行，
     * 抽取链读 CURATED 行 ⇒ 字段恒空。本方法沿 {@code source_path} 取该物理表的
     * 任一行字段，供 {@code MetadataServiceImpl.getFields} 在自身为空时回落。</p>
     *
     * @param resourceId 资源 ID（任意一条登记行）
     * @return 字段清单（按 field_order）；无同路径字段时为空集合
     */
    public List<DataField> findFieldsBySameSourcePath(String resourceId) {
        return jdbcTemplate.query(
            "SELECT f.* FROM td_data_field f "
                + "JOIN td_data_resource r ON f.resource_id = r.resource_id "
                + "WHERE r.source_path = (SELECT source_path FROM td_data_resource WHERE resource_id = ?) "
                + "ORDER BY f.field_order",
            (rs, i) -> {
                DataField f = new DataField();
                f.setFieldId(rs.getString("field_id"));
                f.setResourceId(rs.getString("resource_id"));
                f.setFieldName(rs.getString("field_name"));
                f.setFieldAlias(rs.getString("field_alias"));
                f.setDataType(rs.getString("field_type"));
                f.setDataLength(rs.getInt("field_length"));
                f.setDataPrecision(rs.getInt("data_precision"));
                f.setNullable(rs.getBoolean("nullable"));
                f.setPrimaryKey(rs.getBoolean("is_primary_key"));
                f.setDefaultValue(rs.getString("default_value"));
                f.setDescription(rs.getString("description"));
                f.setSortOrder(rs.getInt("field_order"));
                return f;
            },
            resourceId
        );
    }

    /**
     * 清空某资源的全部字段行（采集重写前调用，保证幂等不堆积）。
     *
     * @param resourceId 资源 ID
     * @return 删除行数
     */
    public int deleteFieldsByResource(String resourceId) {
        return jdbcTemplate.update("DELETE FROM td_data_field WHERE resource_id = ?", resourceId);
    }

    /**
     * 批量插入字段元数据（E20 修复：采集链路此前无任何 td_data_field 写面）。
     *
     * <p>列名对齐 {@code ecos_control.td_data_field} DDL（field_id/resource_id/field_name/
     * field_alias/field_type/field_length/data_precision/nullable/is_primary_key/
     * default_value/description/field_order）；{@code nullable}/{@code is_primary_key}
     * 在库内是 smallint，这里把 {@code Boolean} 折成 1/0，未知（null）落 1（可空）。
     * 调用方须先 {@link #deleteFieldsByResource} 再插入，避免重跑堆积。</p>
     *
     * @param resourceId 资源 ID
     * @param fields     字段清单（fieldId 为空时由调用方预生成）
     * @return 插入行数
     */
    public int insertFields(String resourceId, List<DataField> fields) {
        if (fields == null || fields.isEmpty()) {
            return 0;
        }
        String sql = "INSERT INTO td_data_field (field_id, resource_id, field_name, field_alias, "
                + "field_type, field_length, data_precision, nullable, is_primary_key, "
                + "default_value, description, field_order) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        int[] affected = jdbcTemplate.batchUpdate(sql, fields.stream()
                .map(f -> new Object[]{
                        f.getFieldId() != null ? f.getFieldId()
                                : java.util.UUID.randomUUID().toString().replace("-", ""),
                        resourceId,
                        f.getFieldName(),
                        f.getFieldAlias(),
                        f.getDataType(),
                        f.getDataLength() == null ? 0 : f.getDataLength(),
                        f.getDataPrecision() == null ? 0 : f.getDataPrecision(),
                        Boolean.FALSE.equals(f.getNullable()) ? 0 : 1,
                        Boolean.TRUE.equals(f.getPrimaryKey()) ? 1 : 0,
                        f.getDefaultValue(),
                        f.getDescription(),
                        f.getSortOrder() == null ? 0 : f.getSortOrder()
                })
                .toList());
        int total = 0;
        for (int n : affected) {
            total += n;
        }
        return total;
    }
}
