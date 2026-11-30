package com.chinacreator.gzcm.engine.cognitive2.service.forecast;

import com.chinacreator.gzcm.engine.cognitive2.service.calc.DeterministicForecastCalculator;
import com.chinacreator.gzcm.runtime.access.endpoint.ServiceEndpointResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #8（2026-11-28）：写通道跨 JVM 调用必须中继调用方凭证。
 *
 * <p>此前 {@code ForecastArtifactWriteChannel} 只设 Content-Type，跨 JVM 调
 * gateway/data-engine 无凭证 ⇒ 401→504（演练 §五 #8）。本测试用
 * {@link MockRestServiceServer} 捕获真实出站请求头，验证：</p>
 * <ol>
 *   <li>有入站请求上下文 ⇒ 出站带 {@code Authorization}（逐字，不升权）；</li>
 *   <li>无上下文（异步/定时线程）⇒ 不加头，交被调方 fail-closed（不伪造主语）。</li>
 * </ol>
 */
class ForecastArtifactWriteChannelCredentialRelayTest {

    private static final String BASE = "http://localhost:8080";

    private ForecastArtifactWriteChannel newChannel(RestTemplate rt) {
        ServiceEndpointResolver resolver = mock(ServiceEndpointResolver.class);
        when(resolver.resolve(eq("datanet"), any())).thenReturn(Optional.of(BASE));
        return new ForecastArtifactWriteChannel(rt, resolver);
    }

    private static DeterministicForecastCalculator.Artifact artifact() {
        return new DeterministicForecastCalculator.Artifact(
                "run-1", "idem-1", "hash-1", new byte[]{1},
                List.of(Map.of("k", "v")));
    }

    /** 捕获出站请求头的拦截器（不依赖 hamcrest/MockRestServiceServer）。 */
    private static RestTemplate capturing(AtomicReference<HttpHeaders> captured) {
        RestTemplate rt = new RestTemplate();
        List<ClientHttpRequestInterceptor> interceptors = new ArrayList<>(rt.getInterceptors());
        interceptors.add((org.springframework.http.HttpRequest request, byte[] body,
                          ClientHttpRequestExecution execution) -> {
            captured.set(request.getHeaders());
            return execution.execute(request, body);
        });
        // 用 JDK 的 SimpleClientHttpRequestFactory + 本地 stub 不可行（要起服务），
        // 改为在拦截器后追加一个短路拦截器，直接改成返回可解析的响应：改用 ClientHttpRequestFactory 替身
        rt.setInterceptors(interceptors);
        rt.setRequestFactory((uri, httpMethod) -> new org.springframework.http.client.ClientHttpRequest() {
            private final HttpHeaders headers = new HttpHeaders();
            private final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();

            @Override
            public org.springframework.http.HttpMethod getMethod() {
                return httpMethod;
            }

            @Override
            public java.net.URI getURI() {
                return uri;
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }

            @Override
            public java.io.OutputStream getBody() {
                return out;
            }

            @Override
            public ClientHttpResponse execute() throws IOException {
                captured.set(new HttpHeaders());
                headers.forEach((k, v) -> captured.get().put(k, v));
                MockClientHttpResponse resp = new MockClientHttpResponse(
                        "{\"code\":0,\"message\":\"ok\",\"data\":{\"writeId\":\"w-x\",\"declared\":true,\"idempotentReplay\":false}}".getBytes(),
                        HttpStatus.OK);
                resp.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                return resp;
            }
        });
        return rt;
    }

    @Test
    @DisplayName("#8：请求线程有凭证 ⇒ 出站带 Authorization（逐字中继）")
    void relaysAuthorizationFromRequestThread() {
        AtomicReference<HttpHeaders> captured = new AtomicReference<>();
        MockHttpServletRequest inbound = new MockHttpServletRequest();
        inbound.addHeader("Authorization", "Bearer test-token-123");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));
        try {
            ForecastArtifactWriteChannel.WriteAck ack =
                    newChannel(capturing(captured)).submit(artifact(), "sc-1", "BASELINE", "trace-1");
            assertNotNull(ack);
            assertEquals("Bearer test-token-123",
                    captured.get().getFirst("Authorization"),
                    "#8：写通道出站必须带调用方 Authorization");
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    @DisplayName("#8：无请求上下文 ⇒ 不加 Authorization（不伪造主语）")
    void omitsAuthorizationWithoutContext() {
        AtomicReference<HttpHeaders> captured = new AtomicReference<>();
        RequestContextHolder.resetRequestAttributes();
        ForecastArtifactWriteChannel.WriteAck ack =
                newChannel(capturing(captured)).submit(artifact(), "sc-1", "BASELINE", "trace-1");
        assertNotNull(ack);
        assertNull(captured.get().getFirst("Authorization"),
                "#8：无上下文时不得凭空造凭证");
    }
}
