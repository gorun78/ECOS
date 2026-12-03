package com.chinacreator.gzcm.workspace.formula;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 公式版本化（T-6.7，2026-12-01；REQ-D6）。
 *
 * <p><b>A1 版本追溯</b>：save 追加 revision（PRIMARY KEY (formula_id, revision)），
 * listVersions 全量可查；回滚 = getVersion(历史 revision) 取回原文（不删后续版本——追溯面只读）。</p>
 *
 * <p><b>A2 可复算</b>：每次保存记录 result_inputs（输入快照 JSONB）+ last_result；
 * recompute(formulaId, revision) 用同公式+同输入经 {@link FormulaEngine} 重算并比对。</p>
 *
 * @license Apache-2.0
 */
@Service
public class FormulaVersionService {

    private static final Logger log = LoggerFactory.getLogger(FormulaVersionService.class);

    private final JdbcTemplate jdbc;

    public FormulaVersionService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 保存新版本（追加 revision）。返回 (formulaId, revision)；存储不可用返回 null。 */
    public Map<String, Object> save(String formulaId, String formulaText, String editedBy,
                                    Map<String, Double> inputs) {
        if (jdbc == null || formulaText == null || formulaText.isBlank()) {
            return null;
        }
        String id = formulaId == null || formulaId.isBlank() ? UUID.randomUUID().toString() : formulaId;
        try {
            Integer maxRev = jdbc.queryForObject(
                    "SELECT COALESCE(MAX(revision), 0) FROM ecos_control.ecos_formula_version WHERE formula_id = ?",
                    Integer.class, id);
            int rev = (maxRev == null ? 0 : maxRev) + 1;
            double result = FormulaEngine.evaluate(formulaText, inputs);
            String inputsJson = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(inputs);
            jdbc.update("INSERT INTO ecos_control.ecos_formula_version "
                            + "(formula_id, revision, formula_text, last_result, result_inputs_json, edited_by) "
                            + "VALUES (?, ?, ?, ?, ?::jsonb, ?)",
                    id, rev, formulaText, result, inputsJson, editedBy);
            return Map.of("formulaId", id, "revision", rev, "result", result);
        } catch (Exception e) {
            log.warn("公式保存失败 id={} err={}", id, e.getMessage());
            return null;
        }
    }

    /** 版本全量（A1 追溯）。 */
    public List<Map<String, Object>> listVersions(String formulaId) {
        if (jdbc == null || formulaId == null) {
            return List.of();
        }
        return jdbc.queryForList(
                "SELECT revision, formula_text AS \"formulaText\", last_result AS \"lastResult\", "
                        + "result_inputs_json::text AS \"resultInputs\", edited_by AS \"editedBy\", "
                        + "create_time AS \"createTime\" "
                        + "FROM ecos_control.ecos_formula_version WHERE formula_id = ? "
                        + "ORDER BY revision ASC", formulaId);
    }

    /** 取指定版本（回滚读取面：不删后续版本）。 */
    public Map<String, Object> getVersion(String formulaId, int revision) {
        if (jdbc == null || formulaId == null) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT revision, formula_text AS \"formulaText\", last_result AS \"lastResult\", "
                        + "result_inputs_json::text AS \"resultInputs\" "
                        + "FROM ecos_control.ecos_formula_version WHERE formula_id = ? AND revision = ?",
                formulaId, revision);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * 复算（A2）：用历史版本公式 + 当时输入快照重算，返回 {recomputed, stored, match}。
     */
    public Map<String, Object> recompute(String formulaId, int revision) {
        Map<String, Object> row = getVersion(formulaId, revision);
        if (row == null) {
            return Map.of();
        }
        try {
            String text = String.valueOf(row.get("formulaText"));
            @SuppressWarnings("unchecked")
            Map<String, Double> inputs = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(String.valueOf(row.get("resultInputs")), Map.class);
            double recomputed = FormulaEngine.evaluate(text, inputs);
            double stored = ((Number) row.get("lastResult")).doubleValue();
            return Map.of("recomputed", recomputed, "stored", stored,
                    "match", Math.abs(recomputed - stored) < 1e-6);
        } catch (Exception e) {
            log.warn("公式复算失败 id={} rev={} err={}", formulaId, revision, e.getMessage());
            return Map.of();
        }
    }
}
