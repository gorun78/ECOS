package com.chinacreator.gzcm.runtime.llm.gateway;

import com.chinacreator.gzcm.common.error.AiErrorClass;
import com.chinacreator.gzcm.common.security.abac.AbacEvaluateResponseContract;
import com.chinacreator.gzcm.runtime.llm.config.LLMGatewayProperties;

import com.chinacreator.gzcm.runtime.llm.security.SecurityEngineBridge;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;


import static org.junit.jupiter.api.Assertions.*;

/**
 * T-4.6（2026-12-01）验收：国产模型 + 有序回退链。
 *
 * <p>验收断言：A1 国产 provider（qwen/zhipu/ollama）已内建 baseUrl；
 * A2 限流用尽后按<b>有序链</b>逐级切换（首级失败续次级，首个成功即止）；
 * A3 每级切换留痕（fallbackProviderUsed + 每级 WARN 日志由实现保证）；
 * 兼容旧单值 fallback-model。</p>
 */
class FallbackChainTest {

    private static final String PRIMARY = "primary-model";
    private static final int BACKOFF_CALLS = 4; // 首 + 3 退避（LLM_RATE_LIMITED 冻结上限）

    @Test
    @DisplayName("T-4.6-A2/A3: 链首失败 ⇒ 续下一级并成功（有序回退，留痕）")
    void chainFallsThroughInOrder() throws Exception {
        // 主模型 429 恒失败；链第 1 级 429；链第 2 级 200 成功
        Fixture fx = new Fixture(new AtomicInteger(), "chain-2");
        LLMGatewayImpl gw = gateway(fx, "chain-1,chain-2,chain-3");

        ChatResponse resp = gw.call(request(PRIMARY));

        assertTrue(resp.isSuccess(), "链上第二级成功必须返回成功");
        assertTrue(resp.isFallbackProviderUsed(), "必须留痕 fallbackProviderUsed");
        List<String> seen = fx.modelsSeen;
        // 主模型：1 + 3 退避 = 4 次；然后 chain-1 一次失败、chain-2 一次成功 = 6 次
        assertEquals(BACKOFF_CALLS + 2, seen.size(), "外发次数必须=主模型4+链2级，实际=" + seen);
        assertEquals("chain-1", seen.get(BACKOFF_CALLS), "第 5 次外发必须是链第 1 级");
        assertEquals("chain-2", seen.get(BACKOFF_CALLS + 1), "第 6 次外发必须是链第 2 级（有序）");
    }

    @Test
    @DisplayName("T-4.6-A2: 链全失败 ⇒ 不假成功，返回限流分类")
    void chainAllFailNoFalseSuccess() throws Exception {
        Fixture fx = new Fixture(new AtomicInteger(), null); // 永远 429
        LLMGatewayImpl gw = gateway(fx, "c1,c2");

        ChatResponse resp = gw.call(request(PRIMARY));

        assertFalse(resp.isSuccess(), "链全失败不得假成功");
        assertEquals(AiErrorClass.LLM_RATE_LIMITED, resp.aiErrorClass());
        assertFalse(resp.isFallbackProviderUsed());
        assertEquals(BACKOFF_CALLS + 2, fx.modelsSeen.size(), "必须逐级尝试完两级");
    }

    @Test
    @DisplayName("T-4.6: 无链配置 ⇒ 不降级（禁代码兜底），兼容空配置")
    void noChainNoFallback() throws Exception {
        Fixture fx = new Fixture(new AtomicInteger(), "any");
        LLMGatewayImpl gw = gateway(fx, "");

        ChatResponse resp = gw.call(request(PRIMARY));

        assertEquals(AiErrorClass.LLM_RATE_LIMITED, resp.aiErrorClass());
        assertEquals(BACKOFF_CALLS, fx.modelsSeen.size(), "未配置链禁擅自换 provider");
    }

    @Test
    @DisplayName("T-4.6-A1: 国产 provider baseUrl 内建（qwen/zhipu/ollama）")
    void domesticProvidersRegistered() throws Exception {
        var f = LLMGatewayImpl.class.getDeclaredField("DEFAULT_BASE_URLS");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, String> urls = (Map<String, String>) f.get(null);
        assertTrue(urls.containsKey("qwen"), "缺 qwen（通义）");
        assertTrue(urls.get("qwen").contains("dashscope.aliyuncs.com"));
        assertTrue(urls.containsKey("zhipu"), "缺 zhipu（智谱）");
        assertTrue(urls.get("zhipu").contains("bigmodel.cn"));
        assertTrue(urls.containsKey("ollama"), "缺 ollama（本地）");
        assertTrue(urls.get("ollama").contains("11434"));
        // 原有 4 家不回归
        for (String p : List.of("openrouter", "deepseek", "openai", "anthropic")) {
            assertTrue(urls.containsKey(p), "原 provider 丢失: " + p);
        }
    }

    @Test
    @DisplayName("T-4.6: 链解析去重/去空/排除请求自身模型")
    void chainParsingSanitized() throws Exception {
        LLMGatewayImpl gw = gateway(new Fixture(new AtomicInteger(), null),
                " a , ,b,a,primary-model,");
        var m = LLMGatewayImpl.class.getDeclaredMethod("resolveFallbackChain", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> chain = (List<String>) m.invoke(gw, PRIMARY);
        assertEquals(List.of("a", "b"), chain, "去空+去重+排除自身，实际=" + chain);
    }

    @Test
    @DisplayName("T-4.7-A2 端到端: 会话超预算 ⇒ 拒绝且 0 次外呼（计前校验真生效）")
    void quotaDeniesBeforeNetwork() throws Exception {
        Fixture fx = new Fixture(new AtomicInteger(), null);
        LLMGatewayImpl gw = gateway(fx, "");
        LLMGatewayProperties props = new LLMGatewayProperties();
        props.getGateway().setSessionTokenBudget(1000L);
        setField(gw, "llmGatewayProperties", props);
        var meter = Mockito.mock(com.chinacreator.gzcm.runtime.llm.metrics.LlmUsageMeter.class);
        Mockito.when(meter.sessionTokenUsage("s-1")).thenReturn(1000L);
        setField(gw, "llmUsageMeter", meter);
        setField(gw, "llmQuotaGuard", new com.chinacreator.gzcm.runtime.llm.metrics.LlmQuotaGuard());

        ChatRequest req = request(PRIMARY);
        req.setSessionId("s-1");
        ChatResponse resp = gw.call(req);

        assertFalse(resp.isSuccess(), "超预算必须拒绝");
        assertTrue(String.valueOf(resp.getErrorMsg()).contains("QUOTA"),
                "拒绝文案必须含 QUOTA 便于分态: " + resp.getErrorMsg());
        assertEquals(0, fx.modelsSeen.size(), "超预算禁发起任何外呼");
    }

    @Test
    @DisplayName("T-4.7-A2 端到端: 预算内 ⇒ 正常外呼（不误杀）")
    void quotaAllowsUnderBudget() throws Exception {
        Fixture fx = new Fixture(new AtomicInteger(), PRIMARY);
        LLMGatewayImpl gw = gateway(fx, "");
        LLMGatewayProperties props = (LLMGatewayProperties) getField(gw, "llmGatewayProperties");
        props.getGateway().setSessionTokenBudget(1000L);
        var meter = Mockito.mock(com.chinacreator.gzcm.runtime.llm.metrics.LlmUsageMeter.class);
        Mockito.when(meter.sessionTokenUsage("s-2")).thenReturn(500L);
        setField(gw, "llmUsageMeter", meter);
        setField(gw, "llmQuotaGuard", new com.chinacreator.gzcm.runtime.llm.metrics.LlmQuotaGuard());

        ChatRequest req = request(PRIMARY);
        req.setSessionId("s-2");
        ChatResponse resp = gw.call(req);

        assertTrue(resp.isSuccess(), "预算内必须放行: " + resp.getErrorMsg());
        assertTrue(fx.modelsSeen.size() >= 1, "预算内必须真实外呼");
    }

    // ── 装配（与 AiFaultInjectionIT 同形态：真实 OkHttp 拦截器故障注入） ──

    private static ChatRequest request(String model) {
        ChatRequest r = new ChatRequest();
        r.setModel(model);
        r.setMessages(List.of(new ChatMessage("user", "T-4.6 链探针")));
        r.setTemperature(0.0);
        r.setMaxTokens(16);
        r.setStream(false);
        r.setCallerId("service:itest");
        return r;
    }

    private static LLMGatewayImpl gateway(Fixture fx, String chain) throws Exception {
        LLMGatewayImpl gw = new LLMGatewayImpl();
        setField(gw, "objectMapper", new ObjectMapper());
        setField(gw, "okHttpClient", new OkHttpClient.Builder().addInterceptor(fx.interceptor()).build());
        LLMGatewayProperties props = new LLMGatewayProperties();
        props.getGateway().setFallbackChain(chain);
        props.getGateway().setDefaultApiKeyRef("secret:llm/itest-ref");
        setField(gw, "llmGatewayProperties", props);
        SecurityEngineBridge bridge = Mockito.mock(SecurityEngineBridge.class);
        Mockito.when(bridge.evaluateVerdict(Mockito.anyString(), Mockito.nullable(String.class),
                        Mockito.anyString(), Mockito.<Map<String, Object>>any()))
                .thenReturn(AbacEvaluateResponseContract.Verdict.ALLOW);
        Mockito.when(bridge.resolveSecret(Mockito.anyString(), Mockito.anyString()))
                .thenReturn("itest-provider-key");
        setField(gw, "securityEngineBridge", bridge);
        return gw;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Object getField(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    /** 故障注入：主模型恒 429；仅在指定模型上返回 200。 */
    private static final class Fixture {
        private final AtomicInteger calls;
        private final String succeedForModel;
        private final List<String> modelsSeen = Collections.synchronizedList(new ArrayList<>());
        private final ObjectMapper mapper = new ObjectMapper();

        Fixture(AtomicInteger calls, String succeedForModel) {
            this.calls = calls;
            this.succeedForModel = succeedForModel;
        }

        Interceptor interceptor() {
            return chain -> {
                Request req = chain.request();
                calls.incrementAndGet();
                String model = extractModel(readBody(req));
                modelsSeen.add(model);
                if (succeedForModel != null && succeedForModel.equals(model)) {
                    String body = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"ok\"}}],"
                            + "\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":2},\"model\":\""
                            + succeedForModel + "\"}";
                    return respond(req, 200, body);
                }
                return respond(req, 429, "{\"error\":{\"message\":\"injected 429\"}}");
            };
        }

        private Response respond(Request req, int status, String body) {
            return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status)
                    .message(status >= 400 ? "injected" : "ok")
                    .body(ResponseBody.create(body, MediaType.parse("application/json")))
                    .build();
        }

        private String extractModel(String json) {
            try {
                return mapper.readTree(json).path("model").asText("?");
            } catch (Exception e) {
                return "?";
            }
        }

        private String readBody(Request req) throws java.io.IOException {
            Buffer b = new Buffer();
            if (req.body() != null) {
                req.body().writeTo(b);
            }
            return b.readUtf8();
        }
    }
}
