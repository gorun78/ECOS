package com.chinacreator.gzcm.engine.ai.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.chinacreator.gzcm.engine.ai.template.DefinitionJsonCodec;

/**
 * AipGraphValidator — AIP 逻辑编排保存期图校验（2026-12-21 属性面板重构批）。
 *
 * <p>此前 AIP 保存期零校验（仅 name 非空），节点类型/必填字段全部延迟到执行期才失败
 * （AIP-EXEC-01/02）。本类把「类型白名单 + 必填字段」提前到写入侧，返回机读问题列表，
 * 由 Controller 转 400。校验只作用于写入的图（steps.graph.nodes），历史行不回溯。</p>
 *
 * <p>必填口径与前端 {@code logic-canvas/nodeSchema.ts} 的 required 字段同源：
 * tool.toolName、condition.conditionExpr；其余类型均有合理缺省。未知类型一律拒绝。</p>
 */
public final class AipGraphValidator {

    /** 机读错误码（前端据此提示定位；API 只增不改）。 */
    public static final String CODE = "AIP-VAL-01";

    private AipGraphValidator() {
    }

    /** 校验 definition 的 steps.graph.nodes；返回空列表 = 通过（无 graph 时也通过）。 */
    @SuppressWarnings("unchecked")
    public static List<String> validate(String definitionJson) {
        List<String> issues = new ArrayList<>();
        Map<String, Object> def = DefinitionJsonCodec.read(definitionJson);
        Object steps = def.get("steps");
        Object graph = steps instanceof Map<?, ?> sm ? sm.get("graph") : null;
        if (!(graph instanceof Map<?, ?> gm)) {
            return issues;
        }
        Object nodesRaw = gm.get("nodes");
        if (!(nodesRaw instanceof List<?> nodes)) {
            return issues;
        }
        int idx = 0;
        for (Object item : nodes) {
            idx++;
            if (!(item instanceof Map<?, ?> node)) {
                issues.add(CODE + ": 第 " + idx + " 个节点不是对象");
                continue;
            }
            Map<String, Object> nm = (Map<String, Object>) node;
            String id = nm.get("id") == null ? ("#" + idx) : String.valueOf(nm.get("id"));
            Map<String, Object> data = nm.get("data") instanceof Map<?, ?> dm
                    ? (Map<String, Object>) dm : Map.of();
            Object typeRaw = data.get("type") != null ? data.get("type") : nm.get("type");
            String type = typeRaw == null ? "" : String.valueOf(typeRaw);
            if (!AipNodeTypesCatalog.SUPPORTED.contains(type)) {
                issues.add(CODE + ": 节点 " + id + " 类型 '" + type + "' 不在合法节点目录");
                continue;
            }
            Map<String, Object> config = data.get("config") instanceof Map<?, ?> cm
                    ? (Map<String, Object>) cm
                    : (nm.get("config") instanceof Map<?, ?> nc ? (Map<String, Object>) nc : Map.of());
            for (String required : requiredFieldsOf(type)) {
                Object v = config.get(required);
                if (v == null || String.valueOf(v).isBlank()) {
                    issues.add(CODE + ": 节点 " + id + "(" + type + ") 缺少必填字段 " + required);
                }
            }
        }
        return issues;
    }

    /** 与前端 nodeSchema required 同源的必填字段表。 */
    static List<String> requiredFieldsOf(String type) {
        return switch (type) {
            case "tool" -> List.of("toolName");
            case "condition" -> List.of("conditionExpr");
            default -> List.of();
        };
    }
}
