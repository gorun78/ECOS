package com.chinacreator.gzcm.engine.data.pipeline;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 单节点试跑请求 DTO —— 只跑一个算子，输入行内联提供。
 *
 * <p>用于编辑器里对单个算子做「输入 → 输出」验证（ETL 调试最小闭环）。
 * 写节点（SINK / SINK_MINIO / OUTPUT_OBJECT / TRANSFORM_DOC_PARSE）有落库/落湖副作用，
 * 试跑端点显式拒绝。
 *
 * @author DataBridge Datanet Team
 */
@Data
public class PipelineTrialDTO {

    /** 节点类型（须在 PipelineNodeTypesCatalog.SUPPORTED 内） */
    private String type;

    /** 节点配置（结构同 PipelineNode.config） */
    private Map<String, Object> config;

    /** 内联输入行（SOURCE_* 节点可为空；TRANSFORM_* 节点即上游样例行） */
    private List<Map<String, Object>> inputRows;
}
