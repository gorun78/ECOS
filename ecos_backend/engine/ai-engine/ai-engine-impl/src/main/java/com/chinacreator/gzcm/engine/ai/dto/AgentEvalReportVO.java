package com.chinacreator.gzcm.engine.ai.dto;

import com.chinacreator.gzcm.engine.ai.service.AgentEvaluator.EvalReport;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 评估报告：10 基键 + {@code [/dimensionAvgs][/items][/hint]}（条件键 NON_NULL，尾序同旧 Map）。
 */
@JsonPropertyOrder({"evalId", "questionSet", "status", "totalQuestions", "totalScore", "avgScore",
        "grade", "totalDurationMs", "startedAt", "completedAt", "dimensionAvgs", "items", "hint"})
public record AgentEvalReportVO(
        String evalId,
        String questionSet,
        String status,
        int totalQuestions,
        double totalScore,
        double avgScore,
        String grade,
        long totalDurationMs,
        String startedAt,
        String completedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) AgentEvalDimensionsVO dimensionAvgs,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<AgentEvalItemVO> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) String hint) {

    public static AgentEvalReportVO of(EvalReport report) {
        List<AgentEvalItemVO> items = report.getItems() == null ? null
                : report.getItems().stream().map(AgentEvalItemVO::of).collect(Collectors.toList());
        String hint = "running".equals(report.getStatus())
                ? "评估仍在运行中，请稍后重新查询" : null;
        // P1-12：兜底标注经既有 hint 尾键透出（不改键序）；启发式评分不得被当作模型评估
        String judgeSummary = report.getJudgeSummary();
        if (judgeSummary != null && !"LLM_JUDGE".equals(judgeSummary)) {
            String fallbackHint = "HEURISTIC_ONLY".equals(judgeSummary)
                    ? "本次评分为启发式兜底（LLM judge 未生效），非模型评估"
                    : "部分题目为启发式兜底（" + report.getFallbackCount() + "/"
                            + report.getTotalQuestions() + "），模型评估不完整";
            hint = hint == null ? fallbackHint : hint + "；" + fallbackHint;
        }
        return new AgentEvalReportVO(
                report.getEvalId(),
                report.getQuestionSet(),
                report.getStatus(),
                report.getTotalQuestions(),
                report.getTotalScore(),
                report.getAvgScore(),
                report.getGrade(),
                report.getTotalDurationMs(),
                report.getStartedAt(),
                report.getCompletedAt(),
                report.getDimensionAvgs() == null ? null
                        : AgentEvalDimensionsVO.of(report.getDimensionAvgs()),
                items,
                hint);
    }
}
