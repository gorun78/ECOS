package com.chinacreator.gzcm.engine.data.writechannel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 写通道行载荷落表（#10，2026-11-28 用户授权「实现最小安全版本」）。
 *
 * <p><b>背景</b>：{@link DwWriteChannelService#write} 此前只做载体登记 + 幂等台账 +
 * 审计/事件，{@code WriteChannelRequest.rows}（动态列→值）<b>零消费</b>——调用方
 * 送来行数据却从不落表，写通道对外宣称"写入成功"而库里什么都没有
 * （2026-11-27 演练 §五 #10 实测：{@code getRows} 全仓零调用）。</p>
 *
 * <p><b>安全边界（最小面实现，宁严勿宽）</b>：</p>
 * <ol>
 *   <li><b>列必须真实存在</b>：每个键都过 {@link DwCarrierCatalogMapper#columnTypeOf}
 *       查 information_schema；查不到即拒（等价 MC02 列白名单，不新建第二套解析）。</li>
 *   <li><b>标识符不可注入</b>：schema/table/column 一律先过 {@link #SAFE_IDENT}
 *       再以 {@code "} 包裹拼入 SQL；值全部走 {@code ?} 参数绑定（绝不拼字面量）。</li>
 *   <li><b>空集即空操作</b>：rows 为 null/空 → 返回 0 行，不产生任何 SQL，
 *       保持既有调用方（当前全仓无 rows 调用方）行为不变。</li>
 *   <li><b>单行语义</b>：本版只支持单行 INSERT（{@code rows} 为列→值映射，
 *       与 DTO 声明一致）；批量为后续需求再扩。</li>
 *   <li><b>失败硬抛</b>：任何校验失败或 SQL 异常直接抛出，由
 *       {@link DwWriteChannelService} 折成 400/403，禁静默吞掉（诚实性优先）。</li>
 * </ol>
 *
 * <p>不做的事（避免越界）：不建表、不做 upsert、不改列类型、不写 jsonb 转换、
 * 不绕 MC01（主键由调用方在 rows 里给，缺主键由 DB 报错→如实 400）。</p>
 */
@Component
public class DwWriteChannelRowWriter {

    private static final Logger log = LoggerFactory.getLogger(DwWriteChannelRowWriter.class);

    /** 合法标识符：字母/下划线开头，字母数字下划线，≤63（PG 上限）。点号/引号/空格一律拒。 */
    private static final Pattern SAFE_IDENT = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,62}$");

    private final JdbcTemplate jdbcTemplate;
    private final DwCarrierCatalogMapper catalogMapper;

    public DwWriteChannelRowWriter(JdbcTemplate jdbcTemplate, DwCarrierCatalogMapper catalogMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.catalogMapper = catalogMapper;
    }

    /**
     * 按 {@code rows} 动态插入一行。
     *
     * @param schema 目标 schema（须已过 {@link DwSchemaQualifier} 解析）
     * @param table  目标表
     * @param rows   列→值（列名来自调用方，必须真实存在于表上）
     * @return 影响行数（0 = rows 为空未执行；正常插入为 1）
     * @throws IllegalArgumentException 标识符非法 / 列不存在 / 值为空集（由属主折 400）
     */
    public int insertOne(String schema, String table, Map<String, Object> rows) {
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        requireIdent("schema", schema);
        requireIdent("table", table);

        List<String> columns = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        for (Map.Entry<String, Object> e : rows.entrySet()) {
            String column = e.getKey();
            requireIdent("column", column);
            String type = catalogMapper.columnTypeOf(schema, table, column);
            if (type == null || type.isBlank()) {
                throw new IllegalArgumentException(
                        "列不存在或不可写: " + schema + "." + table + "." + column + "（MC02 列白名单）");
            }
            columns.add(column);
            values.add(e.getValue());
        }

        String columnList = columns.stream()
                .map(c -> "\"" + c + "\"")
                .reduce((a, b) -> a + ", " + b)
                .orElseThrow();
        String placeholders = String.join(", ", java.util.Collections.nCopies(columns.size(), "?"));
        String sql = "INSERT INTO \"" + schema + "\".\"" + table + "\" (" + columnList
                + ") VALUES (" + placeholders + ")";

        int affected = jdbcTemplate.update(sql, values.toArray());
        log.info("写通道行落表: {}.{} 列={} 行数={}", schema, table, columns, affected);
        return affected;
    }

    private static void requireIdent(String what, String value) {
        if (value == null || !SAFE_IDENT.matcher(value).matches()) {
            throw new IllegalArgumentException("非法标识符(" + what + "): " + value);
        }
    }
}
