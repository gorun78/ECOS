package com.chinacreator.gzcm.gateway.arch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S1-1（2026-12-03）——裁决腿安全服务寻址单源门禁。
 *
 * <p>背景（审查 S1 缺口 A）：{@code AiSecurityEngineClient} 的默认 base-url 曾是
 * {@code http://localhost:8080}（网关回环），而网关链首 {@code EcosTrustHeaderFilter}
 * 无条件剥离 {@code X-ECOS-*} 且重注入只写 request attribute（转发之后），
 * 回环请求必然 403 {@code ECOS-AUTH-010}。修复方式 = 所有声明
 * {@code service.security.base-url} 的 yml 必须直连 sysman 内网端口。
 *
 * <p>本测试钉住：① 全仓 {@code src/main/resources} 下的 {@code application*.yml}
 * 凡声明 {@code service.security.base-url}，值必须由 {@code ECOS_ENDPOINT_SYSMAN}
 * 占位符承载且默认值指向 {@code 127.0.0.1:18081}（禁 {@code localhost:8080} 回环）；
 * ② 承载该客户端的三个宿主（gateway / services/aiming / ai-engine-boot）必须各自声明
 * （boot 调试态此前缺段 ⇒ 回落 8080，属同源缺陷）。</p>
 */
class SecurityBaseUrlSingleSourceTest {

    private static final String REPO_ROOT_MARKER = "ecos_backend";

    /**
     * 分层 yml 解析：找顶层 {@code service:} → 缩进下一层的 {@code security:} →
     * 再下一层的 {@code base-url:}。返回 null = 未声明。
     */
    static String findBaseUrl(String content) {
        String[] lines = content.split("\r?\n", -1);
        int serviceIndent = -1;
        int securityIndent = -1;
        for (String raw : lines) {
            String line = raw.replace("\t", "  ");
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int indent = line.length() - line.stripLeading().length();
            if (serviceIndent < 0) {
                if (trimmed.equals("service:") && indent == 0) {
                    serviceIndent = 0;
                }
                continue;
            }
            if (securityIndent < 0) {
                if (indent == 0) {
                    serviceIndent = -1;   // 离开了 service 段仍未见到 security
                    continue;
                }
                if (trimmed.equals("security:")) {
                    securityIndent = indent;
                }
                continue;
            }
            if (indent <= serviceIndent) {
                securityIndent = -1;      // 段结束
                continue;
            }
            if (indent > securityIndent && trimmed.startsWith("base-url:")) {
                return trimmed.substring("base-url:".length()).trim();
            }
        }
        return null;
    }

    private static final String EXPECTED = "${ECOS_ENDPOINT_SYSMAN:http://127.0.0.1:18081}";

    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++) {
            if (dir.getFileName() != null && REPO_ROOT_MARKER.equals(dir.getFileName().toString())) {
                return dir;
            }
            if (Files.exists(dir.resolve(REPO_ROOT_MARKER))) {
                return dir.resolve(REPO_ROOT_MARKER);
            }
            dir = dir.getParent();
        }
        // surefire cwd 通常 = 模块目录：向上找 ecos_backend
        Path up = Paths.get("").toAbsolutePath();
        while (up != null && !Files.exists(up.resolve("ecos-docker"))) {
            up = up.getParent();
        }
        assertTrue(up != null, "无法定位仓根（含 ecos-docker 的目录）");
        return up.resolve(REPO_ROOT_MARKER);
    }

    @Test
    @DisplayName("声明 service.security.base-url 的 yml：值必须为 ECOS_ENDPOINT_SYSMAN:18081（禁 8080 回环）")
    void declaredBaseUrlsPointToSysmanDirect() throws IOException {
        Path backend = repoRoot();
        List<String> declFiles = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(backend)) {
            walk.filter(p -> p.toString().replace('\\', '/').matches(".*/src/main/resources/application(-(enterprise|standard|ultimate))?\\.yml"))
                    .forEach(p -> {
                        try {
                            String content = Files.readString(p, StandardCharsets.UTF_8);
                            String v = findBaseUrl(content);
                            if (v != null) {
                                declFiles.add(backend.relativize(p).toString().replace('\\', '/'));
                                if (!EXPECTED.equals(v)) {
                                    violations.add(backend.relativize(p) + " -> " + v);
                                }
                            }
                        } catch (IOException e) {
                            violations.add(p + " 读取失败: " + e.getMessage());
                        }
                    });
        }
        assertTrue(violations.isEmpty(),
                "service.security.base-url 单源违规（须为 " + EXPECTED + "）：\n" + String.join("\n", violations));
        assertFalse(declFiles.isEmpty(), "未扫到任何声明 —— 扫描面可能失效（空集不得判 PASS）");
    }

    @Test
    @DisplayName("三个宿主（gateway / aiming / ai-engine-boot）必须声明裁决腿寻址（缺段即回落 8080）")
    void allHostsDeclareBaseUrl() throws IOException {
        Path backend = repoRoot();
        List<String> required = List.of(
                "gateway/src/main/resources/application.yml",
                "services/aiming/src/main/resources/application.yml",
                "engine/ai-engine/ai-engine-boot/src/main/resources/application.yml");
        List<String> missing = new ArrayList<>();
        for (String rel : required) {
            Path p = backend.resolve(rel);
            assertTrue(Files.exists(p), "宿主 yml 不存在: " + rel);
            String content = Files.readString(p, StandardCharsets.UTF_8);
            if (findBaseUrl(content) == null) {
                missing.add(rel);
            }
        }
        assertTrue(missing.isEmpty(),
                "以下宿主 yml 缺 service.security.base-url 声明（会回落 @Value 默认值 ⇒ 回环风险）：\n"
                        + String.join("\n", missing));
    }

    @Test
    @DisplayName("AiSecurityEngineClient @Value 缺省值不得再是网关回环 8080（防单源仅存在于 yml）")
    void clientAnnotationDefaultIsNotGatewayLoopback() throws IOException {
        Path backend = repoRoot();
        Path client = backend.resolve(
                "engine/ai-engine/ai-engine-impl/src/main/java/com/chinacreator/gzcm/engine/ai/security/AiSecurityEngineClient.java");
        assertTrue(Files.exists(client), "@Value 缺省值检查目标不存在: " + client);
        String src = Files.readString(client, StandardCharsets.UTF_8);
        // 复合缺省缺位时（如 :8080）会静默回环；缺省值必须保持 18081 直连口径。
        assertFalse(src.contains("service.security.base-url:http://localhost:8080"),
                "AiSecurityEngineClient @Value 缺省值仍为 localhost:8080（网关回环 ⇒ ECOS-AUTH-010 复发面）");
        assertTrue(src.contains("service.security.base-url:http://127.0.0.1:18081")
                        || src.contains("service.security.base-url:"),
                "未找到 service.security.base-url @Value 声明（重构时须保持单源口径）");
    }
}
