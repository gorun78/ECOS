package com.chinacreator.gzcm.workspace.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.common.security.caller.CallerCredentialSource;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import com.chinacreator.gzcm.workspace.scenario.AvailableItemVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 场景资源选项池 REST API — 6 类真 ID 跨服务联查（PMO-60 v2.0 P1）。
 *
 * <p>全部只读联查，跨服务 GET。各 service 不可达时返 503（铁律 §2.4-6 默认 DENY）。
 * 卷07 F07-17 底座收口：跨服务 base-url 不再硬编码，经 {@code WorkspaceRestClientConfig}
 * 注入带 rootUri 的共享 RestTemplate（runtime-access {@code ServiceEndpointResolver}
 * 两态寻址，ADR-15），业务侧只传相对路径。</p>
 * <pre>
 * GET /api/v1/workspace/scenarios/available/datasets   — datanet 数据源
 * GET /api/v1/workspace/scenarios/available/objects    — buszhi 本体实体
 * GET /api/v1/workspace/scenarios/available/knowledge  — dccheng 知识资产
 * GET /api/v1/workspace/scenarios/available/agents     — aiming Agent 配置
 * GET /api/v1/workspace/scenarios/available/security   — sysman 安全策略
 * GET /api/v1/workspace/scenarios/available/interfaces — sysman 接口引用
 * </pre></p>
 */
@RestController
@RequestMapping("/api/v1/workspace/scenarios")
public class ScenarioOptionsController {

    private static final Logger log = LoggerFactory.getLogger(ScenarioOptionsController.class);

    private final RestTemplate datanetRest;
    private final RestTemplate buszhiRest;
    private final RestTemplate dcchengRest;
    private final RestTemplate aimingRest;
    private final RestTemplate sysmanRest;
    /** 本库只读（心智模型目录等向导/运行共用事实源）。 */
    private final WorkspaceDataDao workspaceDataDao;

    public ScenarioOptionsController(
            @Qualifier("workspaceDatanetRest") RestTemplate datanetRest,
            @Qualifier("workspaceBuszhiRest") RestTemplate buszhiRest,
            @Qualifier("workspaceDcchengRest") RestTemplate dcchengRest,
            @Qualifier("workspaceAimingRest") RestTemplate aimingRest,
            @Qualifier("workspaceSysmanRest") RestTemplate sysmanRest,
            WorkspaceDataDao workspaceDataDao) {
        this.datanetRest = datanetRest;
        this.buszhiRest = buszhiRest;
        this.dcchengRest = dcchengRest;
        this.aimingRest = aimingRest;
        this.sysmanRest = sysmanRest;
        this.workspaceDataDao = workspaceDataDao;
    }

    // ═══════════════ 6 类选项池端点 ═══════════════

    /** 可用数据集（datanet 数据源）。 */
    @GetMapping("/available/datasets")
    public ApiResponse<?> availableDatasets() {
        // 投影字段须取 datanet 响应真键（datasourceId/datasourceName）；用 id/name 会投影出空身份项
        return callRemote(datanetRest, "/datanet/datasource", "datanet", "datasourceId", "datasourceName");
    }

    /** 可用本体实体（buszhi ontology entities，按 domain 过滤）。 */
    @GetMapping("/available/objects")
    public ApiResponse<?> availableObjects(@RequestParam(required = false) String domain) {
        return callRemoteObjects(domain);
    }

    /**
     * 规则库（2026-11-21 场景工作台简化）：规则中心属主 buszhi
     * {@code GET /api/v1/ecos/rules}；本面只投影 id/name 与白名单字段，不复制规则体。
     */
    @GetMapping("/available/rules")
    public ApiResponse<?> availableRules() {
        return callRemote(buszhiRest, "/ecos/rules", "buszhi", "id", "name");
    }

    /** 可用知识资产（dccheng knowledge assets）。 */
    @GetMapping("/available/knowledge")
    public ApiResponse<?> availableKnowledge(@RequestParam(required = false) String domain) {
        String path = (domain != null && !domain.isBlank())
                ? "/knowledge/assets?status=active&domain=" + domain
                : "/knowledge/assets?status=active";
        return callRemote(dcchengRest, path, "dccheng", "id", "title");
    }

    /** 知识文章（V367 批次 E：KNOWLEDGE_ARTICLE 候选；dccheng 知识资产同源）。 */
    @GetMapping("/available/knowledge-articles")
    public ApiResponse<?> availableKnowledgeArticles() {
        return callRemote(dcchengRest, "/knowledge/assets?status=active", "dccheng", "id", "name");
    }

    /** 认知资产实例（V367 批次 E：COGNITIVE_ASSET 候选；bel/hyp/mod 只读投影）。 */
    @GetMapping("/available/cognitive-assets")
    public ApiResponse<?> availableCognitiveAssets(@RequestParam(required = false) String type,
                                                   @RequestParam(required = false) String domain) {
        String path = "/cognitive/assets/instances";
        String sep = "?";
        if (type != null && !type.isBlank()) {
            path += sep + "type=" + type;
            sep = "&";
        }
        if (domain != null && !domain.isBlank()) {
            path += sep + "domain=" + domain;
        }
        return callRemote(aimingRest, path, "aiming", "id", "name");
    }

    /** 可用 AI Agent（aiming agent profiles）。 */
    @GetMapping("/available/agents")
    public ApiResponse<?> availableAgents() {
        return callRemote(aimingRest, "/agent/profiles", "aiming", "id", "name");
    }

    /** 可用安全策略（sysman security policies — P1 新表 ecos_security_policy）。 */
    @GetMapping("/available/security")
    public ApiResponse<?> availableSecurity() {
        return callRemote(sysmanRest, "/security/policies", "sysman", "id", "name");
    }

    /** 可用接口引用（sysman interfaces — P1 新表 ecos_interface_ref）。 */
    @GetMapping("/available/interfaces")
    public ApiResponse<?> availableInterfaces() {
        return callRemote(sysmanRest, "/interfaces", "sysman", "id", "name");
    }

    /**
     * 可用心智模型（2026-12-11 新建场景四步向导 B1-1）：本库目录只读投影。
     *
     * <p>与 {@code question-runs/prepare} 的 mentalModels 同源（{@code listActiveMentalModels}），
     * 但<b>不</b>走 prepare——那条路径需要 question 且内部调 LLM 做意图识别，向导阶段无问题可问。
     * 只投影 id/code/name/description/pipelineId；编排流程图由前端按 pipelineId 走既有
     * {@code GET /api/v1/aip/pipelines/{id}} 逐条取，不在本端点跨服务拼装。</p>
     */
    @GetMapping("/available/mental-models")
    public ApiResponse<?> availableMentalModels() {
        List<Map<String, Object>> rows;
        try {
            rows = workspaceDataDao.listActiveMentalModels();
        } catch (RuntimeException e) {
            log.warn("可用心智模型读取失败: {}", e.getMessage());
            return ApiResponse.error(503, "WORKSPACE-OPT-503: 心智模型目录不可读（" + e.getMessage() + "）");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("code", row.get("code"));
            item.put("name", row.get("name"));
            item.put("description", row.get("description"));
            item.put("pipelineId", row.get("pipeline_id"));
            items.add(item);
        }
        return ApiResponse.success(items);
    }

    /**
     * 可用 WAgent（aiming 已发布候选 — 批 B 场景侧接线，2026-11-11 WAgent 三块差距计划）。
     *
     * <p>探测目标 = {@code GET /api/v1/wagent/candidates?status=published}（wagent-v1 契约
     * listCandidates，响 应 {@code data.candidates[]}）。只探 published——未发布候选不得
     * 进入场景绑定选项池（F10-23 发布即 Git 归档 + published_ref 回写，场景只能绑定已归档态）。
     * 投影：{@code candidate_id} → id、{@code candidate_type} → name（候选无 name 字段，
     * 以类型 + 发布引用拼接作展示名）。aiming 不可达返 503（同族铁律 §2.4-6）。</p>
     */
    @GetMapping("/available/wagents")
    public ApiResponse<?> availableWagents() {
        return callRemoteWagentCandidates();
    }

    // ═══════════════ 私有辅助 ═══════════════

    /**
     * B32：跨服务 GET 统一携带调用方凭证（单源 {@link CallerCredentialSource}）。
     * 此前一律 {@code HttpEntity.EMPTY}＝裸调——sysman 切直连（:18081 启用 header-auth）后
     * 缺信任头即 403，属 D-B4-61「六腿中继收口」的漏网腿。无请求上下文时不发明主语
     * （fail-closed 语义不变）。
     */
    private static HttpEntity<Void> credentialedEntity() {
        HttpHeaders headers = new HttpHeaders();
        CallerCredentialSource.applyTo(headers);
        // 跨服务 GET 必须钉 JSON：缺 Accept 时对端按 */* 协商可回 XML，
        // Map 反序列化会把 data 读成 Map（列表 → 空池），错误体也解析不出 code
        headers.setAccept(java.util.List.of(org.springframework.http.MediaType.APPLICATION_JSON));
        return new HttpEntity<>(headers);
    }

    /**
     * WAgent 已发布候选探测（批 B）：wagent 列表响应为 {@code data.candidates[]} 包装形态
     * （CandidateListVO），与 {@link #callRemote} 的裸 List 解析不同，故专用解析。
     * 委托面要求认证（identityResolver.require），场景侧经 {@link CallerCredentialSource}
     * 中继调用方凭证；aiming 未中继凭证时按 503 如实降级（禁发明空列表）。
     */
    private ApiResponse<?> callRemoteWagentCandidates() {
        // rootUri 单源（workspaceAimingRest = resolveBase + /api/v1），故相对路径省前缀
        // 词表小写单源（WAgentEnums.CandidateStatus 冻结值 published）；大写会被 listCandidates 判 400 词表越界
        String path = "/wagent/candidates?status=published";
        try {
            ResponseEntity<Map> resp = aimingRest.exchange(path, HttpMethod.GET,
                    credentialedEntity(), Map.class);
            Map<String, Object> body = resp.getBody();
            if (body == null) {
                return unavailable("aiming", "empty response");
            }
            Object code = body.get("code");
            if (code instanceof Number n && n.intValue() != 0) {
                log.warn("aiming 业务错误 code={} msg={}", n.intValue(), body.get("message"));
                return ApiResponse.error(n.intValue(), "remote_error",
                        "upstream aiming: " + body.get("message"));
            }
            Object data = body.get("data");
            List<AvailableItemVO> items = new ArrayList<>();
            if (data instanceof Map<?, ?> dm && dm.get("candidates") instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) {
                        String id = asString(m.get("candidate_id"));
                        if (id == null) continue;
                        // 候选无 name 字段：type 作基础展示名，发布引用并入 extra 供前端详情
                        AvailableItemVO item = toItem(m, "candidate_id", "candidate_type");
                        if (item.getName() == null) item.setName(id);
                        if (item.getExtra() == null) item.setExtra(new LinkedHashMap<>());
                        item.getExtra().put("candidateType", asString(m.get("candidate_type")));
                        item.getExtra().put("status", asString(m.get("status")));
                        String publishedRef = asString(m.get("published_ref_text"));
                        if (publishedRef != null) item.getExtra().put("publishedRef", publishedRef);
                        items.add(item);
                    }
                }
            }
            return ApiResponse.success(items);
        } catch (Exception ex) {
            log.warn("aiming 不可达 {}: {}", path, ex.getMessage());
            return unavailable("aiming", ex.getMessage());
        }
    }

    /**
     * 通用跨服务 GET 调用 → 解析 ApiResponse.data → 映射为 List<AvailableItemVO>。
     * 服务不可达返 503。path 为相对 Bean rootUri（base-url 单源=route-manifest，F07-17）的路径。
     */
    private ApiResponse<?> callRemote(RestTemplate restTemplate, String path, String serviceName,
                                      String idField, String nameField) {
        try {
            ResponseEntity<Map> resp = restTemplate.exchange(path, HttpMethod.GET,
                    credentialedEntity(), Map.class);
            Map<String, Object> body = resp.getBody();
            if (body == null) {
                return unavailable(serviceName, "empty response");
            }
            Object code = body.get("code");
            if (code instanceof Number n && n.intValue() != 0) {
                log.warn("{} 业务错误 code={} msg={}", serviceName, n.intValue(), body.get("message"));
                return ApiResponse.error(n.intValue(), "remote_error", "upstream " + serviceName + ": " + body.get("message"));
            }
            Object data = body.get("data");
            List<AvailableItemVO> items = new ArrayList<>();
            if (data instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) {
                        items.add(toItem(m, idField, nameField));
                    }
                }
            }
            return ApiResponse.success(items);
        } catch (Exception ex) {
            log.warn("{} 不可达 {}: {}", serviceName, path, ex.getMessage());
            return unavailable(serviceName, ex.getMessage());
        }
    }

    /**
     * 本体对象联查：先调 buszhi 列出 ontology，再取首个 ontology 的 entities。
     * 简化实现：仅取 domain 下首个 ontology 的实体列表。
     */
    private ApiResponse<?> callRemoteObjects(String domain) {
        String path = "/ecos/ontologies";
        if (domain != null && !domain.isBlank()) {
            path += "?domain=" + domain;
        }
        try {
            ResponseEntity<Map> resp = buszhiRest.exchange(path, HttpMethod.GET,
                    credentialedEntity(), Map.class);
            Map<String, Object> body = resp.getBody();
            if (body == null) {
                return unavailable("buszhi", "empty response");
            }
            Object code = body.get("code");
            if (code instanceof Number n && n.intValue() != 0) {
                return ApiResponse.error(n.intValue(), "remote_error", "upstream buszhi: " + body.get("message"));
            }
            Object data = body.get("data");
            List<AvailableItemVO> items = new ArrayList<>();
            if (data instanceof List<?> ontologies) {
                // 取首个 ontology 的 id，再查其 entities
                for (Object o : ontologies) {
                    if (o instanceof Map<?, ?> m) {
                        String oid = asString(m.get("id"));
                        if (oid == null) continue;
                        try {
                            ResponseEntity<Map> entResp = buszhiRest.exchange(
                                "/ecos/ontologies/" + oid + "/entities",
                                HttpMethod.GET, credentialedEntity(), Map.class);
                            Map<String, Object> entBody = entResp.getBody();
                            if (entBody == null) continue;
                            Object entData = entBody.get("data");
                            if (entData instanceof List<?> entities) {
                                for (Object e : entities) {
                                    if (e instanceof Map<?, ?> em) {
                                        AvailableItemVO item = toItem(em, "id", "name");
                                        if (item.getExtra() == null) {
                                            item.setExtra(new LinkedHashMap<>());
                                        }
                                        item.getExtra().put("ontologyId", oid);
                                        item.getExtra().put("code", asString(em.get("code")));
                                        items.add(item);
                                    }
                                }
                            }
                        } catch (Exception ex) {
                            log.debug("ontology {} entities 查询失败: {}", oid, ex.getMessage());
                        }
                    }
                }
            }
            return ApiResponse.success(items);
        } catch (Exception ex) {
            log.warn("buszhi 不可达 {}: {}", path, ex.getMessage());
            return unavailable("buszhi", ex.getMessage());
        }
    }

    private ApiResponse<?> unavailable(String serviceName, String reason) {
        // 卷07 F07-12 / X-17：禁把 503 包成 HTTP 200（A3 红线）。抛领域异常，真实 503 由
        // WorkspaceExceptionHandler（F07-13 advice）映射；本层绝不再返回 ApiResponse.error(503,…)。
        String clipped = reason != null && reason.length() > 128 ? reason.substring(0, 128) : reason;
        throw new com.chinacreator.gzcm.workspace.scenario.CognitiveEngineUnavailableException(
                serviceName + " unreachable: " + clipped);
    }

    /** 安全字段白名单——仅这些 key 允许透传到前端 extra（防 host/port/username/jdbcUrl/password 泄漏） */
    private static final Set<String> EXTRA_WHITELIST = Set.of(
            "code", "domain", "status", "type", "health", "labels",
            "name", "description", "tags", "category", "priority", "enabled"
    );

    @SuppressWarnings("unchecked")
    private static AvailableItemVO toItem(Map<?, ?> m, String idField, String nameField) {
        String id = asString(m.get(idField));
        String name = asString(m.get(nameField));
        if (name == null) {
            name = asString(m.get("label"));
        }
        Map<String, Object> extra = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            String key = String.valueOf(e.getKey());
            if (EXTRA_WHITELIST.contains(key.toLowerCase()) && e.getValue() != null
                    && !key.equals(idField) && !key.equals(nameField) && !"label".equals(key)) {
                extra.put(key, e.getValue());
            }
        }
        return new AvailableItemVO(id, name, extra);
    }

    private static String asString(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
