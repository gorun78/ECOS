package com.chinacreator.gzcm.engine.ai.service;

import com.chinacreator.gzcm.engine.ai.entity.SkillEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-4.8（2026-12-01）验收：技能渐进披露。
 *
 * <p>验收断言：A1 同技能场景 token 可比下降（正文只在命中时展开，可量化）；
 * A2 命中准确率不下降（名称/描述词元命中即展开，未命中不展开）；
 * 预算：索引+正文总量 ≤ 2000 字符。</p>
 */
class SkillProgressiveDisclosureTest {

    private static SkillEntity skill(String name, String desc, String pkg) {
        SkillEntity s = new SkillEntity();
        s.setName(name);
        s.setDescription(desc);
        s.setVersion("1.0.0");
        s.setPackageInfo(pkg);
        s.setEnabled(true);
        return s;
    }

    private static final String PKG_A = "{\"tools\":[\"data-quality-check\",\"metadata-scan\"],"
            + "\"prompts\":[\"data-governance-planning\"],\"model\":\"deepseek-v4-pro\"}";

    private static List<SkillEntity> threeSkills() {
        List<SkillEntity> l = new ArrayList<>();
        l.add(skill("data-governance", "数据治理规划与质量检查能力，支持元数据扫描与血缘追踪", PKG_A));
        l.add(skill("financial-analysis", "财务分析、趋势预测与风险评估能力", "{\"tools\":[\"trend-prediction\"]}"));
        l.add(skill("doc-review", "文档审阅与审批链导航能力", "{\"tools\":[\"document-review\"]}"));
        return l;
    }

    @Test
    @DisplayName("T-4.8-A1: 未命中 ⇒ 只有索引（无正文），token 显著低于全量展开")
    void noHitOnlyIndex() {
        var d = new SkillProgressiveDisclosure();
        var noHit = d.render(threeSkills(), "今天天气怎么样");
        assertTrue(noHit.expandedSkills().isEmpty(), "无命中不得展开正文");
        assertEquals("", noHit.expandedSection());
        // 量化：索引字符数 < 全量展开字符数
        var withHit = d.render(threeSkills(), "帮我做数据治理规划");
        assertTrue(withHit.content().length() > noHit.content().length(),
                "命中场景应比无命中多出正文（" + withHit.content().length() + " vs " + noHit.content().length() + "）");
        double saved = 1.0 - (double) noHit.content().length() / withHit.content().length();
        assertTrue(saved > 0.3, "无命中场景相对全展开应节省 >30% 字符，实际节省=" + String.format("%.0f%%", saved * 100));
    }

    @Test
    @DisplayName("T-4.8-A2: 命中准确 —— 名称/中文描述 4 字窗/英文词元")
    void hitAccuracy() {
        var d = new SkillProgressiveDisclosure();
        assertTrue(d.render(threeSkills(), "请用 data-governance 技能").expandedSkills()
                .contains("data-governance"), "名称命中");
        assertTrue(d.render(threeSkills(), "帮我做数据治理规划").expandedSkills()
                .contains("data-governance"), "中文描述 4 字窗命中");
        assertTrue(d.render(threeSkills(), "帮我看看 financial 方面的分析").expandedSkills()
                .contains("financial-analysis"), "英文词元命中");
        // 不误伤：只命中一个时其他不展开
        var one = d.render(threeSkills(), "帮我做数据治理规划");
        assertFalse(one.expandedSkills().contains("financial-analysis"), "未提及的技能不得展开");
        assertFalse(one.expandedSkills().contains("doc-review"), "未提及的技能不得展开");
    }

    @Test
    @DisplayName("T-4.8: 空问题/空技能 ⇒ 安全降级")
    void emptySafety() {
        var d = new SkillProgressiveDisclosure();
        assertTrue(d.render(null, "任意").content().isEmpty());
        assertTrue(d.render(List.of(), "任意").content().isEmpty());
        var onlyIdx = d.render(threeSkills(), null);
        assertTrue(onlyIdx.expandedSkills().isEmpty(), "空问题只出索引");
        assertTrue(onlyIdx.indexSection().contains("## Available Skills"));
    }

    @Test
    @DisplayName("T-4.8: 索引+正文总量 ≤ 2000 字符预算")
    void totalBudget() {
        List<SkillEntity> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            many.add(skill("skill-" + i, "这是一个很长的技能描述用于撑爆预算的测试用例场景" + i,
                    "{\"tools\":[\"t" + i + "\"],\"prompts\":[\"p" + i + "\"]}"));
        }
        var r = new SkillProgressiveDisclosure().render(many, "skill-1 skill-2 skill-3");
        assertTrue(r.content().length() <= SkillProgressiveDisclosure.TOTAL_BUDGET_CHARS,
                "总量必须 ≤ 预算，实际=" + r.content().length());
    }

    @Test
    @DisplayName("T-4.8: 索引行格式与原注入格式兼容（- **name** (vX): desc）")
    void indexFormatCompatible() {
        var r = new SkillProgressiveDisclosure().render(threeSkills(), "");
        assertTrue(r.indexSection().contains("- **data-governance** (v1.0.0): "),
                "索引行格式必须兼容: " + r.indexSection());
        assertTrue(r.indexSection().lines().count() >= 4, "标题 + 3 行技能");
    }
}
