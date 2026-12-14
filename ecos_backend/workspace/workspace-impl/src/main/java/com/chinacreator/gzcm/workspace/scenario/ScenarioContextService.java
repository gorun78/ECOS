package com.chinacreator.gzcm.workspace.scenario;

import com.chinacreator.gzcm.common.security.caller.CallerCredentialSource;
import com.chinacreator.gzcm.runtime.core.cache.CacheKey;
import com.chinacreator.gzcm.runtime.core.cache.RuntimeCacheManager;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 场景上下文生命周期服务（2026-12-09 场景上下文方案批次 C，用户要求 ①③）。
 *
 * <p><b>职责</b>：把「场景上下文包」从一次性请求态升级为有生命周期的可复用资产——</p>
 * <ol>
 *   <li>resolve（运行期三级解析）：缓存命中 → 定义期快照 → 现场构建并回填缓存；</li>
 *   <li>prewarm（运行前预加载）：按定义版本构建 pack 并写缓存/快照，提升首跑与重复运行速度；</li>
 *   <li>invalidate（定义保存/发布/绑定变更后失效）；</li>
 *   <li>render（给 LLM 的参考资料段渲染，替代运行期实时查绑定表）。</li>
 * </ol>
 *
 * <p><b>硬约束（方案 §2.1）</b>：不新建 cognitive_context 表（快照走 artifact 通道）；
 * 缓存只经 {@link RuntimeCacheManager}（铁律 §2.5-9 禁自建缓存客户端）；键必含 tenantId（权限先于缓存）；
 * 任何缓存/快照/构建失败都不伪造「有上下文」——如实降级并留日志。</p>
 */
@Service
public class ScenarioContextService {

    private static final Logger log = LoggerFactory.getLogger(ScenarioContextService.class);

    /** 缓存域与对象类型（与 CacheMatrixRegistry 第 15 类同词）。 */
    static final String CACHE_DOMAIN = "cognitive";
    static final String CACHE_OBJECT_TYPE = "scenario-context";

    /** 上下文来源组（组名 + 组内底层 sourceType）。 */
    public record ContextSourceGroup(String group, List<String> sourceTypes) { }

    /**
     * 上下文来源收敛为四组（用户口径 2026-12-14：本体 / 非图谱知识 / 规则 / 认知）。
     *
     * <p>{@code KNOWLEDGE_BASE}（按库聚合）与 {@code KNOWLEDGE}（单篇文档）属<b>同一组</b>——
     * 只是非图谱知识的两种读取粒度，不是两个来源类别；
     * {@code ONTOLOGY_DATA} 是本体组模型来源自动派生的数据面，同组不另立。</p>
     */
    static final List<ContextSourceGroup> CONTEXT_GROUPS = List.of(
            new ContextSourceGroup("ONTOLOGY", List.of("ONTOLOGY", "ONTOLOGY_DATA")),
            new ContextSourceGroup("KNOWLEDGE", List.of("KNOWLEDGE_BASE", "KNOWLEDGE")),
            new ContextSourceGroup("RULE", List.of("RULE")),
            new ContextSourceGroup("COGNITIVE", List.of("COGNITIVE")));

    /** 四组覆盖的全部 sourceType（拍平，顺序与组声明一致）。 */
    static List<String> allContextSourceTypes() {
        List<String> out = new ArrayList<>();
        for (ContextSourceGroup g : CONTEXT_GROUPS) out.addAll(g.sourceTypes());
        return out;
    }

    /** sourceType → 所属来源组（不在四组内返回 null）。 */
    static String contextGroupOf(String sourceType) {
        for (ContextSourceGroup g : CONTEXT_GROUPS) {
            if (g.sourceTypes().contains(sourceType)) return g.group();
        }
        return null;
    }
    /** 上下文构建端点（cognitive-engine Context Builder，十步组装）。 */
    static final String CONTEXT_BUILD_PATH = "/api/v1/cognitive/context/build";
    /** 网关承流基址（可覆盖；默认本机回环。:18090 进程 → :8080 实测可达）。 */
    @org.springframework.beans.factory.annotation.Value("${ecos.workspace.context-gateway-url:http://127.0.0.1:8080}")
    private String gatewayBaseUrl;
    /** 单包缓存体积上限（超过则不缓存，直接回源；避免大包撑爆 Redis）。 */
    static final int MAX_CACHE_BYTES = 256 * 1024;

    private final RuntimeCacheManager cacheManager;
    private final RestTemplate cognitiveRest;
    private final WorkspaceDataDao dao;
    private final ObjectMapper objectMapper;
    private final org.springframework.beans.factory.ObjectProvider<com.chinacreator.gzcm.common.service.IObjectStorageService> storage;

    public ScenarioContextService(RuntimeCacheManager cacheManager,
                                  @Qualifier("workspaceEngineHealthProbeRest") RestTemplate gatewayRest,
                                  WorkspaceDataDao dao,
                                  ObjectMapper objectMapper,
                                  org.springframework.beans.factory.ObjectProvider<com.chinacreator.gzcm.common.service.IObjectStorageService> storage) {
        this.cacheManager = cacheManager;
        // 走 gateway 承流（workspace→gateway→aiming）；直连 aiming :18084 在未启动时 NotFound 实测已证
        this.cognitiveRest = gatewayRest;
        this.dao = dao;
        this.objectMapper = objectMapper;
        this.storage = storage;
    }

    /** 解析结果：pack JSON + digest + 来源元信息（打包给运行链路/前端）。 */
    public record ResolvedContext(String packJson, String contextDigest, String resolvedFrom,
                                  String definitionVersion) {
        public boolean available() {
            return packJson != null && !packJson.isBlank();
        }
    }

    /**
     * 运行期解析（三级）：缓存 → 定义期快照 → 现场构建（并回填缓存）。
     *
     * @param scenarioId 场景
     * @param tenantId   租户（缓存键 scope 段；缺省用 default 以兼容单租户库，不返回跨租户数据——
     *                   pack 构建期已由 security trimmer 裁剪，键只用于隔离）
     */
    public ResolvedContext resolve(String scenarioId, String tenantId) {
        String scope = tenantId == null || tenantId.isBlank() ? "default" : tenantId;
        String defVersion = definitionVersionOf(scenarioId);
        CacheKey key = cacheManager.key(CACHE_DOMAIN, CACHE_OBJECT_TYPE, scope, scenarioId, defVersion);

        // ① 缓存
        Optional<String> cached = cacheManager.getString(key);
        if (cached.isPresent() && !cached.get().isBlank()) {
            String json = cached.get();
            return new ResolvedContext(json, digestOf(json), "CACHE", defVersion);
        }
        // ② 定义期快照（若运行前已保存；不重读源）
        String snapshot = loadDefinitionSnapshot(scenarioId);
        if (snapshot != null) {
            cacheManager.putString(key, snapshot, ttlOf(snapshot));
            return new ResolvedContext(snapshot, digestOf(snapshot), "SNAPSHOT", defVersion);
        }
        // ③ 现场构建（最后兜底）并回填
        String built = buildAndStore(scenarioId, scope, defVersion);
        return new ResolvedContext(built, built == null ? null : digestOf(built),
                built == null ? "UNAVAILABLE" : "LIVE", defVersion);
    }

    /**
     * 运行前预加载（要求 ③）：构建并写入缓存；返回 pack 摘要。
     * 构建失败如实抛错（端点侧折 503），不返回空包冒充成功。
     */
    public Map<String, Object> prewarm(String scenarioId, String tenantId) {
        String scope = tenantId == null || tenantId.isBlank() ? "default" : tenantId;
        String defVersion = definitionVersionOf(scenarioId);
        CacheKey key = cacheManager.key(CACHE_DOMAIN, CACHE_OBJECT_TYPE, scope, scenarioId, defVersion);
        boolean hitBefore = cacheManager.getString(key).isPresent();
        String built = buildAndStore(scenarioId, scope, defVersion);
        if (built == null) {
            throw new IllegalStateException("场景上下文构建不可用: " + scenarioId
                    + "（cognitive Context Builder 不可达或请求非法）");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scenarioId", scenarioId);
        out.put("definitionVersion", defVersion);
        out.put("contextDigest", digestOf(built));
        out.put("cacheHitBefore", hitBefore);
        out.put("cached", true);
        return out;
    }

    /** 定义保存/发布/绑定变更后失效（提交后调用；失效是域级粗粒度，只多清不少清）。 */
    public void invalidate(String scenarioId) {
        try {
            cacheManager.invalidateDomain(cacheManager.env(), CACHE_DOMAIN);
        } catch (RuntimeException e) {
            log.warn("场景上下文缓存失效失败（不阻断写路径，TTL 兜底）: scenario={} err={}", scenarioId, e.getMessage());
        }
    }

    // ── 构建与缓存 ───────────────────────────────────────────────

    /** 调 Context Builder 构建 pack；成功写缓存（超量不缓存）；失败返回 null（如实降级）。 */
    private String buildAndStore(String scenarioId, String scope, String defVersion) {
        String body = buildRequestJson(scenarioId, scope);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        CallerCredentialSource.applyTo(headers);
        try {
            ResponseEntity<String> resp = cognitiveRest.exchange(
                    base() + CONTEXT_BUILD_PATH, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
            String raw = resp.getBody();
            if (raw == null || raw.isBlank()) {
                log.warn("场景上下文构建：应答空体 scenario={}", scenarioId);
                return null;
            }
            JsonNode root = objectMapper.readTree(raw);
            int code = root.path("code").asInt(Integer.MIN_VALUE);
            if (code != 0) {
                log.warn("场景上下文构建：业务错误 code={} scenario={} msg={}",
                        code, scenarioId, root.path("message").asText(""));
                return null;
            }
            JsonNode data = root.path("data");
            if (data.isMissingNode() || data.isNull()) {
                log.warn("场景上下文构建：data 缺失 scenario={}", scenarioId);
                return null;
            }
            String packJson = objectMapper.writeValueAsString(data);
            CacheKey key = cacheManager.key(CACHE_DOMAIN, CACHE_OBJECT_TYPE, scope, scenarioId, defVersion);
            if (packJson.getBytes(StandardCharsets.UTF_8).length <= MAX_CACHE_BYTES) {
                cacheManager.putString(key, packJson, ttlSecondsOf(data));
            } else {
                log.info("场景上下文包超缓存上限（{}B），跳过缓存 scenario={}",
                        packJson.getBytes(StandardCharsets.UTF_8).length, scenarioId);
            }
            return packJson;
        } catch (RuntimeException e) {
            log.warn("场景上下文构建：通道故障 scenario={} err={}", scenarioId, e.getClass().getSimpleName());
            return null;
        } catch (Exception e) {
            log.warn("场景上下文构建：解析失败 scenario={} err={}", scenarioId, e.getMessage());
            return null;
        }
    }

    /** 构建请求：来源清单来自场景绑定的四组（只含存在 reader 的类型）。 */
    private String buildRequestJson(String scenarioId, String tenantId) {
        List<Map<String, Object>> assets = new ArrayList<>();
        List<Map<String, Object>> bindings;
        try {
            bindings = dao.listScenarioContextBindings(scenarioId);
        } catch (RuntimeException e) {
            log.warn("场景上下文构建：绑定读取失败（按空清单继续）scenario={} err={}", scenarioId, e.getMessage());
            bindings = List.of();
        }
        for (Map<String, Object> b : bindings) {
            String type = str(b, "binding_type", "bindingType");
            String targetId = str(b, "target_id", "targetId");
            if (type == null || targetId == null) continue;
            String sourceType = mapBindingType(type);
            if (sourceType == null) continue;
            // SUP-CTX-01：requiredAssets 必须带源侧真实版本（三要素），读不到就省略该源（可选源语义），
            // 绝不回填请求声明版本或占位串（否则 build 端点 400 且属伪造）
            String version = resolveBindVersion(sourceType, targetId);
            if (version != null) {
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("sourceType", sourceType);
                ref.put("sourceId", targetId);
                ref.put("version", version);
                ref.put("required", false);
                assets.add(ref);
            } else {
                log.info("场景上下文：来源版本不可读，按可选源省略 type={} id={}", sourceType, targetId);
            }
            // 本体对象自动派生数据面来源（数据经本体获取 — 用户要求 ②）
            if ("OBJECT_TYPE".equals(type) || "ONTOLOGY".equals(type)) {
                String dataVersion = resolveBindVersion("ONTOLOGY_DATA", targetId);
                if (dataVersion != null) {
                    Map<String, Object> dataRef = new LinkedHashMap<>();
                    dataRef.put("sourceType", "ONTOLOGY_DATA");
                    dataRef.put("sourceId", targetId);
                    dataRef.put("version", dataVersion);
                    dataRef.put("required", false);
                    assets.add(dataRef);
                }
            }
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("scenarioId", scenarioId);
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("tenantId", tenantId);
        root.put("scope", scope);
        root.put("requiredAssets", assets);
        try {
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("场景上下文请求序列化失败", e);
        }
    }

    /** 场景绑定类型 → Context Builder sourceType（只映射有四组 reader 的类型）。 */
    static String mapBindingType(String bindingType) {
        return switch (bindingType) {
            case "OBJECT_TYPE", "ONTOLOGY" -> "ONTOLOGY";
            case "KNOWLEDGE_BASE" -> "KNOWLEDGE_BASE";
            case "KNOWLEDGE_ARTICLE", "KNOWLEDGE" -> "KNOWLEDGE";
            case "RULE_SET", "RULE" -> "RULE";
            case "COGNITIVE_ASSET", "COGNITIVE" -> "COGNITIVE";
            default -> null;
        };
    }

    /** 读来源侧真实版本（SUP-CTX-01 三要素之一）；源不可读/无版本 ⇒ null（调用方省略该源，不伪造）。 */
    private String resolveBindVersion(String sourceType, String sourceId) {
        try {
            String path;
            switch (sourceType) {
                case "ONTOLOGY":
                    path = "/api/v1/ecos/ontologies/entities/" + enc(sourceId);
                    break;
                case "ONTOLOGY_DATA":
                    path = "/api/v1/ontology/data?objectTypeId=" + enc(sourceId) + "&page=1&size=1";
                    break;
                case "KNOWLEDGE":
                    path = "/api/v1/knowledge/articles/" + enc(sourceId);
                    break;
                case "KNOWLEDGE_BASE":
                    path = "/api/v1/knowledge-bases/" + enc(sourceId);
                    break;
                case "RULE":
                    path = "/api/v1/knowledge/rules/" + enc(sourceId);
                    break;
                case "COGNITIVE":
                    path = "/api/v1/cognitive/assets/" + enc(sourceId) + "/resolve";
                    break;
                default:
                    return null;
            }
            HttpHeaders h = new HttpHeaders();
            h.setAccept(List.of(MediaType.APPLICATION_JSON));
            CallerCredentialSource.applyTo(h);
            ResponseEntity<JsonNode> resp = cognitiveRest.exchange(
                    base() + path, HttpMethod.GET, new HttpEntity<>(h), JsonNode.class);
            JsonNode body = resp.getBody();
            if (body == null || body.path("code").asInt(-1) != 0) return null;
            JsonNode data = body.path("data");
            if (data.isMissingNode() || data.isNull()) return null;
            if ("ONTOLOGY_DATA".equals(sourceType)) {
                // 数据面版本 = 读取时点（与 OntologyDataContextSourceReader 同口径；空页也是合法版本）
                return java.time.Instant.now().toString();
            }
            for (String k : new String[]{"version", "updatedAt", "updated_at", "updateTime", "update_time"}) {
                JsonNode v = data.get(k);
                if (v != null && !v.isNull() && !v.asText().isBlank()) {
                    if (v.isNumber()) {
                        return java.time.Instant.ofEpochMilli(v.asLong()).toString();
                    }
                    return v.asText();
                }
            }
            return null;
        } catch (RuntimeException e) {
            log.debug("场景上下文：版本解析失败（按不可读处理）type={} id={} err={}",
                    sourceType, sourceId, e.getClass().getSimpleName());
            return null;
        }
    }

    private static String enc(String raw) {
        return java.net.URLEncoder.encode(raw, java.nio.charset.StandardCharsets.UTF_8);
    }

    private String base() {
        return (gatewayBaseUrl == null || gatewayBaseUrl.isBlank()) ? "http://127.0.0.1:8080" : gatewayBaseUrl;
    }

    // ── 快照 / 版本 / 工具 ───────────────────────────────────────

    private String loadDefinitionSnapshot(String scenarioId) {
        try {
            List<Map<String, Object>> rows = dao.findLatestContextSnapshot(scenarioId);
            if (rows.isEmpty()) return null;
            Object ref = rows.get(0).get("storage_ref");
            if (ref == null || String.valueOf(ref).isBlank()) return null;
            com.chinacreator.gzcm.common.service.IObjectStorageService oss = storage.getIfAvailable();
            if (oss == null) {
                log.info("场景上下文快照：对象存储未装配，跳过快照层");
                return null;
            }
            byte[] bytes = oss.getObject(String.valueOf(ref));
            return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            log.debug("场景上下文快照读取失败（跳过）: scenario={} err={}", scenarioId, e.getMessage());
            return null;
        }
    }

    private String definitionVersionOf(String scenarioId) {
        try {
            String v = dao.selectScenarioDefinitionVersion(scenarioId);
            return v == null || v.isBlank() ? "none" : v;
        } catch (RuntimeException e) {
            return "none";
        }
    }

    /** 快照回填 TTL：取快照内 ttlMillis（与构建期同口径），缺省/异常按 300s。 */
    private long ttlOf(String packJson) {
        try {
            return ttlSecondsOf(objectMapper.readTree(packJson));
        } catch (Exception e) {
            return 300L;
        }
    }

    private long ttlSecondsOf(JsonNode data) {
        long ttl = data.path("ttlMillis").asLong(0L);
        if (ttl <= 0) return 300L;
        return Math.max(1L, ttl / 1000L);
    }

    private static String digestOf(String json) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(json.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("sha256:");
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(Map<String, Object> m, String... keys) {
        for (String k : keys) {
            Object v = m.get(k);
            if (v != null && !String.valueOf(v).isBlank()) return String.valueOf(v);
        }
        return null;
    }

    /**
     * 给 LLM 的上下文参考资料段（要求 ④ 的统一渲染输入）。
     * 只渲染「来源引用摘要 + digest 锚点」，不铺全文（pack 只带引用不带资产正文）。
     */
    public static String renderContextSection(ResolvedContext ctx) {
        if (ctx == null || !ctx.available()) {
            return "场景上下文：（不可用，本次运行按问题与绑定实时检索降级）";
        }
        return "场景上下文（digest=" + ctx.contextDigest() + "，来源=" + ctx.resolvedFrom() + "）\n"
                + "（上下文包仅携带权威源引用与元数据；具体资料片段的检索结果见参考资料段）";
    }
}
