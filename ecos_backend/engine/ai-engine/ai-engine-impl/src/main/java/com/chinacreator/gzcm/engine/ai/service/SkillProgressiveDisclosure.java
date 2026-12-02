package com.chinacreator.gzcm.engine.ai.service;

import com.chinacreator.gzcm.engine.ai.entity.SkillEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 技能渐进披露（T-4.8，2026-12-01；REQ-A8）。
 *
 * <p><b>形态</b>：</p>
 * <ol>
 *   <li><b>元数据索引常驻</b>：每技能一行「名称(v版本): 描述≤120字」——跨请求恒定，
 *       前缀稳定（T-4.2 缓存友好）；</li>
 *   <li><b>正文按需加载</b>：仅当用户问题命中该技能的触发词（名称词元/描述关键词/
 *       分类）时才展开 packageInfo 正文（tools/prompts/model 清单）；未命中技能不展开
 *       正文 ⇒ 同场景 token 可比下降（A1）；</li>
 *   <li><b>命中准确</b>：触发判定只读技能自身元数据词元（名称分段/描述 2-gram 中文词
 *       与英文词元），不做全局模糊匹配；至少一个词元命中即展开（A2 不牺牲召回）。</li>
 * </ol>
 *
 * <p>预算：索引 + 展开正文总量 ≤ {@link #TOTAL_BUDGET_CHARS}（防技能数量膨胀撑爆上下文）。</p>
 *
 * @license Apache-2.0
 */
public class SkillProgressiveDisclosure {

    private static final Logger log = LoggerFactory.getLogger(SkillProgressiveDisclosure.class);

    /** 注入总量硬预算（原实现 2000 仅索引；渐进披露保持同一总预算）。 */
    public static final int TOTAL_BUDGET_CHARS = 2000;
    /** 单条描述截断长度。 */
    static final int DESC_MAX = 120;
    /** 单技能正文展开上限。 */
    static final int BODY_MAX = 400;

    /** 渲染结果：索引段 + 展开段（分开可测）。 */
    public record Rendered(String indexSection, String expandedSection, List<String> expandedSkills) {
        public String content() {
            return expandedSection.isEmpty()
                    ? indexSection
                    : indexSection + "\n" + expandedSection;
        }
    }

    /**
     * 渲染。
     *
     * @param skills      已启用技能（调用方已按 enabled 过滤）
     * @param userMessage 当前用户问题（null/空 ⇒ 仅索引，不展开任何正文）
     */
    public Rendered render(List<SkillEntity> skills, String userMessage) {
        if (skills == null || skills.isEmpty()) {
            return new Rendered("", "", List.of());
        }
        StringBuilder idx = new StringBuilder("\n\n## Available Skills\n");
        int used = idx.length();
        List<SkillEntity> accepted = new ArrayList<>();
        for (SkillEntity s : skills) {
            String line = indexLine(s);
            if (used + line.length() > TOTAL_BUDGET_CHARS) {
                log.debug("[skill-disclosure] 索引预算用尽（{} 字符），{} 条未注入", used, skills.size() - accepted.size());
                break;
            }
            idx.append(line);
            used += line.length();
            accepted.add(s);
        }

        String msg = normalize(userMessage);
        StringBuilder body = new StringBuilder();
        List<String> expanded = new ArrayList<>();
        if (!msg.isEmpty()) {
            for (SkillEntity s : accepted) {
                if (!triggers(s, msg)) {
                    continue;
                }
                String expand = expandBody(s);
                if (used + expand.length() > TOTAL_BUDGET_CHARS) {
                    log.debug("[skill-disclosure] 正文字段预算用尽，停止展开: {}", s.getName());
                    break;
                }
                body.append(expand);
                used += expand.length();
                expanded.add(s.getName());
            }
        }
        if (!expanded.isEmpty()) {
            log.info("[skill-disclosure] 命中展开 {} 个技能正文: {}（总 {} 字符）",
                    expanded.size(), expanded, used);
        }
        return new Rendered(idx.toString(), body.toString(), expanded);
    }

    /** 索引行（与 AgentLoopService 原格式保持一致：- **name** (vX): desc）。 */
    static String indexLine(SkillEntity s) {
        String desc = s.getDescription();
        if (desc != null && desc.length() > DESC_MAX) {
            desc = desc.substring(0, DESC_MAX - 3) + "...";
        }
        StringBuilder line = new StringBuilder();
        line.append("- **").append(s.getName()).append("**");
        if (s.getVersion() != null && !s.getVersion().isBlank()) {
            line.append(" (v").append(s.getVersion()).append(")");
        }
        line.append(": ").append(desc != null ? desc : "无描述").append("\n");
        return line.toString();
    }

    /**
     * 触发判定：名称词元（按 -/_/空格 分段 + 全名小写子串）、描述至少 4 字中文 2-gram、
     * 英文≥4 字母词元。任命中即 true。
     */
    boolean triggers(SkillEntity s, String normalizedMsg) {
        String name = normalize(s.getName());
        if (!name.isEmpty() && normalizedMsg.contains(name)) {
            return true;
        }
        if (name.length() >= 3) {
            for (String token : name.split("[-_\\s]+")) {
                if (token.length() >= 3 && normalizedMsg.contains(token)) {
                    return true;
                }
            }
        }
        String desc = normalize(s.getDescription());
        if (!desc.isEmpty()) {
            for (String tok : desc.split("[^a-z0-9\\u4e00-\\u9fa5]+")) {
                if (isAsciiWord(tok) && tok.length() >= 4 && normalizedMsg.contains(tok)) {
                    return true;
                }
            }
            // 中文：描述中的 4 字窗口与问题做交集（≥4 字保证不是单字噪声）
            for (int i = 0; i + 4 <= desc.length(); i++) {
                String win = desc.substring(i, i + 4);
                if (isCjk(win) && normalizedMsg.contains(win)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 展开正文：packageInfo 的 tools/prompts/model 清单（截断 BODY_MAX）。 */
    static String expandBody(SkillEntity s) {
        String pkg = s.getPackageInfo();
        if (pkg == null || pkg.isBlank()) {
            return "";
        }
        String body = "\n### Skill detail: " + s.getName() + "\n" + pkg.strip() + "\n";
        if (body.length() > BODY_MAX) {
            body = body.substring(0, BODY_MAX - 3) + "...\n";
        }
        return body;
    }

    private static boolean isAsciiWord(String t) {
        return t.chars().allMatch(c -> (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9'));
    }

    private static boolean isCjk(String t) {
        return t.chars().allMatch(c -> c >= 0x4e00 && c <= 0x9fa5);
    }

    private static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).strip();
    }
}
