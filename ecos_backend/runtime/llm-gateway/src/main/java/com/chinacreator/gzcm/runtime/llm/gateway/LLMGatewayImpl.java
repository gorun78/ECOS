package com.chinacreator.gzcm.runtime.llm.gateway;

import com.chinacreator.gzcm.common.context.TenantContextHolder;
import com.chinacreator.gzcm.common.error.AiErrorClass;
import com.chinacreator.gzcm.common.security.abac.AbacEvaluateResponseContract.Verdict;
import com.chinacreator.gzcm.common.security.rls.RlsExecutionContract;
import com.chinacreator.gzcm.common.trace.EcosTraceContext;
import com.chinacreator.gzcm.runtime.llm.config.LLMGatewayProperties;
import com.chinacreator.gzcm.runtime.llm.metrics.LlmQuotaGuard;
import com.chinacreator.gzcm.runtime.llm.metrics.LlmUsageMeter;
import com.chinacreator.gzcm.runtime.llm.security.SecurityEngineBridge;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import okhttp3.*;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import okhttp3.sse.EventSources;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * LLMGateway 实现 — 支持 OpenAI 兼容 API 的 HTTP 调用
 * <p>
 * 支持 provider: openrouter, deepseek, openai, anthropic
 * 支持 streaming (SSE) 和 non-streaming 两种模式
 * 重试（F06-14 要点 2）：按 {@link AiErrorClass} 逐类有界退避，配额在网关单源结算；
 * 限流类用尽后退备用 provider（只经本网关内部路由，X-22 禁引擎侧绕行）。
 * </p>
 */
@Primary
@Service
public class LLMGatewayImpl implements LLMGateway {

    private static final Logger log = LoggerFactory.getLogger(LLMGatewayImpl.class);

    /** 默认 provider → baseUrl 映射 */
    private static final Map<String, String> DEFAULT_BASE_URLS = new LinkedHashMap<>();
    static {
        DEFAULT_BASE_URLS.put("openrouter", "https://openrouter.ai/api/v1");
        DEFAULT_BASE_URLS.put("deepseek", "https://api.deepseek.com/v1");
        DEFAULT_BASE_URLS.put("openai", "https://api.openai.com/v1");
        DEFAULT_BASE_URLS.put("anthropic", "https://api.anthropic.com/v1");
        // T-4.6（2026-12-01）：国产 provider（均 OpenAI 兼容协议，走既有 dispatch 通道）
        DEFAULT_BASE_URLS.put("qwen", "https://dashscope.aliyuncs.com/compatible-mode/v1");
        DEFAULT_BASE_URLS.put("zhipu", "https://open.bigmodel.cn/api/paas/v4");
        DEFAULT_BASE_URLS.put("ollama", "http://127.0.0.1:11434/v1");
    }

    /** provider 状态缓存 (provider → status)*/
    private final ConcurrentHashMap<String, Object> providerStatusCache = new ConcurrentHashMap<>();

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OkHttpClient okHttpClient;

    @Autowired(required = false)
    private LLMGatewayProperties llmGatewayProperties;

    /**
     * security-engine 桥（密钥解析 / ABAC 裁决 / 审计，PMO-74 N14 + 铁律 §2.4）。
     * required=false：未装配视为护栏未参与裁决（{@link Verdict#UNEVALUATED}）
     * → 拒绝外发、不回退明文（#142/B4-3e-14：不可用态，冒充策略拒绝违 §4.7.2）。
     */
    @Autowired(required = false)
    private SecurityEngineBridge securityEngineBridge;

    /**
     * 用量计量唯一落点（详细设计-06 F06-07 要点 1）：每次外发返回前记恰一条 {@code LLM_USAGE}
     * + 一行 {@code sys_agent_call_log}。required=false 只服务单测装配；生产缺失时
     * {@link #meterUsage} 记 ERROR（禁静默断链，X-39 形态）。
     */
    @Autowired(required = false)
    private LlmUsageMeter llmUsageMeter;

    /** T-4.7：会话预算守卫（未装配时预算校验跳过，读数面 meter 已 ERROR 留痕）。 */
    @Autowired(required = false)
    private LlmQuotaGuard llmQuotaGuard;

    // ── Provider URL 解析 ──

    /**
     * 获取指定 provider 的 base URL
     *
     * <p>解析序：请求级显式 {@code LLMConfig.baseUrl} → 部署期覆写
     * {@code llm.gateway.base-url}（私有化内网 OpenAI 兼容网关）→ 内置公网映射。
     * 覆写位只改地址不改协议面：仍按 OpenAI 兼容 {@code {baseUrl}/chat/completions} 调用。</p>
     */
    private String resolveBaseUrl(LLMConfig config) {
        if (config.getBaseUrl() != null && !config.getBaseUrl().isEmpty()) {
            return config.getBaseUrl();
        }
        String override = llmGatewayProperties == null
                ? null : llmGatewayProperties.getGateway().getBaseUrl();
        if (override != null && !override.isBlank()) {
            return override.trim();
        }
        String provider = config.getProvider() != null ? config.getProvider().toLowerCase() : "";
        return DEFAULT_BASE_URLS.getOrDefault(provider,
                "https://api.openai.com/v1");
    }

    // ── 核心调用 ──

    @Override
    public ChatResponse call(ChatRequest request) {
        // T-4.7（2026-12-01）：会话 token 预算计前校验（A2）——超预算直接拒绝、不发起外呼。
        // 预算 <=0 不启用（默认不改变既有行为）；读 DB 单源，读数失败按不可得处理（meter 已 ERROR）。
        ChatResponse quotaBlock = quotaPrecheck(request);
        if (quotaBlock != null) {
            return quotaBlock;
        }
        // 配置项只能收紧、不能放大冻结矩阵（与类上限取小在 callWithPolicy 内结算）
        Integer configuredCap = llmGatewayProperties == null
                ? null : llmGatewayProperties.getGateway().getRetryMaxAttempts();
        return callWithPolicy(request, configuredCap);
    }

    /**
     * T-4.7：会话预算计前校验。返回非 null = 已拒绝（调用方直接返回）。
     */
    private ChatResponse quotaPrecheck(ChatRequest request) {
        if (llmGatewayProperties == null || llmQuotaGuard == null || llmUsageMeter == null) {
            return null;
        }
        long budget = llmGatewayProperties.getGateway().getSessionTokenBudget();
        if (budget <= 0) {
            return null;
        }
        String sessionId = request == null ? null : request.getSessionId();
        if (sessionId == null || sessionId.isBlank()) {
            return null; // 无会话维度 ⇒ 预算不适用（会话预算是会话级义务）
        }
        long used;
        try {
            used = llmUsageMeter.sessionTokenUsage(sessionId);
        } catch (Exception e) {
            log.error("[llm-gateway] 会话预算读数失败（按不可得处理，不阻断）: session={}, err={}",
                    sessionId, e.getMessage(), e);
            return null;
        }
        if (llmQuotaGuard.check(used, budget) == LlmQuotaGuard.Decision.EXCEEDED) {
            return ChatResponse.fail(AiErrorClass.LLM_RATE_LIMITED,
                    "LLM_SESSION_TOKEN_QUOTA_EXCEEDED: 会话 token 预算用尽（used=" + used
                            + ", budget=" + budget + "），本次调用未发起");
        }
        return null;
    }

    /**
     * F06-14 要点 2：LLM 出口的有界退避重试<b>只在网关内部结算</b>（X-22 禁引擎侧绕行）。
     *
     * <p>逐类规则：{@code LLM_TIMEOUT} 指数退避 ≤3；{@code LLM_RATE_LIMITED} 指数退避 ≤3 后
     * 按配置降备用 provider（同属网关内部路由）；{@code GUARDRAIL_DENIED}/{@code GUARDRAIL_FAIL_CLOSED}
     * 与未分类面一律 0 次（护栏态重试等于绕过面）；{@code CONTEXT_OVERFLOW} 不重试（截断降级属
     * F06-09，引擎侧）；{@code PARSE_FAILURE} 的重生成配额属引擎侧 F06-12，网关不代扣。</p>
     *
     * @param callerCap 调用方附加上限（{@code callWithRetry} 参数），与类上限取小，禁放大冻结矩阵
     */
    private ChatResponse callWithPolicy(ChatRequest request, Integer callerCap) {
        int attempts = 0;
        ChatResponse response = attemptOnce(request);
        AiErrorClass errorClass = response.aiErrorClass();

        while (!response.isSuccess() && gatewayOwnedRetry(errorClass)) {
            int bound = callerCap == null
                    ? errorClass.maxRetries()
                    : Math.min(callerCap, errorClass.maxRetries());
            if (attempts >= bound || !errorClass.canRetry(attempts)) {
                break;
            }
            long waitMs = errorClass.backoffMillis(attempts);
            attempts++;
            log.warn("[llm-gateway] 有界退避重试 #{}/{} class={} waitMs={} model={}",
                    attempts, bound, errorClass.name(), waitMs, request.getModel());
            if (!sleepMillis(waitMs)) {
                response = ChatResponse.fail(AiErrorClass.LLM_TIMEOUT, "调用在退避等待中被中断");
                errorClass = AiErrorClass.LLM_TIMEOUT;
                break;
            }
            response = attemptOnce(request);
            errorClass = response.aiErrorClass();
        }

        if (!response.isSuccess() && attempts > 0) {
            response.setRetriesAttempted(attempts);
        }

        if (!response.isSuccess() && errorClass == AiErrorClass.LLM_RATE_LIMITED) {
            ChatResponse degraded = tryFallbackProvider(request, response);
            if (degraded != null) {
                degraded.setRetriesAttempted(attempts);
                return degraded;
            }
        }
        return response;
    }

    /**
     * 传输面重试是否归本网关结算（F06-14 要点 2 的<b>不叠加</b>约束）。
     *
     * <p>{@code PARSE_FAILURE} 的重生成配额属引擎侧 F06-12（与引用后校验共用 ≤2），网关若再代扣
     * 一次就把配额翻倍；{@code CONTEXT_OVERFLOW} 走截断降级（F06-09 引擎侧）、
     * {@code TOOL_BACKEND_ERROR} 是工具下游面 —— 三者网关一律 0 次重试，直接原样上浮分类。</p>
     */
    private static boolean gatewayOwnedRetry(AiErrorClass errorClass) {
        return errorClass == AiErrorClass.LLM_TIMEOUT || errorClass == AiErrorClass.LLM_RATE_LIMITED;
    }

    /**
     * 备用 provider 降级（F06-14 要点 2 + T-4.6 有序链，2026-12-01）。
     *
     * <p>触发面不变：仅 {@code LLM_RATE_LIMITED}（{@link AiErrorClass#fallbackAllowed()}
     * 唯一为 true 的类，冻结矩阵不改）。T-4.6 把单值 {@code fallback-model} 扩展为
     * <b>有序链</b> {@code llm.gateway.fallback-chain}：按序逐级尝试，首个成功即止；
     * 未配置链时回退到旧单值语义（兼容）。每级切换留痕（WARN 日志 + 响应
     * {@code fallbackProviderUsed}）。代码内禁兜底链常量。</p>
     */
    private ChatResponse tryFallbackProvider(ChatRequest request, ChatResponse rateLimited) {
        List<String> chain = resolveFallbackChain(request.getModel());
        if (chain.isEmpty()) {
            log.warn("[llm-gateway] 限流且未配置备用 provider（llm.gateway.fallback-chain / fallback-model），按原失败返回: model={}",
                    request.getModel());
            return null;
        }
        for (int i = 0; i < chain.size(); i++) {
            String target = chain.get(i);
            ChatResponse degraded = attemptOnce(request.copyWithModel(target));
            if (degraded.isSuccess()) {
                degraded.setFallbackProviderUsed(true);
                log.warn("[llm-gateway] 限流降级备用 provider 成功（网关内部路由，引擎侧无感）: from={} to={} step={}/{}",
                        request.getModel(), target, i + 1, chain.size());
                return degraded;
            }
            log.error("[llm-gateway] 限流降级第 {}/{} 级仍失败，继续下一级: from={} to={} class={}",
                    i + 1, chain.size(), request.getModel(), target, degraded.getErrorClass());
        }
        return null;
    }

    /**
     * 解析有序回退链：{@code fallback-chain}（逗号分隔，去空去重、排除请求自身模型）；
     * 未配置时退回 {@code fallback-model} 单值（兼容旧配置）。
     */
    private List<String> resolveFallbackChain(String requestModel) {
        if (llmGatewayProperties == null) {
            return List.of();
        }
        String chainRaw = llmGatewayProperties.getGateway().getFallbackChain();
        String single = llmGatewayProperties.getGateway().getFallbackModel();
        List<String> out = new ArrayList<>();
        String source = chainRaw != null && !chainRaw.isBlank() ? chainRaw : single;
        if (source == null || source.isBlank()) {
            return out;
        }
        for (String part : source.split(",")) {
            String m = part.trim();
            if (!m.isEmpty() && !m.equals(requestModel) && !out.contains(m)) {
                out.add(m);
            }
        }
        return out;
    }

    /** 退避等待；被中断返回 false（调用方必须把它当失败处理，禁静默继续）。 */
    private static boolean sleepMillis(long waitMs) {
        if (waitMs <= 0) {
            return true;
        }
        try {
            TimeUnit.MILLISECONDS.sleep(waitMs);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * 单次 provider 调用（无重试）。护栏态与非护栏失败均带 {@link AiErrorClass} 分类返回。
     */
    private ChatResponse attemptOnce(ChatRequest request) {
        return attemptOnce(request, null);
    }

    /**
     * 单次 provider 调用（无重试）；{@code onDelta} 非空时走流式传输并实时回吐正文增量。
     */
    private ChatResponse attemptOnce(ChatRequest request, java.util.function.Consumer<String> onDelta) {
        // 获取 config
        String provider = detectProvider(request.getModel());
        Boolean stream = request.getStream() != null && request.getStream();

        // 构造 LLMConfig (从 request 中提取, 用于 resolveBaseUrl)
        LLMConfig config = new LLMConfig();
        config.setProvider(provider);
        config.setModel(request.getModel());

        String baseUrl = resolveBaseUrl(config);

        // 增量回调意味着必须走流式传输（与原 stream 标志取或）
        boolean streaming = stream || onDelta != null;

        // 构建请求体
        String requestBodyJson;
        try {
            requestBodyJson = buildRequestBody(request, streaming);
        } catch (JsonProcessingException e) {
            log.error("Failed to build request body JSON", e);
            return ChatResponse.fail(AiErrorClass.INVALID_ARGUMENT, "请求体序列化失败");
        }

        // ── H10-T1 (PMO-74 N14 / 铁律 §2.4)：密钥一律服务端经 security-engine 密钥服务解析 ──
        // 调用方自报的明文 apiKey 不信任：出现即 warn + 忽略（默认 DENY，不回退明文）。
        String caller = request.getCallerId() != null && !request.getCallerId().isBlank()
                ? request.getCallerId() : "service:llm-gateway";
        @SuppressWarnings("deprecation")
        String clientSuppliedKey = request.getApiKey();
        if (clientSuppliedKey != null && !clientSuppliedKey.isBlank()) {
            log.warn("[llm-gateway] 忽略调用方自报明文 apiKey（PMO-74 N14 VG-7 越权入参，服务端不消费）: caller={}, model={}",
                    caller, request.getModel());
        }

        // ABAC 裁决（三态分面，#142/B4-3e-14：DENY＝策略拒绝／UNEVALUATED＝护栏没说话，两者码面必异）
        Verdict abacVerdict = abacVerdictForLlmCall(caller, provider, request.getModel());
        if (abacVerdict != Verdict.ALLOW) {
            return ChatResponse.fail(guardrailErrorClassFor(abacVerdict),
                    guardrailReasonFor(abacVerdict, "LLM"));
        }

        String apiKey = resolveProviderApiKey(request.getApiKeyRef(), caller,
                provider + ":" + request.getModel());
        if (apiKey == null) {
            return ChatResponse.fail(AiErrorClass.GUARDRAIL_FAIL_CLOSED,
                    "LLM 调用被拒绝：未取得 security-engine 密钥服务下发的 provider 密钥"
                            + "（默认 DENY — 不放行直连、不回退明文，详见 server 日志）");
        }

        if (streaming) {
            long streamStart = System.currentTimeMillis();
            ChatResponse response = callStreaming(baseUrl, apiKey, requestBodyJson, onDelta);
            meterUsage(request, caller, provider, response, System.currentTimeMillis() - streamStart);
            return response;
        } else {
            long callStart = System.currentTimeMillis();
            ChatResponse response = callNonStreaming(baseUrl, apiKey, requestBodyJson);
            meterUsage(request, caller, provider, response, System.currentTimeMillis() - callStart);
            return response;
        }
    }

    @Override
    public ChatResponse callStream(ChatRequest request, java.util.function.Consumer<String> onDelta) {
        if (request == null) {
            return ChatResponse.fail(AiErrorClass.INVALID_ARGUMENT, "请求为空");
        }
        if (onDelta == null) {
            return call(request);
        }
        request.setStream(true);
        // 增量已外发时禁网关重试（重放正文会重复）；单次尝试，分类原样上浮
        return attemptOnce(request, onDelta);
    }


    /**
     * 计量点转引（F06-07 要点 1：响应返回前记账，恰一条 {@code LLM_USAGE}）。
     * 计量自身异常绝不影响已发生的模型调用结果，但必须 ERROR 留痕。
     */
    private void meterUsage(ChatRequest request, String caller, String provider,
                            ChatResponse response, long latencyMs) {
        if (llmUsageMeter == null) {
            log.error("[llm-gateway] LlmUsageMeter 未装配 — 本次调用未计量（LLM_USAGE 缺失、"
                    + "会话配额读数会偏小，禁静默）: caller={}, provider={}, model={}",
                    caller, provider, request.getModel());
            return;
        }
        try {
            llmUsageMeter.meterChat(request, caller, provider, response, latencyMs);
        } catch (Exception e) {
            log.error("[llm-gateway] 计量异常（不翻转调用结果，但必须留痕）: caller={}, model={}, err={}",
                    caller, request.getModel(), e.getMessage(), e);
        }
    }

    @Override
    public long sessionTokenUsage(String sessionId) {
        if (llmUsageMeter == null) {
            log.error("[llm-gateway] LlmUsageMeter 未装配 — 会话用量读数按不可得处理: session={}", sessionId);
            return 0L;
        }
        return llmUsageMeter.sessionTokenUsage(sessionId);
    }

    /**
     * 模型上下文上限（详细设计-06 F06-09 要点 1）—— 只读 {@code llm.models.*} 目录，
     * 目录外模型回落 {@code default-context-limit}；两者皆不可用（属性缺失或 {@code <=0}）时
     * 返回 {@link ModelLimit#unavailable}，<b>不</b>在本网关兜底任何常量。
     */
    @Override
    public ModelLimit modelContextLimit(String model) {
        if (llmGatewayProperties == null) {
            return ModelLimit.unavailable(model);
        }
        LLMGatewayProperties.Models catalog = llmGatewayProperties.getModels();
        String key = model == null ? null : model.trim();
        if (key != null && !key.isEmpty()) {
            LLMGatewayProperties.Model entry = catalog.getCatalog().get(key);
            if (entry == null && key.contains("/")) {
                // 目录以 provider 侧短名登记（deepseek-chat），调用方可能带前缀（deepseek/deepseek-chat）
                entry = catalog.getCatalog().get(key.substring(key.lastIndexOf('/') + 1));
            }
            if (entry != null && entry.getContextLimit() > 0) {
                return new ModelLimit(model, entry.getContextLimit(), true, true);
            }
        }
        int fallback = catalog.getDefaultContextLimit();
        if (fallback > 0) {
            return new ModelLimit(model, fallback, false, true);
        }
        return ModelLimit.unavailable(model);
    }

    /**
     * 模型目录只读展开（#146x／契约 #17 {@code listLlmModels} 供数单源）——按 {@code llm.models.catalog}
     * 的登记序逐项展开，<b>不</b>追加 {@code default-context-limit}（那是「按键查」的兜底腿，
     * 全量展开若把兜底值当模型行回显＝造出不存在的模型），也<b>不</b>补任何目录外常量。
     *
     * <p>属性未装配或目录为空 ⇒ 空列表；「不可得」由消费方显式回显成 501，本网关不折叠。</p>
     */
    @Override
    public List<ModelLimit> modelCatalog() {
        if (llmGatewayProperties == null) {
            log.warn("[llm-gateway] LLMGatewayProperties 未装配 — 模型目录读数按不可得处理（空列表，由消费方显式 501）");
            return List.of();
        }
        LLMGatewayProperties.Models catalog = llmGatewayProperties.getModels();
        if (catalog == null || catalog.getCatalog() == null || catalog.getCatalog().isEmpty()) {
            log.warn("[llm-gateway] llm.models.catalog 未配置或为空 — 模型目录读数按不可得处理（空列表）");
            return List.of();
        }
        List<ModelLimit> rows = new ArrayList<>(catalog.getCatalog().size());
        for (Map.Entry<String, LLMGatewayProperties.Model> entry : catalog.getCatalog().entrySet()) {
            String key = entry.getKey();
            int limit = entry.getValue() == null ? 0 : entry.getValue().getContextLimit();
            rows.add(new ModelLimit(key, limit, true, limit > 0));
        }
        return rows;
    }

    @Override
    public ChatResponse callWithRetry(ChatRequest request, int maxRetries) {
        return callWithPolicy(request, Math.max(0, maxRetries));
    }

    @Override
    public EmbeddingResponse embed(EmbeddingRequest request) {
        if (request == null) {
            return EmbeddingResponse.fail("request null");
        }
        String model = request.getModel();
        if ((model == null || model.isEmpty()) && llmGatewayProperties != null) {
            model = llmGatewayProperties.getEngine().getEmbeddingModel();
        }
        if (model == null || model.isEmpty()) {
            model = "text-embedding-3-small";
        }
        String provider = request.getProvider();
        if (provider == null || provider.isEmpty()) {
            provider = detectProvider(model);
        }
        LLMConfig cfg = new LLMConfig();
        cfg.setProvider(provider);
        cfg.setModel(model);
        String baseUrl = resolveBaseUrl(cfg);

        String[] inputs;
        if (request.getTexts() != null && request.getTexts().length > 0) {
            inputs = request.getTexts();
        } else if (request.getInput() != null && !request.getInput().isEmpty()) {
            inputs = new String[] { request.getInput() };
        } else {
            return EmbeddingResponse.fail("既无 input 也无 texts");
        }

        String body;
        try {
            body = buildEmbeddingRequestBody(model, inputs);
        } catch (JsonProcessingException e) {
            log.error("Failed to build embedding body JSON: {}", e.getMessage(), e);
            return EmbeddingResponse.fail("serialize fail: " + e.getMessage());
        }
        log.debug("LLM embed -> {} model={} provider={} n={}", baseUrl, model, provider, inputs.length);
        // 密钥与 chat 同闸（PMO-74 N14）：只经 security-engine 密钥服务取，取不到默认 DENY
        String embedCaller = request.getCallerId() != null && !request.getCallerId().isBlank()
                ? request.getCallerId() : "service:llm-gateway";
        Verdict embedVerdict = abacVerdictForLlmCall(embedCaller, provider, model);
        if (embedVerdict != Verdict.ALLOW) {
            return EmbeddingResponse.fail(guardrailReasonFor(embedVerdict, "embedding"));
        }
        String embedApiKey = resolveProviderApiKey(request.getApiKeyRef(), embedCaller,
                provider + ":" + model);
        if (embedApiKey == null) {
            return EmbeddingResponse.fail("embedding 调用被拒绝：未取得 security-engine 密钥（默认 DENY，不放行直连）");
        }
        return callEmbeddingNonStreaming(baseUrl, embedApiKey, body, model);
    }

    @Override
    public boolean isAvailable(LLMConfig config) {
        String baseUrl = resolveBaseUrl(config);
        String modelsUrl = baseUrl + "/models";

        // 健康探测同样只允许使用 security-engine 解析出的密钥（PMO-74 N14）；
        // 取不到密钥 → 视为不可用（默认 DENY，绝不用调用方明文密钥或空 Bearer 试探）。
        @SuppressWarnings("deprecation")
        String legacyPlainKey = config.getApiKey();
        if (legacyPlainKey != null && !legacyPlainKey.isBlank()) {
            log.warn("[llm-gateway] isAvailable: 忽略调用方自报明文 apiKey（PMO-74 N14）: provider={}",
                    config.getProvider());
        }
        String probeKey = resolveProviderApiKey(config.getApiKeyRef(), "service:llm-gateway-probe",
                "probe:" + config.getProvider());
        if (probeKey == null) {
            providerStatusCache.put(config.getProvider() != null ? config.getProvider() : "unknown",
                    Map.of("status", "denied_no_secret", "baseUrl", baseUrl));
            return false;
        }

        Request request = new Request.Builder()
                .url(modelsUrl)
                .header("Authorization", "Bearer " + probeKey)
                .header("Accept", "application/json")
                .header(EcosTraceContext.HEADER_REQUEST_ID, EcosTraceContext.currentTraceId())
                .get()
                .build();

        try (Response response = okHttpClient.newCall(request).execute()) {
            boolean available = response.isSuccessful();
            if (available) {
                providerStatusCache.put(config.getProvider() != null ? config.getProvider() : "unknown",
                        Map.of("status", "available", "baseUrl", baseUrl));
            } else {
                providerStatusCache.put(config.getProvider() != null ? config.getProvider() : "unknown",
                        Map.of("status", "unavailable", "httpCode", response.code(), "baseUrl", baseUrl));
            }
            return available;
        } catch (IOException e) {
            log.warn("Provider [{}] at [{}] is unavailable: {}", config.getProvider(), baseUrl, e.getMessage());
            providerStatusCache.put(config.getProvider() != null ? config.getProvider() : "unknown",
                    Map.of("status", "unreachable", "error", e.getMessage(), "baseUrl", baseUrl));
            return false;
        }
    }

    @Override
    public Map<String, Object> getProviderStatus() {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : DEFAULT_BASE_URLS.entrySet()) {
            Object status = providerStatusCache.getOrDefault(entry.getKey(),
                    Map.of("status", "unknown", "baseUrl", entry.getValue()));
            result.put(entry.getKey(), status);
        }
        return result;
    }

    // ── 私有方法 ──

    /**
     * H10-T1（PMO-74 N14 / 铁律 §2.4#6）— provider 密钥解析统一闸口。
     *
     * <p>解析链：调用方显式 {@code apiKeyRef} → 服务端配置
     * {@code llm.gateway.default-api-key-ref}（两者均为<b>引用</b>，非明文）→
     * security-engine 密钥服务（{@code SecurityEngineBridge} → ISecretService /
     * IDataEncryptionService）。</p>
     *
     * <p>🔴 fail-closed：桥未装配 / security-engine 不可用 / 引用为空 / 解析失败 →
     * 返回 null（调用方必须拒绝外发），并 {@code log.warn} + ecos.audit 留痕；
     * <b>绝不回退到调用方自报明文密钥</b>。</p>
     *
     * @return 明文密钥（仅供当场拼 Authorization 头，不落日志）；null = 拒绝
     */
    private String resolveProviderApiKey(String explicitRef, String caller, String resourceDesc) {
        if (securityEngineBridge == null) {
            log.warn("[llm-gateway] SecurityEngineBridge 未装配 — security-engine 不可用，密钥无法取得，默认 DENY（不回退明文、不放行直连）: caller={}, resource={}",
                    caller, resourceDesc);
            return null;
        }
        String ref = explicitRef;
        if ((ref == null || ref.isBlank()) && llmGatewayProperties != null) {
            ref = llmGatewayProperties.getGateway().getDefaultApiKeyRef();
        }
        if (ref == null || ref.isBlank()) {
            log.warn("[llm-gateway] 未配置 apiKeyRef（请求级与 llm.gateway.default-api-key-ref 均为空）— 默认 DENY，不回退明文: caller={}, resource={}",
                    caller, resourceDesc);
            securityEngineBridge.audit(caller, "LLM_APIKEY_DENY_NO_REF", resourceDesc, "DENIED");
            return null;
        }
        String key = securityEngineBridge.resolveSecret(ref, caller);
        if (key == null) {
            securityEngineBridge.audit(caller, "LLM_APIKEY_DENY_RESOLUTION_FAILED",
                    resourceDesc + " ref=" + SecurityEngineBridge.maskRef(ref), "DENIED");
            return null;
        }
        securityEngineBridge.audit(caller, "LLM_APIKEY_RESOLVED",
                resourceDesc + " ref=" + SecurityEngineBridge.maskRef(ref), "SUCCESS");
        return key;
    }

    /**
     * LLM 调用前 ABAC 裁决（铁律 §2.4#4，F06-05 要点 4：<b>无降级开关</b>）。
     *
     * <p><b>#142/B4-3e-14（差距 D-B4-44 末腿）</b>：收口前本方法把桥侧三态折成布尔
     * （{@code allow ? "ALLOW" : "DENY"} 进审计、调用方一律报"未放行"），于是
     * 「护栏没说话」（桥未装配／寻址失败／底座缺席／非 2xx／不可解析／调用异常）与
     * 「策略说不行」在 LLM 出口同值，违 §4.7.2「不可用 ≠ 无权限」。现在三态原样外传，
     * 由 {@link #guardrailErrorClassFor}／{@link #guardrailReasonFor} 分态落码面；
     * 审计结果位同样记 {@link Verdict} 原文，禁在此折叠。</p>
     *
     * <p>fail-closed 不变：只有 {@link Verdict#ALLOW} 才放行，其余一律拒绝外发。</p>
     */
    private Verdict abacVerdictForLlmCall(String caller, String provider, String model) {
        if (securityEngineBridge == null) {
            log.warn("[llm-gateway] SecurityEngineBridge 未装配 — 护栏未参与裁决（UNEVALUATED，按 fail-closed 拒绝）: caller={}", caller);
            return Verdict.UNEVALUATED;
        }
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("provider", provider);
        attrs.put("model", model == null ? "" : model);
        String tenantId = null;
        try {
            tenantId = TenantContextHolder.getTenantId();
        } catch (Exception ignored) {
            // 无租户上下文 → 由桥侧回退 default
        }
        Verdict verdict = securityEngineBridge.evaluateVerdict(caller, tenantId, "llm:chat", attrs);
        securityEngineBridge.audit(caller, "LLM_CHAT_ABAC", provider + ":" + model, verdict.name());
        return verdict;
    }

    /**
     * 未放行态 → AI 域错误分类（详细设计-06 §3.2 / §5.5 冻结码表）。
     *
     * <p>DENY＝403 {@link AiErrorClass#GUARDRAIL_DENIED}；UNEVALUATED＝503
     * {@link AiErrorClass#GUARDRAIL_FAIL_CLOSED}（该分类的注释即「护栏不可用
     * （超时/异常/非明确 ALLOW 三态）」）。码面由 {@link AiErrorClass} 单源给出，
     * <b>禁</b>在本类写 {@code ECOS-AI-*} 字面量。</p>
     */
    static AiErrorClass guardrailErrorClassFor(Verdict verdict) {
        return verdict == Verdict.DENY
                ? AiErrorClass.GUARDRAIL_DENIED
                : AiErrorClass.GUARDRAIL_FAIL_CLOSED;
    }

    /**
     * 未放行文案分态（§4.7.2）。
     *
     * <p>DENY 保持收口前的"策略拒绝"文案不变；UNEVALUATED 走不可用语义并带跨域机读码
     * {@link RlsExecutionContract#SEC_UNAVAILABLE_CODE}／
     * {@link RlsExecutionContract#SEC_UNAVAILABLE_HTTP}（与 pipeline／本体／KB 三支同码面）。
     * {@code EmbeddingResponse} 只有 {@code errorMsg} 一栏，码面必须写进文案才可辨态。</p>
     */
    static String guardrailReasonFor(Verdict verdict, String scene) {
        if (verdict == Verdict.DENY) {
            return scene + " 调用被拒绝：security-engine ABAC 裁决未放行（默认 DENY，不降级放行）";
        }
        return scene + " 调用已暂停：security-engine 未给出裁决（"
                + guardrailErrorClassFor(verdict).errorCode() + " HTTP "
                + guardrailErrorClassFor(verdict).httpStatus() + "／"
                + RlsExecutionContract.SEC_UNAVAILABLE_CODE + " HTTP "
                + RlsExecutionContract.SEC_UNAVAILABLE_HTTP + "），"
                + "按 fail-closed 拒绝，非「用户无权限」(§4.7.2 / 铁律 §2.4)";
    }

    /**
     * 从 model 名称检测 provider
     */
    private String detectProvider(String model) {
        if (model == null) return "unknown";
        String m = model.toLowerCase();
        if (m.contains("openrouter") || m.contains("/")) {
            // openrouter 格式通常是 provider/model
            String prefix = model.split("/")[0].toLowerCase();
            if (DEFAULT_BASE_URLS.containsKey(prefix)) {
                return prefix;
            }
            return "openrouter";
        }
        if (m.contains("gpt") || m.contains("o1") || m.contains("o3")) return "openai";
        if (m.contains("deepseek")) return "deepseek";
        if (m.contains("claude")) return "anthropic";
        return "openrouter";
    }

    /**
     * 构建 OpenAI 兼容 /chat/completions 请求体 JSON
     */
    private String buildRequestBody(ChatRequest request, Boolean stream) throws JsonProcessingException {
        String model = request.getModel();
        List<ChatMessage> messages = request.getMessages();
        Double temperature = request.getTemperature();
        Integer maxTokens = request.getMaxTokens();
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", model);

        ArrayNode messagesArray = root.putArray("messages");
        for (ChatMessage msg : messages) {
            ObjectNode msgNode = messagesArray.addObject();
            msgNode.put("role", msg.getRole());
            if (msg.getContent() == null) {
                msgNode.putNull("content");
            } else {
                msgNode.put("content", msg.getContent());
            }
            // 原生 function calling：assistant 侧回传 tool_calls，tool 侧回传 tool_call_id
            if (msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
                msgNode.set("tool_calls", objectMapper.valueToTree(msg.getToolCalls()));
            }
            if (msg.getToolCallId() != null && !msg.getToolCallId().isBlank()) {
                msgNode.put("tool_call_id", msg.getToolCallId());
            }
            if (msg.getName() != null && !msg.getName().isBlank()) {
                msgNode.put("name", msg.getName());
            }
        }

        if (temperature != null) {
            root.put("temperature", temperature);
        }
        if (maxTokens != null) {
            root.put("max_tokens", maxTokens);
        }
        if (stream != null) {
            root.put("stream", stream);
        }
        if (request.getTools() != null && !request.getTools().isEmpty()) {
            root.set("tools", objectMapper.valueToTree(request.getTools()));
            if (request.getToolChoice() != null && !request.getToolChoice().isBlank()) {
                root.put("tool_choice", request.getToolChoice());
            }
        }

        return objectMapper.writeValueAsString(root);
    }

    /**
     * 构建 OpenAI 兼容 /embeddings 请求体 JSON（input 单条:string / 多条:array）
     */
    private String buildEmbeddingRequestBody(String model, String[] inputs) throws JsonProcessingException {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", model);
        if (inputs.length == 1) {
            root.put("input", inputs[0]);
        } else {
            ArrayNode arr = root.putArray("input");
            for (String s : inputs) arr.add(s);
        }
        return objectMapper.writeValueAsString(root);
    }

    /**
     * 非流式 chat 调用
     */
    private ChatResponse callNonStreaming(String baseUrl, String apiKey, String requestBodyJson) {
        String url = baseUrl + "/chat/completions";

        RequestBody body = RequestBody.create(requestBodyJson, MediaType.parse("application/json"));
        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header(EcosTraceContext.HEADER_REQUEST_ID, EcosTraceContext.currentTraceId())
                .post(body)
                .build();

        long startTime = System.currentTimeMillis();

        try (Response response = okHttpClient.newCall(request).execute()) {
            long duration = System.currentTimeMillis() - startTime;

            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("LLM API error: HTTP {} {} | Body: {} | Duration: {}ms",
                        response.code(), response.message(), errorBody, duration);
                return ChatResponse.fail(classifyHttpStatus(response.code(), errorBody),
                        String.format("HTTP %d: %s", response.code(),
                                errorBody.isEmpty() ? response.message() : errorBody));
            }

            String responseBody = response.body() != null ? response.body().string() : "";
            return parseNonStreamingResponse(responseBody);

        } catch (SocketTimeoutException e) {
            log.error("LLM API timed out after {}ms", System.currentTimeMillis() - startTime, e);
            return ChatResponse.fail(AiErrorClass.LLM_TIMEOUT, "provider 连接/读取超时: " + e.getMessage());
        } catch (IOException e) {
            long duration = System.currentTimeMillis() - startTime;
            log.error("LLM API call failed after {}ms: {}", duration, e.getMessage());
            return ChatResponse.fail(AiErrorClass.LLM_TIMEOUT, "IO error: " + e.getMessage());
        }
    }

    /**
     * provider HTTP 状态码 → F06-14 分类（429 限流 / 413 上下文超限 / 5xx 超时族 / 4xx 参数族）。
     *
     * <p>401/403 由 provider 侧密钥问题引起，属配置面，不当作护栏 DENY（护栏语义只归 security-engine），
     * 归入不可重试的 {@code INVALID_ARGUMENT}，文案由调用方按类渲染。</p>
     */
    static AiErrorClass classifyHttpStatus(int status) {
        return classifyHttpStatus(status, null);
    }

    /**
     * 带响应体的分类（2026-11-24 修正「模型不存在被误判成超时」）。
     *
     * <p><b>缺陷原形</b>：OpenAI 兼容网关对「模型名不存在」普遍回 {@code 503 model_not_found}
     * （实测内网 new-api 网关：{@code {"error":{"code":"model_not_found","message":"No available
     * channel for model deepseek-chat ..."}}}）。原实现 {@code status >= 500 → LLM_TIMEOUT}
     * 把这种<b>不可重试的配置错误</b>归成可重试超时族（maxRetries=3 + 指数退避），
     * 结果：白重试 3 次、耗时数秒，最终把「模型名配错」报成 504 超时 —— 真因被彻底掩盖。</p>
     *
     * <p><b>判据</b>：5xx 且响应体明确指示「模型/通道不存在」⇒ {@code INVALID_ARGUMENT}
     * （maxRetries=0，文案原样透出 provider 报错）；其余 5xx 维持 {@code LLM_TIMEOUT}。
     * 只按响应体的<b>结构化错误码/关键字</b>识别，不做模糊猜测。</p>
     */
    static AiErrorClass classifyHttpStatus(int status, String responseBody) {
        if (status == 429) {
            return AiErrorClass.LLM_RATE_LIMITED;
        }
        if (status == 413) {
            return AiErrorClass.CONTEXT_OVERFLOW;
        }
        if (status >= 500 || status == 408) {
            return isModelNotConfigured(responseBody)
                    ? AiErrorClass.INVALID_ARGUMENT
                    : AiErrorClass.LLM_TIMEOUT;
        }
        return AiErrorClass.INVALID_ARGUMENT;
    }

    /**
     * 响应体是否指示「模型/通道不存在」（配置类错误，不可重试）。
     *
     * <p>覆盖两类常见 OpenAI 兼容网关形态：结构化 {@code "code":"model_not_found"}
     * 与文案 {@code No available channel for model X} / {@code model ... does not exist}。</p>
     */
    static boolean isModelNotConfigured(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return false;
        }
        String lower = responseBody.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("model_not_found")
                || lower.contains("model not found")
                || lower.contains("no available channel for model")
                || lower.contains("does not exist")
                || lower.contains("unknown model");
    }

    /**
     * 非流式 embedding 调用 POST {baseUrl}/embeddings
     */
    private EmbeddingResponse callEmbeddingNonStreaming(String baseUrl, String apiKey, String requestBodyJson, String model) {
        Request httpRequest = new Request.Builder()
                .url(baseUrl + "/embeddings")
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header(EcosTraceContext.HEADER_REQUEST_ID, EcosTraceContext.currentTraceId())
                .post(RequestBody.create(requestBodyJson, MediaType.parse("application/json")))
                .build();
        long start = System.currentTimeMillis();
        try (Response response = okHttpClient.newCall(httpRequest).execute()) {
            long elapsed = System.currentTimeMillis() - start;
            if (!response.isSuccessful()) {
                String errBody = response.body() != null ? response.body().string() : "";
                log.warn("Embedding API HTTP error {} after {}ms: {}", response.code(), elapsed, errBody);
                return EmbeddingResponse.fail(String.format("HTTP %d: %s", response.code(), errBody));
            }
            String responseBody = response.body() != null ? response.body().string() : "";
            EmbeddingResponse resp = parseEmbeddingResponse(responseBody, model);
            log.debug("LLM embed OK after {}ms model={} dims={}", elapsed, model,
                    resp.getData().isEmpty() ? 0 : resp.getData().get(0).length);
            return resp;
        } catch (IOException e) {
            log.warn("Embedding API IO error after call to {}: {}", baseUrl, e.getMessage());
            return EmbeddingResponse.fail("IO error: " + e.getMessage());
        }
    }

    /**
     * 解析 OpenAI 兼容 embeddings 响应（OpenAI/DeepSeek: data[].embedding[]）
     */
    private EmbeddingResponse parseEmbeddingResponse(String responseBody, String model) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            if (root.has("error")) {
                JsonNode err = root.get("error");
                String msg = err.isTextual() ? err.asText()
                        : (err.has("message") ? err.get("message").asText() : err.toString());
                return EmbeddingResponse.fail("LLM error: " + msg);
            }
            List<float[]> vectors = new ArrayList<>();
            if (root.has("data") && root.get("data").isArray()) {
                for (JsonNode item : root.get("data")) {
                    if (item.has("embedding") && item.get("embedding").isArray()) {
                        JsonNode emb = item.get("embedding");
                        float[] v = new float[emb.size()];
                        for (int i = 0; i < emb.size(); i++) {
                            v[i] = (float) emb.get(i).asDouble();
                        }
                        vectors.add(v);
                    }
                }
            }
            long tokensInput = 0, tokensTotal = 0;
            if (root.has("usage")) {
                JsonNode usage = root.get("usage");
                tokensInput = usage.has("prompt_tokens") ? usage.get("prompt_tokens").asLong() : 0;
                tokensTotal = usage.has("total_tokens") ? usage.get("total_tokens").asLong() : tokensInput;
            }
            return EmbeddingResponse.ok(vectors, model, tokensInput, tokensTotal);
        } catch (Exception e) {
            log.error("Failed to parse embedding response: {}", e.getMessage(), e);
            return EmbeddingResponse.fail("parse fail: " + e.getMessage());
        }
    }

    /**
     * 流式调用 — 使用 OkHttp SSE
     */
    private ChatResponse callStreaming(String baseUrl, String apiKey, String requestBodyJson,
                                       java.util.function.Consumer<String> onDelta) {
        String url = baseUrl + "/chat/completions";

        RequestBody body = RequestBody.create(requestBodyJson, MediaType.parse("application/json"));
        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header(EcosTraceContext.HEADER_REQUEST_ID, EcosTraceContext.currentTraceId())
                .post(body)
                .build();

        StringBuilder contentBuilder = new StringBuilder();
        AtomicInteger tokensInput = new AtomicInteger(0);
        AtomicInteger tokensOutput = new AtomicInteger(0);
        AtomicBoolean usageSeen = new AtomicBoolean(false);
        AtomicReference<String> modelUsed = new AtomicReference<>("");
        AtomicBoolean success = new AtomicBoolean(false);
        AtomicReference<String> errorMsg = new AtomicReference<>("");
        // 原生工具调用按 index 聚合：id 取首帧，name 取首个非空，arguments 逐帧拼接
        java.util.Map<Integer, java.util.Map<String, Object>> toolCallParts = new java.util.TreeMap<>();
        CountDownLatch latch = new CountDownLatch(1);

        EventSource.Factory factory = EventSources.createFactory(okHttpClient);
        factory.newEventSource(request, new EventSourceListener() {
            @Override
            public void onEvent(EventSource eventSource, String id, String type, String data) {
                if ("[DONE]".equals(data)) {
                    return;
                }
                try {
                    JsonNode node = objectMapper.readTree(data);
                    if (node.has("choices") && node.get("choices").isArray() && node.get("choices").size() > 0) {
                        JsonNode choice = node.get("choices").get(0);
                        JsonNode delta = choice.get("delta");
                        if (delta != null && delta.has("content") && !delta.get("content").isNull()) {
                            String piece = delta.get("content").asText();
                            if (!piece.isEmpty()) {
                                contentBuilder.append(piece);
                                if (onDelta != null) {
                                    try {
                                        onDelta.accept(piece);
                                    } catch (RuntimeException sinkFailure) {
                                        errorMsg.set("delta sink failure: " + sinkFailure.getMessage());
                                        success.set(false);
                                        latch.countDown();
                                        eventSource.cancel();
                                        return;
                                    }
                                }
                            }
                        }
                        if (delta != null && delta.has("tool_calls") && delta.get("tool_calls").isArray()) {
                            for (JsonNode tc : delta.get("tool_calls")) {
                                int idx = tc.has("index") ? tc.get("index").asInt() : 0;
                                java.util.Map<String, Object> part =
                                        toolCallParts.computeIfAbsent(idx, k -> new java.util.LinkedHashMap<>());
                                if (tc.has("id") && !tc.get("id").isNull() && part.get("id") == null) {
                                    part.put("id", tc.get("id").asText());
                                }
                                JsonNode fn = tc.get("function");
                                if (fn != null) {
                                    Object fnPart = part.get("function");
                                    @SuppressWarnings("unchecked")
                                    java.util.Map<String, Object> fnMap = fnPart instanceof java.util.Map
                                            ? (java.util.Map<String, Object>) fnPart
                                            : new java.util.LinkedHashMap<>();
                                    if (fn.has("name") && !fn.get("name").isNull()) {
                                        fnMap.put("name", fn.get("name").asText());
                                    }
                                    if (fn.has("arguments") && !fn.get("arguments").isNull()) {
                                        String prev = fnMap.get("arguments") == null
                                                ? "" : String.valueOf(fnMap.get("arguments"));
                                        fnMap.put("arguments", prev + fn.get("arguments").asText());
                                    }
                                    part.put("function", fnMap);
                                }
                            }
                        }
                        // 记录 finish_reason
                        if (choice.has("finish_reason") && !choice.get("finish_reason").isNull()) {
                            String reason = choice.get("finish_reason").asText();
                            if (!"null".equals(reason)) {
                                success.set(true);
                            }
                        }
                    }
                    // 记录 usage 信息（部分 provider 在流式结束时携带）
                    if (node.has("usage") && !node.get("usage").isNull()) {
                        JsonNode usage = node.get("usage");
                        if (usage.has("prompt_tokens")) {
                            tokensInput.set(usage.get("prompt_tokens").asInt());
                        }
                        if (usage.has("completion_tokens")) {
                            tokensOutput.set(usage.get("completion_tokens").asInt());
                        }
                        usageSeen.set(true);
                    }
                    // 记录 model
                    if (node.has("model") && !node.get("model").isNull()) {
                        modelUsed.set(node.get("model").asText());
                    }
                } catch (Exception e) {
                    log.warn("Failed to parse SSE data: {}", data, e);
                }
            }

            @Override
            public void onFailure(EventSource eventSource, Throwable t, Response response) {
                String error = t != null ? t.getMessage() : "Unknown error";
                if (response != null) {
                    error = "HTTP " + response.code() + ": " + error;
                }
                errorMsg.set(error);
                success.set(false);
                latch.countDown();
            }

            @Override
            public void onOpen(EventSource eventSource, Response response) {
                // 连接已建立
            }

            @Override
            public void onClosed(EventSource eventSource) {
                success.compareAndSet(false, true);
                latch.countDown();
            }
        });

        try {
            boolean completed = latch.await(600, TimeUnit.SECONDS); // 最长等待 10 分钟
            if (!completed) {
                return ChatResponse.fail(AiErrorClass.LLM_TIMEOUT, "Streaming request timed out after 600s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ChatResponse.fail(AiErrorClass.LLM_TIMEOUT, "Streaming interrupted");
        }

        if (success.get()) {
            String modelStr = modelUsed.get();
            if (modelStr.isEmpty()) modelStr = "unknown";
            ChatResponse ok = ChatResponse.ok(contentBuilder.toString(),
                    tokensInput.get(), tokensOutput.get(), modelStr);
            ok.setUsageReported(usageSeen.get());
            if (!toolCallParts.isEmpty()) {
                java.util.List<java.util.Map<String, Object>> calls = new java.util.ArrayList<>();
                for (java.util.Map<String, Object> part : toolCallParts.values()) {
                    java.util.Map<String, Object> call = new java.util.LinkedHashMap<>();
                    call.put("id", part.get("id") == null ? "call_stream" : part.get("id"));
                    call.put("type", "function");
                    call.put("function", part.get("function"));
                    calls.add(call);
                }
                ok.setToolCalls(calls);
            }
            return ok;
        } else {
            return ChatResponse.fail(AiErrorClass.PARSE_FAILURE, errorMsg.get());
        }
    }

    /**
     * 解析非流式响应 JSON
     */
    private ChatResponse parseNonStreamingResponse(String responseBody) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);

            if (root.has("error") && !root.get("error").isNull()) {
                JsonNode errorNode = root.get("error");
                String errorMsg = errorNode.has("message") ? errorNode.get("message").asText() : responseBody;
                return ChatResponse.fail(AiErrorClass.PARSE_FAILURE, errorMsg);
            }

            String content = "";
            java.util.List<java.util.Map<String, Object>> toolCalls = new java.util.ArrayList<>();
            if (root.has("choices") && root.get("choices").isArray() && root.get("choices").size() > 0) {
                JsonNode choice = root.get("choices").get(0);
                JsonNode message = choice.get("message");
                if (message != null && message.has("content") && !message.get("content").isNull()) {
                    content = message.get("content").asText();
                }
                if (message != null && message.has("tool_calls") && message.get("tool_calls").isArray()) {
                    for (JsonNode tc : message.get("tool_calls")) {
                        java.util.Map<String, Object> call = new java.util.LinkedHashMap<>();
                        call.put("id", tc.has("id") && !tc.get("id").isNull() ? tc.get("id").asText() : "call");
                        call.put("type", "function");
                        JsonNode fn = tc.get("function");
                        if (fn != null) {
                            java.util.Map<String, Object> fnMap = new java.util.LinkedHashMap<>();
                            fnMap.put("name", fn.has("name") && !fn.get("name").isNull() ? fn.get("name").asText() : null);
                            fnMap.put("arguments", fn.has("arguments") && !fn.get("arguments").isNull()
                                    ? fn.get("arguments").asText() : "{}");
                            call.put("function", fnMap);
                        }
                        toolCalls.add(call);
                    }
                }
            }

            int tokensInput = 0;
            int tokensOutput = 0;
            boolean usageReported = root.has("usage") && !root.get("usage").isNull();
            if (usageReported) {
                JsonNode usage = root.get("usage");
                tokensInput = usage.has("prompt_tokens") ? usage.get("prompt_tokens").asInt() : 0;
                tokensOutput = usage.has("completion_tokens") ? usage.get("completion_tokens").asInt() : 0;
            }

            String model = root.has("model") && !root.get("model").isNull()
                    ? root.get("model").asText() : "unknown";

            ChatResponse ok = ChatResponse.ok(content, tokensInput, tokensOutput, model);
            ok.setUsageReported(usageReported);
            if (!toolCalls.isEmpty()) {
                ok.setToolCalls(toolCalls);
            }
            return ok;

        } catch (Exception e) {
            log.error("Failed to parse LLM response: {}", responseBody, e);
            return ChatResponse.fail(AiErrorClass.PARSE_FAILURE, "Failed to parse response: " + e.getMessage());
        }
    }
}
