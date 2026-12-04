package com.chinacreator.gzcm.engine.ai.controller;

import java.util.List;

import com.chinacreator.gzcm.engine.ai.dto.AgentEvalReportVO;
import com.chinacreator.gzcm.engine.ai.service.AgentEvaluator.EvalItemResult;
import com.chinacreator.gzcm.engine.ai.service.AgentEvaluator.EvalReport;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P1-12 评估兜底标注契约（2026-12-04）。
 *
 * <p>任务书点名「启发式伪装模型评估」：LLM judge 失败回落启发式时，报告必须显式标注，
 * 消费方（hint 尾键）能区分「真模型评估」与「启发式兜底」。本测试锁住三条：</p>
 * <ul>
 *   <li>纯启发式（fallbackCount=总题数）⇒ hint 明示"启发式兜底…非模型评估"；</li>
 *   <li>混合（部分兜底）⇒ hint 明示"N/M"不完整；</li>
 *   <li>纯模型评估（fallbackCount=0）⇒ 无兜底提示。</li>
 * </ul>
 */
class AgentEvalFallbackLabelTest {

    private static EvalItemResult item(boolean fallback) {
        EvalItemResult i = new EvalItemResult();
        i.setQuestionId("q1");
        i.setScore(4);
        i.setRawScore(4.0);
        i.setFallback(fallback);
        i.setJudgeMode(fallback ? "HEURISTIC" : "LLM_JUDGE");
        return i;
    }

    private static EvalReport report(List<EvalItemResult> items, int fallbackCount, String judgeSummary) {
        EvalReport r = new EvalReport();
        r.setEvalId("eval-test");
        r.setStatus("completed");
        r.setItems(items);
        r.setTotalQuestions(items.size());
        r.setFallbackCount(fallbackCount);
        r.setJudgeSummary(judgeSummary);
        return r;
    }

    @Test
    @DisplayName("P1-12-A：纯启发式 ⇒ hint 明示非模型评估")
    void heuristicOnlyIsLabelled() {
        EvalReport r = report(List.of(item(true), item(true)), 2, "HEURISTIC_ONLY");
        AgentEvalReportVO vo = AgentEvalReportVO.of(r);
        assertTrue(vo.hint() != null && vo.hint().contains("启发式兜底"),
                "纯启发式报告必须带兜底提示，实际 hint=" + vo.hint());
        assertTrue(vo.hint().contains("非模型评估"), "必须明示非模型评估");
    }

    @Test
    @DisplayName("P1-12-B：混合 ⇒ hint 带 N/M 不完整提示")
    void mixedIsLabelledWithCount() {
        EvalReport r = report(List.of(item(true), item(false)), 1, "MIXED");
        AgentEvalReportVO vo = AgentEvalReportVO.of(r);
        assertTrue(vo.hint() != null && vo.hint().contains("1/2"),
                "混合评估必须给出兜底题数/总题数，实际 hint=" + vo.hint());
        assertTrue(vo.hint().contains("模型评估不完整"));
    }

    @Test
    @DisplayName("P1-12-C：纯 LLM judge ⇒ 无兜底提示（不误报）")
    void pureLlmHasNoFallbackHint() {
        EvalReport r = report(List.of(item(false)), 0, "LLM_JUDGE");
        AgentEvalReportVO vo = AgentEvalReportVO.of(r);
        assertNull(vo.hint(), "纯模型评估不应出现兜底提示");
    }

    @Test
    @DisplayName("P1-12-D：逐题明细携带 fallback/judgeMode 供前端区分")
    void itemCarriesFallbackFlag() {
        assertTrue(item(true).isFallback());
        assertFalse(item(false).isFallback());
        assertTrue("HEURISTIC".equals(item(true).getJudgeMode()));
        assertTrue("LLM_JUDGE".equals(item(false).getJudgeMode()));
    }
}
