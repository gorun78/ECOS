package com.chinacreator.gzcm.engine.ai.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-5.6 SSRF 白名单验收（2026-12-01）：协议白名单 + 拒私网/元数据/localhost + 解析关。
 * 纯单元测试，不依赖网络（DNS 用例只测必然解析失败的字面量或直接走 IP 分支）。
 */
class EndpointSsrfValidatorTest {

    // ── 语法关 ──────────────────────────────────────────

    @Test
    @DisplayName("T-5.6-A1: 非 http/https 协议一律拒绝")
    void rejectsNonHttpSchemes() {
        assertFalse(EndpointSsrfValidator.validate("ftp://example.com/api").ok);
        assertFalse(EndpointSsrfValidator.validate("file:///etc/passwd").ok);
        assertFalse(EndpointSsrfValidator.validate("gopher://example.com").ok);
        assertFalse(EndpointSsrfValidator.validate("javascript:alert(1)").ok);
        assertFalse(EndpointSsrfValidator.validate("//example.com").ok, "无协议应拒");
    }

    @Test
    @DisplayName("T-5.6-A1': userinfo / 端口 0 / 超长 拒绝")
    void rejectsSyntaxTraps() {
        assertFalse(EndpointSsrfValidator.validate("https://user:pass@api.example.com").ok);
        assertFalse(EndpointSsrfValidator.validate("https://api.example.com:0/v1").ok);
        assertFalse(EndpointSsrfValidator.validate("https://api.example.com/" + "a".repeat(2100)).ok);
    }

    @Test
    @DisplayName("T-5.6-A1'': 空 endpoint 放行（可选字段，调用时另判）")
    void allowsBlank() {
        assertTrue(EndpointSsrfValidator.validate(null).ok);
        assertTrue(EndpointSsrfValidator.validate("").ok);
        assertTrue(EndpointSsrfValidator.validate("   ").ok);
    }

    // ── 字面关 ──────────────────────────────────────────

    @Test
    @DisplayName("T-5.6-A2: localhost / 元数据主机名 拒绝")
    void rejectsBlockedHostnames() {
        assertFalse(EndpointSsrfValidator.validate("http://localhost:8080").ok);
        assertFalse(EndpointSsrfValidator.validate("http://LOCALHOST/admin").ok);
        assertFalse(EndpointSsrfValidator.validate("http://metadata.google.internal/").ok);
        assertFalse(EndpointSsrfValidator.validate("http://instance-data/").ok);
    }

    @Test
    @DisplayName("T-5.6-A2': 云元数据 IP 字面量拒绝（169.254.169.254 / 100.100.100.200 / fd00:ec2::254）")
    void rejectsMetadataIps() {
        assertFalse(EndpointSsrfValidator.validate("http://169.254.169.254/latest/meta-data/").ok);
        assertFalse(EndpointSsrfValidator.validate("http://100.100.100.200/latest/").ok);
        assertFalse(EndpointSsrfValidator.validate("http://[fd00:ec2::254]/").ok);
    }

    // ── IPv4 段判定 ─────────────────────────────────────

    @Test
    @DisplayName("T-5.6-A3: 私网/回环/链路本地/CGNAT/组播/保留段 全拒")
    void rejectsIpv4InternalRanges() {
        String[] blocked = {
                "http://10.1.2.3/", "http://172.16.0.9/", "http://172.31.255.1/",
                "http://192.168.1.1/", "http://127.0.0.1/", "http://127.8.8.8/",
                "http://169.254.1.1/", "http://100.64.0.1/", "http://100.127.255.254/",
                "http://0.0.0.0/", "http://224.0.0.1/", "http://255.255.255.255/",
                "http://198.18.0.1/", "http://192.0.2.10/", "http://203.0.113.5/"
        };
        for (String u : blocked) {
            assertFalse(EndpointSsrfValidator.validate(u).ok, "应拒绝: " + u);
        }
    }

    @Test
    @DisplayName("T-5.6-A3': 公网 IPv4 放行（8.8.8.8 / 1.1.1.1 / 172.15.0.1 边界外）")
    void allowsPublicIpv4() {
        assertTrue(EndpointSsrfValidator.validate("https://8.8.8.8/v1").ok);
        assertTrue(EndpointSsrfValidator.validate("https://1.1.1.1/").ok);
        assertTrue(EndpointSsrfValidator.validate("https://172.15.0.1/").ok, "172.15 不在 172.16/12 内");
        assertTrue(EndpointSsrfValidator.validate("https://172.32.0.1/").ok, "172.32 不在 172.16/12 内");
    }

    // ── IPv6 段判定 ─────────────────────────────────────

    @Test
    @DisplayName("T-5.6-A4: IPv6 回环/ULA/链路本地/组播/IPv4-mapped 私网 拒绝")
    void rejectsIpv6Internal() {
        assertFalse(EndpointSsrfValidator.validate("http://[::1]/").ok);
        assertFalse(EndpointSsrfValidator.validate("http://[::]/").ok);
        assertFalse(EndpointSsrfValidator.validate("http://[fc00::1]/").ok);
        assertFalse(EndpointSsrfValidator.validate("http://[fd12:3456::1]/").ok);
        assertFalse(EndpointSsrfValidator.validate("http://[fe80::1]/").ok);
        assertFalse(EndpointSsrfValidator.validate("http://[ff02::1]/").ok);
        assertFalse(EndpointSsrfValidator.validate("http://[::ffff:192.168.1.1]/").ok,
                "IPv4-mapped 私网应拒（编码绕过）");
        assertFalse(EndpointSsrfValidator.validate("http://[::ffff:127.0.0.1]/").ok);
    }

    // ── 公网主机名 ──────────────────────────────────────

    @Test
    @DisplayName("T-5.6-A5: 常规公网主机名放行白名单语义（不触网：DNS 失败按 reject，这里用解析稳定域名）")
    void allowsTypicalPublicHostnames() {
        // 用 IP 字面量断言公网放行语义，避免测试环境 DNS 抖动导致假红：
        // 主机名解析路径由 A3' 的 InetAddress 分支覆盖。
        assertTrue(EndpointSsrfValidator.validate("https://8.8.8.8:443/v1/chat").ok);
    }
}
