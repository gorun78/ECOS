/**
 * Pipeline Editor — palette & constants
 * Extracted from PipelineFlowEditor.tsx
 * Aligned with P2-01 node type enumeration (PMO-3J T1).
 * Wave 5: extended with TRANSFORM_UDF / JOIN / SINK (lucide icons
 * Braces / GitMerge / Upload to match the backend PipelineNodeTypesService
 * single source of truth).
 * @license Apache-2.0
 */

import { Database, FileText, Globe, Settings, HardDrive, Braces, GitMerge, Upload, Filter, Columns, Sigma, CopyMinus, ArrowUpDown } from 'lucide-react';
import type { PipelineNodeType } from './types';

// ─── Node palette definitions ─────────────────────────────

/** ETL 阶段分组（对齐数据湖五层：SOURCE→RAW→CURATED→应用层） */
export type PaletteCategory = 'extract' | 'landing' | 'transform' | 'join' | 'parse' | 'load';

interface PaletteItem {
  type: PipelineNodeType;
  /** ETL 阶段分组 */
  category: PaletteCategory;
  /** i18n key used to resolve the label at render time. */
  labelKey: string;
  /** Static English fallback label (for non-visual lookups / PALETTE_LABELS). */
  label: string;
  icon: React.FC<{ size?: number; className?: string }>;
  color: string;
  bgColor: string;
  borderColor: string;
  /** Whether the node is disabled in the palette (e.g. edition-gated). */
  disabled?: boolean;
  /** i18n key for the disabled tooltip. */
  disabledTitleKey?: string;
}

type TFunc = (key: string, params?: Record<string, string | number>) => string;

/**
 * Build palette items with theme styles and i18n labels.
 * Must be called inside a component (needs `styles` from useTheme and `t` from useLanguage).
 * Wave 5: extended to all 9 P2-01 types (was 6); B6-1: + SOURCE_MINIO; B6-2: + TRANSFORM_DOC_PARSE → 12.
 */
export function buildPaletteItems(
  styles: Record<string, string>,
  t: TFunc
): PaletteItem[] {
  return [
    {
      type: 'SOURCE_JDBC',
      category: 'extract',
      labelKey: 'dw.pipeline.node.sourceJdbc',
      label: t('dw.pipeline.node.sourceJdbc'),
      icon: ({ size, className }) => <Database size={size} className={className} />,
      color: styles.accentText,
      bgColor: styles.infoBg,
      borderColor: styles.infoBorder,
    },
    {
      type: 'SOURCE_CSV',
      category: 'extract',
      labelKey: 'dw.pipeline.node.sourceCsv',
      label: t('dw.pipeline.node.sourceCsv'),
      icon: ({ size, className }) => <FileText size={size} className={className} />,
      color: styles.successText,
      bgColor: styles.successBg,
      borderColor: styles.successBorder,
    },
    {
      type: 'SOURCE_REST',
      category: 'extract',
      labelKey: 'dw.pipeline.node.sourceRest',
      label: t('dw.pipeline.node.sourceRest'),
      icon: ({ size, className }) => <Globe size={size} className={className} />,
      color: styles.infoText,
      bgColor: styles.infoBg,
      borderColor: styles.infoBorder,
    },
    {
      // B6-1：近源层（数据湖 MinIO）读取节点
      type: 'SOURCE_MINIO',
      category: 'extract',
      labelKey: 'dw.pipeline.node.sourceMinio',
      label: t('dw.pipeline.node.sourceMinio'),
      icon: ({ size, className }) => <Database size={size} className={className} />,
      color: styles.accentText,
      bgColor: styles.accentBg,
      borderColor: styles.accentBorder,
    },
    {
      // 采集型管道标准形：行集 → 数据湖近源层（RAW）
      type: 'SINK_MINIO',
      category: 'landing',
      labelKey: 'dw.pipeline.node.sinkMinio',
      label: t('dw.pipeline.node.sinkMinio'),
      icon: ({ size, className }) => <Database size={size} className={className} />,
      color: styles.accentText,
      bgColor: styles.accentBg,
      borderColor: styles.accentBorder,
    },
    {
      type: 'TRANSFORM_SQL',
      category: 'transform',
      labelKey: 'dw.pipeline.node.transformSql',
      label: t('dw.pipeline.node.transformSql'),
      icon: ({ size, className }) => <Settings size={size} className={className} />,
      color: styles.successText,
      bgColor: styles.successBg,
      borderColor: styles.successBorder,
    },
    {
      type: 'TRANSFORM_UDF',
      category: 'transform',
      labelKey: 'dw.pipeline.node.transformUdf',
      label: t('dw.pipeline.node.transformUdf'),
      icon: ({ size, className }) => <Braces size={size} className={className} />,
      color: styles.infoText,
      bgColor: styles.infoBg,
      borderColor: styles.infoBorder,
    },
    // ETL 算子整理一期：配置化帧变换五件套（免写 SQL 的常用路径）
    {
      type: 'TRANSFORM_FILTER',
      category: 'transform',
      labelKey: 'dw.pipeline.node.transformFilter',
      label: t('dw.pipeline.node.transformFilter'),
      icon: ({ size, className }) => <Filter size={size} className={className} />,
      color: styles.infoText,
      bgColor: styles.infoBg,
      borderColor: styles.infoBorder,
    },
    {
      type: 'TRANSFORM_SELECT',
      category: 'transform',
      labelKey: 'dw.pipeline.node.transformSelect',
      label: t('dw.pipeline.node.transformSelect'),
      icon: ({ size, className }) => <Columns size={size} className={className} />,
      color: styles.successText,
      bgColor: styles.successBg,
      borderColor: styles.successBorder,
    },
    {
      type: 'TRANSFORM_AGGREGATE',
      category: 'transform',
      labelKey: 'dw.pipeline.node.transformAggregate',
      label: t('dw.pipeline.node.transformAggregate'),
      icon: ({ size, className }) => <Sigma size={size} className={className} />,
      color: styles.accentText,
      bgColor: styles.accentBg,
      borderColor: styles.accentBorder,
    },
    {
      type: 'TRANSFORM_DISTINCT',
      category: 'transform',
      labelKey: 'dw.pipeline.node.transformDistinct',
      label: t('dw.pipeline.node.transformDistinct'),
      icon: ({ size, className }) => <CopyMinus size={size} className={className} />,
      color: styles.infoText,
      bgColor: styles.cardBg,
      borderColor: styles.cardBorder,
    },
    {
      type: 'TRANSFORM_SORT',
      category: 'transform',
      labelKey: 'dw.pipeline.node.transformSort',
      label: t('dw.pipeline.node.transformSort'),
      icon: ({ size, className }) => <ArrowUpDown size={size} className={className} />,
      color: styles.successText,
      bgColor: styles.sidebarBg,
      borderColor: styles.inputBorder,
    },
    {
      type: 'JOIN',
      category: 'join',
      labelKey: 'dw.pipeline.node.join',
      label: t('dw.pipeline.node.join'),
      icon: ({ size, className }) => <GitMerge size={size} className={className} />,
      color: styles.accentText,
      bgColor: styles.cardBg,
      borderColor: styles.cardBorder,
    },
    {
      // B6-2：非结构化文档解析节点（近源层对象 → 解析 → 分块 → DW 层 doc/doc_chunk）
      type: 'TRANSFORM_DOC_PARSE',
      category: 'parse',
      labelKey: 'dw.pipeline.node.transformDocParse',
      label: t('dw.pipeline.node.transformDocParse'),
      icon: ({ size, className }) => <FileText size={size} className={className} />,
      color: styles.infoText,
      bgColor: styles.infoBg,
      borderColor: styles.infoBorder,
    },
    {
      type: 'SINK',
      category: 'load',
      labelKey: 'dw.pipeline.node.sink',
      label: t('dw.pipeline.node.sink'),
      icon: ({ size, className }) => <Upload size={size} className={className} />,
      color: styles.successText,
      bgColor: styles.successBg,
      borderColor: styles.successBorder,
    },
    {
      type: 'OUTPUT_OBJECT',
      category: 'load',
      labelKey: 'dw.pipeline.node.outputObject',
      label: t('dw.pipeline.node.outputObject'),
      icon: ({ size, className }) => <HardDrive size={size} className={className} />,
      color: styles.cardTextMuted,
      bgColor: styles.sidebarBg,
      borderColor: styles.inputBorder,
    },
  ];
}

/** Palette 分组渲染顺序与标题 i18n key。 */
export const PALETTE_CATEGORY_ORDER: Array<{ id: PaletteCategory; labelKey: string }> = [
  { id: 'extract', labelKey: 'dw.pipeline.palette.groupExtract' },
  { id: 'landing', labelKey: 'dw.pipeline.palette.groupLanding' },
  { id: 'transform', labelKey: 'dw.pipeline.palette.groupTransform' },
  { id: 'join', labelKey: 'dw.pipeline.palette.groupJoin' },
  { id: 'parse', labelKey: 'dw.pipeline.palette.groupParse' },
  { id: 'load', labelKey: 'dw.pipeline.palette.groupLoad' },
];

/**
 * Static English enum-name mapping (no theme colors / no i18n).
 * Used for non-visual lookups where a stable identifier is needed.
 */
export const PALETTE_LABELS: Record<PipelineNodeType, string> = {
  SOURCE_JDBC: 'Source JDBC',
  SOURCE_CSV: 'Source CSV',
  SOURCE_REST: 'Source REST',
  SOURCE_CDC: 'Source CDC',
  SOURCE_MINIO: 'Source MinIO',
  TRANSFORM_SQL: 'Transform SQL',
  TRANSFORM_UDF: 'Transform UDF',
  TRANSFORM_DOC_PARSE: 'Transform Doc Parse',
  TRANSFORM_FILTER: 'Transform Filter',
  TRANSFORM_SELECT: 'Transform Select',
  TRANSFORM_AGGREGATE: 'Transform Aggregate',
  TRANSFORM_DISTINCT: 'Transform Distinct',
  TRANSFORM_SORT: 'Transform Sort',
  JOIN: 'Join',
  SINK: 'Sink',
  SINK_MINIO: 'Sink MinIO',
  OUTPUT_OBJECT: 'Output Object',
};

/** 可拖拽入画布的节点类型（palette 顺序，= 分组顺序）。
 *  SOURCE_CDC 未实现（后端 enabled=false / available=false），不进入面板；
 *  枚举值仍在 PipelineNodeType 中保留（后端目录/执行器拒绝分支仍在）。 */
export const PIPELINE_NODE_TYPES: PipelineNodeType[] = [
  'SOURCE_JDBC',
  'SOURCE_CSV',
  'SOURCE_REST',
  'SOURCE_MINIO',
  'SINK_MINIO',
  'TRANSFORM_SQL',
  'TRANSFORM_UDF',
  'TRANSFORM_FILTER',
  'TRANSFORM_SELECT',
  'TRANSFORM_AGGREGATE',
  'TRANSFORM_DISTINCT',
  'TRANSFORM_SORT',
  'JOIN',
  'TRANSFORM_DOC_PARSE',
  'SINK',
  'OUTPUT_OBJECT',
];
