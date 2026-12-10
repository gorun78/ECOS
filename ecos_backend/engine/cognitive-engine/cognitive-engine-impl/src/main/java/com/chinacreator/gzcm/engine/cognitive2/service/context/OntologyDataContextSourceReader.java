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
 * {@link ContextSourceReader} 的 I/数据面实现（2026-12-09 场景上下文方案批次 B，Q2=B）。
 *
 * <p><b>为什么需要独立类型</b>：既有 {@code ONTOLOGY} reader 只读实体**元数据**
 * （{@code /api/v1/ecos/ontologies/entities/{id}}），拿不到实体数据行；而用户要求
 * 「数据经本体获取」。本 reader 用 {@code ONTOLOGY_DATA} 承接**数据面**：
 * {@code GET /api/v1/ontology/data?objectTypeId={id}&page=1&size=50}（buszhi，真栈实测可用）。</p>
 *
 * <p>语义独立：模型缺失（ONTOLOGY 404）与数据为空（ONTOLOGY_DATA total=0）是两种事实——
 * 前者抛异常（源不存在），后者是**合法空态**（对象类型下暂无数据行），如实返回空 assetRefs 集。</p>
 *
 * <p>版本口径：数据面以「读取时点」为准（条目无独立版本），version=asOfTime=读取时刻 ISO；
 * 这是源侧真值（本次读取发生的时点），非请求声明回填。</p>
 */
@Component
public class OntologyDataContextSourceReader implements ContextSourceReader {

    private static final Logger log = LoggerFactory.getLogger(OntologyDataContextSourceReader.class);

    static final String SOURCE_TYPE_ONTOLOGY_DATA = "ONTOLOGY_DATA";
    static final String ONTOLOGY_SERVICE = "buszhi";
    /** 单对象类型一次带入上下文的数据行上限（上下文要的是规模感与样本，不是全量导出）。 */
    static final int MAX_ROWS = 50;
    private static final int CODE_SUCCESS = 0;

    private final RestTemplate restTemplate;
    private final ServiceEndpointResolver endpointResolver;

    public OntologyDataContextSourceReader(@Qualifier("cognitiveRestTemplate") RestTemplate restTemplate,
                                           ServiceEndpointResolver endpointResolver) {
        this.restTemplate = restTemplate;
        this.endpointResolver = endpointResolver;
    }

    @Override
    public boolean supports(String sourceType) {
        return SOURCE_TYPE_ONTOLOGY_DATA.equals(sourceType);
    }

    @Override
    public SourceReadResult read(ContextBuildRequest request, ContextSourceRef ref) {
        if (ref == null || ref.getSourceId() == null || ref.getSourceId().isBlank()) {
            throw new ContextReadException(SOURCE_TYPE_ONTOLOGY_DATA, null,
                    "sourceId required (objectTypeId; no full-catalog scan, §5.4-2)");
        }
        JsonNode data = fetch(ref.getSourceId());

        String asOfTime = java.time.Instant.now().toString();
        SourceReadResult result = new SourceReadResult();
        result.setVersion(asOfTime);
        result.setAsOfTime(asOfTime);

        int total = data.path("total").asInt(0);
        JsonNode rows = data.path("data");
        List<AssetProjection> refs = new ArrayList<>();
        // 对象类型本身作为一个引用（带规模），样本行为辅助引用（最多 MAX_ROWS 条，只带行 id/摘要不铺全字段）
        refs.add(new AssetProjection(ref.getSourceId(), asOfTime, "DATA_ROWS=" + total, asOfTime));
        if (rows.isArray()) {
            int i = 0;
            for (JsonNode row : rows) {
                if (i++ >= MAX_ROWS) break;
                String rowId = firstText(row, "id", "recordId", "record_id");
                if (rowId == null) continue;
                refs.add(new AssetProjection(rowId, asOfTime, "ontologyRow", asOfTime));
            }
        }
        result.setAssetRefs(refs);
        result.setAuthoritative(false);
        result.setDenied(false);
        return result;
    }

    private JsonNode fetch(String objectTypeId) {
        String base = endpointResolver.resolve(ONTOLOGY_SERVICE, ServiceEndpointResolver.RouteMode.MONOLITH)
                .orElseThrow(() -> new ContextReadException(SOURCE_TYPE_ONTOLOGY_DATA, objectTypeId,
                        "route-manifest missing service " + ONTOLOGY_SERVICE + " (read base unresolved)"));
        String path = "/api/v1/ontology/data?objectTypeId=" + enc(objectTypeId) + "&page=1&size=" + MAX_ROWS;
        JsonNode body;
        try {
            ResponseEntity<JsonNode> resp = restTemplate.exchange(base + path, HttpMethod.GET, null, JsonNode.class);
            body = resp.getBody();
        } catch (HttpStatusCodeException e) {
            log.error("ontology data read failed: status={} type={}", e.getStatusCode().value(), objectTypeId);
            throw new ContextReadException(SOURCE_TYPE_ONTOLOGY_DATA, objectTypeId,
                    "source status=" + e.getStatusCode().value());
        } catch (RestClientException e) {
            log.error("ontology data unreachable: type={} err={}", objectTypeId, e.getClass().getSimpleName());
            throw new ContextReadException(SOURCE_TYPE_ONTOLOGY_DATA, objectTypeId,
                    ONTOLOGY_SERVICE + " read channel unreachable");
        }
        if (body == null) {
            throw new ContextReadException(SOURCE_TYPE_ONTOLOGY_DATA, objectTypeId,
                    "empty response body treated as unavailable");
        }
        int code = body.path("code").asInt(Integer.MIN_VALUE);
        if (code == 404) {
            throw new ContextReadException(SOURCE_TYPE_ONTOLOGY_DATA, objectTypeId,
                    "source 404 (object type not found)");
        }
        if (code != CODE_SUCCESS) {
            throw new ContextReadException(SOURCE_TYPE_ONTOLOGY_DATA, objectTypeId, "source code=" + code);
        }
        // data 为 null/缺失 ⇒ 视为不可用；data 为合法空页（total=0, data=[]）⇒ 合法空态
        JsonNode data = body.path("data");
        if (data.isMissingNode() || data.isNull()) {
            throw new ContextReadException(SOURCE_TYPE_ONTOLOGY_DATA, objectTypeId, "source data missing");
        }
        return data;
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
