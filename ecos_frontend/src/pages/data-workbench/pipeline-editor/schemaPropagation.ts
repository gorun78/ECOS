/**
 * schemaPropagation — derive output columns for every node in a pipeline DAG.
 *
 * Phase 3 (schema 传播): downstream nodes (SELECT dropdown, FILTER hints,
 * SORT / GROUP BY column pickers) need to know the columns produced by their
 * upstream node. This module computes a best-effort `nodeId → string[]`
 * mapping purely from the DAG + node configs (no backend call):
 *
 *   - TRANSFORM_SELECT  → columns from the SELECT spec (alias wins);
 *   - TRANSFORM_AGGREGATE → groupBy columns + aggregate aliases;
 *   - TRANSFORM_DISTINCT / TRANSFORM_FILTER / TRANSFORM_SORT → passthrough;
 *   - SINK_MINIO 写入后不改变列（无下游语义）；
 *   - SOURCE_* / TRANSFORM_SQL / JOIN / etc. → unknown (null) — the UI falls
 *     back to free-text input rather than guessing.
 *
 * Unknown is contagious: once a node's input schema is unknown, a mapping
 * operator's output is unknown too. Returned maps always contain every node id
 * (value null = unknown) so callers can distinguish "computed, unknown" from
 * "not computed".
 *
 * @license Apache-2.0
 */

import type { Node } from '@xyflow/react';
import type { AggregateSpec, NodeConfig, PipelineNodeType, SelectColumn, SortSpec } from './types';

/** Columns that pass through unchanged (filter/sort/distinct keep the row shape). */
const PASSTHROUGH_TYPES = new Set<PipelineNodeType>(['TRANSFORM_FILTER', 'TRANSFORM_SORT', 'TRANSFORM_DISTINCT']);

/** Types whose output schema cannot be inferred from config alone. */
const UNKNOWN_TYPES = new Set<PipelineNodeType>([
  'SOURCE_JDBC', 'SOURCE_CSV', 'SOURCE_REST', 'SOURCE_CDC', 'SOURCE_MINIO',
  'TRANSFORM_SQL', 'TRANSFORM_UDF', 'TRANSFORM_DOC_PARSE', 'JOIN',
  'SINK', 'SINK_MINIO', 'OUTPUT_OBJECT',
]);

function nodeTypeOf(node: Node): PipelineNodeType {
  const cfg = (node.data ?? {}) as unknown as NodeConfig;
  return cfg.nodeType || (node.type as PipelineNodeType) || 'TRANSFORM_SQL';
}

function readConfig(node: Node): Record<string, unknown> {
  const cfg = (node.data ?? {}) as unknown as NodeConfig;
  return (cfg.config || {}) as Record<string, unknown>;
}

/** SELECT spec → output column names (alias wins; constant columns keep alias). */
export function columnsFromSelect(spec: unknown): string[] | null {
  if (!Array.isArray(spec)) return null;
  const cols: string[] = [];
  for (const item of spec as SelectColumn[]) {
    if (typeof item === 'string') {
      const name = item.trim();
      if (name) cols.push(name);
      continue;
    }
    if (item && typeof item === 'object') {
      const alias = (item as { alias?: string }).alias?.trim();
      const source = (item as { source?: string }).source?.trim();
      if (alias) cols.push(alias);
      else if (source) cols.push(source);
    }
  }
  return cols.length > 0 ? cols : null;
}

/** AGGREGATE spec → groupBy columns + aggregate aliases. */
export function columnsFromAggregate(groupBy: unknown, aggregates: unknown): string[] | null {
  if (!Array.isArray(groupBy) || groupBy.length === 0) return null;
  const cols = groupBy.map((g) => String(g)).filter((g) => g.trim() !== '');
  if (cols.length === 0) return null;
  if (Array.isArray(aggregates)) {
    for (const agg of aggregates as AggregateSpec[]) {
      const alias = agg?.alias?.trim();
      if (alias) cols.push(alias);
      else if (agg?.column) cols.push(`${agg.fn}_${agg.column}`);
    }
  }
  return cols;
}

/** SORT spec → column names (used only for validation hints, not schema). */
export function columnsFromSort(spec: unknown): string[] {
  if (!Array.isArray(spec)) return [];
  return (spec as SortSpec[])
    .map((s) => (s && typeof s === 'object' ? String(s.column || '').trim() : ''))
    .filter((c) => c !== '');
}

/**
 * Compute output schema for every node.
 *
 * @param nodes React Flow nodes
 * @param edges DAG edges (source → target)
 * @returns map nodeId → output columns, or null when unknown
 */
export function derivePipelineSchemas(
  nodes: Node[],
  edges: { source: string; target: string }[],
): Map<string, string[] | null> {
  const incoming = new Map<string, string[]>();
  const byId = new Map<string, Node>();
  for (const n of nodes) {
    incoming.set(n.id, []);
    byId.set(n.id, n);
  }
  for (const e of edges) {
    incoming.get(e.target)?.push(e.source);
  }

  const order = topoOrder(nodes, edges);
  const result = new Map<string, string[] | null>();

  for (const id of order) {
    const node = byId.get(id);
    if (!node) continue;
    const type = nodeTypeOf(node);
    const config = readConfig(node);
    const upstreamIds = incoming.get(id) || [];
    // Upstream schema: single input = its schema; multiple inputs = union of
    // known schemas (JOIN semantics); all unknown = unknown.
    const upstreamSchemas = upstreamIds.map((uid) => result.get(uid) ?? null);
    const upstream =
      upstreamSchemas.length === 0
        ? null
        : upstreamSchemas.every((s) => s === null)
          ? null
          : mergeSchemas(upstreamSchemas);

    if (type === 'TRANSFORM_SELECT') {
      // SELECT does not require upstream knowledge if all columns are literals.
      const fromSpec = columnsFromSelect(config.columns);
      result.set(id, fromSpec);
      continue;
    }
    if (type === 'TRANSFORM_AGGREGATE') {
      const cols = columnsFromAggregate(config.groupBy, config.aggregates);
      result.set(id, upstream === null ? null : cols);
      continue;
    }
    if (PASSTHROUGH_TYPES.has(type)) {
      result.set(id, upstream);
      continue;
    }
    if (UNKNOWN_TYPES.has(type)) {
      result.set(id, null);
      continue;
    }
    result.set(id, null);
  }

  // Nodes not visited by topoOrder (e.g. part of a cycle) → unknown.
  for (const n of nodes) {
    if (!result.has(n.id)) result.set(n.id, null);
  }
  return result;
}

/** Merge multiple upstream schemas into an ordered union (dedup, stable order). */
function mergeSchemas(schemas: (string[] | null)[]): string[] | null {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const s of schemas) {
    if (!s) continue;
    for (const c of s) {
      if (!seen.has(c)) {
        seen.add(c);
        out.push(c);
      }
    }
  }
  return out.length > 0 ? out : null;
}

/** Kahn topological order (cycle nodes appended at the end, schema = unknown). */
function topoOrder(nodes: Node[], edges: { source: string; target: string }[]): string[] {
  const indeg = new Map<string, number>();
  const adj = new Map<string, string[]>();
  for (const n of nodes) {
    indeg.set(n.id, 0);
    adj.set(n.id, []);
  }
  for (const e of edges) {
    if (!indeg.has(e.source) || !indeg.has(e.target)) continue;
    indeg.set(e.target, (indeg.get(e.target) || 0) + 1);
    adj.get(e.source)?.push(e.target);
  }
  const queue: string[] = [];
  for (const [id, d] of indeg.entries()) if (d === 0) queue.push(id);
  const order: string[] = [];
  const seen = new Set<string>();
  while (queue.length > 0) {
    const cur = queue.shift()!;
    if (seen.has(cur)) continue;
    seen.add(cur);
    order.push(cur);
    for (const next of adj.get(cur) || []) {
      const d = (indeg.get(next) || 0) - 1;
      indeg.set(next, d);
      if (d === 0) queue.push(next);
    }
  }
  for (const n of nodes) if (!seen.has(n.id)) order.push(n.id);
  return order;
}

/** Columns available to a node's config (union of direct upstream schemas). */
export function upstreamColumnsFor(
  nodeId: string,
  schemas: Map<string, string[] | null>,
  edges: { source: string; target: string }[],
): string[] {
  const ups = edges.filter((e) => e.target === nodeId).map((e) => schemas.get(e.source) ?? null);
  return mergeSchemas(ups) ?? [];
}
