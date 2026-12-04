package com.chinacreator.gzcm.engine.ai.security;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * LLM endpoint SSRF 白名单校验（T-5.6，2026-12-01）。
 *
 * <p>背景：{@code AiModelCatalogController#registerLlmModel} 的 {@code endpoint} 由请求体
 * 直传，此前<b>零校验</b>——可指向内网服务（横向越权）、云元数据端点
 * （{@code 169.254.169.254} 窃取临时凭据）或 {@code localhost}（绕过网络边界）。</p>
 *
 * <p>校验三关（任一失败即拒，返回原因，不做静默放行）：</p>
 * <ol>
 *   <li><b>语法关</b>：必须是合法绝对 URI，协议仅 {@code http}/{@code https}，
 *       必须有主机名，禁 userinfo（{@code user:pass@}）、禁端口 0、禁超长</li>
 *   <li><b>字面关</b>：主机名字面命中黑名单（localhost / 元数据主机名 / 广播地址）直接拒</li>
 *   <li><b>解析关</b>：DNS 解析所有地址，任一落入私网/回环/链路本地/组播/通配/保留段即拒
 *       （含 IPv4-mapped IPv6、NAT64 前缀，防编码绕过）</li>
 * </ol>
 *
 * <p>已知局限（诚实登记，不假绿）：UNC 路径、HTTP 重定向到内网（由下游 HTTP 客户端
 * 自行跟随）不在本校验范围——本类只守「注册时声明的 endpoint」这一道，
 * 运行时每次调用的连接目标校验属于 llm-gateway 出口面（后续批次）。</p>
 *
 * @license Apache-2.0
 */
public final class EndpointSsrfValidator {

    private EndpointSsrfValidator() {
    }

    /** 允许的协议白名单。 */
    private static final Set<String> ALLOWED_SCHEMES = Set.of("http", "https");

    /** 主机名字面黑名单（小写比较；DNS 解析能挡大部分，这里是编码绕过的第一道）。 */
    private static final Set<String> BLOCKED_HOSTNAMES = Set.of(
            "localhost",
            "localhost.localdomain",
            "metadata",
            "metadata.google.internal",
            "instance-data",
            "broadcasthost",
            "0.0.0.0");

    /** 显式拒绝的 IP 字面量（云元数据/哨兵地址）。 */
    private static final Set<String> BLOCKED_IPS = Set.of(
            "169.254.169.254",   // AWS/GCP/Azure/阿里云等元数据服务
            "fd00:ec2::254",     // AWS IPv6 元数据
            "100.100.100.200");  // 阿里云元数据

    /** 主机名最大长度（RFC 1035）。 */
    private static final int MAX_HOST_LEN = 253;

    /** Ipv4 私网/保留段前缀（点分十进制前缀串比较）。 */
    private static final Pattern IPV4 = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)$");

    private static final String ALLOWED_MSG = "endpoint 校验通过";

    /** 校验结果（不抛异常：调用方按 ok 决定 400 还是继续）。 */
    public static final class Result {
        public final boolean ok;
        public final String reason;

        private Result(boolean ok, String reason) {
            this.ok = ok;
            this.reason = reason;
        }

        static Result pass() {
            return new Result(true, ALLOWED_MSG);
        }

        static Result reject(String reason) {
            return new Result(false, reason);
        }
    }

    /**
     * 校验 endpoint。
     *
     * @param endpoint 待校验 URL（null/空视为合法：注册允许暂不填 endpoint，调用时再判）
     * @return ok=false 时 reason 为可直出前端的拒绝原因
     */
    public static Result validate(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            return Result.pass(); // endpoint 为可选字段，空值不构成 SSRF
        }
        String raw = endpoint.trim();
        if (raw.length() > 2048) {
            return Result.reject("endpoint 超长（> 2048 字符）");
        }

        URI uri;
        try {
            uri = new URI(raw);
        } catch (URISyntaxException e) {
            return Result.reject("endpoint 不是合法 URL: " + e.getMessage());
        }

        String scheme = uri.getScheme();
        if (scheme == null || !ALLOWED_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT))) {
            return Result.reject("endpoint 协议仅允许 http/https（实际: " + scheme + "）");
        }
        if (uri.getRawUserInfo() != null) {
            return Result.reject("endpoint 不得包含 userinfo（user:pass@ 形态）");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return Result.reject("endpoint 缺少主机名");
        }
        if (host.length() > MAX_HOST_LEN) {
            return Result.reject("endpoint 主机名超长（> 253 字符）");
        }
        if (uri.getPort() == 0) {
            return Result.reject("endpoint 端口不得为 0");
        }

        // 字面关
        String hostLower = stripBrackets(host).toLowerCase(Locale.ROOT);
        if (BLOCKED_HOSTNAMES.contains(hostLower)) {
            return Result.reject("endpoint 主机命中黑名单: " + hostLower);
        }
        if (BLOCKED_IPS.contains(hostLower)) {
            return Result.reject("endpoint 指向云元数据/哨兵地址: " + hostLower);
        }
        // 字面 IP 直接走 IP 判定（免 DNS）
        if (IPV4.matcher(hostLower).matches()) {
            return ipv4Allowed(hostLower) ? Result.pass() : Result.reject("endpoint 指向非公网 IPv4: " + hostLower);
        }
        if (hostLower.contains(":")) { // IPv6 字面量
            return ipv6Allowed(hostLower) ? Result.pass() : Result.reject("endpoint 指向非公网 IPv6: " + hostLower);
        }

        // 解析关
        InetAddress[] addrs;
        try {
            addrs = InetAddress.getAllByName(hostLower);
        } catch (UnknownHostException e) {
            return Result.reject("endpoint 主机名无法解析: " + hostLower);
        }
        if (addrs.length == 0) {
            return Result.reject("endpoint 主机名解析为空: " + hostLower);
        }
        for (InetAddress addr : addrs) {
            if (!addressAllowed(addr)) {
                return Result.reject("endpoint 解析地址落在受限网段: " + addr.getHostAddress()
                        + "（主机: " + hostLower + "）");
            }
        }
        return Result.pass();
    }

    private static String stripBrackets(String host) {
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static boolean ipv4Allowed(String ip) {
        String[] p = ip.split("\\.");
        int a = Integer.parseInt(p[0]);
        int b = Integer.parseInt(p[1]);
        // 拒绝段（RFC 1918 + 保留 + 链路本地 + 回环 + CGNAT + 组播 + 0/8 + 文档段）
        return !(a == 0                                  // 0.0.0.0/8 通配
                || a == 10                               // 10/8 私网
                || a == 127                              // 127/8 回环
                || (a == 100 && b >= 64 && b <= 127)     // 100.64/10 CGNAT
                || (a == 169 && b == 254)                // 169.254/16 链路本地（含元数据）
                || (a == 172 && b >= 16 && b <= 31)      // 172.16/12 私网
                || (a == 192 && b == 168)                // 192.168/16 私网
                || (a == 192 && b == 0)                  // 192.0.0/24 + 192.0.2/24 文档
                || (a == 198 && (b == 18 || b == 19))    // 198.18/15 基准测试
                || (a == 198 && b == 51)                 // 198.51.100/24 文档
                || (a == 203 && b == 0)                  // 203.0.113/24 文档
                || a >= 224);                            // 224/4 组播 + 240/4 保留
    }

    private static boolean ipv6Allowed(String ip) {
        String h = ip.toLowerCase(Locale.ROOT);
        // IPv4-mapped（::ffff:）——剥出 v4 部分走 v4 判定，防编码绕过
        if (h.startsWith("::ffff:")) {
            String v4 = h.substring("::ffff:".length());
            return IPV4.matcher(v4).matches() && ipv4Allowed(v4);
        }
        // NAT64 前缀 64:ff9b::/96 —— 内嵌 v4
        if (h.startsWith("64:ff9b::")) {
            String tail = h.substring("64:ff9b::".length());
            if (tail.contains(".") && IPV4.matcher(tail).matches()) {
                return ipv4Allowed(tail);
            }
            return false;
        }
        // 回环 ::1 / 通配 :: / ULA fc00::/7 / 链路本地 fe80::/10 / 组播 ff00::/8
        if (h.equals("::") || h.equals("::1") || h.equals("0:0:0:0:0:0:0:1") || h.equals("0:0:0:0:0:0:0:0")) {
            return false;
        }
        String first = h.split(":")[0];
        if (first.isEmpty()) {
            // 形如 ::x 的压缩前缀无法归类到显式放行段 ⇒ fail-closed 拒绝
            // （F06-04：粗筛不得作为放行依据；此前按公网放行被 GuardrailComplianceArchTest 判违规）
            return false;
        }
        try {
            int seg = Integer.parseInt(first, 16);
            // fc00::/7 高 7 位为 1111110
            if ((seg & 0xfe00) == 0xfc00) {
                return false;
            }
            // fe80::/10 高 10 位为 1111111010
            if ((seg & 0xffc0) == 0xfe80) {
                return false;
            }
            // ff00::/8 组播
            if ((seg & 0xff00) == 0xff00) {
                return false;
            }
        } catch (NumberFormatException e) {
            return false; // 无法解析的段视为不安全
        }
        return true;
    }

    private static boolean addressAllowed(InetAddress addr) {
        return !(addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress());
    }
}
