package com.chinacreator.gzcm.engine.data.pipeline;

import com.chinacreator.gzcm.common.exception.ValidationException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 单节点试跑服务 —— 在编辑器内对单个算子做「输入样例 → 输出样例」验证。
 *
 * <p>边界与口径：
 * <ul>
 *   <li>仅支持纯内存帧算子（TRANSFORM_FILTER/SELECT/AGGREGATE/DISTINCT/SORT），
 *       与 {@link FrameOps} 共用内核 —— 试跑结果即主执行器结果；</li>
 *   <li>写节点（SINK/SINK_MINIO/OUTPUT_OBJECT/TRANSFORM_DOC_PARSE）有落库/落湖副作用，
 *       显式拒绝，避免试跑污染业务数据；</li>
 *   <li>SOURCE_* 需要真实数据源连接，属「调试会话」（PipelineDebugService）职责，不在试跑范围。</li>
 * </ul>
 *
 * @author DataBridge Datanet Team
 */
@Service
public class PipelineTrialService {

    /** 样例行上限（与调试会话 SAMPLE_LIMIT 同口径） */
    private static final int SAMPLE_LIMIT = 100;

    /** 可试跑的纯内存算子 */
    private static final Set<String> TRIALABLE_TYPES = Set.of(
            "TRANSFORM_FILTER", "TRANSFORM_SELECT", "TRANSFORM_AGGREGATE",
            "TRANSFORM_DISTINCT", "TRANSFORM_SORT");

    /** 有落库/落湖副作用的写节点（试跑显式拒绝） */
    private static final Set<String> WRITE_TYPES = Set.of(
            "SINK", "SINK_MINIO", "OUTPUT_OBJECT", "TRANSFORM_DOC_PARSE");

    /**
     * 执行单节点试跑。
     *
     * @param dto 节点类型 + 配置 + 内联输入行
     * @return 输出行数 / 列名 / 样例行 / 耗时
     * @throws ValidationException 类型不支持或配置非法（信息含配置键定位）
     */
    public PipelineTrialVO trial(PipelineTrialDTO dto) {
        if (dto == null || dto.getType() == null || dto.getType().isBlank()) {
            throw new ValidationException("type", "试跑请求须指定节点类型");
        }
        String type = dto.getType().trim();
        if (WRITE_TYPES.contains(type)) {
            throw new ValidationException("type",
                    "写节点有落库/落湖副作用，不支持单节点试跑: " + type
                            + "（请用调试会话或整管道执行验证写入）");
        }
        if (!TRIALABLE_TYPES.contains(type)) {
            throw new ValidationException("type",
                    "单节点试跑当前支持: TRANSFORM_FILTER/SELECT/AGGREGATE/DISTINCT/SORT，实际: " + type);
        }
        Map<String, Object> config = dto.getConfig() == null ? Collections.emptyMap() : dto.getConfig();
        List<Map<String, Object>> input = dto.getInputRows() == null
                ? new ArrayList<>() : dto.getInputRows();

        long start = System.currentTimeMillis();
        List<Map<String, Object>> out = switch (type) {
            case "TRANSFORM_FILTER" -> FrameOps.filter(input,
                    config.get("condition") == null ? null : String.valueOf(config.get("condition")));
            case "TRANSFORM_SELECT" -> FrameOps.select(input, config.get("columns"));
            case "TRANSFORM_AGGREGATE" -> FrameOps.aggregate(input, config.get("groupBy"), config.get("aggregates"));
            case "TRANSFORM_DISTINCT" -> FrameOps.distinct(input, config.get("keys"));
            case "TRANSFORM_SORT" -> FrameOps.sort(input, config.get("sortBy"), config.get("sortKeys"));
            default -> throw new ValidationException("type", "不支持的试跑节点类型: " + type);
        };
        long elapsed = System.currentTimeMillis() - start;

        PipelineTrialVO vo = new PipelineTrialVO();
        vo.setType(type);
        vo.setOutputRows(out.size());
        vo.setColumnsOut(out.isEmpty()
                ? List.of() : new ArrayList<>(out.get(0).keySet()));
        vo.setSampleRows(out.size() > SAMPLE_LIMIT ? new ArrayList<>(out.subList(0, SAMPLE_LIMIT)) : out);
        vo.setElapsedMs(elapsed);
        return vo;
    }
}
