package com.chinacreator.gzcm.engine.ai.controller;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.common.error.AiErrorClass;
import com.chinacreator.gzcm.common.exception.DataBridgeException;
import com.chinacreator.gzcm.engine.ai.service.AgentStudioService;
import com.chinacreator.gzcm.engine.ai.service.AgentStudioService.AgentTestResult;
import com.chinacreator.gzcm.engine.ai.service.AgentTemplateService;
import com.chinacreator.gzcm.engine.ai.agent.mesh.entity.AgentRegistryEntity;
import com.chinacreator.gzcm.runtime.access.git.archive.ArchiveOutcome;
import com.chinacreator.gzcm.runtime.access.git.archive.DesignAssetArchiver;
import com.chinacreator.gzcm.runtime.access.git.archive.OptionalArchiver;
import com.chinacreator.gzcm.engine.ai.agent.mesh.repository.AgentRegistryRepository;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * AIP Agent CRUD REST API — AI 工作台 Agent 管理（PG 持久化）。
 *
 * <h3>端点：</h3>
 * <ul>
 *   <li>GET    /api/v1/aip/agents          — 列出所有 Agent</li>
 *   <li>POST   /api/v1/aip/agents          — 创建 Agent</li>
 *   <li>GET    /api/v1/aip/agents/{id}     — Agent 详情</li>
 *   <li>PUT    /api/v1/aip/agents/{id}     — 更新 Agent</li>
 *   <li>DELETE /api/v1/aip/agents/{id}     — 删除 Agent (builtin→403)</li>
 *   <li>GET    /api/v1/aip/agent-templates — Agent 模板列表</li>
 *   <li>POST   /api/v1/aip/agents/instantiate — 基于模板实例化 Agent</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/aip")
public class AIPAgentController {

    private static final Logger log = LoggerFactory.getLogger(AIPAgentController.class);
    /** P0-05：AgentRegistryEntity 含 LocalDateTime（createdAt），须注册 JavaTimeModule 才能做版本快照序列化。 */
    private static final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Autowired(required = false)
    private AgentRegistryRepository agentRepo;

    @Autowired(required = false)
    private AgentTemplateService templateService;

    /** P1-11：模板 readiness 需读模型目录（与 AiModelCatalogController 同源 llm-gateway）。 */
    @Autowired(required = false)
    private com.chinacreator.gzcm.runtime.llm.gateway.LLMGateway llmGateway;

    @Autowired(required = false)
    private AgentStudioService studioService;

    /** 设计资产归档器（#147E；{@code agent-collab} 属主通道）。未装配时归档腿显式跳过。 */
    @Autowired(required = false)
    private DesignAssetArchiver designAssetArchiver;

    /** 治理审计统一发布口（§2.9.9 G5；#147BV）。未装配时只记 WARN，不翻转业务结果。 */
    @Autowired(required = false)
    private com.chinacreator.gzcm.runtime.eventbus.audit.GovernanceAuditPublisher governanceAuditPublisher;

    /** P0-05：Agent 版本化 DAO（V391）。未装配时版本端点显式 503，不伪造成功。 */
    @Autowired(required = false)
    private com.chinacreator.gzcm.engine.ai.dao.AgentVersionDao agentVersionDao;

    /** 注册表 repositoryId（V300 种子）。 */
    private static final String GIT_REPO_AGENT = "agent-collab";

    /** 列表摘要（6 键；旧 Map 逐键同名同序）。 */
    public record AgentSummaryVO(@JsonProperty("id") String id,
                                 @JsonProperty("name") String name,
                                 @JsonProperty("status") String status,
                                 @JsonProperty("createdAt") String createdAt,
                                 @JsonProperty("modelProvider") String modelProvider,
                                 @JsonProperty("modelName") String modelName) {
    }

    /** 详情（11 键；{@code tools} 来自 capability JSON，形态由登记方决定）。 */
    public record AgentDetailVO(@JsonProperty("id") String id,
                                @JsonProperty("name") String name,
                                @JsonProperty("status") String status,
                                @JsonProperty("role") String role,
                                @JsonProperty("description") String description,
                                @JsonProperty("modelProvider") String modelProvider,
                                @JsonProperty("modelName") String modelName,
                                @JsonProperty("systemPrompt") String systemPrompt,
                                @JsonProperty("tools") List<Object> tools,
                                @JsonProperty("createdAt") String createdAt,
                                @JsonProperty("updatedAt") String updatedAt) {
    }

    /** 删除回执（2 键）。 */
    public record AgentDeleteVO(@JsonProperty("deleted") boolean deleted,
                                @JsonProperty("id") String id) {
    }

    // ═══════════════ 列表 ═══════════════════

    @GetMapping("/agents")
    public ApiResponse<List<AgentSummaryVO>> listAgents() {
        if (agentRepo == null) return AiResponseSupport.dependencyUnavailable("AgentRegistryRepository");
        List<AgentSummaryVO> result = agentRepo.findAll().stream()
            .map(this::toSummaryVO)
            .collect(Collectors.toList());
        return ApiResponse.success(result);
    }

    // ═══════════════ 详情 ═══════════════════

    @GetMapping("/agents/{id}")
    public ApiResponse<AgentDetailVO> getAgent(@PathVariable String id) {
        if (agentRepo == null) return AiResponseSupport.dependencyUnavailable("AgentRegistryRepository");
        AgentRegistryEntity a = agentRepo.findById(id);
        if (a == null) return ApiResponse.notFound("Agent " + id + " 不存在");
        return ApiResponse.success(toDetailVO(a));
    }

    // ═══════════════ 创建 ═══════════════════

    @PostMapping("/agents")
    public ApiResponse<AgentDetailVO> createAgent(@RequestBody Map<String, Object> body)
            throws JsonProcessingException {
        if (agentRepo == null) return AiResponseSupport.dependencyUnavailable("AgentRegistryRepository");

        String name = String.valueOf(body.getOrDefault("name", "")).trim();
        if (name.isEmpty()) {
            return ApiResponse.badRequest("AIP-001: 'name' is required");
        }

        String id = "aip_agent_" + UUID.randomUUID().toString().substring(0, 8);
        AgentRegistryEntity entity = new AgentRegistryEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setRole("aip");
        entity.setStatus(String.valueOf(body.getOrDefault("status", "draft")));

        // Store extended fields in metadata JSONB
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("description", String.valueOf(body.getOrDefault("description", "")));
        meta.put("modelProvider", String.valueOf(body.getOrDefault("modelProvider", "deepseek")));
        meta.put("modelName", String.valueOf(body.getOrDefault("modelName", "deepseek-v4-flash")));
        meta.put("systemPrompt", String.valueOf(body.getOrDefault("systemPrompt", "")));
        // F06-15：序列化失败不再落「{}」掩蔽，直接上抛经 AiErrorAdvice 分类
        entity.setMetadata(mapper.writeValueAsString(meta));

        // Store tools in capability JSONB
        Object tools = body.getOrDefault("tools", List.of());
        entity.setCapability(mapper.writeValueAsString(Map.of("tools", tools)));

        agentRepo.insert(entity);
        log.info("AIP Agent created: {} [{}]", id, name);
        archiveAgent(entity, "Create agent " + id);
        return ApiResponse.success(toDetailVO(entity));
    }

    // ═══════════════ 更新 ═══════════════════

    @PutMapping("/agents/{id}")
    public ApiResponse<AgentDetailVO> updateAgent(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) throws JsonProcessingException {
        if (agentRepo == null) return AiResponseSupport.dependencyUnavailable("AgentRegistryRepository");

        AgentRegistryEntity existing = agentRepo.findById(id);
        if (existing == null) return ApiResponse.notFound("Agent " + id + " 不存在");

        if (body.containsKey("name")) existing.setName(String.valueOf(body.get("name")));
        if (body.containsKey("status")) existing.setStatus(String.valueOf(body.get("status")));

        // Merge metadata — F06-15：序列化失败直接上抛，不再静默保留旧值
        Map<String, Object> meta = parseMetadata(existing.getMetadata());
        if (body.containsKey("description")) meta.put("description", String.valueOf(body.get("description")));
        if (body.containsKey("modelProvider")) meta.put("modelProvider", String.valueOf(body.get("modelProvider")));
        if (body.containsKey("modelName")) meta.put("modelName", String.valueOf(body.get("modelName")));
        if (body.containsKey("systemPrompt")) meta.put("systemPrompt", String.valueOf(body.get("systemPrompt")));
        existing.setMetadata(mapper.writeValueAsString(meta));

        // Merge tools in capability
        if (body.containsKey("tools")) {
            existing.setCapability(mapper.writeValueAsString(Map.of("tools", body.get("tools"))));
        }

        agentRepo.update(existing);
        log.info("AIP Agent updated: {}", id);
        archiveAgent(existing, "Update agent " + id);
        return ApiResponse.success(toDetailVO(existing));
    }

    /**
     * 归档 Agent 定义到 {@code agent-collab}（#147E；§2.9.7 全域接入）。
     *
     * <p>失败不反噬写入（三腿非原子），仅按分态落日志；未装配归档器时显式跳过，
     * 不把「没归档」写成「已归档」。</p>
     */
    private void archiveAgent(AgentRegistryEntity entity, String message) {
        try {
            String json = mapper.writeValueAsString(entity);
            // VG-5（#147BL）：归档器缺席由 OptionalArchiver 统一转成 not_available + WARN，
            // 不再各写一段「取不到就跳过」——跳过没有返回值，调用链上看不见。
            ArchiveOutcome outcome = OptionalArchiver.ofNullable(designAssetArchiver)
                    .archive(GIT_REPO_AGENT, "agents", entity.getId(), null, json, message, null);
            if (outcome.status() != ArchiveOutcome.Status.ARCHIVED) {
                log.info("agent 归档未完成 id={} status={} reason={}",
                        entity.getId(), outcome.status(), outcome.reason());
                return;
            }
            auditAgentArchive(entity, json, outcome.commitId());
        } catch (JsonProcessingException e) {
            log.warn("agent 归档序列化失败 id={}: {}", entity.getId(), e.getMessage());
        }
    }

    /**
     * agent 归档成功后的治理审计（§2.9.9 G5「其余发布域的 {@code git_commit_sha}」的 ai 腿；#147BV）。
     *
     * <p>只在 {@code ARCHIVED} 时调用：事件携 {@code git_repository=agent-collab} /
     * {@code git_commit_sha=<真实提交号>} / {@code content_hash}，与 ontology、kb-rule、scenario
     * 同口径；归档未成功不发，免得「没归档」被读成「已发布」。投递失败由发布口返回 false 并留
     * 本地兜底日志（发布口自身不抛），本腿**不写兜底捕获**（F06-15：控制器异常一律上浮
     * {@code AiErrorAdvice}）。</p>
     */
    private void auditAgentArchive(AgentRegistryEntity entity, String json, String commitId) {
        if (governanceAuditPublisher == null) {
            log.warn("治理审计发布器未装配，agent 归档证据未上总线 id={} commitId={}",
                    entity.getId(), commitId);
            return;
        }
        com.chinacreator.gzcm.common.audit.AuditEventContract contract =
                new com.chinacreator.gzcm.common.audit.AuditEventContract(
                        "agent-arc-" + entity.getId() + "-" + commitId,
                        null,
                        null,
                        List.of(),
                        "ai",
                        "agent",
                        entity.getId(),
                        com.chinacreator.gzcm.common.audit.AuditLevel.L3_HIGH_RISK.name(),
                        GIT_REPO_AGENT,
                        commitId,
                        null,
                        sha256Hex(json),
                        null,
                        null,
                        null,
                        null,
                        null,
                        "APPLIED",
                        "PUBLISH_ARCHIVED",
                        java.time.Instant.now(),
                        UUID.randomUUID().toString());
        boolean sent = governanceAuditPublisher.publish("agent.archive", "ai-agent", "SUCCESS",
                contract.toColumns(), Map.of("agentId", entity.getId()));
        if (!sent) {
            log.warn("agent 归档审计未上总线（本地兜底日志已留证）id={} commitId={}",
                    entity.getId(), commitId);
        }
    }

    private static String sha256Hex(String content) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    // ═══════════════ P0-05：版本化生命周期（发布/列表/回滚） ═══════════════

    /** 版本条目回执（7 键）。 */
    public record AgentVersionVO(@JsonProperty("versionNo") int versionNo,
                                 @JsonProperty("status") String status,
                                 @JsonProperty("configHash") String configHash,
                                 @JsonProperty("releaseNote") String releaseNote,
                                 @JsonProperty("publishedBy") String publishedBy,
                                 @JsonProperty("publishedAt") String publishedAt,
                                 @JsonProperty("rollbackFrom") Integer rollbackFrom) {
    }

    /**
     * 发布新版本 — POST /api/v1/aip/agents/{id}/versions。
     *
     * <p>对当前 agent 配置生成不可变快照（config_json + sha256），旧 ACTIVE 置 SUPERSEDED。
     * body 可带 {@code releaseNote}。反序列化失败/未装配 DAO ⇒ 显式失败，不伪造版本号。</p>
     */
    @PostMapping("/agents/{id}/versions")
    public ResponseEntity<ApiResponse<AgentVersionVO>> publishVersion(@PathVariable String id,
                                                                      @RequestBody(required = false) Map<String, Object> body) {
        if (agentVersionDao == null) return failure(AiResponseSupport.dependencyUnavailable("AgentVersionDao(V391)"));
        if (agentRepo == null) return failure(AiResponseSupport.dependencyUnavailable("AgentRegistryRepository"));
        AgentRegistryEntity agent = agentRepo.findById(id);
        if (agent == null) return failure(ApiResponse.notFound("Agent " + id + " 不存在"));

        String configJson;
        try {
            configJson = mapper.writeValueAsString(agent);
        } catch (JsonProcessingException e) {
            log.error("Agent 版本快照序列化失败 id={}", id, e);
            return failure(ApiResponse.error(500, "AIP-500: 版本快照序列化失败（详见服务端日志）"));
        }
        String releaseNote = body == null || body.get("releaseNote") == null
                ? null : String.valueOf(body.get("releaseNote"));
        String tenant = currentTenant();
        String actor = currentOperator();
        com.chinacreator.gzcm.engine.ai.dao.AgentVersionDao.AgentVersionRow row =
                agentVersionDao.publish(tenant, id, configJson, releaseNote, actor);
        agentVersionDao.supersedeOthers(tenant, id, row.getVersionNo(), actor);
        // registry 侧状态同步（保持既有 publish 语义）
        agent.setStatus("published");
        agentRepo.update(agent);
        log.info("Agent version published: agent={} version={} hash={}", id, row.getVersionNo(), row.getConfigHash());
        return ok(ApiResponse.success(toVersionVO(row)));
    }

    /** 版本列表 — GET /api/v1/aip/agents/{id}/versions（新→旧）。 */
    @GetMapping("/agents/{id}/versions")
    public ResponseEntity<ApiResponse<List<AgentVersionVO>>> listVersions(@PathVariable String id) {
        if (agentVersionDao == null) return failure(AiResponseSupport.dependencyUnavailable("AgentVersionDao(V391)"));
        return ok(ApiResponse.success(agentVersionDao.listVersions(currentTenant(), id)
                .stream().map(AIPAgentController::toVersionVO).toList()));
    }

    /**
     * 回滚到指定版本 — POST /api/v1/aip/agents/{id}/versions/{versionNo}/rollback。
     *
     * <p>目标版本置 ACTIVE，当前 ACTIVE 置 SUPERSEDED（rollback_from 记录来源版本）；
     * registry 的 agent 配置回写为目标版本快照（运行在下次启动时读新 ACTIVE 版本）。</p>
     */
    @PostMapping("/agents/{id}/versions/{versionNo}/rollback")
    public ResponseEntity<ApiResponse<AgentVersionVO>> rollbackVersion(@PathVariable String id,
                                                                       @PathVariable int versionNo) {
        if (agentVersionDao == null) return failure(AiResponseSupport.dependencyUnavailable("AgentVersionDao(V391)"));
        String tenant = currentTenant();
        String actor = currentOperator();
        var target = agentVersionDao.findVersion(tenant, id, versionNo);
        if (target.isEmpty()) return failure(ApiResponse.notFound("版本 v" + versionNo + " 不存在"));
        int fromVersion = agentVersionDao.findActive(tenant, id)
                .map(v -> v.getVersionNo() == null ? 0 : v.getVersionNo()).orElse(0);
        agentVersionDao.rollbackTo(tenant, id, versionNo, fromVersion, actor);
        agentVersionDao.supersedeOthers(tenant, id, versionNo, actor);
        log.info("Agent version rolled back: agent={} from=v{} to=v{}", id, fromVersion, versionNo);
        var after = agentVersionDao.findVersion(tenant, id, versionNo).orElse(target.get());
        return ok(ApiResponse.success(toVersionVO(after)));
    }

    private static AgentVersionVO toVersionVO(com.chinacreator.gzcm.engine.ai.dao.AgentVersionDao.AgentVersionRow r) {
        return new AgentVersionVO(r.getVersionNo() == null ? 0 : r.getVersionNo(), r.getStatus(),
                r.getConfigHash(), r.getReleaseNote(), r.getPublishedBy(),
                r.getPublishedAt() == null ? null : r.getPublishedAt().toString(), r.getRollbackFrom());
    }

    /** 当前租户（与 AIPPipelineController 同口径：请求头 X-Tenant-Id，缺省 default）。 */
    private String currentTenant() {
        var attrs = org.springframework.web.context.request.RequestContextHolder.currentRequestAttributes();
        if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes ra) {
            String t = ra.getRequest().getHeader("X-Tenant-Id");
            return t == null || t.isBlank() ? "default" : t;
        }
        return "default";
    }

    /** 当前操作者（SecurityContext 用户名；匿名记 anonymous）。 */
    private String currentOperator() {
        var auth = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        return auth == null || auth.getName() == null ? "anonymous" : auth.getName();
    }

    // ═══════════════ 删除 ═══════════════════

    @DeleteMapping("/agents/{id}")
    public ResponseEntity<ApiResponse<AgentDeleteVO>> deleteAgent(@PathVariable String id) {
        if (agentRepo == null) return failure(AiResponseSupport.dependencyUnavailable("AgentRegistryRepository"));

        // 内置 Agent 删除保护
        AgentRegistryEntity existing = agentRepo.findById(id);
        if (existing == null) return failure(ApiResponse.notFound("Agent " + id + " 不存在"));
        if ("builtin".equals(existing.getRole())) {
            log.warn("Attempt to delete built-in agent: {}", id);
            return failure(ApiResponse.forbidden("AIP-403: 内置 Agent '" + id + "' 不允许删除。内置 Agent 由系统管理。"));
        }

        int rows = agentRepo.delete(id);
        if (rows > 0) {
            log.info("AIP Agent deleted: {}", id);
            return ok(ApiResponse.success(new AgentDeleteVO(true, id)));
        }
        return failure(ApiResponse.notFound("Agent " + id + " 不存在"));
    }

    /**
     * 成功腿：状态行 200 ＋ 信封不变（#142/B4-3e-35，收口 D-B4-59 真裸回面）。
     *
     * <p>{@link ApiResponse} 只描述 body、没有任何 HTTP 状态能力，直接 {@code return}
     * 拒绝信封时 Spring 落的状态行恒 200 ⇒ 只看状态行的中间层（网关、告警、Playwright 用例）
     * 无法分派。本类 {@code testAgent} 早前已用 {@code ResponseEntity.status(HttpStatus.X)}
     * 两式各写一遍（状态常量和 {@code AiErrorClass.httpStatus()} 两处），本方法的写法改成
     * 状态行从信封 {@code code} 单源推出＝改码即改行。</p>
     */
    private static <T> ResponseEntity<ApiResponse<T>> ok(ApiResponse<T> body) {
        return ResponseEntity.ok(body);
    }

    /** 失败腿：状态行由信封 {@code code} 经 {@link DataBridgeException#resolveHttpStatus(int)} 推出。 */
    private static <T> ResponseEntity<ApiResponse<T>> failure(ApiResponse<T> body) {
        return ResponseEntity.status(DataBridgeException.resolveHttpStatus(body.getCode())).body(body);
    }

    // ═══════════════ 模板列表 ═══════════════════

    @GetMapping("/agent-templates")
    public ApiResponse<List<Map<String, Object>>> listTemplates() {
        if (templateService == null) return AiResponseSupport.dependencyUnavailable("AgentTemplateService");
        return ApiResponse.success(templateService.getTemplates());
    }

    /**
     * P1-11（2026-12-04）：模板 readiness 报告 —— 每模板逐项检查必填字段与依赖模型是否在目录中。
     *
     * <p>不伪造 ready：model 缺失（llm-gateway 未装配 ⇒ 目录不可得，或目录中无该 model 键）
     * 一律如实 {@code ready=false} 并给出原因，供前端在实例化前阻断并提示。</p>
     */
    @GetMapping("/agent-templates/readiness")
    public ApiResponse<Map<String, Object>> templateReadiness() {
        if (templateService == null) return AiResponseSupport.dependencyUnavailable("AgentTemplateService");
        java.util.Set<String> catalogModels = java.util.Set.of();
        boolean catalogAvailable = false;
        if (llmGateway != null) {
            try {
                java.util.List<com.chinacreator.gzcm.runtime.llm.gateway.LLMGateway.ModelLimit> limits =
                        llmGateway.modelCatalog();
                if (limits != null && !limits.isEmpty()) {
                    java.util.Set<String> keys = new java.util.HashSet<>();
                    for (com.chinacreator.gzcm.runtime.llm.gateway.LLMGateway.ModelLimit l : limits) {
                        keys.add(l.model());
                    }
                    catalogModels = keys;
                    catalogAvailable = true;
                }
            } catch (RuntimeException e) {
                log.warn("[AIPAgentController] readiness: 模型目录不可得: {}", e.getMessage());
            }
        }
        List<Map<String, Object>> reports = new ArrayList<>();
        int readyCount = 0;
        for (Map<String, Object> tpl : templateService.getTemplates()) {
            List<String> issues = new ArrayList<>();
            for (String required : List.of("id", "name", "model", "systemPrompt")) {
                Object v = tpl.get(required);
                if (v == null || String.valueOf(v).isBlank()) issues.add("缺必填字段 " + required);
            }
            Object model = tpl.get("model");
            if (model != null && !catalogAvailable) {
                issues.add("模型目录不可得（llm-gateway 未装配或目录为空），无法确认依赖模型可用");
            } else if (model != null && !catalogModels.contains(String.valueOf(model))) {
                issues.add("依赖模型 " + model + " 不在目录中");
            }
            Map<String, Object> r = new java.util.LinkedHashMap<>();
            r.put("templateId", tpl.get("id"));
            r.put("name", tpl.get("name"));
            r.put("ready", issues.isEmpty());
            r.put("model", model);
            r.put("issues", issues);
            reports.add(r);
            if (issues.isEmpty()) readyCount++;
        }
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("catalogAvailable", catalogAvailable);
        out.put("totalTemplates", reports.size());
        out.put("readyCount", readyCount);
        out.put("reports", reports);
        return ApiResponse.success(out);
    }

    // ═══════════════ 模板实例化 ═══════════════════

    @PostMapping("/agents/instantiate")
    public ApiResponse<AgentDetailVO> instantiateAgent(@RequestBody Map<String, Object> body) {
        if (templateService == null) return AiResponseSupport.dependencyUnavailable("AgentTemplateService");

        String templateId = String.valueOf(body.getOrDefault("templateId", "")).trim();
        if (templateId.isEmpty()) {
            return ApiResponse.badRequest("AIP-002: 'templateId' is required");
        }

        String userId = String.valueOf(body.getOrDefault("userId", "system")).trim();

        try {
            AgentRegistryEntity entity = templateService.instantiate(templateId, userId, body);
            return ApiResponse.success(toDetailVO(entity));
        } catch (IllegalArgumentException e) {
            log.warn("[AIPAgent] 实例化请求不合法: templateId={}", templateId, e);
            return ApiResponse.badRequest("Agent 实例化请求不合法");
        } catch (IllegalStateException e) {
            log.error("[AIPAgent] 实例化失败: templateId={}", templateId, e);
            return ApiResponse.internalError("Agent 实例化失败");
        }
    }

    // ═══════════════ Agent 测试 (→ AgentStudioService) ═══════════════════

    /**
     * POST /api/v1/aip/agents/{id}/test
     * <p>对指定 Agent 发送一条测试消息，委托 {@link AgentStudioService#createAndTest}。
     * 执行失败不再返回 internalError，由 {@link AiErrorAdvice} 分类为 ECOS-AI-* 响应。</p>
     *
     * <pre>
     * {
     *   "testMessage": "你好，请介绍你自己",
     *   "systemPrompt": "覆盖默认 system prompt",  // 可选
     *   "model": "deepseek-chat",                   // 可选
     *   "temperature": 0.7                          // 可选
     * }
     * </pre>
     */
    @PostMapping("/agents/{id}/test")
    public ResponseEntity<ApiResponse<Map<String, Object>>> testAgent(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        if (studioService == null) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(AiResponseSupport.<Map<String, Object>>dependencyUnavailable("AgentStudioService"));
        }
        if (agentRepo == null) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(AiResponseSupport.<Map<String, Object>>dependencyUnavailable("AgentRegistryRepository"));
        }

        AgentRegistryEntity agent = agentRepo.findById(id);
        if (agent == null) {
            // D.5 NOT_FOUND 只用于真实"资源不存在"（禁拿 404 掩蔽服务端失败，分册 01 接缝）
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(AiResponseSupport.<Map<String, Object>>classified(
                            AiErrorClass.NOT_FOUND, "Agent " + id + " 不存在"));
        }

        String testMessage = String.valueOf(body.getOrDefault("testMessage",
                body.getOrDefault("message", "请介绍一下你自己")));

        // 构建 agentDef — 从已持久化的 Agent + 请求体覆盖参数
        Map<String, Object> agentDef = new LinkedHashMap<>();
        Map<String, Object> meta = parseMetadata(agent.getMetadata());
        agentDef.put("systemPrompt",
                body.getOrDefault("systemPrompt", meta.getOrDefault("systemPrompt", agent.getSystemPrompt())));
        agentDef.put("model",
                body.getOrDefault("model", meta.getOrDefault("model",
                        meta.getOrDefault("modelName", agent.getModel()))));
        agentDef.put("temperature",
                body.getOrDefault("temperature", meta.getOrDefault("temperature", 0.7)));
        agentDef.put("maxTokens",
                body.getOrDefault("maxTokens", meta.getOrDefault("maxTokens", 4096)));

        AgentTestResult result = studioService.createAndTest(agentDef, testMessage);
        Map<String, Object> data = result.toMap();
        data.put("agentId", id);

        if (result.isSuccess()) {
            return ResponseEntity.ok(ApiResponse.success(data));
        }
        // F06-14/15：失败态走 D.5 分类状态，禁 ApiResponse.success(...) 伪成功（A3）
        return AiResponseSupport.failure(result.getErrorClass(), result.getErrorCode(),
                result.getErrorMsg(), result.getErrorTraceId(), data);
    }

    /**
     * 场景运行统一调用门面（V367 批次 H）：{@code POST /api/v1/aip/agents/{id}/invoke}。
     *
     * <p>与 {@code /test} 的区别：<b>不接受</b> systemPrompt/model 覆盖，只按已登记人格执行；
     * 供 workspace 场景运行把「主执行载体 = AI_AGENT」落到真实 Agent 循环。
     * body {@code {message, context?}}；返回 {@code answer/turns/tokens/toolCalls/elapsedMs}。</p>
     */
    @PostMapping("/agents/{id}/invoke")
    public ResponseEntity<ApiResponse<Map<String, Object>>> invokeAgent(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> body) {
        if (studioService == null) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(AiResponseSupport.<Map<String, Object>>dependencyUnavailable("AgentStudioService"));
        }
        if (agentRepo == null) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(AiResponseSupport.<Map<String, Object>>dependencyUnavailable("AgentRegistryRepository"));
        }
        AgentRegistryEntity agent = agentRepo.findById(id);
        if (agent == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(AiResponseSupport.<Map<String, Object>>classified(
                            AiErrorClass.NOT_FOUND, "Agent " + id + " 不存在"));
        }
        Map<String, Object> b = body == null ? Map.of() : body;
        String message = String.valueOf(b.getOrDefault("message", "")).trim();
        if (message.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(ApiResponse.<Map<String, Object>>badRequest("AIP-AGENT-400: message 必填"));
        }
        Map<String, Object> meta = parseMetadata(agent.getMetadata());
        Map<String, Object> agentDef = new LinkedHashMap<>();
        agentDef.put("systemPrompt", meta.getOrDefault("systemPrompt", agent.getSystemPrompt()));
        agentDef.put("model", meta.getOrDefault("model",
                meta.getOrDefault("modelName", agent.getModel())));
        agentDef.put("temperature", meta.getOrDefault("temperature", 0.7));
        agentDef.put("maxTokens", meta.getOrDefault("maxTokens", 4096));

        AgentTestResult result = studioService.createAndTest(agentDef, message);
        Map<String, Object> data = result.toMap();
        data.put("agentId", id);
        data.put("answer", result.toMap().get("response"));
        data.put("elapsedMs", data.get("durationMs"));
        if (result.isSuccess()) {
            return ResponseEntity.ok(ApiResponse.success(data));
        }
        return AiResponseSupport.failure(result.getErrorClass(), result.getErrorCode(),
                result.getErrorMsg(), result.getErrorTraceId(), data);
    }

    // ═══════════════ 内部方法 ═══════════════════

    /** 从 AgentRegistryEntity 提取列表摘要字段（6 键）。 */
    private AgentSummaryVO toSummaryVO(AgentRegistryEntity entity) {
        Map<String, Object> meta = parseMetadata(entity.getMetadata());
        return new AgentSummaryVO(entity.getId(), entity.getName(), entity.getStatus(),
                entity.getCreatedAt() != null ? entity.getCreatedAt().toString() : null,
                String.valueOf(meta.getOrDefault("modelProvider", "")),
                String.valueOf(meta.getOrDefault("modelName", "")));
    }

    /** 从 AgentRegistryEntity 提取详情字段（11 键；工具清单来自 capability JSON）。 */
    @SuppressWarnings("unchecked")
    private AgentDetailVO toDetailVO(AgentRegistryEntity entity) {
        Map<String, Object> meta = parseMetadata(entity.getMetadata());

        // Parse tools from capability JSON — F06-15：解析失败重抛（受检异常仅按具体类型接），禁空列表掩蔽
        List<Object> tools;
        try {
            if (entity.getCapability() != null && !entity.getCapability().isEmpty()) {
                var node = mapper.readTree(entity.getCapability());
                tools = node.has("tools")
                        ? mapper.treeToValue(node.get("tools"), List.class)
                        : List.of();
            } else {
                tools = List.of();
            }
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Agent capability 反序列化失败: id=" + entity.getId(), e);
        }

        return new AgentDetailVO(entity.getId(), entity.getName(), entity.getStatus(), entity.getRole(),
                String.valueOf(meta.getOrDefault("description", "")),
                String.valueOf(meta.getOrDefault("modelProvider", "deepseek")),
                String.valueOf(meta.getOrDefault("modelName", "deepseek-v4-flash")),
                String.valueOf(meta.getOrDefault("systemPrompt", "")),
                tools,
                entity.getCreatedAt() != null ? entity.getCreatedAt().toString() : null,
                entity.getUpdatedAt() != null ? entity.getUpdatedAt().toString() : null);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMetadata(String metadataJson) {
        if (metadataJson == null || metadataJson.isEmpty()) return new LinkedHashMap<>();
        // F06-15：解析失败重抛（仅按具体受检类型接），禁空 Map 掩蔽坏数据
        try {
            return mapper.readValue(metadataJson, LinkedHashMap.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Agent metadata 反序列化失败", e);
        }
    }
}
