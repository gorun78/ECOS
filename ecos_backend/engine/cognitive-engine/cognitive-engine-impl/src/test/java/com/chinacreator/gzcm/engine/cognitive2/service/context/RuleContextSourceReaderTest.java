package com.chinacreator.gzcm.engine.cognitive2.service.context;

import com.chinacreator.gzcm.engine.cognitive.api.context.ContextBuildRequest;
import com.chinacreator.gzcm.engine.cognitive.api.context.ContextSourceRef;
import com.chinacreator.gzcm.runtime.access.endpoint.ServiceEndpointResolver;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * RULE 读取面（2026-12-09 场景上下文方案批次 B，Q3=A）：
 * 只认 RULE；版本取源侧 updatedAt（epoch→ISO）；404/空体/缺版本一律抛，不伪造空集合。
 */
class RuleContextSourceReaderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final ServiceEndpointResolver resolver = mock(ServiceEndpointResolver.class);
    private final RuleContextSourceReader reader = new RuleContextSourceReader(restTemplate, resolver);

    @Test
    @DisplayName("只承接 RULE，其余类型不声明支持")
    void supportsRuleOnly() {
        assertTrue(reader.supports("RULE"));
        assertFalse(reader.supports("KNOWLEDGE"));
        assertFalse(reader.supports("ONTOLOGY_DATA"));
        assertFalse(reader.supports(null));
    }

    @Test
    @DisplayName("读取成功：version 取源侧 updatedAt，assetRef 带规则名/类型/启用态")
    void readsRule() throws Exception {
        when(resolver.resolve("dccheng", ServiceEndpointResolver.RouteMode.MONOLITH))
                .thenReturn(Optional.of("http://kb-test"));
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), nullable(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(new ResponseEntity<>(MAPPER.readTree("""
                        {"code":0,"data":{"id":"rtest1","name":"金额审批","ruleType":"IF-THEN","enabled":true,"updatedAt":1796307547290}}
                        """), HttpStatus.OK));

        ContextSourceReader.SourceReadResult result = reader.read(new ContextBuildRequest(), ref("rule-1"));

        assertEquals("2026-12-03T14:19:07.290Z", result.getVersion());
        assertEquals(1, result.getAssetRefs().size());
        assertTrue(result.getAssetRefs().get(0).getStatus().contains("金额审批"));
        assertFalse(result.isAuthoritative());
        assertFalse(result.isDenied());
    }

    @Test
    @DisplayName("源侧缺 updatedAt ⇒ 抛异常（禁回填请求版本）")
    void missingVersionFailsLoud() throws Exception {
        when(resolver.resolve("dccheng", ServiceEndpointResolver.RouteMode.MONOLITH))
                .thenReturn(Optional.of("http://kb-test"));
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), nullable(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(new ResponseEntity<>(MAPPER.readTree("""
                        {"code":0,"data":{"id":"r1","name":"无版本规则"}}
                        """), HttpStatus.OK));

        assertThrows(ContextReadException.class,
                () -> reader.read(new ContextBuildRequest(), ref("r1")));
    }

    @Test
    @DisplayName("404 / 业务码非 0 / 空 sourceId 一律抛异常")
    void notFoundAndInvalidFailLoud() throws Exception {
        when(resolver.resolve("dccheng", ServiceEndpointResolver.RouteMode.MONOLITH))
                .thenReturn(Optional.of("http://kb-test"));
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), nullable(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(new ResponseEntity<>(MAPPER.readTree("""
                        {"code":404,"message":"Rule x not found"}
                        """), HttpStatus.OK));

        assertThrows(ContextReadException.class,
                () -> reader.read(new ContextBuildRequest(), ref("missing")));
        assertThrows(ContextReadException.class,
                () -> reader.read(new ContextBuildRequest(), ref(" ")));
    }

    @Test
    @DisplayName("路由不可解析 ⇒ 抛异常，不静默降级")
    void routeUnresolvedFailsLoud() {
        when(resolver.resolve("dccheng", ServiceEndpointResolver.RouteMode.MONOLITH))
                .thenReturn(Optional.empty());
        assertThrows(ContextReadException.class,
                () -> reader.read(new ContextBuildRequest(), ref("r1")));
    }

    private static ContextSourceRef ref(String id) {
        ContextSourceRef r = new ContextSourceRef();
        r.setSourceType("RULE");
        r.setSourceId(id);
        r.setVersion("placeholder");
        r.setRequired(true);
        return r;
    }
}
