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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ONTOLOGY_DATA 读取面（2026-12-09 场景上下文方案批次 B，Q2=B）：
 * 只认 ONTOLOGY_DATA；对象类型下无数据行 = 合法空态（ASSET_REF 仅对象类型一条、DATA_ROWS=0）；
 * 404/空体/缺 data 一律抛，不伪造。
 */
class OntologyDataContextSourceReaderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final ServiceEndpointResolver resolver = mock(ServiceEndpointResolver.class);
    private final OntologyDataContextSourceReader reader =
            new OntologyDataContextSourceReader(restTemplate, resolver);

    @Test
    @DisplayName("只承接 ONTOLOGY_DATA，与 ONTOLOGY 元数据面语义分离")
    void supportsOntologyDataOnly() {
        assertTrue(reader.supports("ONTOLOGY_DATA"));
        assertFalse(reader.supports("ONTOLOGY"));
        assertFalse(reader.supports("DATA_ASSET"));
        assertFalse(reader.supports(null));
    }

    @Test
    @DisplayName("有数据行：assetRef = 对象类型(带 DATA_ROWS) + 行 id 引用")
    void readsRows() throws Exception {
        when(resolver.resolve("buszhi", ServiceEndpointResolver.RouteMode.MONOLITH))
                .thenReturn(Optional.of("http://ont-test"));
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), nullable(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(new ResponseEntity<>(MAPPER.readTree("""
                        {"code":0,"data":{"total":2,"page":1,"size":50,"data":[{"id":"row-1"},{"id":"row-2"}]}}
                        """), HttpStatus.OK));

        ContextSourceReader.SourceReadResult result =
                reader.read(new ContextBuildRequest(), ref("ot-profit"));

        assertNotNull(result.getVersion());
        assertEquals(3, result.getAssetRefs().size());
        assertTrue(result.getAssetRefs().get(0).getStatus().contains("DATA_ROWS=2"));
        assertEquals("row-1", result.getAssetRefs().get(1).getRefId());
        assertFalse(result.isDenied());
    }

    @Test
    @DisplayName("空页是合法空态：只保留对象类型引用（DATA_ROWS=0），不抛异常")
    void emptyPageIsLegal() throws Exception {
        when(resolver.resolve("buszhi", ServiceEndpointResolver.RouteMode.MONOLITH))
                .thenReturn(Optional.of("http://ont-test"));
        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), nullable(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(new ResponseEntity<>(MAPPER.readTree("""
                        {"code":0,"data":{"total":0,"page":1,"size":50,"data":[]}}
                        """), HttpStatus.OK));

        ContextSourceReader.SourceReadResult result =
                reader.read(new ContextBuildRequest(), ref("ot-empty"));

        assertEquals(1, result.getAssetRefs().size());
        assertTrue(result.getAssetRefs().get(0).getStatus().contains("DATA_ROWS=0"));
    }

    @Test
    @DisplayName("404 / data 缺失 / 空 sourceId ⇒ 抛异常")
    void failuresLoud() throws Exception {
        when(resolver.resolve("buszhi", ServiceEndpointResolver.RouteMode.MONOLITH))
                .thenReturn(Optional.of("http://ont-test"));

        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), nullable(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(new ResponseEntity<>(MAPPER.readTree("""
                        {"code":404,"message":"not found"}
                        """), HttpStatus.OK));
        assertThrows(ContextReadException.class,
                () -> reader.read(new ContextBuildRequest(), ref("ot-x")));

        when(restTemplate.exchange(anyString(), eq(HttpMethod.GET), nullable(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(new ResponseEntity<>(MAPPER.readTree("""
                        {"code":0}
                        """), HttpStatus.OK));
        assertThrows(ContextReadException.class,
                () -> reader.read(new ContextBuildRequest(), ref("ot-x")));

        assertThrows(ContextReadException.class,
                () -> reader.read(new ContextBuildRequest(), ref(" ")));
    }

    private static ContextSourceRef ref(String id) {
        ContextSourceRef r = new ContextSourceRef();
        r.setSourceType("ONTOLOGY_DATA");
        r.setSourceId(id);
        r.setVersion("placeholder");
        r.setRequired(true);
        return r;
    }
}
