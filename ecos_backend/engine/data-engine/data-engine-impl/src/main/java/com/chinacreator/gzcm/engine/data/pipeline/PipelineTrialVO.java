package com.chinacreator.gzcm.engine.data.pipeline;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 单节点试跑结果 VO —— 输出 schema + 样例行 + 耗时。
 *
 * @author DataBridge Datanet Team
 */
@Data
public class PipelineTrialVO {

    /** 试跑节点类型 */
    private String type;

    /** 输出行数 */
    private long outputRows;

    /** 输出列名（取自首行键集；空输出为空列表） */
    private List<String> columnsOut;

    /** 输出样例行（前 100 行） */
    private List<Map<String, Object>> sampleRows;

    /** 耗时（毫秒） */
    private long elapsedMs;
}
