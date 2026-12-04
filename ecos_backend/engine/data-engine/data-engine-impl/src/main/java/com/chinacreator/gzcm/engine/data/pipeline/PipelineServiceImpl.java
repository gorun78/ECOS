package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.common.data.DataDomainErrorCode;
import com.chinacreator.gzcm.common.exception.DataBridgeException;
import com.chinacreator.gzcm.common.exception.NotFoundException;
import com.chinacreator.gzcm.common.exception.ValidationException;
import com.chinacreator.gzcm.common.security.rls.RlsExecutionContract;
import com.chinacreator.gzcm.engine.data.governance.SecurityDenyException;
import com.chinacreator.gzcm.runtime.core.cache.CacheJson;
import com.chinacreator.gzcm.runtime.core.cache.CacheKey;
import com.chinacreator.gzcm.runtime.core.cache.RuntimeCacheManager;
import com.chinacreator.gzcm.runtime.core.task.model.TaskDescription;
import com.chinacreator.gzcm.runtime.core.task.scheduling.TaskSchedulerService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Pipeline 定义管理服务实现 — 基于 JdbcTemplate 持久化。
 * <p>
 * 强类型契约（XxxSaveDTO/XxxVO/XxxQuery），异常统一走 DataBridgeException 体系
 * （ValidationException／{@link SecurityDenyException}／{@link DataBridgeException} 直投），
 * 日志分级，不打印敏感信息。
 * 定时调度走 runtime-task（TaskSchedulerService），遵循架构规则 2.3。
 * 写操作异步审计 + 敏感字段脱敏 + ABAC 裁决统一收敛 {@link PipelineSecurityService}（架构铁律 §2.4）。
 *
 * @author DataBridge Datanet Team
 */
@Service
public class PipelineServiceImpl implements PipelineService {

    private static final Logger log = LoggerFactory.getLogger(PipelineServiceImpl.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 节点类型全集（Wave 4 T1 抽到 PipelineNodeTypesCatalog，前后端枚举同源 §4.8.2） */
    private static final Set<String> VALID_NODE_TYPES = PipelineNodeTypesCatalog.SUPPORTED;

    /** F02-04：节点类型不可用（未实现）/ 必填配置缺失 → 400（详细设计-02 §D.1）。机读码单源取自 {@link DataDomainErrorCode#ECOS_DATA_012}。 */
    static final String ECOS_DATA_012 = DataDomainErrorCode.ECOS_DATA_012;
    /** F02-04：DAG 非法（环 / 孤立节点 / 悬挂边）→ 400（详细设计-02 §D.1）。机读码单源取自 {@link DataDomainErrorCode#ECOS_DATA_013}。 */
    static final String ECOS_DATA_013 = DataDomainErrorCode.ECOS_DATA_013;

    /** 列表（摘要）场景下不返回 nodes */
    private final PipelineRepository repository;
    private final PipelineSecurityService securityService;

    /** runtime-task 调度服务（可选注入，无 bean 时跳过调度注册） */
    @Autowired(required = false)
    private TaskSchedulerService taskSchedulerService;

    /** Runtime 缓存（14 类矩阵 #5；缺席时逐次回源，不影响正确性）。 */
    @Autowired(required = false)
    private ObjectProvider<RuntimeCacheManager> cacheProvider;

    /** 14 类矩阵 #5「Pipeline」缓存域（失效只收敛本域）。 */
    static final String CACHE_DOMAIN = "data-engine-pipeline";
    static final String TYPE_DEFINITION = "pipeline-definition";
    static final String TYPE_LIST = "pipeline-definition-list";
    static final String SCOPE_GLOBAL = "global";
    static final long CACHE_TTL_SECONDS = 300L;

    private static final TypeReference<List<PipelineDefinition>> DEFINITIONS_TYPE = new TypeReference<>() {
    };

    public PipelineServiceImpl(PipelineRepository repository, PipelineSecurityService securityService) {
        this.repository = repository;
        this.securityService = securityService;
    }

    // ── Runtime 缓存接线（14 类矩阵 #5；#147AI）────────────────────────────
    // 权威源 = 业务 DB / 已发布 Git 版本；缓存只是加速副本，关闭/未命中/异常一律回源。

    private RuntimeCacheManager cache() {
        return cacheProvider == null ? null : cacheProvider.getIfAvailable();
    }

    private CacheKey cacheKey(String objectType, String objectId) {
        RuntimeCacheManager manager = cache();
        if (manager == null) {
            return null;
        }
        try {
            return manager.key(CACHE_DOMAIN, objectType, SCOPE_GLOBAL, objectId, "1");
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String stringOf(CacheKey key) {
        RuntimeCacheManager manager = cache();
        return key == null || manager == null ? null : manager.getString(key).orElse(null);
    }

    private void store(CacheKey key, Object value) {
        RuntimeCacheManager manager = cache();
        if (key == null || manager == null) {
            return;
        }
        manager.putString(key, CacheJson.write(value), CACHE_TTL_SECONDS);
    }

    private void evictDefinition(String id) {
        RuntimeCacheManager manager = cache();
        if (manager != null && id != null) {
            manager.evictObject(CACHE_DOMAIN, TYPE_DEFINITION, id);
        }
    }

    private void evictList() {
        RuntimeCacheManager manager = cache();
        if (manager != null) {
            manager.evictObject(CACHE_DOMAIN, TYPE_LIST, "all");
        }
    }

    // ==================== CRUD ====================

    @Override
    @Transactional
    public PipelineDefinition createDefinition(PipelineSaveDTO dto) {
        // 参数校验 → ValidationException
        validateSaveDto(dto, true);

        PipelineDefinition def = new PipelineDefinition();
        def.setId(UUID.randomUUID().toString().replace("-", ""));
        def.setName(dto.getName());
        def.setDescription(dto.getDescription() != null ? dto.getDescription() : "");
        def.setStatus(dto.getStatus() != null && !dto.getStatus().isBlank() ? dto.getStatus() : "DRAFT");
        def.setExtensions(dto.getExtensions());
        def.setScheduleCron(extractScheduleCron(dto));

        PipelineDefinition created = repository.insertDefinition(def);

        // 处理节点 + 推导 dependsOn（edges）
        saveNodesAndDependencies(created.getId(), dto);

        log.info("Created pipeline definition: {} (id={})", created.getName(), created.getId());

        // 处理定时调度：dto.schedule.cron 非空 → 走 runtime-task (TaskSchedulerService)
        registerSchedule(created, dto);

        // 异步审计（不阻塞）
        securityService.auditWriteAsCurrentUser("PIPELINE_CREATE", created.getId());
        evictList();

        return created;
    }

    @Override
    @Transactional
    public PipelineDefinition updateDefinition(String id, PipelineSaveDTO dto) {
        if (!repository.definitionExists(id)) {
            throw NotFoundException.entity("Pipeline 定义", id);
        }

        PipelineDefinition updated = repository.updateDefinition(
                id, dto.getName(), dto.getDescription(),
                dto.getStatus() != null && !dto.getStatus().isBlank() ? dto.getStatus() : null);

        // 如果传入了 nodes，则替换节点列表
        if (dto.getNodes() != null) {
            repository.deleteNodesByDefinitionId(id);
            saveNodesAndDependencies(id, dto);
        }

        // 处理定时调度：若 dto 含 schedule，先取消旧 scheduleId 再注册新的
        if (dto.getSchedule() != null) {
            updateSchedule(id, dto);
        }

        log.info("Updated pipeline definition: id={}", id);
        securityService.auditWriteAsCurrentUser("PIPELINE_UPDATE", id);
        evictDefinition(id);
        evictList();
        return updated;
    }

    @Override
    @Transactional
    public void deleteDefinition(String id) {
        if (!repository.definitionExists(id)) {
            throw NotFoundException.entity("Pipeline 定义", id);
        }
        // 删除前取消已注册的 runtime-task 调度
        cancelExistingSchedule(id);
        repository.deleteNodesByDefinitionId(id);
        repository.deleteDefinition(id);
        log.info("Deleted pipeline definition (soft-delete → ARCHIVED): id={}", id);
        securityService.auditWriteAsCurrentUser("PIPELINE_DELETE", id);
        evictDefinition(id);
        evictList();
    }

    @Override
    public PipelineDefinition getDefinition(String id) {
        CacheKey key = cacheKey(TYPE_DEFINITION, id);
        PipelineDefinition cached = CacheJson.read(stringOf(key), PipelineDefinition.class);
        if (cached != null) {
            return cached;
        }
        PipelineDefinition def = repository.findDefinitionById(id);
        if (def == null) {
            throw NotFoundException.entity("Pipeline 定义", id);
        }
        store(key, def);
        return def;
    }

    @Override
    public List<PipelineDefinition> listDefinitions() {
        CacheKey key = cacheKey(TYPE_LIST, "all");
        List<PipelineDefinition> cached = CacheJson.read(stringOf(key), DEFINITIONS_TYPE);
        if (cached != null) {
            return cached;
        }
        List<PipelineDefinition> loaded = repository.findAllDefinitions();
        if (loaded == null) {
            loaded = Collections.emptyList();
        }
        store(key, loaded);
        return loaded;
    }

    @Override
    public PipelineExecutionPageVO listExecutions(String id, int page, int pageSize) {
        int p = Math.max(page, 1);
        int ps = Math.min(Math.max(pageSize, 1), 200);
        long total = repository.countExecutionsByDefinitionId(id);
        if (total == 0) {
            return PipelineExecutionPageVO.empty(p, ps);
        }
        List<PipelineExecution> items = repository.findExecutionsByDefinitionId(id, p, ps);
        PipelineExecutionPageVO vo = new PipelineExecutionPageVO();
        vo.setPage(p);
        vo.setPageSize(ps);
        vo.setTotal(total);
        vo.setItems(items.stream().map(this::toExecutionVO).collect(Collectors.toList()));
        return vo;
    }

    // ==================== ABAC 裁决（execute 前置） ====================

    /**
     * 执行前置 ABAC 裁决：security-engine 允许才放行。
     *
     * <p><b>#142/B4-3e-13（差距 D-B4-44）</b>：收口前只判 {@code allowed()}，于是「策略说不行」
     * 与「护栏没说话（security-engine 不可用）」同报 403，违 §4.7.2「不可用 ≠ 无权限」。
     * 现按 {@code verdict()} 分态：DENY 维持原 403 文案外形（API/行为不变），
     * UNEVALUATED 落 503 + {@code ECOS-SEC-501} 机读码。</p>
     *
     * <p><b>#142/B4-3e-15（差距 D-B4-53）</b>：DENY 腿收口前投 {@code BusinessException(403, …)}，
     * 但该异常把 httpStatus 钉成 400（403 只落进 body 的 {@code code} 字段），于是"策略拒绝"
     * 在状态行上与参数错误同形，前端按 {@code res.status} 分态的通道读不到 403。现改投本域
     * 专用拒绝型 {@link SecurityDenyException}（§7.5 写操作裁决拒绝，403/403），
     * body 三字段一字未动，状态行 400→403。</p>
     *
     * @param id Pipeline 定义 ID
     */
    public void checkAbacBeforeExecute(String id) {
        PipelineSecurityService.AllowedResult result = securityService.evaluateExecute(id);
        switch (result.verdict()) {
            case ALLOW -> {
            }
            case DENY -> throw new SecurityDenyException("Pipeline 执行被 ABAC 策略拒绝: " + result.reason());
            case UNEVALUATED -> throw abacUnavailable("pipeline.execute");
        }
    }

    /**
     * UNEVALUATED 的落码出口（503 + 机读码取 {@link RlsExecutionContract} 单源常量，禁本类字面量）。
     * 数据域无模块局部 advice，异常经网关 {@code handleDataBridge} 透出——
     * <b>#142/B4-3e-15（D-B4-52）后</b>：该 handler 已按携带值落状态行，故 503 真出现在
     * HTTP 面上，与 DENY 腿的 403 在状态行／body 码面／文案三处均不同形。
     */
    private static DataBridgeException abacUnavailable(String action) {
        return new DataBridgeException(RlsExecutionContract.SEC_UNAVAILABLE_HTTP,
                RlsExecutionContract.SEC_UNAVAILABLE_HTTP,
                RlsExecutionContract.SEC_UNAVAILABLE_CODE + ": " + action
                        + " 未获安全裁决（security-engine 不可用），按 fail-closed 拒绝，非「用户无权限」"
                        + "(§4.7.2 / 铁律 §2.4)");
    }

    // ==================== 转换辅助 ====================

    /**
     * 定义实体 → VO（详情/创建/更新：含 nodes + edges；列表：仅摘要）。
     * 节点 config 敏感字段在序列化前脱敏（§4.3）。
     */
    @Override
    public PipelineVO toVO(PipelineDefinition def, boolean withNodes) {
        PipelineVO vo = new PipelineVO();
        vo.setId(def.getId());
        vo.setName(def.getName());
        vo.setDescription(def.getDescription());
        vo.setStatus(def.getStatus());
        vo.setExtensions(def.getExtensions());
        // PMO-75 批1-T5：调度 cron 在 API 面可见（此前只回 extensions，更新结果不可验证）
        vo.setScheduleCron(def.getScheduleCron());
        vo.setCreatedAt(toEpochMilli(def.getCreatedAt()));
        vo.setUpdatedAt(toEpochMilli(def.getUpdatedAt()));

        if (withNodes) {
            List<PipelineVO.NodeVO> nodeVOs = new ArrayList<>();
            for (PipelineNode node : repository.findNodesByDefinitionId(def.getId())) {
                PipelineVO.NodeVO nvo = new PipelineVO.NodeVO();
                nvo.setNodeId(node.getNodeId());
                nvo.setType(node.getType());
                nvo.setConfig(securityService.parseAndMaskConfig(node.getConfig()));
                nvo.setDependsOn(parseStringList(node.getDependsOn()));
                nvo.setPositionX(node.getPositionX());
                nvo.setPositionY(node.getPositionY());
                nodeVOs.add(nvo);
            }
            vo.setNodes(nodeVOs);
        }
        return vo;
    }

    /**
     * 执行记录实体 → VO。
     */
    @Override
    public PipelineExecutionVO toExecutionVO(PipelineExecution exec) {
        PipelineExecutionVO vo = new PipelineExecutionVO();
        vo.setId(exec.getId());
        vo.setDefinitionId(exec.getDefinitionId());
        vo.setStatus(exec.getStatus());
        vo.setStartedAt(toEpochMilli(exec.getStartedAt()));
        vo.setCompletedAt(toEpochMilli(exec.getCompletedAt()));
        vo.setErrorMessage(exec.getErrorMessage());
        vo.setRowsProcessed(exec.getRowsProcessed());
        return vo;
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank() || "[]".equals(json.trim())) {
            return new ArrayList<>();
        }
        try {
            return MAPPER.readValue(json,
                    new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {});
        } catch (Exception e) {
            log.warn("Failed to parse depends_on json: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private static Long toEpochMilli(java.time.LocalDateTime ldt) {
        if (ldt == null) return null;
        return ldt.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    // ==================== 节点持久化 ====================

    /**
     * 保存节点并根据 edges 推导 dependsOn 回写。
     */
    private void saveNodesAndDependencies(String definitionId, PipelineSaveDTO dto) {
        List<PipelineSaveDTO.NodeSpec> nodes = dto.getNodes();
        if (nodes == null || nodes.isEmpty()) {
            return;
        }
        for (PipelineSaveDTO.NodeSpec nodeSpec : nodes) {
            PipelineNode node = new PipelineNode();
            node.setId(UUID.randomUUID().toString().replace("-", ""));
            node.setDefinitionId(definitionId);
            node.setNodeId(resolveNodeId(nodeSpec));
            node.setType(nodeSpec.getType() != null && !nodeSpec.getType().isBlank() ? nodeSpec.getType() : "TRANSFORM_SQL");
            node.setConfig(toJson(nodeSpec.getConfig()));
            node.setPositionX(nodeSpec.getPositionX() != null ? nodeSpec.getPositionX() : 0);
            node.setPositionY(nodeSpec.getPositionY() != null ? nodeSpec.getPositionY() : 0);
            repository.insertNode(node);
        }

        // 根据 edges 计算每个节点的 depends_on 并回写
        List<PipelineSaveDTO.EdgeSpec> edges = dto.getEdges();
        if (edges != null && !edges.isEmpty()) {
            // 构建 nodeId → [依赖它的节点列表]（to 依赖 from）
            Map<String, List<String>> deps = new LinkedHashMap<>();
            for (PipelineSaveDTO.EdgeSpec edge : edges) {
                deps.computeIfAbsent(edge.getTo(), k -> new ArrayList<>()).add(edge.getFrom());
            }
            for (PipelineSaveDTO.NodeSpec nodeSpec : nodes) {
                String nodeId = resolveNodeId(nodeSpec);
                List<String> dependsOn = deps.getOrDefault(nodeId, Collections.emptyList());
                try {
                    String json = MAPPER.writeValueAsString(dependsOn);
                    repository.updateNodeDependsOn(definitionId, nodeId, json);
                } catch (JsonProcessingException e) {
                    log.warn("Failed to set depends_on for node {}: {}", nodeId, e.getMessage());
                }
            }
        }
    }

    private String resolveNodeId(PipelineSaveDTO.NodeSpec nodeSpec) {
        String nodeId = nodeSpec.getNodeId();
        if (nodeId == null || nodeId.isBlank()) {
            nodeId = nodeSpec.getId();
        }
        if (nodeId == null || nodeId.isBlank()) {
            throw new ValidationException("nodeId", "节点必须指定 nodeId 或 id");
        }
        return nodeId;
    }

    private String toJson(Map<String, Object> config) {
        if (config == null || config.isEmpty()) {
            return "{}";
        }
        try {
            return MAPPER.writeValueAsString(config);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize node config: {}", e.getMessage());
            return "{}";
        }
    }

    // ==================== 参数校验 ====================

    private void validateSaveDto(PipelineSaveDTO dto, boolean isCreate) {
        if (dto == null) {
            throw new ValidationException("body", "请求体不能为空");
        }
        if (dto.getName() == null || dto.getName().isBlank()) {
            throw new ValidationException("name", "Pipeline 名称不能为空");
        }
        // 创建场景至少 1 个节点
        if (isCreate && (dto.getNodes() == null || dto.getNodes().isEmpty())) {
            throw new ValidationException("nodes", "至少需要 1 个节点");
        }
        // 节点类型与唯一性校验
        if (dto.getNodes() != null) {
            Set<String> seenNodeIds = new HashSet<>();
            for (PipelineSaveDTO.NodeSpec node : dto.getNodes()) {
                if (node.getType() == null || !VALID_NODE_TYPES.contains(node.getType())) {
                    throw new ValidationException("type", "非法节点类型: " + node.getType()
                            + "（合法值: " + String.join("/", VALID_NODE_TYPES) + "）");
                }
                // F02-04：能力一致性 — 未实现（available=false）的节点在保存时即拒（ECOS-DATA-012）
                if (!PipelineNodeTypesCatalog.isAvailable(node.getType())) {
                    throw new ValidationException("type",
                            ECOS_DATA_012 + " 节点类型不可用（未实现）: " + node.getType()
                            + "（" + PipelineNodeTypesCatalog.unavailableReasonOf(node.getType()) + "）");
                }
                String nodeId = node.getNodeId() != null && !node.getNodeId().isBlank()
                        ? node.getNodeId() : node.getId();
                if (nodeId == null || nodeId.isBlank()) {
                    throw new ValidationException("nodeId", "节点必须指定 nodeId");
                }
                if (!seenNodeIds.add(nodeId)) {
                    throw new ValidationException("nodeId", "节点 id 重复: " + nodeId);
                }
            }
        }
        // F02-04 / C.4：DAG 静态校验 — 悬挂边 / 环 / 孤立节点 → ECOS-DATA-013
        validateDagStructure(dto);
    }

    /**
     * F02-04 DAG 静态校验（C.4-2）：仅当同时提供了 nodes 与 edges 时校验（纯节点、无边 = 平铺，合法）。
     * <ul>
     *   <li>悬挂边：edge.from / edge.to 指向不存在的 nodeId</li>
     *   <li>环：Kahn 拓扑排序处理不完 → 循环依赖</li>
     * </ul>
     * 失败统一抛 {@code ECOS-DATA-013}（400）。
     */
    private void validateDagStructure(PipelineSaveDTO dto) {
        List<PipelineSaveDTO.NodeSpec> nodes = dto.getNodes();
        List<PipelineSaveDTO.EdgeSpec> edges = dto.getEdges();
        if (nodes == null || nodes.isEmpty() || edges == null || edges.isEmpty()) {
            return;
        }
        Set<String> nodeIds = new HashSet<>();
        for (PipelineSaveDTO.NodeSpec node : nodes) {
            String nodeId = node.getNodeId() != null && !node.getNodeId().isBlank()
                    ? node.getNodeId() : node.getId();
            if (nodeId != null && !nodeId.isBlank()) {
                nodeIds.add(nodeId);
            }
        }
        // ① 悬挂边
        for (PipelineSaveDTO.EdgeSpec edge : edges) {
            if (edge.getFrom() == null || !nodeIds.contains(edge.getFrom())) {
                throw new ValidationException("edges",
                        ECOS_DATA_013 + " DAG 非法：边 from 指向不存在的节点: " + edge.getFrom());
            }
            if (edge.getTo() == null || !nodeIds.contains(edge.getTo())) {
                throw new ValidationException("edges",
                        ECOS_DATA_013 + " DAG 非法：边 to 指向不存在的节点: " + edge.getTo());
            }
        }
        // ② 环检测（to 依赖 from → 边 from→to）
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, List<String>> adj = new HashMap<>();
        for (String nodeId : nodeIds) {
            inDegree.put(nodeId, 0);
            adj.put(nodeId, new ArrayList<>());
        }
        for (PipelineSaveDTO.EdgeSpec edge : edges) {
            adj.computeIfAbsent(edge.getFrom(), k -> new ArrayList<>()).add(edge.getTo());
            inDegree.merge(edge.getTo(), 1, Integer::sum);
        }
        Queue<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> e : inDegree.entrySet()) {
            if (e.getValue() == 0) {
                queue.add(e.getKey());
            }
        }
        int processed = 0;
        while (!queue.isEmpty()) {
            String current = queue.poll();
            processed++;
            for (String next : adj.getOrDefault(current, List.of())) {
                if (inDegree.merge(next, -1, Integer::sum) == 0) {
                    queue.add(next);
                }
            }
        }
        if (processed < nodeIds.size()) {
            throw new ValidationException("edges",
                    ECOS_DATA_013 + " DAG 非法：存在循环依赖（环），无法拓扑排序");
        }
    }

    private String extractScheduleCron(PipelineSaveDTO dto) {
        if (dto.getSchedule() != null && dto.getSchedule().getCron() != null) {
            return dto.getSchedule().getCron().trim();
        }
        return null;
    }

    // ==================== 定时调度（runtime-task 接入，架构规则 2.3）====================

    /**
     * 注册定时调度：从 dto.schedule.cron 读取 cron 表达式，若非空则通过
     * TaskSchedulerService.scheduleTask(desc, cron) 注册到 runtime-task，
     * 并将 scheduleId 持久化到 definition JSONB（repository.updateDefinitionSchedule）。
     *
     * <p>PMO-75 批1-T4（C-03/C-04）：外部调度注册与 DB 无共享事务，本方法负责两件事：
     * ① <b>补偿</b>——注册成功后若 scheduleId 持久化失败，立即撤销刚注册的调度再抛出，
     * 避免「runtime-task 有调度、定义里无 scheduleId」的单向残留；
     * ② <b>不吞异常</b>——注册失败向上抛出，让 createDefinition 的 @Transactional 回滚定义写。
     * taskSchedulerService 缺席（无 bean）仍按降级跳过（不属于失败）。
     */
    private void registerSchedule(PipelineDefinition def, PipelineSaveDTO dto) {
        if (taskSchedulerService == null) {
            log.debug("TaskSchedulerService unavailable, skip schedule registration: {}", def.getId());
            return;
        }
        String cron = extractScheduleCron(dto);
        if (cron == null || cron.isEmpty()) {
            return;
        }
        TaskDescription desc = buildScheduleTaskDesc(def, cron);
        String scheduleId = taskSchedulerService.scheduleTask(desc, cron);
        try {
            Map<String, Object> extensions = def.getExtensions() != null
                    ? new LinkedHashMap<>(def.getExtensions()) : new LinkedHashMap<>();
            extensions.put("scheduleId", scheduleId);
            def.setScheduleCron(cron);
            def.setExtensions(extensions);
            repository.updateDefinitionSchedule(def.getId(), cron, scheduleId);
            log.info("Pipeline schedule registered: definitionId={}, cron={}, scheduleId={}",
                    def.getId(), cron, scheduleId);
        } catch (RuntimeException e) {
            compensateSchedule(scheduleId, def.getId(), "register");
            throw e;
        }
    }

    /**
     * 更新定时调度：先取消旧的 scheduleId（若存在），再按 dto.schedule.cron 注册新的。
     * dto.schedule.cron 为空字符串时仅取消旧调度（取消调度不重新注册）。
     *
     * <p>PMO-75 批1-T4：取消失败向上抛出（否则幽灵调度残留）；新调度注册成功但
     * 持久化失败时补偿撤销新调度。
     */
    private void updateSchedule(String definitionId, PipelineSaveDTO dto) {
        cancelExistingSchedule(definitionId);

        if (taskSchedulerService == null) {
            log.debug("TaskSchedulerService unavailable, skip schedule update: {}", definitionId);
            return;
        }
        String cron = extractScheduleCron(dto);
        if (cron == null || cron.isEmpty()) {
            // 仅清空持久化的 schedule（cron=null）；extensions 其他键经 jsonb_set 保留
            repository.updateDefinitionSchedule(definitionId, null, null);
            return;
        }
        PipelineDefinition def = repository.findDefinitionById(definitionId);
        if (def == null) {
            return;
        }
        TaskDescription desc = buildScheduleTaskDesc(def, cron);
        String scheduleId = taskSchedulerService.scheduleTask(desc, cron);
        try {
            repository.updateDefinitionSchedule(definitionId, cron, scheduleId);
            log.info("Pipeline schedule updated: definitionId={}, cron={}, scheduleId={}",
                    definitionId, cron, scheduleId);
        } catch (RuntimeException e) {
            compensateSchedule(scheduleId, definitionId, "update");
            throw e;
        }
    }

    /**
     * 取消已注册的调度：从 definition 的 extensions.scheduleId 读取旧 scheduleId，
     * 调用 TaskSchedulerService.cancelSchedule。
     *
     * <p>PMO-75 批1-T4：取消异常不再吞（原实现 warn 后放行 ⇒ 删除/替换调度时
     * runtime-task 残留幽灵定时任务反复执行）；向上抛出让调用方事务回滚或显式上报。
     */
    private void cancelExistingSchedule(String definitionId) {
        if (taskSchedulerService == null) {
            return;
        }
        PipelineDefinition def = repository.findDefinitionById(definitionId);
        if (def == null || def.getExtensions() == null) {
            return;
        }
        Object sid = def.getExtensions().get("scheduleId");
        if (sid != null && !sid.toString().isEmpty()) {
            try {
                taskSchedulerService.cancelSchedule(sid.toString());
                log.info("Pipeline schedule cancelled: definitionId={}, scheduleId={}",
                        definitionId, sid);
            } catch (RuntimeException e) {
                log.error("Failed to cancel pipeline schedule: definitionId={}, scheduleId={}",
                        definitionId, sid, e);
                throw new IllegalStateException(
                        "取消调度失败（definition=" + definitionId + ", scheduleId=" + sid + "）", e);
            }
        }
    }

    /** 补偿：持久化失败后撤销刚注册的调度（尽力而为；补偿失败单独 error 留痕）。 */
    private void compensateSchedule(String scheduleId, String definitionId, String phase) {
        try {
            taskSchedulerService.cancelSchedule(scheduleId);
            log.warn("Schedule compensated ({}): definitionId={}, scheduleId={}",
                    phase, definitionId, scheduleId);
        } catch (RuntimeException ce) {
            log.error("Schedule compensation failed ({}): definitionId={}, scheduleId={}",
                    phase, definitionId, scheduleId, ce);
        }
    }

    /**
     * 构造 runtime-task 调度任务描述：taskType=PIPELINE，parameters.definitionId 指向本定义。
     */
    private TaskDescription buildScheduleTaskDesc(PipelineDefinition def, String cron) {
        TaskDescription desc = new TaskDescription();
        desc.setTaskType("PIPELINE");
        desc.setTaskName("Pipeline-Schedule-" + def.getName());
        desc.setDescription("Scheduled pipeline: " + def.getName() + " (cron=" + cron + ")");
        Map<String, Object> params = new HashMap<>();
        params.put("definitionId", def.getId());
        desc.setParameters(params);
        desc.setAsync(true);
        return desc;
    }
}
