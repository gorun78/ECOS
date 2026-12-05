package com.chinacreator.gzcm.workspace.scenario;

import com.chinacreator.gzcm.common.exception.BusinessException;
import com.chinacreator.gzcm.common.exception.NotFoundException;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

/**
 * 业务场景服务 — 场景工作台（PMO-50）。
 *
 * <p>替代原内存 {@code ConcurrentHashMap} 实现，落 PG 表 {@code ecos_business_scenario} +
 * {@code ecos_scenario_binding}。遵循分层铁律：参数校验 / 空值判断 / 枚举约束 / 异常捕获均在 Service。</p>
 *
 * <p>B6a 收口（R2 架构铁律 §2.5 / IR06）：raw-SQL 下沉 {@link WorkspaceDataDao}，
 * {@link BusinessScenario} / {@link ScenarioBinding} 行映射随 SQL 一并搬迁；
 * 本层保留事务边界（ {@code @Transactional} ）与方法签名不变。</p>
 */
@Service
public class ScenarioService {

    private static final Logger log = LoggerFactory.getLogger(ScenarioService.class);

    /** 允许的场景优先级枚举 */
    private static final Set<String> PRIORITIES = Set.of("CRITICAL", "HIGH", "MEDIUM", "LOW");
    /** 允许的场景状态枚举 */
    private static final Set<String> STATUSES = Set.of("DRAFT", "ACTIVE", "COMPLETED", "SUSPENDED");
    /** 绑定类型 → 六类（key 为库内枚举，value 为 VO 侧 camelCase 分组） */
    private static final Map<String, String> BINDING_ENDPOINTS = new LinkedHashMap<>();

    static {
        BINDING_ENDPOINTS.put("DATASET", "datasets");
        BINDING_ENDPOINTS.put("OBJECT_TYPE", "objectTypes");
        BINDING_ENDPOINTS.put("KNOWLEDGE_BASE", "knowledgeBases");
        // V367 批次 E：知识文章（向量/文档）与认知资产作为「其他知识」绑定
        BINDING_ENDPOINTS.put("KNOWLEDGE_ARTICLE", "knowledgeArticles");
        BINDING_ENDPOINTS.put("COGNITIVE_ASSET", "cognitiveAssets");
        BINDING_ENDPOINTS.put("RULE_SET", "ruleSets");
        // PIPELINE（2026-11-23）：逻辑编排 id，场景运行 analysisType=PIPELINE 时按它执行
        BINDING_ENDPOINTS.put("PIPELINE", "pipelines");
        BINDING_ENDPOINTS.put("AI_AGENT", "aiAgents");
        BINDING_ENDPOINTS.put("SECURITY_POLICY", "securityPolicies");
        BINDING_ENDPOINTS.put("INTERFACE", "interfaces");
    }

    private final WorkspaceDataDao dao;
    private final ObjectMapper objectMapper;

    public ScenarioService(WorkspaceDataDao dao, ObjectMapper objectMapper) {
        this.dao = dao;
        this.objectMapper = objectMapper;
    }

    // ═══════════════ CRUD ═══════════════

    /** 场景列表（未删除，按创建时间倒序）。 */
    public List<ScenarioVO> list() {
        List<BusinessScenario> rows = dao.listScenarios();
        List<ScenarioVO> result = new ArrayList<>(rows.size());
        for (BusinessScenario e : rows) {
            result.add(ScenarioVO.fromEntity(e));
        }
        fillAggregates(result);
        return result;
    }

    /** 场景详情（含聚合绑定 + 指标）。 */
    public ScenarioVO get(String id) {
        List<BusinessScenario> rows = dao.listScenarioById(id);
        if (rows.isEmpty()) {
            throw new NotFoundException("SCEN-404: 场景不存在: " + id);
        }
        ScenarioVO vo = ScenarioVO.fromEntity(rows.get(0));
        fillAggregates(List.of(vo));
        return vo;
    }

    /**
     * 创建场景（含绑定）。
     *
     * @param dto 保存入参（name 必填）
     * @return 创建后的 VO
     */
    @Transactional
    public ScenarioVO create(ScenarioSaveDTO dto) {
        return create(dto, null);
    }

    /**
     * 创建场景（F-02 幂等契约）。
     *
     * <p>幂等优先级：① 显式 {@code Idempotency-Key} 命中 → 返回首建 id（不重复副作用）；
     * ② 同域同名已存在 → 返回既有 id；③ 否则插入。并发下若撞场景名唯一索引
     * （uk_biz_scenario_name_alive，V392）→ 回读既有 id 返回，不把 500 抛给调用方。</p>
     */
    @Transactional
    public ScenarioVO create(ScenarioSaveDTO dto, String idempotencyKey) {
        validate(dto);
        final String SCOPE = "scenario:create";
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            List<String> hit = dao.findIdempotentResult(SCOPE, idempotencyKey);
            if (!hit.isEmpty()) {
                log.info("创建幂等键命中 key={} 复用 id={}", idempotencyKey, hit.get(0));
                return get(hit.get(0));
            }
        }
        // 创建幂等：同名未删除场景已存在时直接返回既有记录，不再追加新行。
        //（2026-11-13 活体缺陷 D2：同名重复创建会追加不同 id 多行，致列表膨胀与下游引用歧义）
        List<String> existingIds = dao.findScenarioIdsByName(dto.getName());
        if (!existingIds.isEmpty()) {
            String existingId = existingIds.get(0);
            log.info("创建场景幂等命中 name={} 已存在 id={}", dto.getName(), existingId);
            registerIdempotentKey(idempotencyKey, existingId);
            return get(existingId);
        }
        String id = "sc_" + UUID.randomUUID().toString().substring(0, 12);
        String operator = currentOperator();
        String metricsJson = toMetricsJson(dto.getMetrics());

        try {
            dao.insertScenario(
                id, dto.getName(),
                dto.getDescription() == null ? "" : dto.getDescription(),
                dto.getBusinessGoal() == null ? dto.getDescription() : dto.getBusinessGoal(),
                dto.getDepartment(),
                normalizeEnum(dto.getPriority(), PRIORITIES, "MEDIUM", "优先级"),
                // 关键场景 1（§8.1）：新建场景一律 DRAFT；ACTIVE/COMPLETED 只能经状态机迁移达成。
                // 请求体携带的其他初始状态在此被服务端收敛为 DRAFT（不信任前端）。
                "DRAFT",
                dto.getBudget(),
                dto.getSafetyIndexTarget(),
                dto.getActualSafetyIndex(),
                metricsJson,
                operator, operator);
        } catch (org.springframework.dao.DataIntegrityViolationException dup) {
            // 并发同键/同名：唯一索引兜底后回读首建结果（幂等命中，不抛 500）
            List<String> raced = dao.findScenarioIdsByName(dto.getName());
            if (!raced.isEmpty()) {
                String winnerId = raced.get(0);
                log.info("创建并发撞唯一约束，回读既有 id={} name={}", winnerId, dto.getName());
                registerIdempotentKey(idempotencyKey, winnerId);
                return get(winnerId);
            }
            throw dup;
        }

        if (dto.getBindings() != null) {
            saveBindings(id, dto.getBindings(), operator);
        }
        registerIdempotentKey(idempotencyKey, id);
        log.info("创建业务场景 id={} name={} by={} idemKey={}", id, dto.getName(), operator, idempotencyKey);
        return get(id);
    }

    /** 幂等键登记（无键=不登记；同键并发撞唯一索引 → 忽略，回读语义已由首建胜出）。 */
    private void registerIdempotentKey(String idempotencyKey, String resultId) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return;
        }
        try {
            dao.insertIdempotencyKey(UUID.randomUUID().toString(), "scenario:create",
                idempotencyKey, resultId, currentTenantId(), currentOperator());
        } catch (org.springframework.dao.DataIntegrityViolationException ignored) {
            log.info("幂等键并发登记冲突（首建已胜出） key={} result={}", idempotencyKey, resultId);
        }
    }

    /** 租户上下文（缺省 default-tenant，与蓝图口径一致）。 */
    private String currentTenantId() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getDetails() instanceof Map<?, ?> details && details.get("tenantId") != null) {
                return String.valueOf(details.get("tenantId"));
            }
        } catch (Exception ignored) {
            // 缺省租户
        }
        return "default-tenant";
    }

    /**
     * 更新场景。若 {@code bindings} 非 null 则以全量替换语义重写绑定（空列表=清空）。
     *
     * @param id  场景 id
     * @param dto 更新入参（null 字段视为不改动）
     * @return 更新后的 VO
     */
    @Transactional
    public ScenarioVO update(String id, ScenarioSaveDTO dto) {
        if (dto == null) {
            throw new BusinessException(400, "SCEN-400: 更新体不可为空");
        }
        if (dto.getName() != null && (dto.getName().isBlank())) {
            throw new BusinessException(400, "SCEN-400: 场景名称不能为空白");
        }
        if (!exists(id)) {
            throw new NotFoundException("SCEN-404: 场景不存在: " + id);
        }
        String operator = currentOperator();

        StringBuilder sql = new StringBuilder("UPDATE ecos_business_scenario SET update_time = NOW(), update_by = ?");
        List<Object> args = new ArrayList<>();
        args.add(operator);
        if (dto.getName() != null) {
            sql.append(", name = ?");
            args.add(dto.getName());
        }
        if (dto.getDescription() != null) {
            sql.append(", description = ?");
            args.add(dto.getDescription());
        }
        if (dto.getBusinessGoal() != null) {
            sql.append(", business_goal = ?");
            args.add(dto.getBusinessGoal());
        }
        if (dto.getDepartment() != null) {
            sql.append(", department = ?");
            args.add(dto.getDepartment());
        }
        if (dto.getPriority() != null) {
            sql.append(", priority = ?");
            args.add(normalizeEnum(dto.getPriority(), PRIORITIES, null, "优先级"));
        }
        // F-09 整改（2026-12-04）：普通 PUT 不得改写治理状态。
        // 场景状态唯一写入面 = PATCH /{id}/status（ScenarioStatusTransitionService：状态机 + 前置门禁 + 审计），
        // 或创建时初值（create 允许 DRAFT/ACTIVE 由业务首建设定，存量兼容）。此处显式拒绝，
        // 避免「编辑资料」动作携带 ACTIVE/COMPLETED 绕过状态机（服务端守卫，不依赖 UI）。
        if (dto.getStatus() != null) {
            throw new BusinessException(409, 409,
                    "SCEN-409: 状态不可经普通更新修改，请走 PATCH /api/v1/workspace/scenarios/{id}/status");
        }
        if (dto.getBudget() != null) {
            // D3 双写：旧文本列供存量读方，budget_amount 是 MC01 权威金额列
            sql.append(", budget = ?, budget_amount = ?");
            args.add(dto.getBudget());
            args.add(WorkspaceDataDao.parseBudgetAmount(dto.getBudget()));
        }
        if (dto.getSafetyIndexTarget() != null) {
            sql.append(", safety_index_target = ?");
            args.add(dto.getSafetyIndexTarget());
        }
        if (dto.getActualSafetyIndex() != null) {
            sql.append(", actual_safety_index = ?");
            args.add(dto.getActualSafetyIndex());
        }
        if (dto.getMetrics() != null) {
            sql.append(", metrics = ?::jsonb");
            args.add(toMetricsJson(dto.getMetrics()));
        }
        sql.append(" WHERE id = ? AND is_deleted = 0");
        args.add(id);

        int updated = dao.updateScenarioDynamic(sql.toString(), args.toArray());
        if (updated == 0) {
            throw new NotFoundException("SCEN-404: 场景不存在或已删除: " + id);
        }
        if (dto.getBindings() != null) {
            dao.logicDeleteBindings(id);
            saveBindings(id, dto.getBindings(), operator);
        }
        log.info("更新业务场景 id={} by={}", id, operator);
        return get(id);
    }

    /**
     * 状态迁移专用写（F-09：唯一经状态机守卫后的状态落库通道）。
     * <p>仅 {@link ScenarioStatusTransitionService} 调用；普通 PUT 一律拒绝写 status。
     * 带从态 CAS 条件，避免并发双迁造成「后到覆盖先到」。</p>
     */
    @Transactional
    public boolean updateStatus(String id, String expectedFrom, String targetStatus) {
        String normalized = normalizeEnum(targetStatus, STATUSES, null, "状态");
        int n = dao.updateScenarioStatus(id, expectedFrom, normalized, currentOperator());
        if (n == 0) {
            throw new IllegalScenarioTransitionException(
                    "STATE_CONFLICT", "状态已被并发修改，请刷新后重试: scenario=" + id);
        }
        return true;
    }

    /** 逻辑删除场景 + 级联逻辑删除绑定。 */    @Transactional
    public void delete(String id) {
        if (!exists(id)) {
            throw new NotFoundException("SCEN-404: 场景不存在: " + id);
        }
        String operator = currentOperator();
        dao.logicDeleteScenario(operator, id);
        dao.logicDeleteBindings(id);
        log.info("逻辑删除业务场景 id={} by={}", id, operator);
    }

    /** 场景绑定关系（六类分组，缺省空列表；v2.0：target_id 非空优先，否则回退 target_ref）。 */
    public Map<String, List<String>> bindings(String id) {
        if (!exists(id)) {
            throw new NotFoundException("SCEN-404: 场景不存在: " + id);
        }
        Map<String, List<String>> grouped = ScenarioVO.emptyBindings();
        List<ScenarioBinding> rows = dao.listBindingsByScenario(id);
        for (ScenarioBinding b : rows) {
            String key = BINDING_ENDPOINTS.get(b.getBindingType());
            if (key != null) {
                // v2.0: target_id 非空时返 target_id，否则回退 target_ref（向下兼容）
                String effectiveId = (b.getTargetId() != null && !b.getTargetId().isBlank())
                        ? b.getTargetId() : b.getTargetRef();
                grouped.get(key).add(effectiveId);
            }
        }
        return grouped;
    }

    /**
     * 场景指标回写（PMO-52 供认知运行编排回写实际指标）。
     *
     * @param id     场景 id
     * @param actual 新的实际安全指标（0~1）
     * @param mergeMetrics 需合并进 metrics JSONB 的增量键值（null 表示不改动 metrics）
     * @return 是否更新成功
     */
    @Transactional
    public boolean updateMetrics(String id, BigDecimal actual, Map<String, Object> mergeMetrics) {
        if (!exists(id)) {
            throw new NotFoundException("SCEN-404: 场景不存在: " + id);
        }
        String operator = currentOperator();
        if (mergeMetrics == null || mergeMetrics.isEmpty()) {
            int n = dao.updateScenarioSafetyIndex(actual, operator, id);
            return n > 0;
        }
        // 合并 metrics：读旧 JSONB → 合并 → 写回
        String oldJson = dao.selectScenarioMetrics(id);
        Map<String, Object> merged = new LinkedHashMap<>();
        if (oldJson != null) {
            try {
                merged = objectMapper.readValue(oldJson, new TypeReference<Map<String, Object>>() {});
            } catch (Exception ex) {
                log.warn("场景 metrics JSONB 解析失败，覆盖重建: id={}, err={}", id, ex.getMessage());
            }
        }
        merged.putAll(mergeMetrics);
        int n = dao.updateScenarioSafetyIndexAndMetrics(actual, toJson(merged), operator, id);
        return n > 0;
    }

    /**
     * 回写场景当前已发布定义版本/摘要（场景工作台简化 v0.3，V361 列）。
     * <p>只存当前版本，历史版本走 Git；发布门面在 RELEASED 后调用。</p>
     */
    @Transactional
    public void updateDefinitionPointer(String id, String definitionVersion, String definitionDigest, String operator) {
        if (!exists(id)) {
            throw new NotFoundException("SCEN-404: 场景不存在: " + id);
        }
        int n = dao.updateScenarioDefinitionPointer(definitionVersion, definitionDigest,
                operator == null ? currentOperator() : operator, id);
        if (n == 0) {
            throw new NotFoundException("SCEN-404: 场景不存在或已删除: " + id);
        }
    }

    // ═══════════════ 私有辅助 ═══════════════

    /** 填充 VO 的绑定 + 指标聚合。 */
    private void fillAggregates(List<ScenarioVO> vos) {
        if (vos.isEmpty()) {
            return;
        }
        for (ScenarioVO vo : vos) {
            String json = null;
            try {
                json = dao.selectScenarioMetrics(vo.getId());
            } catch (Exception ex) {
                log.debug("读取场景 metrics 失败: id={}, err={}", vo.getId(), ex.getMessage());
            }
            vo.setMetrics(parseMetrics(json));
            vo.setBindings(bindings(vo.getId()));
        }
    }

    /** 保存绑定列表（binding 项必填校验）。 */
    private void saveBindings(String scenarioId, List<ScenarioSaveDTO.ScenarioBindingItem> items, String operator) {
        if (items == null) {
            return;
        }
        for (ScenarioSaveDTO.ScenarioBindingItem item : items) {
            if (item == null || item.getBindingType() == null || item.getBindingType().isBlank()) {
                throw new BusinessException(400, "SCEN-400: 绑定缺少 bindingType");
            }
            if (!BINDING_ENDPOINTS.containsKey(item.getBindingType().toUpperCase())) {
                throw new BusinessException(400, "SCEN-400: 非法绑定类型: " + item.getBindingType());
            }
            if (item.getTargetRef() == null || item.getTargetRef().isBlank()) {
                throw new BusinessException(400, "SCEN-400: 绑定缺少 targetRef");
            }
            String bid = "sb_" + UUID.randomUUID().toString().substring(0, 12);
            // v2.0: targetId 优先，targetRef 兜底；target_type 真资源类型
            String targetRef = item.getTargetId() != null && !item.getTargetId().isBlank()
                    ? item.getTargetId() : item.getTargetRef();
            dao.insertBinding(
                bid, scenarioId, item.getBindingType().toUpperCase(), targetRef,
                item.getTargetId(), item.getTargetType(),
                item.getRemark() == null ? "" : item.getRemark(), operator, operator);
        }
    }

    /** 场景是否存在（未删除）。 */
    private boolean exists(String id) {
        Integer n = dao.countScenarioById(id);
        return n != null && n > 0;
    }

    private String currentOperator() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof String) {
                return (String) auth.getPrincipal();
            }
        } catch (Exception e) {
            log.debug("无法从 SecurityContext 取操作人，回退 system: {}", e.getMessage());
        }
        return "system";
    }

    private void validate(ScenarioSaveDTO dto) {
        if (dto == null) {
            throw new BusinessException(400, "SCEN-400: 创建体不可为空");
        }
        if (dto.getName() == null || dto.getName().isBlank()) {
            throw new BusinessException(400, "SCEN-400: 场景名称 name 必填");
        }
        if (dto.getName().length() > 255) {
            throw new BusinessException(400, "SCEN-400: 场景名称长度超限(≤255)");
        }
        if (dto.getPriority() != null && !PRIORITIES.contains(dto.getPriority().toUpperCase())) {
            throw new BusinessException(400, "SCEN-400: 非法优先级: " + dto.getPriority());
        }
        // status 不在此校验：创建固定 DRAFT、更新拒写（F-09）；请求体携带的 status 被服务端忽略/拒绝。
    }

    /** 归一枚举（大小写）；defaultValue 仅创建语义下非 null 兜底，更新语义传 null 强制显式合法值。 */
    private String normalizeEnum(String value, Set<String> allowed, String defaultValue, String label) {
        String v = value == null ? defaultValue : value.toUpperCase();
        if (v == null) {
            throw new BusinessException(400, "SCEN-400: " + label + " 必填");
        }
        if (!allowed.contains(v)) {
            throw new BusinessException(400, "SCEN-400: 非法" + label + ": " + value);
        }
        return v;
    }

    private String toMetricsJson(Map<String, Object> metrics) {
        return metrics == null ? "{}" : toJson(metrics);
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new BusinessException(500, 500, "SCEN-500: metrics JSON 序列化失败: " + e.getMessage());
        }
    }

    private Map<String, Object> parseMetrics(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.warn("场景 metrics 解析失败，返回空: {}", e.getMessage());
            return new LinkedHashMap<>();
        }
    }
}
