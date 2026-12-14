/**
 * FlowPreview — 心智模型承载编排的只读流程图（2026-12-11 批）。
 *
 * <p>复用 AI 工作台画布单源：{@code pipelineToCanvas} 把 {@code definition_json.steps.graph}
 * 还原为 nodes/edges，节点渲染复用 {@code components/aiworkbench/logic/*Node}；
 * 只读（不可拖、不可连、不可选）。移动端降级为「节点 → 边」有序列表，
 * 避免小屏画布手势冲突。</p>
 *
 * <p>空图如实呈现（不造节点）：无 graph 的两形态（纯 blocks / 空定义）都走空态文案。</p>
 */
import React, { useMemo } from 'react';
import { ReactFlow, Background, type NodeTypes } from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import { ArrowRight } from 'lucide-react';
import LLMNode from '../../../components/aiworkbench/logic/LLMNode';
import ToolNode from '../../../components/aiworkbench/logic/ToolNode';
import OntologyNode from '../../../components/aiworkbench/logic/OntologyNode';
import ApprovalNode from '../../../components/aiworkbench/logic/ApprovalNode';
import ConditionNode from '../../../components/aiworkbench/logic/ConditionNode';
import TriggerNode from '../../../components/aiworkbench/logic/TriggerNode';
import { pipelineToCanvas } from '../../aiworkbench/logic-canvas/graph';
import type { AIPLogicPipeline } from '../../../types/aiworkbench';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';

const NODE_TYPES: NodeTypes = {
  llm: LLMNode,
  tool: ToolNode,
  ontology: OntologyNode,
  approval: ApprovalNode,
  condition: ConditionNode,
  trigger: TriggerNode,
};

interface Props {
  pipeline?: AIPLogicPipeline | null;
  loading?: boolean;
  error?: string | null;
  isMobile?: boolean;
}

export default function FlowPreview({ pipeline, loading, error, isMobile }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const { nodes, edges } = useMemo(() => pipelineToCanvas(pipeline ?? undefined), [pipeline]);

  if (loading) {
    return <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('workspace.new.model.flowLoading')}</p>;
  }
  if (error) {
    return <p className={`text-[11px] ${styles.dangerText}`}>{t('workspace.new.model.flowFailed', { msg: error })}</p>;
  }
  if (nodes.length === 0) {
    return <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('workspace.new.model.flowEmpty')}</p>;
  }

  if (isMobile) {
    // 移动端降级：按边序呈现「节点 → 节点」（拓扑顺序简化：入度 0 起逐边展开）
    const byId = new Map(nodes.map((n) => [n.id, n]));
    return (
      <ul className={`text-[11px] ${styles.cardText} space-y-1`} data-testid="flow-node-list">
        {edges.length > 0
          ? edges.map((e) => (
              <li key={e.id} className="flex items-center gap-1 flex-wrap">
                <span className="font-semibold">{String((byId.get(e.source)?.data as { label?: string })?.label ?? e.source)}</span>
                <ArrowRight size={10} />
                <span className="font-semibold">{String((byId.get(e.target)?.data as { label?: string })?.label ?? e.target)}</span>
              </li>
            ))
          : nodes.map((n) => (
              <li key={n.id} className="font-semibold">{String((n.data as { label?: string })?.label ?? n.id)}</li>
            ))}
      </ul>
    );
  }

  return (
    <div className={`h-72 rounded border ${styles.cardBorder}`} data-testid="flow-canvas">
      <ReactFlow
        nodes={nodes}
        edges={edges}
        nodeTypes={NODE_TYPES}
        fitView
        nodesDraggable={false}
        nodesConnectable={false}
        elementsSelectable={false}
        panOnDrag
        zoomOnScroll={false}
        proOptions={{ hideAttribution: true }}
      >
        <Background gap={16} />
      </ReactFlow>
    </div>
  );
}
