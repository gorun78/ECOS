package com.chinacreator.gzcm.gateway.traffic;

import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * 域级灰度切流 + 一键回退（T-5.5，2026-12-01；REQ-C7）。
 *
 * <p><b>模型</b>：每个「域」= 一个路径前缀（如 {@code /api/v1/pipeline/}）；每域维护
 * {@code percent}（0~100 灰度比例）与 {@code allowlist}（主体白名单，先于百分比生效）。
 * 请求命中 canary 即计 canary，否则计 stable。</p>
 *
 * <p><b>切流演练</b>：{@link #setPercent} 0→10→100 即灰度→全量；{@link #rollback}
 * 一键回退（percent=0 + 清空白名单），并留痕（rollbackCount 与最近操作时间）。</p>
 *
 * <p><b>A2 错误率</b>：每域分别累计 stable/canary 的请求数与错误数，切流前后各自可读，
 * 便于对比「错误率与切流前持平」。</p>
 *
 * <p><b>纪律</b>：未注册的域 = 不切流（compact 放行 + stable 计数不变）；本类进程内态
 * （单 JAR 网关部署，重启回落默认 = 全 stable，即「回退即默认」，天然可回退）。</p>
 *
 * @license Apache-2.0
 */
@Component
public class DomainTrafficShift {

    private static final Logger log = LoggerFactory.getLogger(DomainTrafficShift.class);

    /** 单域状态。 */
    public static final class Channel {
        public volatile int percent = 0;
        public final Set<String> allowlist = new LinkedHashSet<>();
        public final LongAdder stableRequests = new LongAdder();
        public final LongAdder stableErrors = new LongAdder();
        public final LongAdder canaryRequests = new LongAdder();
        public final LongAdder canaryErrors = new LongAdder();
        public volatile long lastShiftAt = 0L;
        public volatile int rollbackCount = 0;
    }

    private final Map<String, Channel> channels = new ConcurrentHashMap<>();

    /**
     * T-5.5：首个切流域预注册 = {@code /api/v1/pipeline/}（只读、幂等、smoke 已覆盖，
     * 最小风险域）。默认 percent=0 = 全 stable（回退即默认）。
     */
    @PostConstruct
    public void initFirstDomain() {
        register("/api/v1/pipeline/");
    }

    /** 注册域（幂等；默认 percent=0 = 全 stable）。 */
    public Channel register(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            throw new IllegalArgumentException("traffic shift prefix 不能为空");
        }
        String key = normalize(prefix);
        return channels.computeIfAbsent(key, k -> {
            Channel c = new Channel();
            log.info("[traffic-shift] 注册域 {}（默认 0% canary）", k);
            return c;
        });
    }

    /** 设定灰度比例（0~100）。 */
    public void setPercent(String prefix, int percent) {
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("percent 必须在 0~100");
        }
        Channel c = register(prefix);
        c.percent = percent;
        c.lastShiftAt = System.currentTimeMillis();
        log.warn("[traffic-shift] {} percent={}%（灰度变更留痕）", normalize(prefix), percent);
    }

    /** 白名单加入/移除（先于百分比生效）。 */
    public void allow(String prefix, String subject, boolean allow) {
        Channel c = register(prefix);
        String s = subject == null ? "" : subject.trim();
        if (s.isEmpty()) {
            return;
        }
        if (allow) {
            c.allowlist.add(s);
        } else {
            c.allowlist.remove(s);
        }
        c.lastShiftAt = System.currentTimeMillis();
    }

    /** 一键回退：percent=0 + 清空白名单，并计数留痕（A3）。 */
    public void rollback(String prefix) {
        Channel c = register(prefix);
        c.percent = 0;
        c.allowlist.clear();
        c.rollbackCount++;
        c.lastShiftAt = System.currentTimeMillis();
        log.warn("[traffic-shift] {} 已一键回退（percent=0、白名单清空，rollbackCount={}）",
                normalize(prefix), c.rollbackCount);
    }

    /**
     * 判断本次请求是否走 canary。
     *
     * @param subject 主体（用户 id；null 时只用百分比）
     */
    public boolean isCanary(String prefix, String subject) {
        Channel c = channels.get(normalize(prefix));
        if (c == null) {
            return false; // 未注册域不切流
        }
        if (subject != null && !subject.isBlank() && c.allowlist.contains(subject.trim())) {
            return true;
        }
        int p = c.percent;
        if (p <= 0) {
            return false;
        }
        if (p >= 100) {
            return true;
        }
        // 稳定哈希（同主体同域恒同侧，禁随机抖动）
        String key = subject == null || subject.isBlank() ? "anonymous" : subject.trim();
        int h = Math.abs((normalize(prefix) + "|" + key).hashCode());
        return (h % 100) < p;
    }

    /** 命中域前缀（最长匹配）。未命中返回 null。 */
    public String matchPrefix(String path) {
        if (path == null) {
            return null;
        }
        String best = null;
        for (String key : channels.keySet()) {
            if (path.startsWith(key) && (best == null || key.length() > best.length())) {
                best = key;
            }
        }
        return best;
    }

    /** 观测：单域快照（A2 对比用）。 */
    public Map<String, Object> snapshot(String prefix) {
        Channel c = channels.get(normalize(prefix));
        if (c == null) {
            return Map.of("prefix", normalize(prefix), "registered", false);
        }
        long sr = c.stableRequests.sum();
        long cr = c.canaryRequests.sum();
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("prefix", normalize(prefix));
        m.put("registered", true);
        m.put("percent", c.percent);
        m.put("allowlistSize", c.allowlist.size());
        m.put("stableRequests", sr);
        m.put("stableErrors", c.stableErrors.sum());
        m.put("canaryRequests", cr);
        m.put("canaryErrors", c.canaryErrors.sum());
        m.put("stableErrorRate", sr == 0 ? 0.0 : Math.round(c.stableErrors.sum() * 10000.0 / sr) / 100.0);
        m.put("canaryErrorRate", cr == 0 ? 0.0 : Math.round(c.canaryErrors.sum() * 10000.0 / cr) / 100.0);
        m.put("rollbackCount", c.rollbackCount);
        m.put("lastShiftAt", c.lastShiftAt);
        return m;
    }

    /** 记录一次请求结果（过滤器在响应完成后调用）。 */
    public void record(String prefix, boolean canary, boolean error) {
        Channel c = channels.get(normalize(prefix));
        if (c == null) {
            return;
        }
        if (canary) {
            c.canaryRequests.increment();
            if (error) {
                c.canaryErrors.increment();
            }
        } else {
            c.stableRequests.increment();
            if (error) {
                c.stableErrors.increment();
            }
        }
    }

    public Set<String> registeredPrefixes() {
        return channels.keySet();
    }

    private static String normalize(String prefix) {
        String p = prefix == null ? "" : prefix.trim();
        if (!p.startsWith("/")) {
            p = "/" + p;
        }
        if (!p.endsWith("/")) {
            p = p + "/";
        }
        return p;
    }
}
