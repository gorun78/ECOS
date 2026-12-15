/**
 * LakeAndFrameNodes — 数据湖读写节点（B6-1/B6-2 渲染缺口补齐）与
 * ETL 算子整理一期的配置化帧变换五件套节点。
 *
 * <p>从 FlowCanvas.tsx 迁移（FlowCanvas 超 800 行前端铁律上限）；节点渲染实现逐字不变，
 * 复用 FlowCanvas 导出的 NodeShell 外壳（含状态徽标/断点角标/四向锚点）。</p>
 * @license Apache-2.0
 */

import React from 'react';
import type { NodeProps } from '@xyflow/react';
import {
  Database, FileText, Filter, Columns, Sigma, CopyMinus, ArrowUpDown,
} from 'lucide-react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import { NodeShell, type NodeConfigFields } from './FlowCanvas';

// ─── 既存渲染缺口补齐（近源层读写 + 文档解析，B6-1/B6-2 节点此前无画布渲染映射）───

export const SourceMinioNode: React.FC<NodeProps> = (props) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  return (
    <NodeShell
      {...props}
      theme={{
        icon: Database,
        iconCls: styles.accentText,
        headerBg: styles.accentBg,
        headerText: styles.accentText,
        borderCls: styles.accentBorder,
        selectedRing: styles.accentBorder,
      }}
      body={(cfg: NodeConfigFields) => {
        const zone = cfg.zone || 'STRUCTURED';
        const target = cfg.objectName || cfg.table || cfg.docId || '';
        return (
          <div className="truncate" title={`${zone} ${target}`}>
            <span className={`font-mono ${styles.accentText}`}>{zone}</span>
            {target ? <span className="ml-1">{target}</span> : null}
          </div>
        );
      }}
    />
  );
};

export const SinkMinioNode: React.FC<NodeProps> = (props) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  return (
    <NodeShell
      {...props}
      theme={{
        icon: Database,
        iconCls: styles.accentText,
        headerBg: styles.accentBg,
        headerText: styles.accentText,
        borderCls: styles.accentBorder,
        selectedRing: styles.accentBorder,
      }}
      body={(cfg: NodeConfigFields) => {
        const target = cfg.table || cfg.objectName || '';
        return target ? (
          <div className="truncate font-mono" title={target}>{target}</div>
        ) : (
          <div className={`italic ${styles.cardTextMuted}`}>{t('dw.pipeline.node.body.enterTable')}</div>
        );
      }}
    />
  );
};

export const TransformDocParseNode: React.FC<NodeProps> = (props) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  return (
    <NodeShell
      {...props}
      theme={{
        icon: FileText,
        iconCls: styles.infoText,
        headerBg: styles.infoBg,
        headerText: styles.infoText,
        borderCls: styles.infoBorder,
        selectedRing: styles.infoBorder,
      }}
      body={(cfg: NodeConfigFields) => (
        cfg.docId ? (
          <div className="truncate" title={cfg.docId}>
            <span className="font-mono">{cfg.docId}</span>
            <span className={`ml-1 ${styles.cardTextMuted}`}>{cfg.chunkSize ?? 512}/{cfg.chunkOverlap ?? 64}</span>
          </div>
        ) : (
          <div className={`italic ${styles.cardTextMuted}`}>{t('dw.pipeline.node.body.enterDocId')}</div>
        )
      )}
    />
  );
};

// ─── ETL 算子整理一期：配置化帧变换五件套节点 ──────────────

export const TransformFilterNode: React.FC<NodeProps> = (props) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  return (
    <NodeShell
      {...props}
      theme={{
        icon: Filter,
        iconCls: styles.infoText,
        headerBg: styles.infoBg,
        headerText: styles.infoText,
        borderCls: styles.infoBorder,
        selectedRing: styles.infoBorder,
      }}
      body={(cfg: NodeConfigFields) =>
        cfg.condition ? (
          <div className="truncate font-mono" title={cfg.condition}>{cfg.condition}</div>
        ) : (
          <div className={`italic ${styles.cardTextMuted}`}>{t('dw.pipeline.node.body.enterCondition')}</div>
        )
      }
    />
  );
};

export const TransformSelectNode: React.FC<NodeProps> = (props) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  return (
    <NodeShell
      {...props}
      theme={{
        icon: Columns,
        iconCls: styles.successText,
        headerBg: styles.successBg,
        headerText: styles.successText,
        borderCls: styles.successBorder,
        selectedRing: styles.successBorder,
      }}
      body={(cfg: NodeConfigFields) => {
        const cols = Array.isArray(cfg.columns) ? cfg.columns : [];
        const txt = cols.map((c) => (typeof c === 'string' ? c : c.alias)).join(', ');
        return txt ? (
          <div className="truncate font-mono" title={txt}>{txt}</div>
        ) : (
          <div className={`italic ${styles.cardTextMuted}`}>{t('dw.pipeline.node.body.allColumns')}</div>
        );
      }}
    />
  );
};

export const TransformAggregateNode: React.FC<NodeProps> = (props) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  return (
    <NodeShell
      {...props}
      theme={{
        icon: Sigma,
        iconCls: styles.accentText,
        headerBg: styles.accentBg,
        headerText: styles.accentText,
        borderCls: styles.accentBorder,
        selectedRing: styles.accentBorder,
      }}
      body={(cfg: NodeConfigFields) => {
        const by = Array.isArray(cfg.groupBy) && cfg.groupBy.length ? cfg.groupBy.join(', ') : '';
        const aggs = Array.isArray(cfg.aggregates)
          ? cfg.aggregates.map((a) => `${a.fn}${a.column ? `(${a.column})` : ''}`).join(', ')
          : '';
        return aggs || by ? (
          <div className="truncate" title={`${by} → ${aggs}`}>
            {by ? <span className={`font-mono ${styles.accentText}`}>{by}</span> : null}
            {by && aggs ? ' → ' : null}
            {aggs ? <span className="font-mono">{aggs}</span> : null}
          </div>
        ) : (
          <div className={`italic ${styles.cardTextMuted}`}>{t('dw.pipeline.node.body.noAggregates')}</div>
        );
      }}
    />
  );
};

export const TransformDistinctNode: React.FC<NodeProps> = (props) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  return (
    <NodeShell
      {...props}
      theme={{
        icon: CopyMinus,
        iconCls: styles.infoText,
        headerBg: styles.cardBg,
        headerText: styles.infoText,
        borderCls: styles.cardBorder,
        selectedRing: styles.infoBorder,
      }}
      body={(cfg: NodeConfigFields) => {
        const keys = Array.isArray(cfg.keys) && cfg.keys.length ? cfg.keys.join(', ') : '';
        return keys ? (
          <div className="truncate font-mono" title={keys}>{keys}</div>
        ) : (
          <div className={`italic ${styles.cardTextMuted}`}>{t('dw.pipeline.node.body.wholeRow')}</div>
        );
      }}
    />
  );
};

export const TransformSortNode: React.FC<NodeProps> = (props) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  return (
    <NodeShell
      {...props}
      theme={{
        icon: ArrowUpDown,
        iconCls: styles.successText,
        headerBg: styles.sidebarBg,
        headerText: styles.successText,
        borderCls: styles.inputBorder,
        selectedRing: styles.successBorder,
      }}
      body={(cfg: NodeConfigFields) => {
        const txt = Array.isArray(cfg.sortBy)
          ? cfg.sortBy.map((s) => `${s.column} ${s.dir || 'asc'}`).join(', ')
          : '';
        return txt ? (
          <div className="truncate font-mono" title={txt}>{txt}</div>
        ) : (
          <div className={`italic ${styles.cardTextMuted}`}>{t('dw.pipeline.node.body.noSortKeys')}</div>
        );
      }}
    />
  );
};

