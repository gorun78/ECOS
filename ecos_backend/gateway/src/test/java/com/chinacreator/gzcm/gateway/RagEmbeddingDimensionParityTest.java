package com.chinacreator.gzcm.gateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #16 回归门禁（2026-11-28）：知识向量<b>配置维度 ↔ DDL 列维度</b>必须相等。
 *
 * <p><b>缺陷背景</b>（演练记录 §十一 #16）：同步入库回执恒 {@code vectorWritten=0,
 * vectorSkipped=1}。表面是"嵌入网关未配置"，实测有两层根因：</p>
 * <ol>
 *   <li>gateway yml 完全没有 {@code ecos.rag} 块（kb-engine 被 fat-JAR 聚合加载，
 *       检索与写入都吃 {@code @Value} 缺省值 {@code text-embedding-3-small}）；</li>
 *   <li>即便配好网关，部署形态的嵌入模型（内网 OpenAI 兼容网关的
 *       {@code bge-large-zh-v1.5} / {@code Qwen3-Embedding-0.6B}）输出恒 <b>1024</b> 维，
 *       而列是 V137 建的 {@code vector(1536)} ⇒ 写入侧维度门禁跳过整条。</li>
 * </ol>
 *
 * <p><b>为什么必须是跨文件门禁</b>：两处数字分属 yml 与 SQL，各自单独看都"合法"，
 * 只有配在一起才失效——这正是本缺陷能长期存活的形态。本测试把两侧钉在一起：
 * 任何一侧单独改动都当场变红，强制同批改（V373 即为此而落）。</p>
 */
@DisplayName("#16：嵌入维度配置与 vector 列维度一致")
class RagEmbeddingDimensionParityTest {

    /** 仓库根（gateway 模块 → ecos_backend → ECOS）。 */
    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null && !Files.isDirectory(p.resolve("docs")) && !Files.isDirectory(p.resolve("ecos-docker"))) {
            p = p.getParent();
        }
        if (p == null) {
            throw new IllegalStateException("无法定位仓库根（未找到 docs/ 或 ecos-docker/）");
        }
        return p;
    }

    /** 从 yml 文本中取 {@code ecos.rag.embedding-dimension} 的缺省值（{@code ${ENV:default}} 的 default）。 */
    private static int ymlDefaultDimension(String yml, String label) {
        Pattern p = Pattern.compile(
                "(?m)^\\s{2}rag:\\s*$[\\s\\S]{0,600}?embedding-dimension:\\s*\\$\\{[A-Z_]+:(\\d+)}");
        Matcher m = p.matcher(yml);
        assertTrue(m.find(), label + " 缺 ecos.rag.embedding-dimension 或缺少 ${ENV:default} 形态的缺省值");
        return Integer.parseInt(m.group(1));
    }

    private static String ymlDefaultModel(String yml, String label) {
        Pattern p = Pattern.compile(
                "(?m)^\\s{2}rag:\\s*$[\\s\\S]{0,600}?embedding-model:\\s*\\$\\{[A-Z_]+:([^}]+)}");
        Matcher m = p.matcher(yml);
        assertTrue(m.find(), label + " 缺 ecos.rag.embedding-model 缺省值");
        return m.group(1).trim();
    }

    /**
     * 从 DDL 中取 {@code embedding_vec} 的最终维度。
     *
     * <p>扫描面 = <b>活单源 ∪ 归档</b>（铁律 v2.4 §3.1 门禁义务：只扫一侧即空集假绿——
     * V137 建列在归档、V373 改维度在活单源）。两种写法都算：建列
     * {@code embedding_vec vector(N)} 与改列 {@code ALTER COLUMN embedding_vec TYPE vector(N)}；
     * 取版本号最大者（后落覆盖前落）。</p>
     */
    private static int ddlVectorDimension() throws IOException {
        List<Path> dirs = List.of(
                repoRoot().resolve("docs/50-db_script/02-flyway-migration/gateway"),
                repoRoot().resolve("docs/90-归档/50-db_script/02-flyway-migration-legacy/gateway"));
        for (Path d : dirs) {
            assertTrue(Files.isDirectory(d), "DDL 扫描面目录不存在: " + d);
        }

        // 建列与改列两种写法统一捕获：`embedding_vec` 后（可隔 TYPE 关键字）跟 vector(N)
        Pattern decl = Pattern.compile(
                "embedding_vec\\s+(?:TYPE\\s+)?vector\\((\\d+)\\)",
                Pattern.CASE_INSENSITIVE);
        Pattern version = Pattern.compile("^V(\\d+)__");
        int best = -1;
        int bestVersion = -1;
        for (Path dir : dirs) {
            List<Path> files;
            try (var s = Files.list(dir)) {
                files = s.filter(f -> f.getFileName().toString().endsWith(".sql")).sorted().toList();
            }
            for (Path f : files) {
                Matcher v = version.matcher(f.getFileName().toString());
                int ver = v.find() ? Integer.parseInt(v.group(1)) : 0;
                Matcher m = decl.matcher(Files.readString(f, StandardCharsets.UTF_8));
                while (m.find()) {
                    if (ver >= bestVersion) {
                        bestVersion = ver;
                        best = Integer.parseInt(m.group(1));
                    }
                }
            }
        }
        assertTrue(best > 0, "活单源 ∪ 归档中未找到 embedding_vec vector(N) 声明");
        return best;
    }

    @Test
    @DisplayName("gateway 与 dccheng 的 embedding-dimension 缺省值 == DDL embedding_vec 维度")
    void configDimensionMatchesDdl() throws IOException {
        int ddl = ddlVectorDimension();

        Path gatewayYml = repoRoot().resolve(
                "ecos_backend/gateway/src/main/resources/application.yml");
        Path dcchengYml = repoRoot().resolve(
                "ecos_backend/services/dccheng/src/main/resources/application.yml");
        assertTrue(Files.isRegularFile(gatewayYml), "gateway application.yml 不存在");
        assertTrue(Files.isRegularFile(dcchengYml), "dccheng application.yml 不存在");

        int gateway = ymlDefaultDimension(Files.readString(gatewayYml, StandardCharsets.UTF_8), "gateway");
        int dccheng = ymlDefaultDimension(Files.readString(dcchengYml, StandardCharsets.UTF_8), "dccheng");

        assertEquals(ddl, gateway,
                "gateway ecos.rag.embedding-dimension 与 DDL vector(" + ddl
                        + ") 不一致 ⇒ 写入侧维度门禁会跳过整批（#16）");
        assertEquals(ddl, dccheng,
                "dccheng ecos.rag.embedding-dimension 与 DDL vector(" + ddl + ") 不一致（#16）");
    }

    @Test
    @DisplayName("gateway 必须声明 ecos.rag 块（否则 kb-engine 吃缺省值 text-embedding-3-small）")
    void gatewayDeclaresRagBlockWithModel() throws IOException {
        Path gatewayYml = repoRoot().resolve(
                "ecos_backend/gateway/src/main/resources/application.yml");
        String yml = Files.readString(gatewayYml, StandardCharsets.UTF_8);

        String model = ymlDefaultModel(yml, "gateway");
        assertNotEquals("text-embedding-3-small", model,
                "gateway ecos.rag.embedding-model 仍是公有云缺省名，部署形态（内网网关）不存在该模型（#16）");
        assertTrue(model.contains("bge") || model.contains("Qwen3-Embedding"),
                "gateway ecos.rag.embedding-model 应指向部署形态可用的嵌入模型，实际=" + model);
    }
}
