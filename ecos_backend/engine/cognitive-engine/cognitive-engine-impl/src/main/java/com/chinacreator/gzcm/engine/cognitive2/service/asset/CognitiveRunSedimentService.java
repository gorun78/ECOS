package com.chinacreator.gzcm.engine.cognitive2.service.asset;

import com.chinacreator.gzcm.common.cognitive.HypothesisVO;
import com.chinacreator.gzcm.common.exception.BusinessException;
import com.chinacreator.gzcm.engine.cognitive2.dao.HypothesisDao;
import com.chinacreator.gzcm.engine.cognitive2.dto.HypothesisSaveDTO;
import com.chinacreator.gzcm.engine.cognitive2.service.CognitiveHypothesisService;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * V394（知识工作台重组）：场景运行结果沉淀为认知资产草稿。
 *
 * <p>口径（用户裁决）：认知资产正文唯一源 = 认知域（Belief/Hypothesis/Model/DecisionBasis），
 * 沉淀只创建 <b>DRAFT 草稿</b>（lifecycle_state=DRAFT，12 态机首态），后续生命周期迁移仍走
 * {@link CognitiveAssetLifecycleService#transition} 唯一入口；不落知识条目（守 C/K 互斥）。</p>
 *
 * <p>幂等：业务键 {@code SED-{runId}-{resultType}} 作 hypothesis_code，重复沉淀返回既有资产。</p>
 */
@Service
public class CognitiveRunSedimentService {

    private static final Set<String> RESULT_TYPES = Set.of(
            "DIAGNOSE", "FORECAST", "SIMULATE", "STRATEGY", "ADVICE");

    private final CognitiveHypothesisService hypothesisService;
    private final HypothesisDao hypothesisDao;

    public CognitiveRunSedimentService(CognitiveHypothesisService hypothesisService,
                                       HypothesisDao hypothesisDao) {
        this.hypothesisService = hypothesisService;
        this.hypothesisDao = hypothesisDao;
    }

    /**
     * 沉淀一条场景运行结果为认知资产草稿（Hypothesis 承载，DRAFT 态）。
     *
     * @param runId       场景运行 id（必填；幂等键组成）
     * @param scenarioId  场景 id（可选，回填）
     * @param resultType  DIAGNOSE/FORECAST/SIMULATE/STRATEGY/ADVICE（必填）
     * @param title       资产标题（必填；作假设陈述）
     * @param summary     摘要（可选，与 title 合并为陈述）
     * @param evidenceRefs 证据引用 id 列表（可选）
     */
    public Map<String, Object> sediment(String runId, String scenarioId, String resultType,
                                        String title, String summary, List<String> evidenceRefs) {
        if (runId == null || runId.isBlank()) {
            throw new BusinessException(400, "COG-400: runId 必填");
        }
        if (title == null || title.isBlank()) {
            throw new BusinessException(400, "COG-400: title 必填");
        }
        String type = resultType == null ? "" : resultType.trim().toUpperCase(Locale.ROOT);
        if (!RESULT_TYPES.contains(type)) {
            throw new BusinessException(400, "COG-400: resultType 非法（合法值: " + RESULT_TYPES + "）");
        }
        String code = "SED-" + runId.trim() + "-" + type;

        HypothesisSaveDTO dto = new HypothesisSaveDTO();
        dto.setHypothesisCode(code);
        String statement = summary == null || summary.isBlank()
                ? title.trim() : title.trim() + "：" + summary.trim();
        dto.setStatement(statement);
        dto.setScenarioId(scenarioId == null || scenarioId.isBlank() ? null : scenarioId.trim());
        dto.setReason("场景运行沉淀 resultType=" + type + " runId=" + runId.trim());
        if (evidenceRefs != null && !evidenceRefs.isEmpty()) {
            dto.setEvidenceIds(evidenceRefs);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceRunId", runId.trim());
        out.put("resultType", type);
        try {
            HypothesisVO vo = hypothesisService.register(dto);
            // register 产 PROPOSED 态；沉淀资产按裁决落 DRAFT 草稿（12 态机首态）
            hypothesisDao.updateLifecycleState(vo.getId(), "DRAFT", "system");
            out.put("assetId", vo.getId());
            out.put("assetType", "HYPOTHESIS");
            out.put("lifecycleState", "DRAFT");
            out.put("idempotent", false);
            return out;
        } catch (BusinessException e) {
            // hypothesis_code 幂等命中 ⇒ 返回既有资产（不重复创建，不伪装新建）
            if (e.getMessage() != null && e.getMessage().contains("已存在")) {
                out.put("assetId", null);
                out.put("assetType", "HYPOTHESIS");
                out.put("lifecycleState", "DRAFT");
                out.put("idempotent", true);
                out.put("note", "同 runId+resultType 已沉淀过，返回幂等标记");
                return out;
            }
            throw e;
        }
    }
}
