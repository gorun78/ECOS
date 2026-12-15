/**
 * flowMapping — ReactFlow ↔ backend PipelineNode 转换（从 PipelineFlowEditor 抽出，控行数）。
 * @license Apache-2.0
 */

import type { Node } from '@xyflow/react';
import type { NodeConfig, PipelineSaveEdge } from './types';
import type { PipelineNode } from '../types';

/** Read a numeric position from a backend node (tolerant of field-name variants). */
export function readPosition(n: PipelineNode): { x: number; y: number } {
  const anyN = n as unknown as Record<string, unknown>;
  const x = (anyN.positionX as number) ?? (anyN.x as number) ?? (anyN.left as number) ?? 0;
  const y = (anyN.positionY as number) ?? (anyN.y as number) ?? (anyN.top as number) ?? 0;
  return { x: Number(x) || 0, y: Number(y) || 0 };
}

/** Convert a backend PipelineNode (+ its dependsOn) into ReactFlow node/edges. */
export function backendNodeToFlow(n: PipelineNode, idx: number): { node: Node; edges: PipelineSaveEdge[] } {
  const id = n.id || `node-${idx}`;
  const { x, y } = readPosition(n);
  const nodeConfig: NodeConfig = {
    label: n.name || n.type || id,
    nodeType: (n.type as NodeConfig['nodeType']) || 'TRANSFORM_SQL',
    config: (n.config as NodeConfig['config']) || {},
    nodeStatus: 'idle',
  };
  const node: Node = {
    id,
    type: n.type || 'TRANSFORM_SQL',
    position: { x, y },
    data: nodeConfig as unknown as Record<string, unknown>,
  };
  // dependsOn → edges (each upstream id becomes an edge from upstream → this)
  const dependsOn = (n as unknown as { dependsOn?: string[] }).dependsOn || [];
  const edges: PipelineSaveEdge[] = dependsOn
    .filter((from) => Boolean(from))
    .map((from) => ({ from, to: id }));
  return { node, edges };
}
