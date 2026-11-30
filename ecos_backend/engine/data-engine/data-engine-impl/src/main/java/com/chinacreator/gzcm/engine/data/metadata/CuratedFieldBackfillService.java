package com.chinacreator.gzcm.engine.data.metadata;

import com.chinacreator.gzcm.common.data.model.DataField;
import com.chinacreator.gzcm.common.exception.ValidationException;
import com.chinacreator.gzcm.engine.data.dao.ColumnCatalogDao;
import com.chinacreator.gzcm.engine.data.dao.MetadataDao;
import com.chinacreator.gzcm.common.data.model.DataResource;
import com.chinacreator.gzcm.engine.data.repository.DataResourceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CURATED 资源字段元数据回采（E42，2026-11-28 DIKCW 演练实证）。
 *
 * <h3>缺陷背景</h3>
 * <p>DIKCW 主链 D→K 的标准通路是：D 层经<b>唯一写通道</b>把事实写入
 * {@code ecos_dw.ecos_biz_stage_fact}（登记为 {@code layer=CURATED} 资源）→
 * K 层抽取读 CURATED 资源清单 → 取该资源字段元数据 → 逐实体实例化入图谱。</p>
 *
 * <p><b>但这条链在「字段元数据」处断了</b>：</p>
 * <ol>
 *   <li>写通道（{@code DwWriteChannelService}）登记载体时<b>只写资源行、不采集列</b>；</li>
 *   <li>唯一的列采集入口 {@code ColumnSyncService.syncResourceColumns} 只在
 *       {@code MetadataServiceImpl} 的<b>外部数据源采集</b>路径被调用，而采集扫的是
 *       远端数据源的表清单——<b>扫不到 {@code ecos_dw} 这种本库 schema</b>。</li>
 * </ol>
 * <p>⇒ 由写通道产出的事实表<b>永远拿不到字段元数据</b> ⇒ K 层抽取恒报
 * {@code FIELDS_INVALID / DW 资源无字段元数据（未采集）} ⇒ {@code graph_node} 恒 0。
 * 演练实测：{@code td_data_resource} 有 12 RAW 资源带 151 字段，而 CURATED 的
 * {@code ecos_dw.ecos_biz_stage_fact} 字段数为 0。</p>
 *
 * <h3>修法选择</h3>
 * <p>在候选 (a) 写通道登记时同步落列 / (b) 显式回采端点 / (c) 抽取前隐式补齐 中，
 * 选 <b>(b)</b>：</p>
 * <ul>
 *   <li>(a) 要求写通道知道 DDL，且每次写入都重复扫目录——写入路径被元数据职责污染；</li>
 *   <li>(c) 把依赖藏在抽取里，运维看不出「抽取前需要一次元数据回采」，属隐式耦合；</li>
 *   <li>(b) 语义显式、失败可见、可由前端/脚本按需触发，且天然幂等（删后重插）。</li>
 * </ul>
 *
 * <h3>安全约束（与 {@link ColumnCatalogQueryService} 同口径）</h3>
 * <p>schema 封闭清单 + 标识符白名单<b>直接复用</b> {@link ColumnCatalogQueryService#query}
 * 做前置校验与表存在性判定，本类<b>不写第二套校验</b>（避免两套白名单漂移）。</p>
 */
@Service
public class CuratedFieldBackfillService {

    private static final Logger log = LoggerFactory.getLogger(CuratedFieldBackfillService.class);

    private final ColumnCatalogQueryService columnCatalog;
    private final ColumnCatalogDao columnCatalogDao;
    private final MetadataDao metadataDao;
    private final DataResourceRepository resourceRepository;

    public CuratedFieldBackfillService(ColumnCatalogQueryService columnCatalog,
                                       ColumnCatalogDao columnCatalogDao,
                                       MetadataDao metadataDao,
                                       DataResourceRepository resourceRepository) {
        this.columnCatalog = columnCatalog;
        this.columnCatalogDao = columnCatalogDao;
        this.metadataDao = metadataDao;
        this.resourceRepository = resourceRepository;
    }

    /**
     * 回采结果（供端点回显与排障定位）。
     *
     * @param resourceId   资源 ID
     * @param tableRef     资源定位（{@code schema.table}）
     * @param existed      回采前该资源是否已有字段行
     * @param fieldsWritten 本次写入的字段行数
     * @param skippedReason 未回采的原因（非 null 表示未写库）
     */
    public record BackfillResult(String resourceId, String tableRef, boolean existed,
                                 int fieldsWritten, String skippedReason) {

        public boolean ok() {
            return skippedReason == null;
        }
    }

    /**
     * 按资源 ID 回采字段元数据（从 PG 目录读，写 {@code td_data_field}）。
     *
     * <p><b>幂等</b>：先删该资源全部字段行再插入，重跑不堆积（与
     * {@code ColumnSyncService.syncResourceColumns} 同策略）。</p>
     *
     * @param resourceId 资源 ID
     * @return 回采结果；资源不存在/定位非法/表不存在均返回带原因的 result（不抛业务异常）
     * @throws ValidationException 仅当 tableRef 形态非法且不在封闭白名单时（入参错误，非系统故障）
     */
    public BackfillResult backfill(String resourceId) {
        if (resourceId == null || resourceId.isBlank()) {
            throw new ValidationException("resourceId 不能为空");
        }
        DataResource resource = resourceRepository.findById(resourceId);
        if (resource == null) {
            return new BackfillResult(resourceId, null, false, 0, "资源不存在");
        }
        // 定位口径与抽取侧一致：sourcePath 优先，回落 resourceName
        String tableRef = resource.getSourcePath() != null && !resource.getSourcePath().isBlank()
                ? resource.getSourcePath() : resource.getResourceName();
        if (tableRef == null || tableRef.isBlank()) {
            return new BackfillResult(resourceId, null, false, 0, "资源无 sourcePath/resourceName，无法定位物理表");
        }

        // 复用血缘门禁的封闭清单 + 标识符白名单 + 命名空间择一（不写第二套）
        com.chinacreator.gzcm.engine.data.model.MetadataColumnsVO resolved = columnCatalog.query(tableRef);
        if (!resolved.exists()) {
            return new BackfillResult(resourceId, tableRef, false, 0,
                    "物理表不存在（tableRef=" + tableRef + "），schema 封闭清单内未命中");
        }
        String qualified = resolved.resolvedTable();
        int dot = qualified.indexOf('.');
        String schema = qualified.substring(0, dot);
        String table = qualified.substring(dot + 1);

        List<Map<String, Object>> details = columnCatalogDao.columnDetails(schema, table);
        if (details.isEmpty()) {
            return new BackfillResult(resourceId, qualified, false, 0, "目录查询返回空列集");
        }
        List<String> pkColumns = columnCatalogDao.primaryKeyColumns(schema, table);

        List<DataField> fields = new ArrayList<>(details.size());
        int order = 0;
        for (Map<String, Object> row : details) {
            DataField f = new DataField();
            f.setResourceId(resourceId);
            f.setFieldName(text(row.get("column_name")));
            String dataType = text(row.get("data_type"));
            f.setDataType(dataType);
            // 长度：只有字符/位串类才有 character_maximum_length；不适用时保持 null（不伪造 0）
            Long charLen = number(row.get("character_maximum_length"));
            if (charLen != null) {
                f.setDataLength(charLen.intValue());
            }
            // 精度/标度：只有 numeric/decimal 有；标度不单独建列，合并进 description 会丢结构，
            // 故仅在有 precision 时写 dataPrecision（与既有 insertFields 列的语义对齐）
            Long precision = number(row.get("numeric_precision"));
            if (precision != null) {
                f.setDataPrecision(precision.intValue());
            }
            f.setNullable("YES".equalsIgnoreCase(text(row.get("is_nullable"))));
            f.setPrimaryKey(pkColumns.contains(f.getFieldName()));
            f.setDefaultValue(text(row.get("column_default")));
            f.setSortOrder(++order);
            fields.add(f);
        }

        boolean existed = !metadataDao.getFields(resourceId).isEmpty();
        metadataDao.deleteFieldsByResource(resourceId);
        int inserted = metadataDao.insertFields(resourceId, fields);
        resourceRepository.updateFieldCount(resourceId, inserted);
        log.info("E42 字段回采完成 resourceId={} table={} fields={} (existedBefore={})",
                resourceId, qualified, inserted, existed);
        return new BackfillResult(resourceId, qualified, existed, inserted, null);
    }

    /**
     * 批量回采指定层的全部资源（{@code layer=CURATED} 时为 DIKCW 主链补元数据）。
     *
     * @param layer 层名（RAW/CURATED/…）；为空时只处理 CURATED
     * @return {@code resourceId → 结果}
     */
    public Map<String, BackfillResult> backfillLayer(String layer) {
        String effective = (layer == null || layer.isBlank()) ? "CURATED" : layer.trim().toUpperCase();
        List<DataResource> all = resourceRepository.findAll();
        Map<String, BackfillResult> results = new LinkedHashMap<>();
        for (DataResource resource : all) {
            // 层过滤：DataResource.getLayer() 返回字符串枚举名（RAW/CURATED/…）
            if (!effective.equalsIgnoreCase(String.valueOf(resource.getLayer()))) {
                continue;
            }
            String id = resource.getResourceId();
            try {
                results.put(id, backfill(id));
            } catch (Exception e) {
                log.warn("E42 字段回采失败 resourceId={} layer={}: {}", id, effective, e.getMessage());
                results.put(id, new BackfillResult(id, null, false, 0, e.getMessage()));
            }
        }
        log.info("E42 层内批量回采完成 layer={} resources={} ok={}", effective, results.size(),
                results.values().stream().filter(BackfillResult::ok).count());
        return results;
    }

    private static String text(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Long number(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
