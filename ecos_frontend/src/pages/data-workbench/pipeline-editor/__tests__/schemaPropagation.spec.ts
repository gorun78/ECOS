/**
 * schemaPropagation unit tests — pure logic (no DOM), run with --environment=node.
 *
 * @license Apache-2.0
 */

import { describe, it, expect } from 'vitest';
import type { Node } from '@xyflow/react';
import {
  columnsFromAggregate,
  columnsFromSelect,
  derivePipelineSchemas,
  upstreamColumnsFor,
} from '../schemaPropagation';

function n(id: string, nodeType: string, config: Record<string, unknown> = {}): Node {
  return { id, type: nodeType, position: { x: 0, y: 0 }, data: { label: id, nodeType, config } } as unknown as Node;
}

describe('schemaPropagation', () => {
  it('SELECT spec: strings / alias wins / constant alias / invalid', () => {
    expect(columnsFromSelect(['id', 'amount'])).toEqual(['id', 'amount']);
    expect(columnsFromSelect(['id', { alias: 'amt', source: 'amount' }])).toEqual(['id', 'amt']);
    expect(columnsFromSelect([{ alias: 'tag', value: 'x' }])).toEqual(['tag']);
    expect(columnsFromSelect([])).toBeNull();
    expect(columnsFromSelect(null)).toBeNull();
  });

  it('AGGREGATE spec: groupBy + aggregate aliases; empty groupBy unknown', () => {
    expect(columnsFromAggregate(['region'], [
      { fn: 'sum', column: 'amount', alias: 'total' },
      { fn: 'count', column: 'id' },
    ])).toEqual(['region', 'total', 'count_id']);
    expect(columnsFromAggregate([], [])).toBeNull();
    expect(columnsFromAggregate(null, null)).toBeNull();
  });

  it('full chain: SELECT output propagates through FILTER passthrough', () => {
    const nodes = [
      n('src', 'SOURCE_JDBC'),
      n('sel', 'TRANSFORM_SELECT', { columns: ['id', 'amount'] }),
      n('flt', 'TRANSFORM_FILTER', { condition: 'amount > 0' }),
    ];
    const edges = [{ source: 'src', target: 'sel' }, { source: 'sel', target: 'flt' }];
    const schemas = derivePipelineSchemas(nodes, edges);
    expect(schemas.get('src')).toBeNull();
    expect(schemas.get('sel')).toEqual(['id', 'amount']);
    expect(schemas.get('flt')).toEqual(['id', 'amount']);
    expect(upstreamColumnsFor('flt', schemas, edges)).toEqual(['id', 'amount']);
  });

  it('AGGREGATE with unknown upstream → unknown output', () => {
    const nodes = [n('src', 'SOURCE_JDBC'), n('agg', 'TRANSFORM_AGGREGATE', { groupBy: ['r'], aggregates: [] })];
    const edges = [{ source: 'src', target: 'agg' }];
    const schemas = derivePipelineSchemas(nodes, edges);
    expect(schemas.get('agg')).toBeNull();
  });

  it('multi-input union (JOIN-fed SELECT sees both sides)', () => {
    const nodes = [
      n('a', 'SOURCE_JDBC'),
      n('sa', 'TRANSFORM_SELECT', { columns: ['id'] }),
      n('sb', 'TRANSFORM_SELECT', { columns: ['code'] }),
      n('j', 'JOIN', { joinType: 'inner' }),
    ];
    const edges = [
      { source: 'a', target: 'sa' },
      { source: 'a', target: 'sb' },
      { source: 'sa', target: 'j' },
      { source: 'sb', target: 'j' },
    ];
    const schemas = derivePipelineSchemas(nodes, edges);
    // JOIN itself is unknown-typed, but upstreamColumnsFor is used by the
    // property panel to build join-key dropdowns.
    expect(upstreamColumnsFor('j', schemas, edges)).toEqual(['id', 'code']);
  });
});
