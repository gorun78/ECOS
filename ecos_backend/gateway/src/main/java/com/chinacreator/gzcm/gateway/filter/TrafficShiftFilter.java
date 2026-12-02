package com.chinacreator.gzcm.gateway.filter;

import com.chinacreator.gzcm.gateway.traffic.DomainTrafficShift;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.Order;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 域级灰度切流过滤器（T-5.5，2026-12-01；REQ-C7）。
 *
 * <p>对已注册域（{@link DomainTrafficShift#registeredPrefixes()}）的请求：
 * 判定 stable/canary 通道 → 响应头 {@code X-ECOS-Traffic: stable|canary} 留痕 →
 * 按响应状态累计错误数。未注册任何域时整滤器直通（零行为变化）。</p>
 *
 * <p>排位在 SecurityHeaders 之后、版本重写之前（只观测不改写路径）。</p>
 *
 * @license Apache-2.0
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 35)
public class TrafficShiftFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(TrafficShiftFilter.class);

    private final ObjectProvider<DomainTrafficShift> shiftProvider;

    public TrafficShiftFilter(ObjectProvider<DomainTrafficShift> shiftProvider) {
        this.shiftProvider = shiftProvider;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {
        DomainTrafficShift shift = shiftProvider.getIfAvailable();
        if (shift == null || shift.registeredPrefixes().isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        String prefix = shift.matchPrefix(path);
        if (prefix == null) {
            filterChain.doFilter(request, response);
            return;
        }
        String subject = request.getHeader("X-User-Id");
        boolean canary = shift.isCanary(prefix, subject);
        response.setHeader("X-ECOS-Traffic", canary ? "canary" : "stable");
        boolean error = false;
        try {
            filterChain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException e) {
            error = true;
            throw e;
        } finally {
            if (response.getStatus() >= 500) {
                error = true;
            }
            shift.record(prefix, canary, error);
            log.debug("[traffic-shift] {} {} => {}（status={}）", prefix, path,
                    canary ? "canary" : "stable", response.getStatus());
        }
    }
}
