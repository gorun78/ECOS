/**
 * FrameOpForms — ETL 算子整理一期：配置化帧变换五件套的属性表单
 * （TRANSFORM_FILTER / SELECT / AGGREGATE / DISTINCT / SORT）。
 *
 * <p>独立成文件（PropertyPanel 已 >700 行；前端铁律组件 ≤800 行）。
 * 表单字段与后端 FrameOps 的配置键逐字对齐：condition / columns / groupBy+aggregates /
 * keys / sortBy —— 键名即契约，改键必须同时改 FrameOps 与 pipelineValidation.ts。</p>
 * @license Apache-2.0
 */

import React, { useCallback } from 'react';
import { Plus, Trash2 } from 'lucide-react';
import type { AggregateSpec, NodeConfig, SortSpec } from './types';

export interface FrameOpFormProps {
  styles: Record<string, string>;
  t: (key: string, params?: Record<string, string | number>) => string;
  nodeConfig: NodeConfig['config'];
  nodeId: string;
  onUpdateNode: (nodeId: string, config: Partial<NodeConfig>) => void;
  /** 上游可得列（列传播推导结果；空 = 未知，表单退化为自由输入）。 */
  availableColumns?: string[];
}

/** 列提示 datalist（不限制自由输入，只是补全建议）。 */
const ColumnDatalist: React.FC<{ id: string; columns?: string[] }> = ({ id, columns }) => {
  if (!columns || columns.length === 0) return null;
  return (
    <datalist id={id}>
      {columns.map((c) => <option key={c} value={c} />)}
    </datalist>
  );
};

const FieldLabel: React.FC<{ styles: Record<string, string>; children: React.ReactNode }> = ({ styles, children }) => (
  <label className={`text-[11px] ${styles.muted} block mb-1`}>{children}</label>
);

const inputCls = (styles: Record<string, string>) =>
  `w-full px-2 py-1 text-xs border rounded ${styles.cardBorder} outline-none ${styles.cardBg} ${styles.cardText}`;

const Hint: React.FC<{ styles: Record<string, string>; children: React.ReactNode }> = ({ styles, children }) => (
  <p className={`text-[10px] ${styles.muted} mt-0.5`}>{children}</p>
);

// ─── TRANSFORM_FILTER ────────────────────────────────────────

export const FilterForm: React.FC<FrameOpFormProps> = React.memo(({ styles, t, nodeConfig, nodeId, onUpdateNode }) => {
  const setCfg = useCallback((field: string, value: unknown) => {
    onUpdateNode(nodeId, { config: { ...nodeConfig, [field]: value } } as Partial<NodeConfig>);
  }, [nodeConfig, nodeId, onUpdateNode]);

  return (
    <div>
      <FieldLabel styles={styles}>{t('dw.pipeline.prop.filterCondition')}</FieldLabel>
      <textarea value={nodeConfig.condition ?? ''} rows={3}
        onChange={(e) => setCfg('condition', e.target.value)}
        className={`${inputCls(styles)} font-mono`}
        placeholder="amount >= 100 and status = 'PAID'" />
      <Hint styles={styles}>{t('dw.pipeline.prop.filterHint')}</Hint>
    </div>
  );
});

// ─── TRANSFORM_SELECT ────────────────────────────────────────

export const SelectForm: React.FC<FrameOpFormProps> = React.memo(({ styles, t, nodeConfig, nodeId, onUpdateNode }) => {
  const raw = nodeConfig.columns;
  // SINK_MINIO 的 columns 为 string[]；SELECT 的列规格可以是字符串或 {alias, source} 对象
  const csv = Array.isArray(raw)
    ? raw.map((c) => (typeof c === 'string' ? c : `${c.alias}=${c.source ?? ''}`)).join(', ')
    : '';
  const setCfg = useCallback((field: string, value: unknown) => {
    onUpdateNode(nodeId, { config: { ...nodeConfig, [field]: value } } as Partial<NodeConfig>);
  }, [nodeConfig, nodeId, onUpdateNode]);

  return (
    <div>
      <FieldLabel styles={styles}>{t('dw.pipeline.prop.selectColumns')}</FieldLabel>
      <input type="text" value={csv}
        onChange={(e) => {
          const cols = e.target.value.split(',').map((x) => x.trim()).filter(Boolean);
          setCfg('columns', cols);
        }}
        className={`${inputCls(styles)} font-mono`}
        placeholder="id, name, aliased=source_col" />
      <Hint styles={styles}>{t('dw.pipeline.prop.selectHint')}</Hint>
    </div>
  );
});

// ─── TRANSFORM_AGGREGATE ─────────────────────────────────────

export const AggregateForm: React.FC<FrameOpFormProps> = React.memo(({ styles, t, nodeConfig, nodeId, onUpdateNode }) => {
  const groupByCsv = Array.isArray(nodeConfig.groupBy) ? nodeConfig.groupBy.join(', ') : '';
  const specs: AggregateSpec[] = Array.isArray(nodeConfig.aggregates) ? nodeConfig.aggregates : [];

  const setCfg = useCallback((field: string, value: unknown) => {
    onUpdateNode(nodeId, { config: { ...nodeConfig, [field]: value } } as Partial<NodeConfig>);
  }, [nodeConfig, nodeId, onUpdateNode]);

  const updateSpec = useCallback((idx: number, patch: Partial<AggregateSpec>) => {
    const next = specs.map((s, i) => (i === idx ? { ...s, ...patch } : s));
    setCfg('aggregates', next);
  }, [specs, setCfg]);

  return (
    <>
      <div>
        <FieldLabel styles={styles}>{t('dw.pipeline.prop.groupBy')}</FieldLabel>
        <input type="text" value={groupByCsv}
          onChange={(e) => setCfg('groupBy', e.target.value.split(',').map((x) => x.trim()).filter(Boolean))}
          className={`${inputCls(styles)} font-mono`}
          placeholder="region, status" />
        <Hint styles={styles}>{t('dw.pipeline.prop.groupByHint')}</Hint>
      </div>
      <div>
        <div className="flex items-center justify-between mb-1">
          <FieldLabel styles={styles}>{t('dw.pipeline.prop.aggregates')}</FieldLabel>
          <button type="button"
            onClick={() => setCfg('aggregates', [...specs, { fn: 'count', alias: `cnt_${specs.length + 1}` }])}
            className={`flex items-center gap-0.5 text-[10px] ${styles.infoText}`}>
            <Plus size={10} />{t('dw.pipeline.prop.addAggregate')}
          </button>
        </div>
        <div className="space-y-1">
          {specs.map((spec, idx) => (
            <div key={idx} className={`flex items-center gap-1 p-1 border rounded ${styles.cardBorder}`}>
              <select value={spec.fn}
                onChange={(e) => updateSpec(idx, { fn: e.target.value as AggregateSpec['fn'] })}
                className={`${inputCls(styles)} !w-auto`}>
                {['count', 'sum', 'avg', 'min', 'max'].map((fn) => (
                  <option key={fn} value={fn}>{fn}</option>
                ))}
              </select>
              <input type="text" value={spec.column ?? ''}
                onChange={(e) => updateSpec(idx, { column: e.target.value || undefined })}
                disabled={spec.fn === 'count'}
                className={`${inputCls(styles)} font-mono`} placeholder="column" />
              <input type="text" value={spec.alias ?? ''}
                onChange={(e) => updateSpec(idx, { alias: e.target.value || undefined })}
                className={`${inputCls(styles)} font-mono`} placeholder="alias" />
              <button type="button"
                onClick={() => setCfg('aggregates', specs.filter((_, i) => i !== idx))}
                className={`p-1 ${styles.muted}`} title={t('common.delete')}>
                <Trash2 size={11} />
              </button>
            </div>
          ))}
          {specs.length === 0 && (
            <p className={`text-[10px] ${styles.muted}`}>{t('dw.pipeline.prop.aggregatesEmpty')}</p>
          )}
        </div>
      </div>
    </>
  );
});

// ─── TRANSFORM_DISTINCT ──────────────────────────────────────

export const DistinctForm: React.FC<FrameOpFormProps> = React.memo(({ styles, t, nodeConfig, nodeId, onUpdateNode, availableColumns }) => {
  const csv = Array.isArray(nodeConfig.keys) ? nodeConfig.keys.join(', ') : '';
  const setCfg = useCallback((field: string, value: unknown) => {
    onUpdateNode(nodeId, { config: { ...nodeConfig, [field]: value } } as Partial<NodeConfig>);
  }, [nodeConfig, nodeId, onUpdateNode]);
  const listId = `distinct-cols-${nodeId}`;

  return (
    <div>
      <FieldLabel styles={styles}>{t('dw.pipeline.prop.distinctKeys')}</FieldLabel>
      <input type="text" value={csv} list={listId}
        onChange={(e) => setCfg('keys', e.target.value.split(',').map((x) => x.trim()).filter(Boolean))}
        className={`${inputCls(styles)} font-mono`}
        placeholder="id" />
      <ColumnDatalist id={listId} columns={availableColumns} />
      <Hint styles={styles}>{t('dw.pipeline.prop.distinctHint')}</Hint>
    </div>
  );
});

// ─── TRANSFORM_SORT ──────────────────────────────────────────

export const SortForm: React.FC<FrameOpFormProps> = React.memo(({ styles, t, nodeConfig, nodeId, onUpdateNode, availableColumns }) => {
  const specs: SortSpec[] = Array.isArray(nodeConfig.sortBy) ? nodeConfig.sortBy : [];
  const setCfg = useCallback((field: string, value: unknown) => {
    onUpdateNode(nodeId, { config: { ...nodeConfig, [field]: value } } as Partial<NodeConfig>);
  }, [nodeConfig, nodeId, onUpdateNode]);

  const updateSpec = useCallback((idx: number, patch: Partial<SortSpec>) => {
    setCfg('sortBy', specs.map((s, i) => (i === idx ? { ...s, ...patch } : s)));
  }, [specs, setCfg]);
  const listId = `sort-cols-${nodeId}`;

  return (
    <div>
      <div className="flex items-center justify-between mb-1">
        <FieldLabel styles={styles}>{t('dw.pipeline.prop.sortBy')}</FieldLabel>
        <button type="button"
          onClick={() => setCfg('sortBy', [...specs, { column: '', dir: 'asc' }])}
          className={`flex items-center gap-0.5 text-[10px] ${styles.infoText}`}>
          <Plus size={10} />{t('dw.pipeline.prop.addSort')}
        </button>
      </div>
      <div className="space-y-1">
        {specs.map((spec, idx) => (
          <div key={idx} className={`flex items-center gap-1 p-1 border rounded ${styles.cardBorder}`}>
            <input type="text" value={spec.column} list={listId}
              onChange={(e) => updateSpec(idx, { column: e.target.value })}
              className={`${inputCls(styles)} font-mono`} placeholder="amount" />
            <select value={spec.dir ?? 'asc'}
              onChange={(e) => updateSpec(idx, { dir: e.target.value as 'asc' | 'desc' })}
              className={`${inputCls(styles)} !w-auto`}>
              <option value="asc">asc</option>
              <option value="desc">desc</option>
            </select>
            <button type="button"
              onClick={() => setCfg('sortBy', specs.filter((_, i) => i !== idx))}
              className={`p-1 ${styles.muted}`} title={t('common.delete')}>
              <Trash2 size={11} />
            </button>
          </div>
        ))}
        {specs.length === 0 && (
          <p className={`text-[10px] ${styles.muted}`}>{t('dw.pipeline.prop.sortEmpty')}</p>
        )}
      </div>
      <ColumnDatalist id={listId} columns={availableColumns} />
    </div>
  );
});
