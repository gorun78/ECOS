package com.chinacreator.gzcm.engine.ai.prompt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prompt 三层模板渲染器（T-4.1，2026-12-01；REQ-A6）。
 *
 * <p><b>三层语义</b>（前缀缓存友好顺序，T-4.2 受益）：</p>
 * <ol>
 *   <li><b>stable</b>：系统角色与安全约束（跨请求恒定；模板中 {@code <!-- ===== stable:end ===== -->}
 *       之前的部分）；</li>
 *   <li><b>context</b>：本次请求的意图/知识/列面声明（请求间变化）；</li>
 *   <li><b>volatile</b>：尾部指令（按需置于末尾）。</li>
 * </ol>
 *
 * <p><b>版本可复现</b>：渲染结果携带 {@code promptVersion}（模板文件名的
 * {@code name@sha256[:12]} 形态）+ 分层 sha 摘要；运行记录写入版本号后，
 * 用同一版本号可从模板仓库（本目录）重新渲染出<b>逐字节相同</b>的 stable 段。</p>
 *
 * <p>占位符语法：{@code {{name}}}；缺失参数渲染为空串并记 WARN（不静默吞掉拼装错误）。</p>
 *
 * @license Apache-2.0
 */
public final class PromptTemplateRenderer {

    private static final Logger log = LoggerFactory.getLogger(PromptTemplateRenderer.class);

    /** stable 段结束标记（模板约定）。 */
    static final String STABLE_END_MARK = "<!-- ===== stable:end ===== -->";

    private static final Pattern VAR = Pattern.compile("\\{\\{(\\w+)}}");

    private final String templateName;
    private final String raw;

    private PromptTemplateRenderer(String templateName, String raw) {
        this.templateName = templateName;
        this.raw = raw;
    }

    /** 从 classpath 加载模板（{@code prompts/<name>.md}）。 */
    public static PromptTemplateRenderer load(String name) {
        String path = "prompts/" + name + ".md";
        try (InputStream in = PromptTemplateRenderer.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("PROMPT-404: 模板不存在: " + path);
            }
            return new PromptTemplateRenderer(name, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("PROMPT-500: 模板读取失败: " + path + " (" + e.getMessage() + ")", e);
        }
    }

    /** 直接以文本构造（单测用）。 */
    public static PromptTemplateRenderer of(String name, String raw) {
        return new PromptTemplateRenderer(name, raw);
    }

    /** 渲染结果：content + 可复现的版本证据 + 缓存感知元数据（T-4.2）。 */
    public record Rendered(String content, String promptVersion, Map<String, String> layerDigests,
                           Map<String, Object> cacheMeta) {
    }

    /**
     * 渲染（三层拼装）。
     *
     * @param vars 占位符参数（intent/knowledge/columnSurfaceClaim 等）
     */
    public Rendered render(Map<String, String> vars) {
        int idx = raw.indexOf(STABLE_END_MARK);
        String stable;
        String rest;
        if (idx >= 0) {
            stable = raw.substring(0, idx);
            rest = raw.substring(idx + STABLE_END_MARK.length());
        } else {
            // 无标记：整篇视为 context（单层兼容，不假装有分层）
            stable = "";
            rest = raw;
        }
        // volatile 段：模板尾部 {{volatile}} 占位符（无则空）；它总是拼在 context 之后
        String volatileTail = vars == null || vars.get("volatile") == null ? "" : vars.get("volatile");
        String context = fill(rest, vars);

        String content = (stable + context + volatileTail).strip();

        Map<String, String> digests = new LinkedHashMap<>();
        digests.put("stable", sha12(stable.strip()));
        digests.put("context", sha12(context.strip()));
        digests.put("volatile", sha12(volatileTail.strip()));

        // T-4.2 缓存感知元数据：稳定段位置/长度可断言（前缀缓存以 stable 开头的 token 为命中区）
        Map<String, Object> cacheMeta = new LinkedHashMap<>();
        cacheMeta.put("stableFirst", content.startsWith(stable.strip()) || stable.isBlank());
        cacheMeta.put("stableChars", stable.strip().length());
        cacheMeta.put("contextChars", context.strip().length());
        cacheMeta.put("volatileChars", volatileTail.strip().length());
        cacheMeta.put("estStableTokens", (stable.strip().length() + 3) / 4);
        cacheMeta.put("estTotalTokens", (content.length() + 3) / 4);
        cacheMeta.put("tokenEstimator", "chars/4-approx");

        // 版本 = 名称@整篇模板 sha（变更即变更版本；同版本号必渲染同 stable 段）
        String promptVersion = templateName + "@" + sha12(raw);
        return new Rendered(content, promptVersion, digests, cacheMeta);
    }

    private static String fill(String text, Map<String, String> vars) {
        Matcher m = VAR.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group(1);
            String val = vars == null ? null : vars.get(key);
            if (val == null) {
                if (!"volatile".equals(key)) {
                    log.warn("prompt 占位符无值，渲染为空串: {}", "{{" + key + "}}");
                }
                val = "";
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(val));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String sha12(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                sb.append(String.format("%02x", d[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return "unavailable";
        }
    }

    /** 模板清单点（供测试/诊断）。 */
    public static List<String> knownTemplates() {
        return List.of("reasoning-system");
    }
}
