package com.chinacreator.gzcm.engine.data.service;

import com.chinacreator.gzcm.common.data.model.DataField;
import com.chinacreator.gzcm.common.data.model.DataResource;
import com.chinacreator.gzcm.common.exception.NotFoundException;
import com.chinacreator.gzcm.engine.data.DataSourceService;
import com.chinacreator.gzcm.engine.data.MetadataService;
import com.chinacreator.gzcm.engine.data.dao.MetadataDao;
import com.chinacreator.gzcm.engine.data.datasource.entity.DataSourceEntity;
import com.chinacreator.gzcm.engine.data.repository.DataSourceRepository;
import com.chinacreator.gzcm.runtime.access.connector.Connector;
import com.chinacreator.gzcm.runtime.access.connector.ConnectorFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * MetadataService JdbcTemplate 实现。
 * collectAll 走 runtime-access Connector 真实发现表清单，经 ResourceSyncService 落库
 * （与 MetadataCollectTaskExecutor 异步链路同源，避免双轨实现）。
 * 表: td_data_resource, td_data_field
 */
@Service
public class MetadataServiceImpl implements MetadataService {

    private static final Logger log = LoggerFactory.getLogger(MetadataServiceImpl.class);

    private final MetadataDao metadataDao;
    private final DataSourceRepository dataSourceRepository;
    private final ConnectorFactory connectorFactory;
    private final ResourceSyncService resourceSyncService;
    private final ColumnSyncService columnSyncService;
    private final DataSourceService dataSourceService;

    /**
     * @param dataSourceService 用于取「解密回填密码后」的连接配置。本类位于
     *        DataSourceServiceImpl → MetadataAsyncTrigger → MetadataCollectionService →
     *        MetadataServiceImpl 依赖链下游，直接注入会形成循环依赖，故加 {@link Lazy} 断环。
     */
    public MetadataServiceImpl(MetadataDao metadataDao,
                               DataSourceRepository dataSourceRepository,
                               ConnectorFactory connectorFactory,
                               ResourceSyncService resourceSyncService,
                               ColumnSyncService columnSyncService,
                               @Lazy DataSourceService dataSourceService) {
        this.metadataDao = metadataDao;
        this.dataSourceRepository = dataSourceRepository;
        this.connectorFactory = connectorFactory;
        this.resourceSyncService = resourceSyncService;
        this.columnSyncService = columnSyncService;
        this.dataSourceService = dataSourceService;
    }

    @Override
    public int collectAll(String datasourceId) {
        DataSourceEntity ds = dataSourceRepository.findById(datasourceId);
        if (ds == null) {
            throw NotFoundException.entity("数据源", datasourceId);
        }

        // Connector 发现表/视图清单（连接失败时异常上抛，由调用方决定任务失败语义）
        // PMO-49 起密码只以密文存 password_enc、connection_config 中已剥离，
        // 此处必须取解密回填后的配置，否则建连报「no password was provided」。
        Connector connector = connectorFactory.getConnector(ds.getDatasourceType());
        String resolvedConfig = dataSourceService.getResolvedConnectionConfig(datasourceId);
        List<DataResource> resources = connector.listResources(
                resolvedConfig != null ? resolvedConfig : ds.getConnectionConfig(),
                ds.getOrgId(), ds.getDatasourceName());

        // 逐表落库（幂等 upsert）；行数不在此统计（rowCnt=null 保持 -1，由异步任务按 countMethod 统计）
        // E20：表清单落库后同步列面（td_data_field 写面此前整体缺失，字段元数据恒空）
        String effectiveConfig = resolvedConfig != null ? resolvedConfig : ds.getConnectionConfig();
        int ok = 0;
        int columnsOk = 0;
        for (DataResource r : resources) {
            try {
                String resourceId = resourceSyncService.syncResource(datasourceId, r, null);
                ok++;
                String objectRef = r.getSourcePath() != null && !r.getSourcePath().isBlank()
                        ? r.getSourcePath() : r.getResourceName();
                if (columnSyncService.syncResourceColumns(connector, effectiveConfig, resourceId, objectRef)
                        == ColumnSyncService.Outcome.OK) {
                    columnsOk++;
                }
            } catch (Exception e) {
                log.warn("资源 {} 落库失败: {}", r.getResourceName(), e.getMessage());
            }
        }
        log.info("Collected metadata for datasource {}: {}/{} resources, {}/{} column sets",
                datasourceId, ok, resources.size(), columnsOk, ok);
        return ok;
    }

    @Override
    public List<DataField> getFields(String resourceId) {
        List<DataField> fields = metadataDao.getFields(resourceId);
        if (fields != null && !fields.isEmpty()) {
            return fields;
        }
        // E20 回落腿（2026-11-28）：同一物理表可能有多条登记行（采集写 RAW 行，
        // 数据湖登记写 CURATED 行，resource_id 不同但 source_path 相同）。
        // 采集只写 RAW 行 ⇒ 抽取链读 CURATED 行时字段恒空；沿 source_path 回落到
        // 该物理表已采集的字段（不改变「拿不到就是空」的语义：同路径也无字段仍返回空）。
        List<DataField> samePath = metadataDao.findFieldsBySameSourcePath(resourceId);
        if (samePath != null && !samePath.isEmpty()) {
            log.info("字段元数据沿 source_path 回落命中 resourceId={} fields={}", resourceId, samePath.size());
            return samePath;
        }
        return fields == null ? List.of() : fields;
    }
}
