package com.chinacreator.gzcm.engine.kb.service;

import com.chinacreator.gzcm.common.data.DataDomainErrorCode;
import com.chinacreator.gzcm.common.event.KafkaTopics;
import com.chinacreator.gzcm.common.exception.DataAccessException;
import com.chinacreator.gzcm.common.exception.DataBridgeException;
import com.chinacreator.gzcm.engine.kb.dao.KbEntityInstanceExtractionServiceDao;
import com.chinacreator.gzcm.engine.kb.dto.EntityInstanceExtractionReportVO;
import com.chinacreator.gzcm.engine.kb.support.C3AttributeCompletenessValidator;
import com.chinacreator.gzcm.engine.kb.support.KbAuditEventPublisher;
import com.chinacreator.gzcm.engine.kb.support.KbErrorCodes;
import com.chinacreator.gzcm.runtime.access.endpoint.ServiceEndpointResolver;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 图谱实例抽取服务 — PMO 批次 B3-2（缺陷 D2 核心落地 / 方案 §2.1 实例层 + §6.1 K1 映射驱动抽取）。
 *
 * <p><b>职责</b>：按本体工作台产出的映射契约 {@code ecos_entity_table_mapping}，
 * 经 REST 只读消费数据工作台的 DW 层（{@code layer=CURATED}）实例行，写入知识图谱实例
 * （{@code graph_node} / {@code graph_edge}），与 B1 已有骨架/版本对齐解耦。
 *
 * <p><b>边界铁律遵循</b>：
 * <ol>
 *   <li>单一事实源（铁律 §0.5-1）：DW 层表只读，图谱**不回写** DW/本体表；</li>
 *   <li>契约先行（铁律 §0.5-2）：不自行推断「表 ↔ 实体」，映射契约全部经
 *       {@code GET /api/v1/ontology/entity-mappings} 获取，映射数据**不落 kb 表**（仅内存装配）；</li>
 *   <li>引擎间只调 API（铁律 §2.1）：DW 实例行走 {@code GET /api/v1/engine/data/layers/CURATED/...}，
 *       本体 schema/关系走 {@code /api/v1/ecos/...}，**禁止直查 {@code td_data_*} 或本体表**。</li>
 * </ol>
 *
 * <p><b>校验遵循方案 §2.3</b>：
 * <ul>
 *   <li>C2 关系合法性：实例边 {@code (source_type, relation, target_type)} 必须 ∈ 本体关系定义，
 *       不合法则跳过该边并记录告警；</li>
 *   <li>C4 映射有效性：映射指向的 DW 表/列无效 → 拒绝该实体实例化并记录 {@code INVALID_MAPPING}（不静默吞）；</li>
 *   <li>Q2 实例化范围：仅处理 {@code materialized == true} 且存在有效映射的实体。</li>
 * </ul>
 *
 * <p><b>性能（方案风险 R3）</b>：DW 实例行强制分页（{@code rows?watermark=&limit=} 循环，页大小 500，
 * 页数上限 200）+ 水位线增量；列定义按 resourceId 缓存，避免循环查库。
 */
@Service
public class KbEntityInstanceExtractionService {

    private static final Logger log = LoggerFactory.getLogger(KbEntityInstanceExtractionService.class);

    /** DW 层（数据工作台唯一写入层，kb 只读）。 */
    private static final String DW_LAYER = "CURATED";

    /** C4 失败拒绝码（方案 §2.3 C4）。 */
    private static final String REJECT_CODE_INVALID_MAPPING = "INVALID_MAPPING";

    /** 抽取模式：全量（忽略水位线，重读全部实例行）。 */
    private static final String MODE_FULL = "FULL";

    /** 抽取模式：增量（按持久化水位线续读）。 */
    private static final String MODE_INCREMENTAL = "INCREMENTAL";

    /** 单页行数（方案 R3：强制限量防慢 SQL）。 */
    private static final int PAGE_LIMIT = 500;

    /** 单资源最大页数（防无界循环，500 × 200 = 10 万行上限）。 */
    private static final int MAX_PAGES = 200;

    /** graph_node.id / node_type / label 列宽上限（V134 注释：VARCHAR(64)）。 */
    private static final int SHORT_COLUMN_MAX = 64;

    /** 节点/边 id 哈希段长度（超长 id 走 SHA-256 前 N 位，保证确定性且幂等）。 */
    private static final int ID_HASH_LEN = 40;

    /** 端点节点存在性批量查询的分片大小（单条 IN 列表上限保护）。 */
    private static final int EXISTENCE_QUERY_CHUNK = 500;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final KbEntityInstanceExtractionServiceDao extractionDao;

    private final RestTemplate restTemplate;

    /** data-engine 跨引擎取数 base URL 覆写（可覆写显式配置，默认空 = 走 resolver；F02-15 ①）。 */
    private final String datanetBaseUrlOverride;

    /** 跨引擎 base URL 唯一寻址出口（optional；缺席时 datanet / ontology 寻址均 fail-loud）。 */
    @Autowired(required = false)
    private ServiceEndpointResolver endpointResolver;

    /**
     * 列定义缓存（resourceId → 字段列表 + 写入时刻）。
     *
     * <p><b>#21 修复（2026-11-28）</b>：原为裸 {@code LinkedHashMap}，条目永不过期——
     * 字段元数据（采集重跑/映射修正）更新后，同进程内抽取仍读旧快照，必须重启
     * gateway 才生效（演练实测两次复现）。现改为 TTL 缓存：超过
     * {@link #FIELDS_CACHE_TTL_MS} 即回源 REST。</p>
     */
    private final Map<String, CachedFields> fieldsCache = new LinkedHashMap<>();

    /** 字段缓存 TTL（#21）：5 分钟。采集属分钟级操作，5 分钟可接受；重启不再必需。 */
    static final long FIELDS_CACHE_TTL_MS = 5 * 60 * 1000L;

    /** 字段缓存条目（列表 + 写入时刻）。 */
    private record CachedFields(List<Map<String, Object>> fields, long cachedAt) {
        boolean expired(long now) {
            return now - cachedAt > FIELDS_CACHE_TTL_MS;
        }
    }

    /** C3 实体属性缓存（ontologyId:entityCode → 属性定义集合），实体级重复命中免 REST。 */
    private final Map<String, Set<C3AttributeCompletenessValidator.PropertyDef>> entityPropertiesCache =
            new LinkedHashMap<>();

    /** C3 属性完整性校验开关（REQ-KB-01 / F04-05）：{@code true} 默认开；关闭时报告标 {@code c3Skipped=true}（禁静默关闭）。 */
    private final boolean c3Enabled;

    public KbEntityInstanceExtractionService(
            KbEntityInstanceExtractionServiceDao extractionDao,
            RestTemplate restTemplate,
            @Value("${ecos.route.datanet-base-url:}") String datanetBaseUrlOverride,
            @Value("${ecos.kb.extract.c3_enabled:true}") boolean c3Enabled) {
        this.extractionDao = extractionDao;
        this.restTemplate = restTemplate;
        this.datanetBaseUrlOverride = datanetBaseUrlOverride;
        this.c3Enabled = c3Enabled;
    }

    /**
     * data-engine base URL：覆写非空 → 用户值；否则经 ServiceEndpointResolver 两态寻址
     * （route-manifest owner=datanet）；均不可得 → fail-loud 抛 ECOS-DATA-041（F02-15 ③）。
     */
    private String datanetBaseUrl() {
        if (datanetBaseUrlOverride != null && !datanetBaseUrlOverride.isBlank()) {
            return datanetBaseUrlOverride.trim();
        }
        if (endpointResolver == null) {
            throw crossEngineUnavailable("datanet 服务寻址失败（ServiceEndpointResolver bean 不可用）");
        }
        // B33/P1-12：尊重 route-manifest 的 datanet 切流事实（route=service ⇒ :18082 直连）。
        // 原硬传 MONOLITH ⇒ 绕过切流自环 gateway :8080，而 gateway 对匿名出站一律 403
        // （抽取 job 属 @Async 线程，无请求上下文可中继凭据）⇒ 同步恒 ECOS-DATA-041。
        // resolver 对未切流 owner 自动回落 monolith 端口，此改动对未切流环境无行为变化。
        return endpointResolver.resolve("datanet", ServiceEndpointResolver.RouteMode.SERVICE)
                .orElseThrow(() -> crossEngineUnavailable(
                        "datanet 服务寻址失败（route-manifest 缺 datanet 条目）"));
    }

    /**
     * ontology-engine base URL：经 ServiceEndpointResolver 两态寻址（route-manifest owner=buszhi）；
     * resolver bean 缺席 → fail-loud 503＋ECOS-KB-024（本体集成硬依赖，禁自拼 / 回落 :8080 自环，O-6/W84）；
     * bean 在场但 route-manifest 缺条 → 回落 gateway 兜底 base（保留历史默认）。
     */
    private String ontologyBase() {
        if (endpointResolver == null) {
            // #142/B4-3e-42（D-B4-71 属主侧第三批，kb 域）：本腿原抛 IllegalStateException，
            // 而 KbErrorAdvice 只声明 DataAccessException／DomainException／DataBridgeException
            // 三支、无裸 Exception 兜底 ⇒ 这条「寻址底座未接入」只能落 gateway 入口兜底回 500，
            // §4.7.2 的不可用态在 HTTP 面上消失。现改抛本域 503 载体（ECOS-KB-024，见该常量 javadoc
            // 对原消息错号 ECOS-KB-404 的订正）；机读码由 KbError.code 字段承载，message 只留人读文案。
            throw KbErrorCodes.ONTOLOGY_BASE_UNAVAILABLE.exception(
                    "本体寻址底座不可用：ServiceEndpointResolver 未接入，无法访问本体 entity-mappings 端点");
        }
        return endpointResolver.resolve("buszhi", ServiceEndpointResolver.RouteMode.MONOLITH)
                .map(s -> s + "/api/v1")
                .orElse("http://localhost:8080/api/v1");
    }

    /** 跨引擎取数依赖不可用 → fail-loud 503 + ECOS-DATA-041（禁静默空值，D-14）。
     *  #146l/B4-3e-93：机读码已切 common-api 属主常量单源（原文案逐字不变）。 */
    private static DataBridgeException crossEngineUnavailable(String reason) {
        return new DataBridgeException(503, 503, DataDomainErrorCode.ECOS_DATA_041 + ": " + reason);
    }

    /**
     * 执行一次图谱实例抽取（非 dry-run，写入图谱）。
     *
     * @param ontologyId  本体业务 ID；{@code ALL} / 空表示按 {@code kb_ontology_snapshot} 全量本体
     * @param jobId       任务标识（写入审计与 {@code kg_sync_log} 供溯源）
     * @param incremental {@code true} = 按持久化水位线增量；{@code false} = 全量重读
     * @return 结构化抽取报告
     */
    public EntityInstanceExtractionReportVO extract(String ontologyId, String jobId, boolean incremental) {
        return extract(ontologyId, jobId, incremental, false);
    }

    /**
     * 执行一次图谱实例抽取（含 dry-run 预览）。
     *
     * @param ontologyId  本体业务 ID；{@code ALL} / 空表示按 {@code kb_ontology_snapshot} 全量本体
     * @param jobId       任务标识（写入审计与 {@code kg_sync_log} 供溯源）
     * @param incremental {@code true} = 按持久化水位线增量；{@code false} = 全量重读
     * @param dryRun      {@code true} = 只统计不落库（预览）；{@code false} = 正常抽取写入
     * @return 结构化抽取报告
     */
    public EntityInstanceExtractionReportVO extract(String ontologyId, String jobId,
                                                    boolean incremental, boolean dryRun) {
        long startedAt = System.currentTimeMillis();
        EntityInstanceExtractionReportVO report = new EntityInstanceExtractionReportVO();
        report.setMode(incremental ? MODE_INCREMENTAL : MODE_FULL);
        report.setDryRun(dryRun);
        report.setOntologyId((ontologyId == null || ontologyId.isBlank()) ? "ALL" : ontologyId.trim());
        // REQ-KB-01 / F04-05：C3 显式关闭时必标 c3Skipped（禁静默关闭）
        if (!c3Enabled) {
            report.setC3Skipped(true);
        }

        // 0. 抽取范围：kb 自有快照表提供 ontologyId + version（版本对齐基准，D9）
        List<OntologySnapshot> snapshots = readSnapshots(ontologyId);
        if (snapshots.isEmpty()) {
            log.warn("实例抽取跳过：无可用本体快照 scope={}", ontologyId);
            report.addIssue(null, "NO_SNAPSHOT", "无可用本体快照，未抽取任何实例");
            report.setDurationMs(System.currentTimeMillis() - startedAt);
            return report;
        }
        report.setOntologyCount(snapshots.size());

        // 1. DW 层 CURATED 资源索引（一次拉取，按 resource_id / resource_name 双索引）
        ResourceIndex resourceIndex = loadCuratedResources(report);

        String lastWatermark = null;
        // 实例边候选池：节点全部落库后统一 flush，规避 graph_edge → graph_node 外键悬空
        List<EdgeCandidate> pendingEdges = new ArrayList<>();
        for (OntologySnapshot snap : snapshots) {
            report.addOntology(snap.ontologyId() + "@" + snap.version());
            // 2. 映射契约（契约先行；materialized=false 显式关闭实例化）
            List<Map<String, Object>> mappings = loadEntityMappings(snap.ontologyId(), report);
            if (mappings.isEmpty()) {
                continue;
            }
            // 3. 实体 ref(id/code) → 规范 code 别名表 + 关系定义（C2 判据）
            Map<String, String> refToCode = loadEntityAliases(snap.ontologyId(), report);
            List<RelationDef> relations = loadRelationDefs(snap.ontologyId(), refToCode, report);

            for (Map<String, Object> mapping : mappings) {
                String watermark = extractForMapping(snap, mapping, resourceIndex, refToCode, relations,
                        incremental, dryRun, pendingEdges, report);
                if (watermark != null && !watermark.isBlank()) {
                    lastWatermark = watermark;
                }
            }
        }
        // 4. 实例边统一落库（C2 收口 + 端点存在性校验）
        flushEdges(pendingEdges, report, dryRun);
        // dry-run 不推进/回填水位线（不落持久化水位，报告也不回填，避免误导"下次从 wm-3 续读"）
        if (!dryRun) {
            report.setNextWatermark(lastWatermark);
        }
        report.setDurationMs(System.currentTimeMillis() - startedAt);
        log.info("实例抽取完成: mode={} dryRun={} scope={} jobId={} ontologies={} entities={} "
                        + "nodesCreated={} nodesUpdated={} edges={} skipped={} invalid={} costMs={}",
                report.getMode(), dryRun, ontologyId, jobId, report.getOntologyCount(), report.getEntityCount(),
                report.getNodeCreated(), report.getNodeUpdated(), report.getEdgeCreated(),
                report.getNodeSkipped(), report.getInvalidMappings(), report.getDurationMs());
        emitAudit("kg_instance_extract", "jobId=" + jobId + " mode=" + report.getMode() + " dryRun=" + dryRun
                + " nodesCreated=" + report.getNodeCreated() + " nodesUpdated=" + report.getNodeUpdated()
                + " edges=" + report.getEdgeCreated() + " skipped=" + report.getNodeSkipped()
                + " invalidMappings=" + report.getInvalidMappings());
        return report;
    }

    // ═══════════════ 单实体抽取 ═══════════════

    /**
     * 抽取单个映射实体的 DW 实例行 → 图谱节点/边。
     *
     * @return 本次抽取收敛后的最后水位（无数据时为 null）
     */
    private String extractForMapping(OntologySnapshot snap,
                                     Map<String, Object> mapping,
                                     ResourceIndex resourceIndex,
                                     Map<String, String> refToCode,
                                     List<RelationDef> relations,
                                     boolean incremental,
                                     boolean dryRun,
                                     List<EdgeCandidate> pendingEdges,
                                     EntityInstanceExtractionReportVO report) {
        String entityCode = text(mapping.get("entityCode"));
        if (entityCode.isEmpty()) {
            report.setNodeSkipped(report.getNodeSkipped() + 1);
            return null;
        }
        // E71（2026-11-28 DIKCW 界面演练实证）：映射契约 entity_code 可能存的是本体实体主键
        // （ent501）而非业务 code（custom_obj_2297）——I 层已改为写 code，此处兼容存量数据：
        // 先用别名表把 id 归一为规范 code，再做 C1 校验，否则存量映射恒判 UNKNOWN_ENTITY_TYPE。
        String canonicalEntityCode = refToCode.getOrDefault(entityCode, entityCode);
        // C1 类型存在性：entityCode 必须 ∈ 本体快照 entity_codes 集合（快照集合为空时无判据，放行）
        if (!snap.entityCodes().isEmpty()
                && !snap.entityCodes().contains(canonicalEntityCode.toUpperCase(Locale.ROOT))) {
            report.setNodeSkipped(report.getNodeSkipped() + 1);
            report.addIssue(entityCode, "UNKNOWN_ENTITY_TYPE",
                    "实体 code 不在本体快照 entity_codes 集合内，拒绝实例化");
            log.warn("C1 拒绝实例化: entity={} ontology={} version={}",
                    entityCode, snap.ontologyId(), snap.version());
            return null;
        }
        // Q2 裁决：materialized=false → 显式关闭实例化
        if (!isMaterialized(mapping.get("materialized"))) {
            report.setNodeSkipped(report.getNodeSkipped() + 1);
            report.addIssue(entityCode, "Q2_SKIP", "materialized=false，跳过实例化");
            return null;
        }
        report.setEntityCount(report.getEntityCount() + 1);

        // C4 ①：定位 DW 资源（优先 datasetId，回退表名）
        String datasetId = text(mapping.get("datasetId"));
        String resourceName = text(mapping.get("resourceName"));
        Map<String, Object> resource = resourceIndex.resolve(datasetId, resourceName);
        if (resource == null) {
            rejectInvalidMapping(entityCode, "DW 表不在 CURATED 层: datasetId=" + datasetId + " table=" + resourceName, report);
            return null;
        }
        String resourceId = text(resource.get("resource_id"));
        if (resourceId.isEmpty()) {
            rejectInvalidMapping(entityCode, "DW 资源缺少 resource_id", report);
            return null;
        }

        // C4 ②：列定义（缓存）
        List<Map<String, Object>> fields = loadMetadataFields(resourceId, report);
        if (fields.isEmpty()) {
            rejectInvalidMapping(entityCode, "DW 资源 " + resourceId + " 无字段元数据（未采集）", report);
            return null;
        }
        Set<String> columnNames = new LinkedHashSet<>();
        String pkColumn = null;
        for (Map<String, Object> field : fields) {
            String fieldName = text(field.get("fieldName"));
            if (fieldName.isEmpty()) {
                continue;
            }
            columnNames.add(fieldName.toLowerCase(Locale.ROOT));
            if (pkColumn == null && isPrimaryKey(field.get("primaryKey"))) {
                pkColumn = fieldName;
            }
        }

        // C4 ③：字段映射解析（哪一侧是物理列按 DW 列定义判定，兼容历史书写方向不固定）
        List<FieldRef> fieldRefs = resolveFieldRefs(mapping.get("fieldMappings"), columnNames);
        if (fieldRefs.isEmpty()) {
            String rawFm = String.valueOf(mapping.get("fieldMappings"));
            log.warn("C4 字段映射未命中诊断: entity={} mappingId={} resourceId={} cols={} fieldMappingsType={} raw=[{}]",
                    entityCode, text(mapping.get("id")), resourceId, columnNames,
                    mapping.get("fieldMappings") == null ? "null" : mapping.get("fieldMappings").getClass().getSimpleName(),
                    rawFm.substring(0, Math.min(300, rawFm.length())));
            rejectInvalidMapping(entityCode, "映射字段无一命中 DW 表 " + resourceName + " 的物理列", report);
            return null;
        }
        if (pkColumn == null) {
            pkColumn = fieldRefs.get(0).dwColumn();
        }

        // C3 属性完整性判据（REQ-KB-01 / F04-05）：实体级取一次属性定义 + 引用集合，R1 引用级校验只记一次，
        // R2/R3 逐行判。失败处理全 WARN，不阻断写入；R3 命中的引用在属性 JSON 中置 null。
        Set<C3AttributeCompletenessValidator.PropertyDef> entityProps = c3Enabled
                ? loadEntityProperties(snap.ontologyId(), entityCode, refToCode, report)
                : Set.of();
        List<C3AttributeCompletenessValidator.MappingRef> c3Refs = new ArrayList<>(fieldRefs.size());
        for (FieldRef fr : fieldRefs) {
            if (!fr.ontologyRef().isEmpty()) {
                c3Refs.add(new C3AttributeCompletenessValidator.MappingRef(fr.dwColumn(), fr.ontologyRef()));
            }
        }
        if (c3Enabled && !c3Refs.isEmpty()) {
            for (C3AttributeCompletenessValidator.Issue issue
                    : C3AttributeCompletenessValidator.checkUnknownAttrs(entityCode, entityProps, Set.of(), c3Refs)) {
                report.addIssue(entityCode, issue.code(), issue.message());
            }
        }

        // 规范 node_type = 实体 code（ref 可能是 id 或 code，统一到 code）
        String nodeType = truncate(refToCode.getOrDefault(entityCode, entityCode), SHORT_COLUMN_MAX);
        String domain = truncate(text(mapping.get("sourceType")), SHORT_COLUMN_MAX);
        String description = text(mapping.get("sourceName"));

        // 4. 分页拉取 DW 实例行（水位线增量）
        String watermark = incremental ? readWatermark(snap.ontologyId(), entityCode, resourceId) : null;
        String lastWatermark = watermark;
        int rowsRead = 0;
        int rowsCapped = 0;
        boolean truncated = false;
        for (int page = 0; page < MAX_PAGES; page++) {
            RowsPage rowsPage = readRows(resourceId, watermark, report);
            if (rowsPage == null) {
                break;
            }
            if (page == 0 && log.isDebugEnabled()) {
                log.debug("抽取行诊断: entity={} resourceId={} pkColumn={} watermark={} rows={} firstRowKeys={}",
                        entityCode, resourceId, pkColumn, watermark, rowsPage.rows().size(),
                        rowsPage.rows().isEmpty() ? "[]" : rowsPage.rows().get(0).keySet());
            }
            // dry-run：预查存在性（命中→updated / 未命中→created），不写任何行
            // 业务铁律 §5.1-11：dry-run 计数与真执行口径一致（避免 nodeCreated 虚高误导）
            Set<String> existingForDryRun = null;
            if (dryRun) {
                existingForDryRun = new LinkedHashSet<>();
                for (Map<String, Object> row : rowsPage.rows()) {
                    String pv = text(row.get(pkColumn));
                    if (!pv.isEmpty()) {
                        existingForDryRun.add(buildNodeId(snap.ontologyId(), nodeType, pv));
                    }
                }
                existingForDryRun = queryExistingNodeIds(existingForDryRun);
            }
            for (Map<String, Object> row : rowsPage.rows()) {
                String pkValue = text(row.get(pkColumn));
                if (pkValue.isEmpty()) {
                    report.setNodeSkipped(report.getNodeSkipped() + 1);
                    continue;
                }
                rowsRead++;
                String nodeId = buildNodeId(snap.ontologyId(), nodeType, pkValue);
                // C3 行级校验（R2 必填缺失 / R3 类型不符）：全 WARN 入报告；R3 命中引用置 null（仅真执行改写入值）
                Set<String> nullifiedRefs = Set.of();
                if (c3Enabled && !c3Refs.isEmpty()) {
                    C3AttributeCompletenessValidator.RowResult rowResult =
                            C3AttributeCompletenessValidator.checkRow(entityCode, entityProps, c3Refs, row);
                    for (C3AttributeCompletenessValidator.Issue issue : rowResult.issues()) {
                        report.addIssue(entityCode, issue.code(), issue.message());
                    }
                    nullifiedRefs = rowResult.nullifiedRefs();
                }
                if (dryRun) {
                    // dry-run：用预查存在性集合判 created/updated（与真执行同口径），不落库、不改属性
                    if (existingForDryRun.contains(nodeId)) {
                        report.setNodeUpdated(report.getNodeUpdated() + 1);
                    } else {
                        report.setNodeCreated(report.getNodeCreated() + 1);
                    }
                } else if (upsertNode(nodeId, pkValue, nodeType, description, domain, row, fieldRefs,
                        nullifiedRefs, snap, resourceId)) {
                    report.setNodeCreated(report.getNodeCreated() + 1);
                } else {
                    report.setNodeUpdated(report.getNodeUpdated() + 1);
                }
                // 关系边候选（C2 校验后入候选池，节点全部落库后统一 flush，规避外键悬空）
                collectEdges(nodeId, nodeType, pkValue, row, fieldRefs, relations, snap, resourceId, report, pendingEdges);
            }
            watermark = rowsPage.nextWatermark();
            lastWatermark = watermark;
            if (!rowsPage.hasMore() || watermark == null || watermark.isBlank()) {
                break;
            }
            // 页上限命中（MAX_PAGES × PAGE_LIMIT = 100k 已读完判空白，前端要看到"依旧只 10%"）
            if (page == MAX_PAGES - 1 && rowsPage.hasMore()) {
                truncated = true;
                rowsCapped = rowsRead;
                report.addIssue(entityCode, "ROWS_TRUNCATED",
                        String.format("页上限 %d × %d = %d 行命中，剩余行未处理（表 %s）",
                                MAX_PAGES, PAGE_LIMIT, MAX_PAGES * PAGE_LIMIT, resourceId));
            }
        }
        report.setRowsRead(rowsRead);
        report.setRowsCapped(rowsCapped);
        report.setTruncated(truncated);
        // 水位线持久化（尽力而为，失败不影响抽取结果；dry-run 不落水位）
        if (!dryRun && lastWatermark != null && !lastWatermark.isBlank()) {
            writeWatermark(snap.ontologyId(), entityCode, resourceId, lastWatermark);
        }
        return lastWatermark;
    }

    /**
     * 按映射收集实例边候选（方案 §2.3 C2：{@code (source_type, relation, target_type)} 必须 ∈ 本体关系定义）。
     *
     * <p>判定：字段映射的「本体侧」引用命中某条关系 code，且该关系的源实体与当前实体一致 →
     * 入候选池；关系 code 存在但源实体不匹配 → 跳过并告警（C2 不合法）。
     *
     * <p>候选池延迟到全部实体节点落库后由 {@link #flushEdges} 统一落库，
     * 以便用一次批量查询校验端点节点存在性（graph_edge → graph_node 有外键约束）。
     */
    private void collectEdges(String sourceNodeId, String sourceType, String pkValue,
                              Map<String, Object> row, List<FieldRef> fieldRefs,
                              List<RelationDef> relations, OntologySnapshot snap,
                              String resourceId, EntityInstanceExtractionReportVO report,
                              List<EdgeCandidate> pendingEdges) {
        for (FieldRef ref : fieldRefs) {
            String relCode = ref.ontologyRef();
            if (relCode.isEmpty()) {
                continue;
            }
            RelationDef matched = null;
            boolean codeExists = false;
            for (RelationDef def : relations) {
                if (!def.code().equalsIgnoreCase(relCode)) {
                    continue;
                }
                codeExists = true;
                if (def.sourceCode().equalsIgnoreCase(sourceType)) {
                    matched = def;
                    break;
                }
            }
            if (matched == null) {
                if (codeExists) {
                    report.setNodeSkipped(report.getNodeSkipped() + 1);
                    report.addIssue(sourceType, "C2_SKIP",
                            "边 (" + sourceType + "," + relCode + ") 源实体不匹配本体关系定义，跳过");
                }
                continue;
            }
            String fkValue = text(row.get(ref.dwColumn()));
            if (fkValue.isEmpty()) {
                report.setNodeSkipped(report.getNodeSkipped() + 1);
                continue;
            }
            String targetNodeId = buildNodeId(snap.ontologyId(), matched.targetCode(), fkValue);
            String edgeId = buildEdgeId(snap.ontologyId(), sourceType, relCode, pkValue, fkValue);
            pendingEdges.add(new EdgeCandidate(edgeId, sourceNodeId, targetNodeId, relCode,
                    snap, resourceId, pkValue));
        }
    }

    /**
     * 统一落库实例边候选池。
     *
     * <p>端点节点存在性用一次（分片）批量查询校验：端点缺失（目标实体无映射 / 未实例化）→ 跳过该边并告警，
     * 不强行插入（graph_edge 对 graph_node 有外键约束，悬空边会直接失败）。
     *
     * @param candidates 候选边
     * @param report     抽取报告
     * @param dryRun     {@code true} = 只统计不落库
     */
    private void flushEdges(List<EdgeCandidate> candidates, EntityInstanceExtractionReportVO report, boolean dryRun) {
        if (candidates.isEmpty()) {
            return;
        }
        if (dryRun) {
            report.setEdgeCreated(candidates.size());
            return;
        }
        Set<String> ids = new LinkedHashSet<>();
        for (EdgeCandidate candidate : candidates) {
            ids.add(candidate.sourceNodeId());
            ids.add(candidate.targetNodeId());
        }
        Set<String> existing = queryExistingNodeIds(ids);
        int created = 0;
        for (EdgeCandidate candidate : candidates) {
            if (!existing.contains(candidate.sourceNodeId()) || !existing.contains(candidate.targetNodeId())) {
                report.setNodeSkipped(report.getNodeSkipped() + 1);
                report.addIssue(candidate.snapshot().ontologyId(), "C2_SKIP",
                        "边 (" + candidate.sourceNodeId() + "," + candidate.relation() + ","
                                + candidate.targetNodeId() + ") 端点节点不存在，跳过");
                continue;
            }
            upsertEdge(candidate.edgeId(), candidate.sourceNodeId(), candidate.targetNodeId(),
                    candidate.relation(), candidate.snapshot(), candidate.resourceId(), candidate.sourcePk());
            created++;
        }
        report.setEdgeCreated(created);
    }

    /** 批量查询已存在的节点 id（分片 IN 查询，非循环单查；参数化防注入）。 */
    private Set<String> queryExistingNodeIds(Set<String> ids) {
        Set<String> existing = new LinkedHashSet<>();
        List<String> all = new ArrayList<>(ids);
        for (int i = 0; i < all.size(); i += EXISTENCE_QUERY_CHUNK) {
            List<String> chunk = all.subList(i, Math.min(i + EXISTENCE_QUERY_CHUNK, all.size()));
            try {
                existing.addAll(extractionDao.queryExistingNodeIds(chunk));
            } catch (org.springframework.dao.DataAccessException e) {
                log.error("批量查询节点存在性失败 chunkSize={}", chunk.size(), e);
                throw new DataAccessException("批量查询节点存在性失败", e);
            }
        }
        return existing;
    }

    // ═══════════════ 图谱写入（仅 kb 自有表；不回写 DW/本体） ═══════════════

    /**
     * 幂等 upsert 实例节点（同 id 覆盖属性与溯源列，支持全量重跑）。
     *
     * @return {@code true} = 新建（INSERT），{@code false} = 更新既有（ON CONFLICT DO UPDATE）
     */
    private boolean upsertNode(String nodeId, String pkValue, String nodeType, String description,
                               String domain, Map<String, Object> row, List<FieldRef> fieldRefs,
                               Set<String> nullifiedRefs, OntologySnapshot snap, String resourceId) {
        String propertiesJson = buildPropertiesJson(row, fieldRefs, nullifiedRefs);
        // E81（2026-11-29 CLI 演练实测）：label 此前恒为 pkValue（UUID），图谱不可读。
        // 改为优先取行内可读名列，逐级兜底到主键，保证 label 非空且尽量人类可读。
        String label = readableLabel(row, pkValue);
        try {
            // RETURNING (xmax = 0)：PG 惯用法，区分 INSERT（true）与 ON CONFLICT UPDATE（false）
            boolean inserted = extractionDao.upsertNode(
                    nodeId, truncate(label, SHORT_COLUMN_MAX), nodeType, description, propertiesJson,
                    domain, snap.ontologyId(), snap.version(), resourceId, truncate(pkValue, 255));
            return inserted;
        } catch (org.springframework.dao.DataAccessException e) {
            log.error("实例节点写入失败: nodeId={} entity={} resourceId={}", nodeId, nodeType, resourceId, e);
            throw new DataAccessException("实例节点写入失败: " + nodeId, e);
        }
    }

    /**
     * E81：挑选节点可读名。按 {@code name/nameCn/title/department_id/label} 顺序取第一个非空值，
     * 全部缺失时回落主键值（保持非空约束）。
     */
    private static String readableLabel(Map<String, Object> row, String pkValue) {
        String[] candidates = {"name", "name_cn", "nameCn", "title", "department_id", "departmentId", "label"};
        if (row != null) {
            for (String key : candidates) {
                String v = text(row.get(key));
                if (!v.isEmpty()) {
                    return v;
                }
            }
        }
        return pkValue;
    }

    /** 幂等 upsert 实例边（同 id 覆盖，支持全量重跑）。 */
    private void upsertEdge(String edgeId, String sourceNodeId, String targetNodeId, String relation,
                            OntologySnapshot snap, String resourceId, String sourcePk) {
        try {
            extractionDao.upsertEdge(
                    edgeId, sourceNodeId, targetNodeId, truncate(relation, SHORT_COLUMN_MAX),
                    snap.ontologyId(), snap.version(), resourceId, truncate(sourcePk, 255));
        } catch (org.springframework.dao.DataAccessException e) {
            log.error("实例边写入失败: edgeId={} relation={} resourceId={}", edgeId, relation, resourceId, e);
            throw new DataAccessException("实例边写入失败: " + edgeId, e);
        }
    }

    // ═══════════════ 引擎间 REST 调用 ═══════════════

    /**
     * 抽取前置闸用只读探测：指定范围是否存在可用本体快照。
     *
     * <p>复用 {@link #readSnapshots} 单源（同一 SQL、同一范围归一化口径），不另建查询；
     * {@code DataAccessException} 原样上浮（由 {@code KbErrorAdvice} 落 500 {@code ECOS-KB-050}），
     * 禁在探测腿折成「无快照」——那会把 DB 故障伪装成 409 业务拒绝。</p>
     */
    public boolean snapshotAvailable(String ontologyId) {
        return !readSnapshots(ontologyId).isEmpty();
    }

    /**
     * 读 kb 自有本体快照（版本对齐基准 + C1 类型存在性判据）。
     *
     * <p>scope=ALL 时取每个本体最新一条生效快照；快照的 {@code entity_codes} 作为 C1 校验集合。
     */
    private List<OntologySnapshot> readSnapshots(String ontologyId) {
        String scope = (ontologyId == null || ontologyId.isBlank()) ? "ALL" : ontologyId.trim();
        List<Map<String, Object>> rows;
        try {
            if ("ALL".equalsIgnoreCase(scope)) {
                rows = extractionDao.selectAllSnapshots();
            } else {
                rows = extractionDao.selectLatestSnapshot(scope);
            }
        } catch (org.springframework.dao.DataAccessException e) {
            log.error("读取本体快照失败 scope={}", scope, e);
            throw new DataAccessException("读取本体快照失败: ontologyId=" + scope, e);
        }
        List<OntologySnapshot> snapshots = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            snapshots.add(new OntologySnapshot(text(row.get("ontology_id")), text(row.get("version")),
                    parseEntityCodes(row.get("entity_codes"))));
        }
        return snapshots;
    }

    /**
     * 解析快照 {@code entity_codes}（JSONB 数组 → 大写规范 code 集合），作为 C1 校验集合。
     *
     * @return 实体 code 集合（无法解析或空数组时返回空集合）
     */
    @SuppressWarnings("unchecked")
    private Set<String> parseEntityCodes(Object raw) {
        Set<String> codes = new LinkedHashSet<>();
        if (raw == null) {
            return codes;
        }
        try {
            List<String> list = MAPPER.readValue(String.valueOf(raw), List.class);
            for (String code : list) {
                if (code != null && !code.isBlank()) {
                    codes.add(code.trim().toUpperCase(Locale.ROOT));
                }
            }
        } catch (Exception e) {
            log.warn("快照 entity_codes 解析失败，C1 校验将跳过: {}", e.getMessage());
        }
        return codes;
    }

    /** 拉 DW 层 CURATED 资源清单并建索引（一次拉取，避免逐实体重复请求）。
     *  端点不可用 → fail-loud 抛 ECOS-DATA-041（禁空索引继续，D-14/F02-15 ③）。 */
    @SuppressWarnings("unchecked")
    private ResourceIndex loadCuratedResources(EntityInstanceExtractionReportVO report) {
        String url = datanetBaseUrl() + "/api/v1/engine/data/layers/" + DW_LAYER;
        Map<String, Object> body;
        try {
            body = restTemplate.getForObject(url, Map.class);
        } catch (Exception e) {
            log.error("DW 层资源端点不可用 ({}): {}", url, e.getMessage());
            throw crossEngineUnavailable("DW 层资源端点不可用: " + url
                    + " (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")");
        }
        Object data = body == null ? null : body.get("data");
        if (data instanceof Map<?, ?> dataMap && dataMap.get("resources") instanceof List<?> list) {
            return ResourceIndex.of((List<Map<String, Object>>) list);
        }
        // E68（2026-11-28 DIKCW 界面演练实证）：同一 URL 在 dccheng 进程内解析到
        // `data.resources` 为 Map（而非 data-engine 直连时的 List）。两种形状都要认：
        // ① 分页/分组包装 `{content|items|list: [...]}`；② 租户分组 `{<tenant>: [ ... ]}`（值仍是 list）。
        if (data instanceof Map<?, ?> dataMap) {
            List<Map<String, Object>> merged = new java.util.ArrayList<>();
            Object resources = dataMap.get("resources");
            if (resources instanceof Map<?, ?> resMap) {
                for (String key : new String[] {"content", "items", "list", "records", "rows"}) {
                    if (resMap.get(key) instanceof List<?> inner) {
                        for (Object o : inner) {
                            if (o instanceof Map<?, ?> m) {
                                merged.add((Map<String, Object>) m);
                            }
                        }
                        break;
                    }
                }
                if (merged.isEmpty()) {
                    // 租户分组形态：每个 value 若是 list 则并入
                    for (Object v : resMap.values()) {
                        if (v instanceof List<?> inner) {
                            for (Object o : inner) {
                                if (o instanceof Map<?, ?> m) {
                                    merged.add((Map<String, Object>) m);
                                }
                            }
                        }
                    }
                }
                if (merged.isEmpty()
                        && (resMap.containsKey("resource_id") || resMap.containsKey("resource_name"))) {
                    // 单条资源直出形态：resources 本身就是一条资源对象（而不是数组）
                    merged.add((Map<String, Object>) resMap);
                }
                if (merged.isEmpty()) {
                    log.error("DW 层 resources 为 Map 但无法归并为清单: {} resourcesKeys={}",
                            url, resMap.keySet());
                }
            } else if (resources instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) {
                        merged.add((Map<String, Object>) m);
                    }
                }
            }
            if (!merged.isEmpty()) {
                log.warn("DW 层 resources 非裸 List（已兼容 Map 形态）: {}", url);
                return ResourceIndex.of(merged);
            }
        }
        // E36（2026-11-28 演练诊断）：原日志只打 URL，无法判断「响应真的是别的形状」
        // 还是「解析在别处偏了」。对齐本类 loadEntityMappings 的 bodyKeys/dataType 诊断，
        // 一次就能看清实际拿到了什么（body 为 null / data 非 Map / resources 非 List 三态可分）。
        log.error("DW 层资源响应非法: {} bodyIsNull={} bodyKeys={} dataType={} resourcesType={} success={} message={}", url,
                body == null,
                body == null ? "null" : body.keySet(),
                data == null ? "null" : data.getClass().getSimpleName(),
                data instanceof Map<?, ?> m ? String.valueOf(m.get("resources") == null
                        ? "null" : m.get("resources").getClass().getSimpleName()) : "N/A",
                body == null ? "null" : String.valueOf(body.get("success")),
                body == null ? "null" : String.valueOf(body.get("message")));
        throw crossEngineUnavailable("DW 层资源响应非法: " + url);
    }

    /** 拉本体映射契约（含 materialized）；失败记告警不抛，返回空列表。 */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadEntityMappings(String ontologyId, EntityInstanceExtractionReportVO report) {
        String url = ontologyBase() + "/ontology/entity-mappings?ontologyId=" + encode(ontologyId);
        try {
            Map<String, Object> body = restTemplate.getForObject(url, Map.class);
            Object data = body == null ? null : body.get("data");
            if (data instanceof List<?> list) {
                return (List<Map<String, Object>>) list;
            }
            // 容错（E13-b，2026-11-27 实测）：单条映射时上游可能折叠为对象而非单元素数组
            // （实测同 URL 外部调用返回 data:[{...}]，进程内自调返回 data:{...}）。
            // 单对象形态按单元素列表消费，不丢数据；类型不符仍走 MAPPING_INVALID。
            if (data instanceof Map<?, ?> single) {
                if (log.isDebugEnabled()) {
                    log.debug("映射契约 data 为单对象（非数组），按单元素列表消费 url={}", url);
                }
                return List.of((Map<String, Object>) single);
            }
            log.warn("映射契约返回体非法 url={} bodyKeys={} dataType={}", url,
                    body == null ? "null" : body.keySet(),
                    data == null ? "null" : data.getClass().getName());
            report.addIssue(ontologyId, "MAPPING_INVALID", "映射契约响应非法 ontologyId=" + ontologyId);
            return Collections.emptyList();
        } catch (Exception e) {
            log.warn("本体映射契约端点不可用 ({}): {}", url, e.getMessage());
            report.addIssue(ontologyId, "MAPPING_UNAVAILABLE", e.getMessage());
            return Collections.emptyList();
        }
    }

    /** 拉本体实体清单，构建 ref(id/code) → 规范 code 别名表。失败返回空表（node_type 回退原 ref）。 */
    @SuppressWarnings("unchecked")
    private Map<String, String> loadEntityAliases(String ontologyId, EntityInstanceExtractionReportVO report) {
        Map<String, String> aliases = new LinkedHashMap<>();
        String url = ontologyBase() + "/ecos/ontologies/" + encode(ontologyId) + "/entities";
        try {
            Map<String, Object> body = restTemplate.getForObject(url, Map.class);
            Object data = body == null ? null : body.get("data");
            if (data instanceof List<?> list) {
                for (Object element : list) {
                    if (element instanceof Map<?, ?> entity) {
                        String id = text(entity.get("id"));
                        String code = text(entity.get("code"));
                        String canonical = code.isEmpty() ? id : code;
                        if (!id.isEmpty()) {
                            aliases.put(id, canonical);
                        }
                        if (!code.isEmpty()) {
                            aliases.put(code, canonical);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("本体实体端点不可用 ({}): {}", url, e.getMessage());
            report.addIssue(ontologyId, "ENTITY_UNAVAILABLE", e.getMessage());
        }
        return aliases;
    }

    /**
     * 拉取本体某实体的属性定义集合（C3 R1/R2/R3 判据），按 {@code ontologyId:entityCode} 缓存命中免 REST。
     *
     * <p>经本体属性端点 {@code GET /ecos/ontologies/{oid}/entities/{entityId}/properties}；
     * 端点不可用或无属性时返回空集合（R1/R2/R3 因"无已知属性"自然放行，不静默吞也不阻断）。
     *
     * @param entityCode 实体规范 code（映射侧 entityCode 经别名表转换后）
     * @return 属性定义集合（code/required/type）；无判据时为空集合
     */
    @SuppressWarnings("unchecked")
    private Set<C3AttributeCompletenessValidator.PropertyDef> loadEntityProperties(
            String ontologyId, String entityCode, Map<String, String> refToCode,
            EntityInstanceExtractionReportVO report) {
        String cacheKey = ontologyId + ":" + entityCode.toUpperCase(Locale.ROOT);
        Set<C3AttributeCompletenessValidator.PropertyDef> cached = entityPropertiesCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        Set<C3AttributeCompletenessValidator.PropertyDef> props = new LinkedHashSet<>();
        String canonical = refToCode.getOrDefault(entityCode, entityCode);
        // E73（2026-11-28 DIKCW 界面演练实证）：属性端点真实路径是 /ecos/entities/{entityId}/properties
        // （OntologyPropertyController，无 ontologies/{oid} 段）；原拼法恒 404 ⇒ C3 判据静默失效。
        String url = ontologyBase() + "/ecos/entities/" + encode(canonical) + "/properties";
        try {
            Map<String, Object> body = restTemplate.getForObject(url, Map.class);
            Object data = body == null ? null : body.get("data");
            if (data instanceof List<?> list) {
                for (Object element : list) {
                    if (!(element instanceof Map<?, ?> p) || p.get("code") == null) {
                        continue;
                    }
                    String code = text(p.get("code"));
                    if (code.isEmpty()) {
                        continue;
                    }
                    boolean required = text(p.get("requiredFlag")).equals("1")
                            || "true".equalsIgnoreCase(text(p.get("required")));
                    String type = text(p.get("propertyType"));
                    props.add(new C3AttributeCompletenessValidator.PropertyDef(code, required, type));
                }
            }
        } catch (Exception e) {
            log.warn("本体属性端点不可用 ({}): {}", url, e.getMessage());
            report.addIssue(ontologyId, "C3_PROPERTIES_UNAVAILABLE", e.getMessage());
        }
        entityPropertiesCache.put(cacheKey, props);
        return props;
    }

    /** 拉本体关系定义（C2 判据），源/目标实体 id 经别名表转规范 code。失败返回空列表。 */
    @SuppressWarnings("unchecked")
    private List<RelationDef> loadRelationDefs(String ontologyId, Map<String, String> refToCode,
                                               EntityInstanceExtractionReportVO report) {
        List<RelationDef> defs = new ArrayList<>();
        String url = ontologyBase() + "/ecos/ontologies/" + encode(ontologyId) + "/relationships";
        try {
            Map<String, Object> body = restTemplate.getForObject(url, Map.class);
            Object data = body == null ? null : body.get("data");
            if (!(data instanceof List<?> list)) {
                return defs;
            }
            for (Object element : list) {
                if (!(element instanceof Map<?, ?> rel)) {
                    continue;
                }
                String code = text(rel.get("code"));
                String sourceRef = text(rel.get("source_entity_id"));
                String targetRef = text(rel.get("target_entity_id"));
                if (code.isEmpty() || sourceRef.isEmpty() || targetRef.isEmpty()) {
                    continue;
                }
                String sourceCode = refToCode.getOrDefault(sourceRef, sourceRef);
                String targetCode = refToCode.getOrDefault(targetRef, targetRef);
                defs.add(new RelationDef(sourceCode, code, targetCode));
            }
        } catch (Exception e) {
            log.warn("本体关系端点不可用 ({}): {}", url, e.getMessage());
            report.addIssue(ontologyId, "RELATION_UNAVAILABLE", e.getMessage());
        }
        return defs;
    }

    /** DW 实例行增量读取（{@code rows?watermark=&limit=}）。端点不可用 fail-loud 抛
     *  ECOS-DATA-041（禁"停止分页继续抽取"的静默降级，D-14/F02-15 ③）。 */
    @SuppressWarnings("unchecked")
    private RowsPage readRows(String resourceId, String watermark, EntityInstanceExtractionReportVO report) {
        StringBuilder url = new StringBuilder(datanetBaseUrl())
                .append("/api/v1/engine/data/layers/").append(DW_LAYER)
                .append("/resources/").append(encode(resourceId))
                .append("/rows?limit=").append(PAGE_LIMIT);
        if (watermark != null && !watermark.isBlank()) {
            url.append("&watermark=").append(encode(watermark));
        }
        Map<String, Object> body;
        try {
            body = restTemplate.getForObject(url.toString(), Map.class);
        } catch (Exception e) {
            log.error("DW 实例行端点不可用 ({}): {}", url, e.getMessage());
            throw crossEngineUnavailable("DW 实例行端点不可用: " + url
                    + " (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")");
        }
        Object data = body == null ? null : body.get("data");
        if (!(data instanceof Map<?, ?> dataMap)) {
            log.error("DW 实例行响应非法: {}", url);
            throw crossEngineUnavailable("DW 实例行响应非法: resourceId=" + resourceId);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        Object rowsRaw = dataMap.get("rows");
        // 容错（E13-d，2026-11-27 实测）：rows 可能被折叠成 {"rows":[...]} 外层包裹或单对象
        if (rowsRaw instanceof Map<?, ?> wrapper && wrapper.get("rows") != null) {
            rowsRaw = wrapper.get("rows");
        }
        if (rowsRaw instanceof Map<?, ?> singleRow) {
            Map<String, Object> ordered = new LinkedHashMap<>();
            singleRow.forEach((k, v) -> ordered.put(String.valueOf(k), v));
            rows.add(ordered);
        } else if (rowsRaw instanceof List<?> list) {
            for (Object element : list) {
                if (element instanceof Map<?, ?> rowMap) {
                    Map<String, Object> ordered = new LinkedHashMap<>();
                    rowMap.forEach((k, v) -> ordered.put(String.valueOf(k), v));
                    rows.add(ordered);
                }
            }
        }
        if (log.isDebugEnabled()) {
            log.debug("DW 行解析诊断: resourceId={} dataKeys={} rowsType={} rowsParsed={}",
                    resourceId, dataMap.keySet(),
                    rowsRaw == null ? "null" : rowsRaw.getClass().getSimpleName(),
                    rows.size());
        }
        boolean hasMore = Boolean.TRUE.equals(dataMap.get("hasMore"));
        return new RowsPage(rows, text(dataMap.get("nextWatermark")), hasMore);
    }

    /** 列定义读取（resourceId 缓存，避免循环查库）。
     *  端点不可用 fail-loud 抛 ECOS-DATA-041；「端点可达但真无字段元数据」返回空列表
     *  （调用方按 INVALID_MAPPING 拒绝该实体，属业务语义而非依赖故障）。 */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadMetadataFields(String resourceId, EntityInstanceExtractionReportVO report) {
        CachedFields cached = fieldsCache.get(resourceId);
        if (cached != null && !cached.expired(System.currentTimeMillis())) {
            return cached.fields();
        }
        if (cached != null) {
            // #21：过期即回源（记录以便观测缓存是否真的在用）
            log.info("字段缓存已过期，回源刷新 resourceId={} ageMs={}",
                    resourceId, System.currentTimeMillis() - cached.cachedAt());
        }
        String url = datanetBaseUrl() + "/api/v1/datanet/metadata/fields/" + encode(resourceId);
        Map<String, Object> body;
        try {
            body = restTemplate.getForObject(url, Map.class);
        } catch (Exception e) {
            log.error("字段元数据端点不可用 ({}): {}", url, e.getMessage());
            throw crossEngineUnavailable("字段元数据端点不可用: " + url
                    + " (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")");
        }
        Object data = body == null ? null : body.get("data");
        List<Map<String, Object>> fields;
        if (data instanceof List<?> list) {
            fields = (List<Map<String, Object>>) list;
        } else if (data instanceof Map<?, ?> single) {
            // 容错（E20 同族，2026-11-28 实测）：字段数为 1 时 gateway 进程内自调用会把
            // data 折叠成单对象（与 E13-b 映射契约同一序列化行为），按单元素列表消费。
            if (log.isDebugEnabled()) {
                log.debug("字段元数据 data 为单对象（非数组），按单元素列表消费 resourceId={}", resourceId);
            }
            fields = List.of((Map<String, Object>) single);
        } else {
            report.addIssue(resourceId, "FIELDS_INVALID", "字段元数据响应非法 resourceId=" + resourceId);
            fields = Collections.emptyList();
        }
        fieldsCache.put(resourceId, new CachedFields(fields, System.currentTimeMillis()));
        return fields;
    }

    // ═══════════════ 水位线持久化（kb 自有表；尽力而为） ═══════════════

    /** 读上次抽取水位（表缺失或异常时返回 null，即从头读）。 */
    private String readWatermark(String ontologyId, String entityCode, String resourceId) {
        try {
            return extractionDao.readWatermark(ontologyId, entityCode, resourceId);
        } catch (org.springframework.dao.DataAccessException e) {
            log.warn("读取抽取水位失败（按全量处理）: ontology={} entity={} resource={} err={}",
                    ontologyId, entityCode, resourceId, e.getMessage());
            return null;
        }
    }

    /** 写本次抽取水位（幂等 upsert；失败仅记 warn，不影响抽取结果）。 */
    private void writeWatermark(String ontologyId, String entityCode, String resourceId, String watermark) {
        try {
            extractionDao.writeWatermark(ontologyId, entityCode, resourceId, truncate(watermark, 255));
        } catch (org.springframework.dao.DataAccessException e) {
            log.warn("写入抽取水位失败（下次仍按全量处理）: ontology={} entity={} resource={} err={}",
                    ontologyId, entityCode, resourceId, e.getMessage());
        }
    }

    // ═══════════════ 装配与工具 ═══════════════

    /** C4 拒绝：计入 invalidMappings 并记录 INVALID_MAPPING 明细（不静默吞）。 */
    private void rejectInvalidMapping(String entityCode, String reason, EntityInstanceExtractionReportVO report) {
        report.setInvalidMappings(report.getInvalidMappings() + 1);
        report.addIssue(entityCode, REJECT_CODE_INVALID_MAPPING, reason);
        log.warn("C4 拒绝实例化: entity={} reason={}", entityCode, reason);
    }

    /** 字段映射解析：按 DW 列定义判定哪一侧是物理列，兼容历史书写方向不固定。 */
    private List<FieldRef> resolveFieldRefs(Object fieldMappings, Set<String> columnNamesLower) {
        List<FieldRef> refs = new ArrayList<>();
        // 容错（E13-c，2026-11-27 实测）：上游把 fieldMappings 序列化成 JSON 字符串下发时先解码为列表
        // （实测同 URL 外部调用返回数组，进程内自调返回 JSON 文本）。解码失败按空处理，不抛。
        Object decoded = fieldMappings;
        if (decoded instanceof String text && !text.isBlank()) {
            try {
                decoded = MAPPER.readValue(text, Object.class);
            } catch (Exception e) {
                log.warn("fieldMappings 字符串解码失败，按空处理: {}", e.getMessage());
                decoded = null;
            }
        }
        // 单对象折叠容错：上游把 [{source,target}] 折成 {source,target} 时按单元素列表消费
        if (decoded instanceof Map<?, ?> singleItem) {
            Object nested = singleItem.get("fieldMappings");
            if (nested != null) {
                decoded = nested;
                if (decoded instanceof String nestedText && !nestedText.isBlank()) {
                    try {
                        decoded = MAPPER.readValue(nestedText, Object.class);
                    } catch (Exception e) {
                        decoded = null;
                    }
                }
            } else if (singleItem.containsKey("source") || singleItem.containsKey("target")) {
                decoded = List.of(singleItem);
            }
        }
        if (!(decoded instanceof List<?> list)) {
            return refs;
        }
        for (Object element : list) {
            if (!(element instanceof Map<?, ?> item)) {
                continue;
            }
            // E79（2026-11-29 CLI 演练实测）：写入侧常见三套键名 —— 契约标准 {@code source/target}、
            // 工具生成 {@code sourceField/targetField}、旧前端 {@code field/propertyCode}。
            // 此前只认前两者中的部分，导致 {@code sourceField/targetField} 形态的合法映射被判
            // 「映射字段无一命中 DW 表」。此处统一按别名兜底，任一侧命中物理列即视为有效。
            String left = firstNonBlank(text(item.get("source")), text(item.get("field")),
                    text(item.get("sourceField")), text(item.get("column")));
            String right = firstNonBlank(text(item.get("target")), text(item.get("propertyCode")),
                    text(item.get("targetField")), text(item.get("targetProperty")),
                    text(item.get("property")));
            if (left.isEmpty() && right.isEmpty()) {
                continue;
            }
            if (columnNamesLower.contains(left.toLowerCase(Locale.ROOT))) {
                refs.add(new FieldRef(left, right));
            } else if (columnNamesLower.contains(right.toLowerCase(Locale.ROOT))) {
                refs.add(new FieldRef(right, left));
            }
        }
        return refs;
    }

    /** 组装节点属性 JSON（本体侧引用 → 行值；R3 类型不符命中引用置 null；写库时显式 {@code ?::jsonb} 转换）。 */
    private String buildPropertiesJson(Map<String, Object> row, List<FieldRef> fieldRefs,
                                       Set<String> nullifiedRefs) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (FieldRef ref : fieldRefs) {
            if (!ref.ontologyRef().isEmpty()) {
                Object value;
                if (nullifiedRefs != null && nullifiedRefs.contains(ref.ontologyRef())) {
                    // C3 R3 命中：类型不符，该属性置 null（不写入实体语义内容）
                    value = null;
                } else {
                    value = row.get(ref.dwColumn());
                }
                properties.put(ref.ontologyRef(), value);
            }
        }
        try {
            return MAPPER.writeValueAsString(properties);
        } catch (Exception e) {
            log.warn("节点属性序列化失败，落空对象: {}", e.getMessage());
            return "{}";
        }
    }

    /** 节点 id：{@code sha256(ontologyId::nodeType::pkValue)} 全量 32 hex 字符。
     *     含 ontologyId 限定，杜绝跨本体 / 跨实体（含同 20 字符前缀）撞车（架构铁律 §6 擦子红线）。
     */
    private String buildNodeId(String snapshotOntologyId, String nodeType, String pkValue) {
        String raw = snapshotOntologyId + "::" + nodeType + "::" + pkValue;
        return sha256Hex(raw).substring(0, 32);
    }

    /** 边 id：{@code sha256(ontologyId:sourceType:relation:sourcePk:fkValue)} 前 32 hex 字符。
     *     不再是 {@code kgrel:} 前缀 + 字符串拼接，同节点 id 同思路（防截断撞车）。
     */
    private String buildEdgeId(String snapshotOntologyId, String sourceType, String relation,
                               String sourcePk, String fkValue) {
        String raw = snapshotOntologyId + ":" + sourceType + ":" + relation + ":" + sourcePk + ":" + fkValue;
        return "kgrel:" + sha256Hex(raw).substring(0, 32);
    }

    /** SHA-256 十六进制摘要（id 收敛用，不用于安全用途）。 */
    private String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("SHA-256 计算失败，回退原文前缀: {}", e.getMessage());
            return Integer.toHexString(input.hashCode());
        }
    }

    /** materialized 解析：null / 缺省视为 true（Q2 裁决默认参与实例化）。 */
    private boolean isMaterialized(Object value) {
        if (value == null) {
            return true;
        }
        String raw = String.valueOf(value).trim();
        return raw.isEmpty() || "true".equalsIgnoreCase(raw) || "1".equals(raw);
    }

    /** 主键标记解析（DataField.primaryKey 可能为 Boolean / Integer / String）。 */
    private boolean isPrimaryKey(Object value) {
        if (value == null) {
            return false;
        }
        String raw = String.valueOf(value).trim();
        return "true".equalsIgnoreCase(raw) || "1".equals(raw);
    }

    /** null 安全转字符串（null → ""，去首尾空白）。 */
    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    /** 取首个非空白值（均空白返回 ""）。 */
    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first.trim();
        }
        return second == null ? "" : second.trim();
    }

    /** E79：多别名兜底（按顺序取第一个非空值，全空返回 ""）。 */
    private static String firstNonBlank(String... values) {
        if (values != null) {
            for (String v : values) {
                if (v != null && !v.isBlank()) {
                    return v.trim();
                }
            }
        }
        return "";
    }

    /** 字符串按列宽截断（null → null）。 */
    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** URL 查询参数编码。 */
    private static String encode(String value) {
        return value == null ? "" : URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** F04-15 真实审计发布器（可空；缺席时本地结构化 log 兜底，语义同 KnowledgeNavSecurityEngineClient 先例）。 */
    @Autowired(required = false)
    private KbAuditEventPublisher kbAuditEventPublisher;

    /**
     * 审计事件（F04-15 收口，2026-10-12 复盘订正）：经 {@link KbAuditEventPublisher} 走 EventBus
     * 发 Kafka {@code ecos.audit}（复刻 {@code KnowledgeNavSecurityEngineClient#audit} 先例）；
     * 发布器未装配 → 本地 log 兜底；发布失败（ECOS-KB-022）→ 按先例调用方口径降级 log.error，
     * 不阻塞主链、绝不静默吞。
     */
    private void emitAudit(String action, String detail) {
        if (kbAuditEventPublisher == null) {
            log.warn("[AUDIT-LOCAL-FALLBACK] topic={} action={} detail={}",
                    KafkaTopics.AUDIT, action, detail == null ? "" : sanitizeDetail(detail));
            return;
        }
        try {
            kbAuditEventPublisher.audit(action, sanitizeDetail(detail), "kb-instance-extract");
        } catch (KbErrorCodes.DomainException ex) {
            log.error("审计发布失败（写已落库，审计证据见本地兜底 log）: action={} {}",
                    action, ex.getMessage());
        }
    }

    private static String sanitizeDetail(String s) {
        return s == null ? "" : s.replace("\"", "'").replace("\\", "/");
    }

    // ═══════════════ 内部类型 ═══════════════

    /** 本体快照投影（版本对齐基准 + C1 类型存在性判据）。 */
    private record OntologySnapshot(String ontologyId, String version, Set<String> entityCodes) {
    }

    /** DW 资源索引（按 resource_id / resource_name 双索引，一次拉取多次复用）。 */
    private record ResourceIndex(Map<String, Map<String, Object>> byId,
                                 Map<String, Map<String, Object>> byName) {

        /** 构建索引（resource_name 统一小写）。 */
        private static ResourceIndex of(List<Map<String, Object>> resources) {
            Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
            Map<String, Map<String, Object>> byName = new LinkedHashMap<>();
            for (Map<String, Object> row : resources) {
                String id = text(row.get("resource_id"));
                String name = text(row.get("resource_name"));
                if (!id.isEmpty()) {
                    byId.putIfAbsent(id, row);
                }
                if (!name.isEmpty()) {
                    byName.putIfAbsent(name.toLowerCase(Locale.ROOT), row);
                }
            }
            return new ResourceIndex(byId, byName);
        }

        /** 空索引（元数据不可用时默认拒绝，不降级放行）。 */
        private static ResourceIndex empty() {
            return new ResourceIndex(Collections.emptyMap(), Collections.emptyMap());
        }

        /** 定位 DW 资源：优先 datasetId（resource_id），回退表名。 */
        private Map<String, Object> resolve(String datasetId, String resourceName) {
            Map<String, Object> resource = datasetId.isEmpty() ? null : byId.get(datasetId);
            if (resource == null && !resourceName.isEmpty()) {
                resource = byName.get(resourceName.toLowerCase(Locale.ROOT));
            }
            return resource;
        }
    }

    /** 字段映射（DW 物理列 ↔ 本体属性/关系引用）。 */
    private record FieldRef(String dwColumn, String ontologyRef) {
    }

    /** 本体关系定义（C2 判据：source_type + relation + target_type）。 */
    private record RelationDef(String sourceCode, String code, String targetCode) {
    }

    /** 实例边候选（延迟落库：节点全部写完后统一 flush，规避 graph_edge → graph_node 外键悬空）。 */
    private record EdgeCandidate(String edgeId, String sourceNodeId, String targetNodeId, String relation,
                                 OntologySnapshot snapshot, String resourceId, String sourcePk) {
    }

    /** DW 实例行分页结果。 */
    private record RowsPage(List<Map<String, Object>> rows, String nextWatermark, boolean hasMore) {
    }
}
