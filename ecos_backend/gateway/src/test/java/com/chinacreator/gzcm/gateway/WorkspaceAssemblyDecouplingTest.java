package com.chinacreator.gzcm.gateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-3.8（2026-12-01）验收：网关与 workspace 解除整包排除耦合。
 *
 * <p>可重复的门禁证据（A1 启动自检的真实证据在 gateway 启动日志；本测试锁定静态形态）：</p>
 * <ul>
 *   <li>A2：GatewayApplication 的 basePackages 不得含 workspace 整包（包名变更不再影响启动）；</li>
 *   <li>A3：workspace 装配集中在 WorkspaceAssemblyConfig 一处显式白名单；</li>
 *   <li>兜底：controller/twin 排除 filter 仍在（同名冲突第二道防线）。</li>
 * </ul>
 */
class WorkspaceAssemblyDecouplingTest {

    private static final Path APP = Paths.get(
            "src/main/java/com/chinacreator/gzcm/gateway/GatewayApplication.java");
    private static final Path CONFIG = Paths.get(
            "src/main/java/com/chinacreator/gzcm/gateway/config/WorkspaceAssemblyConfig.java");

    private static String read(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            fail("无法读取文件: " + p.toAbsolutePath() + " (" + e.getMessage() + ")");
            return "";
        }
    }

    @Test
    @DisplayName("T-3.8-A2: basePackages 不含 workspace 整包（包名变更不影响启动）")
    void noWholePackageScan() {
        String app = read(APP);
        // 精确匹配 basePackages 数组里的整包字符串行（允许出现在注释中）
        boolean hasWholePackageEntry = app.lines()
                .map(String::trim)
                .anyMatch(l -> l.equals("\"com.chinacreator.gzcm.workspace\","));
        assertFalse(hasWholePackageEntry,
                "A2: GatewayApplication.basePackages 不得含 workspace 整包 —— 装配必须收敛到显式白名单");
    }

    @Test
    @DisplayName("T-3.8-A3: workspace 装配以显式子包白名单集中声明")
    void explicitWhitelistConcentrated() {
        String cfg = read(CONFIG);
        assertTrue(cfg.contains("@ComponentScan"), "必须有显式扫描配置");
        // 抽查关键子包都在白名单（真实运行需要）
        for (String pkg : new String[]{"scenario", "analysis", "dao", "service", "forecast", "security"}) {
            assertTrue(cfg.contains("com.chinacreator.gzcm.workspace." + pkg),
                    "白名单必须显式列出运行需要的子包: " + pkg);
        }
        assertTrue(cfg.contains("@Import(com.chinacreator.gzcm.workspace.QueryHistoryService.class)"),
                "根包权威类必须显式 @Import（不递归扫根包）");
    }

    @Test
    @DisplayName("T-3.8-A3': controller/twin 排除兜底仍在（同名冲突防线）")
    void conflictBackstopRemains() {
        String app = read(APP);
        assertTrue(app.contains("workspace\\\\.controller\\\\..*") || app.contains("workspace\\.controller\\..*"),
                "controller 排除 filter 必须保留");
        assertTrue(app.contains("workspace\\\\.twin\\\\..*") || app.contains("workspace\\.twin\\..*"),
                "twin 排除 filter 必须保留");
    }

    @Test
    @DisplayName("T-3.8-A1: 启动自检类存在且断言关键 Bean")
    void selfCheckExists() {
        Path check = Paths.get("src/main/java/com/chinacreator/gzcm/gateway/config/WorkspaceAssemblySelfCheck.java");
        String sc = read(check);
        assertTrue(sc.contains("QueryHistoryService"), "自检必须断言 QueryHistoryService 装配");
        assertTrue(sc.contains("WorkspaceDataDao"), "自检必须断言 WorkspaceDataDao 装配");
        assertTrue(sc.contains("controller"), "自检必须断言 controller 未装配");
    }
}
