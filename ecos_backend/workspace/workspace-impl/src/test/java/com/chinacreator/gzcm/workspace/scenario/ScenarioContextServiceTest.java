package com.chinacreator.gzcm.workspace.scenario;

import com.chinacreator.gzcm.runtime.core.cache.CacheKey;
import com.chinacreator.gzcm.runtime.core.cache.RuntimeCacheManager;
import com.chinacreator.gzcm.workspace.dao.WorkspaceDataDao;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ScenarioContextService 三级解析与缓存隔离（2026-12-09 方案批次 C 验收）：
 * ① 缓存命中不重构建；② 跨租户不共享（键含 tenant 段）；③ 构建失败如实返回不可用；
 * ④ 绑定类型映射只含上下文四组。
 */
class ScenarioContextServiceTest {

    private final RuntimeCacheManager cache = new FakeCache();
    private final RestTemplate rest = mock(RestTemplate.class);
    private final WorkspaceDataDao dao = mock(WorkspaceDataDao.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<com.chinacreator.gzcm.common.service.IObjectStorageService> storage =
            mock(ObjectProvider.class);
    private ScenarioContextService service;

    @BeforeEach
    void setUp() {
        service = new ScenarioContextService(cache, rest, dao, new ObjectMapper(), storage);
    }

    @Test
    @DisplayName("构建成功 → 回填缓存；同租户第二次解析走 CACHE 不再打 HTTP")
    void buildsThenHitsCache() throws Exception {
        when(dao.selectScenarioDefinitionVersion("sc-1")).thenReturn("3");
        when(dao.listScenarioContextBindings("sc-1")).thenReturn(List.of(
                Map.of("binding_type", "OBJECT_TYPE", "target_id", "ot-1"),
                Map.of("binding_type", "RULE_SET", "target_id", "rs-1"),
                Map.of("binding_type", "DATASET", "target_id", "ds-skip")));
        when(rest.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>("""
                        {"code":0,"data":{"contextDigest":"sha256:abc","ttlMillis":300000,"sources":[]}}
                        """, HttpStatus.OK));

        ScenarioContextService.ResolvedContext first = service.resolve("sc-1", "tenantA");
        assertEquals("LIVE", first.resolvedFrom());
        // digest 是 pack 规范化 JSON 的 SHA-256（可复现比对锚点），非回读上游字段
        assertTrue(first.contextDigest().startsWith("sha256:"));
        assertNotEquals("sha256:abc", first.contextDigest());

        ScenarioContextService.ResolvedContext second = service.resolve("sc-1", "tenantA");
        assertEquals("CACHE", second.resolvedFrom());
        assertEquals(first.contextDigest(), second.contextDigest(), "缓存命中必须复现同一 digest");
    }

    @Test
    @DisplayName("跨租户缓存隔离：tenantB 不会命中 tenantA 的包")
    void tenantIsolation() throws Exception {
        when(dao.selectScenarioDefinitionVersion("sc-1")).thenReturn("3");
        when(dao.listScenarioContextBindings("sc-1")).thenReturn(List.of());
        when(rest.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>("""
                        {"code":0,"data":{"ttlMillis":300000}}
                        """, HttpStatus.OK));

        service.resolve("sc-1", "tenantA");
        ScenarioContextService.ResolvedContext b = service.resolve("sc-1", "tenantB");
        assertEquals("LIVE", b.resolvedFrom(), "不同租户必须重新构建，不得命中他人缓存");
    }

    @Test
    @DisplayName("构建通道故障 → 如实返回 UNAVAILABLE，不伪造空包")
    void buildFailureIsHonest() {
        when(dao.selectScenarioDefinitionVersion("sc-1")).thenReturn("1");
        when(dao.listScenarioContextBindings("sc-1")).thenReturn(List.of());
        when(rest.exchange(anyString(), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new RestClientException("boom"));

        ScenarioContextService.ResolvedContext r = service.resolve("sc-1", "t");
        assertEquals("UNAVAILABLE", r.resolvedFrom());
        assertFalse(r.available());
    }

    @Test
    @DisplayName("绑定映射：四组可映射；DATASET/PIPELINE/AGENT 不进上下文")
    void bindingMapping() {
        assertEquals("ONTOLOGY", ScenarioContextService.mapBindingType("OBJECT_TYPE"));
        assertEquals("ONTOLOGY", ScenarioContextService.mapBindingType("ONTOLOGY"));
        assertEquals("KNOWLEDGE_BASE", ScenarioContextService.mapBindingType("KNOWLEDGE_BASE"));
        assertEquals("KNOWLEDGE", ScenarioContextService.mapBindingType("KNOWLEDGE_ARTICLE"));
        assertEquals("RULE", ScenarioContextService.mapBindingType("RULE_SET"));
        assertEquals("COGNITIVE", ScenarioContextService.mapBindingType("COGNITIVE_ASSET"));
        assertEquals(null, ScenarioContextService.mapBindingType("DATASET"));
        assertEquals(null, ScenarioContextService.mapBindingType("PIPELINE"));
        assertEquals(null, ScenarioContextService.mapBindingType("AI_AGENT"));
    }

    @Test
    @DisplayName("来源分组口径：四组；知识库与单篇文章同组；数据面归本体组")
    void sourceGroupsAreFour() {
        assertEquals(4, ScenarioContextService.CONTEXT_GROUPS.size(), "上下文必须是四组，不按 sourceType 拆类");
        assertEquals(List.of("ONTOLOGY", "ONTOLOGY_DATA", "KNOWLEDGE_BASE", "KNOWLEDGE", "RULE", "COGNITIVE"),
                ScenarioContextService.allContextSourceTypes(), "四组覆盖 6 个 sourceType，顺序与组声明一致");
        assertEquals("KNOWLEDGE", ScenarioContextService.contextGroupOf("KNOWLEDGE_BASE"));
        assertEquals("KNOWLEDGE", ScenarioContextService.contextGroupOf("KNOWLEDGE"), "库聚合与单篇同属非图谱知识组");
        assertEquals("ONTOLOGY", ScenarioContextService.contextGroupOf("ONTOLOGY_DATA"), "数据面是本体组的派生粒度");
        assertEquals(null, ScenarioContextService.contextGroupOf("DATA_ASSET"), "数据资产不在上下文来源组内");
        assertEquals(null, ScenarioContextService.contextGroupOf("CAPABILITY"), "能力是横切面，不在四组内");
    }

    @Test
    @DisplayName("不可用上下文的渲染段显式标注降级，不编造来源")
    void renderDegraded() {
        ScenarioContextService.ResolvedContext degraded =
                new ScenarioContextService.ResolvedContext(null, null, "UNAVAILABLE", "1");
        String section = ScenarioContextService.renderContextSection(degraded);
        assertTrue(section.contains("不可用"));
        assertFalse(section.contains("digest=null"));
    }

    /** 用门面真实实现太重，这里以最小假件验证调用语义（键含 scope，env 固定 test）。 */
    private static final class FakeCache extends RuntimeCacheManager {
        private final Map<String, String> store = new HashMap<>();
        private final Map<String, Long> ttl = new HashMap<>();

        FakeCache() {
            super(null);
        }

        @Override
        public String env() {
            return "test";
        }

        @Override
        public Optional<String> getString(CacheKey key) {
            return Optional.ofNullable(store.get(key.toString()));
        }

        @Override
        public void putString(CacheKey key, String value, long ttlSeconds) {
            store.put(key.toString(), value);
            ttl.put(key.toString(), ttlSeconds);
        }

        @Override
        public int invalidateDomain(String env, String domain) {
            int before = store.size();
            store.keySet().removeIf(k -> k.startsWith("ecos:" + env + ":" + domain + ":"));
            return before - store.size();
        }
    }
}
