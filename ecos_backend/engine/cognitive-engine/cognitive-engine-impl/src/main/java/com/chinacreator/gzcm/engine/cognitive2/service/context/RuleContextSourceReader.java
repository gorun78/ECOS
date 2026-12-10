package com.chinacreator.gzcm.engine.cognitive2.service.context;

import com.chinacreator.gzcm.engine.cognitive.api.context.ContextBuildRequest;
import com.chinacreator.gzcm.engine.cognitive.api.context.ContextSourceRef;
import com.chinacreator.gzcm.runtime.access.endpoint.ServiceEndpointResolver;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link ContextSourceReader} 的 W 面（规则知识）实现（2026-12-09 场景上下文方案批次 B，Q3=A）。
 *
 * <p>来源类型：{@code RULE} — 场景绑定 {@code RULE_SET} 的目标是专家规则 id，
 * 本 reader 到 kb-engine 读规则详情：
 * {@code GET /api/v1/knowledge/rules/{ruleId}}（dccheng，真栈实测可用）。</p>
 *
 * <p><b>只读 + 不伪造</b>：版本取源侧 {@code updatedAt}（毫秒时间戳→ISO）；源侧 404/不可达一律
 * 抛 {@link ContextReadException}，由 Builder 按 required/可选语义处置（必需源 503、可选源 warnings），
 * <b>不返回空集合伪装"规则不存在"</b>。规则条件/动作等正文只进 assetRef 的 status 摘要，
 * 不复制整条规则文本进 Pack（ContextPack §5.3「引用不复制资产」）。</p>
 */
@Component
public class RuleContextSourceReader implements ContextSourceReader {

    private static final Logger log = LoggerFactory.getLogger(RuleContextSourceReader.class);

    static final String SOURCE_TYPE_RULE = "RULE";
    static final String KB_SERVICE = "dccheng";
    static final String RULE_PATH = "/api/v1/knowledge/rules/%s";
    private static final int CODE_SUCCESS = 0;

    private final RestTemplate restTemplate;
    private final ServiceEndpointResolver endpointResolver;

    public RuleContextSourceReader(@Qualifier("cognitiveRestTemplate") RestTemplate restTemplate,
                                   ServiceEndpointResolver endpointResolver) {
        this.restTemplate = restTemplate;
        this.endpointResolver = endpointResolver;
    }

    @Override
    public boolean supports(String sourceType) {
        return SOURCE_TYPE_RULE.equals(sourceType);
    }

    @Override
    public SourceReadResult read(ContextBuildRequest request, ContextSourceRef ref) {
        if (ref == null || ref.getSourceId() == null || ref.getSourceId().isBlank()) {
            throw new ContextReadException(SOURCE_TYPE_RULE, null, "sourceId required (no full-catalog scan, §5.4-2)");
        }
        JsonNode data = fetch(ref.getSourceId());

        // ExpertRule.updatedAt/createdAt 是 epoch 毫秒；转 ISO-8601 作为版本/时点（源侧真值，非请求回填）
        String version = epochToIso(firstLong(data, "updatedAt", "updated_at"));
        if (version == null) {
            throw new ContextReadException(SOURCE_TYPE_RULE, ref.getSourceId(),
                    "rule exposes no updatedAt (SUP-CTX-01; request version must not be echoed)");
        }
        String asOfTime = epochToIso(firstLong(data, "updatedAt", "updated_at", "createdAt", "created_at"));
        String name = firstText(data, "name");
        String ruleType = firstText(data, "ruleType", "rule_type");
        String enabled = firstText(data, "enabled");

        SourceReadResult result = new SourceReadResult();
        result.setVersion(version);
        result.setAsOfTime(asOfTime);
        List<AssetProjection> refs = new ArrayList<>();
        refs.add(new AssetProjection(ref.getSourceId(), version,
                "rule=" + (name == null ? ref.getSourceId() : name)
                        + (ruleType == null ? "" : " type=" + ruleType)
                        + (enabled == null ? "" : " enabled=" + enabled),
                asOfTime));
        result.setAssetRefs(refs);
        // 源侧未声明权威等级/新鲜度 ⇒ 不替源侧声明
        result.setAuthoritative(false);
        result.setDenied(false);
        return result;
    }

    private JsonNode fetch(String ruleId) {
        String base = endpointResolver.resolve(KB_SERVICE, ServiceEndpointResolver.RouteMode.MONOLITH)
                .orElseThrow(() -> new ContextReadException(SOURCE_TYPE_RULE, ruleId,
                        "route-manifest missing service " + KB_SERVICE + " (read base unresolved)"));
        JsonNode body;
        try {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(
                    base + String.format(RULE_PATH, enc(ruleId)), HttpMethod.GET, null, JsonNode.class);
            body = resp.getBody();
        } catch (HttpStatusCodeException e) {
            log.error("rule source read failed: status={} id={}", e.getStatusCode().value(), ruleId);
            throw new ContextReadException(SOURCE_TYPE_RULE, ruleId, "source status=" + e.getStatusCode().value());
        } catch (RestClientException e) {
            log.error("rule source unreachable: id={} err={}", ruleId, e.getClass().getSimpleName());
            throw new ContextReadException(SOURCE_TYPE_RULE, ruleId, KB_SERVICE + " read channel unreachable");
        }
        if (body == null) {
            throw new ContextReadException(SOURCE_TYPE_RULE, ruleId, "empty response body treated as unavailable");
        }
        int code = body.path("code").asInt(Integer.MIN_VALUE);
        if (code == 404) {
            throw new ContextReadException(SOURCE_TYPE_RULE, ruleId, "source 404 (rule not found)");
        }
        if (code != CODE_SUCCESS) {
            throw new ContextReadException(SOURCE_TYPE_RULE, ruleId, "source code=" + code);
        }
        JsonNode data = body.path("data");
        if (data.isMissingNode() || data.isNull()) {
            throw new ContextReadException(SOURCE_TYPE_RULE, ruleId, "source data missing");
        }
        return data;
    }

    private static Long firstLong(JsonNode node, String... keys) {
        for (String k : keys) {
            JsonNode v = node.get(k);
            if (v != null && v.isNumber() && v.asLong() > 0) {
                return v.asLong();
            }
        }
        return null;
    }

    private static String epochToIso(Long epochMillis) {
        if (epochMillis == null) return null;
        return java.time.Instant.ofEpochMilli(epochMillis).toString();
    }

    private static String firstText(JsonNode node, String... keys) {
        for (String k : keys) {
            JsonNode v = node.get(k);
            if (v != null && !v.isNull() && !v.asText().isBlank()) {
                return v.asText();
            }
        }
        return null;
    }

    private static String enc(String raw) {
        return java.net.URLEncoder.encode(raw, java.nio.charset.StandardCharsets.UTF_8);
    }
}
