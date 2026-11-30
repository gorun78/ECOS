package com.chinacreator.gzcm.engine.data.service;

import com.chinacreator.gzcm.common.data.model.ColumnMetadata;
import com.chinacreator.gzcm.common.data.model.DataField;
import com.chinacreator.gzcm.common.data.model.DataResource;
import com.chinacreator.gzcm.engine.data.dao.MetadataDao;
import com.chinacreator.gzcm.engine.data.repository.DataResourceRepository;
import com.chinacreator.gzcm.runtime.access.connector.Connector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * E20 字段元数据同步服务（2026-11-28）—— 采集链路的 {@code td_data_field} 写面单源。
 *
 * <p><b>缺陷背景</b>：元数据采集此前只写 {@code td_data_resource}（表清单），全仓
 * <b>没有任何代码写 {@code td_data_field}</b>。后果：字段元数据恒空 ⇒
 * {@code GET /datanet/metadata/fields/{resourceId}} 恒空 ⇒ 知识图谱实例抽取
 * C4 校验「映射字段无一命中 DW 表物理列」恒拒（演练记录 #20，P0）。</p>
 *
 * <p><b>写语义</b>：每资源全量重写（先删后插）——采集是快照语义，删旧的再插本轮的
 * 才能反映「列被删掉」；只 upsert 会把已删除列永久留在目录里。列面拿不到时
 * <b>不清空既有行</b>（拿不到 ≠ 没列，不能把未知折叠成空）。</p>
 *
 * <p><b>降级口径</b>（与 {@code Connector.listColumns} 契约一致）：
 * {@link UnsupportedOperationException} = 该连接器不提供声明式列面（如 REST），
 * 记 skipped；其余异常 = 本表列面取数失败，记 failed，均不中断整批采集。</p>
 */
@Service
public class ColumnSyncService {

    private static final Logger log = LoggerFactory.getLogger(ColumnSyncService.class);

    /** 单资源列同步结果。 */
    public enum Outcome {
        /** 列已落库（含 0 列的合法空表） */
        OK,
        /** 该连接器不提供列面（REST 等），未动既有行 */
        SKIPPED_UNSUPPORTED,
        /** 列面取数失败，未动既有行 */
        FAILED
    }

    private final MetadataDao metadataDao;
    private final DataResourceRepository resourceRepository;

    public ColumnSyncService(MetadataDao metadataDao, DataResourceRepository resourceRepository) {
        this.metadataDao = metadataDao;
        this.resourceRepository = resourceRepository;
    }

    /**
     * 同步单个资源的字段元数据。
     *
     * @param connector        数据源连接器
     * @param connectionConfig 解密回填后的连接配置
     * @param resourceId       已落库的资源 ID
     * @param objectRef        对象定位（{@code schema.table} 或裸表名）
     * @return 同步结果（不抛业务异常；失败仅记账）
     */
    public Outcome syncResourceColumns(Connector connector, String connectionConfig,
                                       String resourceId, String objectRef) {
        if (resourceId == null || resourceId.isBlank() || objectRef == null || objectRef.isBlank()) {
            return Outcome.FAILED;
        }
        List<ColumnMetadata> columns;
        try {
            columns = connector.listColumns(connectionConfig, objectRef);
        } catch (UnsupportedOperationException e) {
            log.info("列面不可问（连接器不提供声明式列面）resourceId={} object={}: {}",
                    resourceId, objectRef, e.getMessage());
            return Outcome.SKIPPED_UNSUPPORTED;
        } catch (Exception e) {
            log.warn("列面取数失败 resourceId={} object={}: {}", resourceId, objectRef, e.getMessage());
            return Outcome.FAILED;
        }

        List<DataField> fields = new ArrayList<>();
        int order = 0;
        for (ColumnMetadata column : columns) {
            if (column == null || column.getName() == null || column.getName().isBlank()) {
                continue;
            }
            DataField f = new DataField();
            f.setResourceId(resourceId);
            f.setFieldName(column.getName());
            // 底座 null ＝「该连接器不提供该属性」，落库同样保持 null（禁止伪造成 varchar/false）
            f.setDataType(column.getTypeName());
            // required=TRUE → nullable=FALSE；其余（含未知 null）保持 null=未知
            f.setNullable(column.getRequired() == null ? null : !column.getRequired());
            f.setDescription(column.getComment());
            f.setSortOrder(++order);
            fields.add(f);
        }

        metadataDao.deleteFieldsByResource(resourceId);
        int inserted = metadataDao.insertFields(resourceId, fields);
        resourceRepository.updateFieldCount(resourceId, inserted);
        log.info("字段元数据已同步 resourceId={} object={} fields={}", resourceId, objectRef, inserted);
        return Outcome.OK;
    }

    /**
     * 便捷重载：从已落库资源行里取自描述定位（sourcePath 优先、回落 resourceName）。
     */
    public Outcome syncResourceColumns(Connector connector, String connectionConfig, DataResource resource) {
        if (resource == null) {
            return Outcome.FAILED;
        }
        String objectRef = resource.getSourcePath() != null && !resource.getSourcePath().isBlank()
                ? resource.getSourcePath() : resource.getResourceName();
        return syncResourceColumns(connector, connectionConfig, resource.getResourceId(), objectRef);
    }
}
