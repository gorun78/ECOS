import type { KGNode, KGEdge, GlossaryTerm, GlossaryFilter, Domain } from '../../types/workbench';
import type { LucideIcon } from 'lucide-react';
import {
  LayoutDashboard,
  Database,
  ArrowDownUp,
  Network,
  BookOpen,
  ShieldCheck,
  BrainCircuit,
  ScrollText,
} from 'lucide-react';

export type { KGNode, KGEdge, GlossaryTerm, GlossaryFilter, Domain };

export interface MetadataAsset {
  id: string;
  source: 'integration' | 'ontology' | 'security';
  name: string;
  type: string;
  recordsOrFields: string;
  syncStatus: 'synced' | 'pending' | 'out_of_date';
  chunksCount: number;
  lastSynced: string;
}

export interface KnowledgeAsset {
  id: string;
  name: string;
  track: 'platform' | 'agent';
  sourceType: 'metadata' | 'lineage' | 'ontology' | 'business_object';
  status: 'draft' | 'syncing' | 'indexed' | 'ready' | 'error';
  chunkCount: number;
  vectorDim?: number;
  lastUpdated: string;
}

export interface KnowledgeGraphNode {
  id: string;
  label: string;
  type: string;
  domain: string;
  properties: Record<string, unknown>;
}

export interface KnowledgeGraphEdge {
  id: string;
  source: string;
  target: string;
  type: string;
  weight?: number;
}

export interface ClosedLoopConfig {
  id: string;
  name: string;
  sources: Array<{ track: 'platform' | 'agent'; sourceType: string; enabled: boolean }>;
  vectorModel: string;
  chunkSize: number;
  overlap: number;
  targetIndex: string;
  refreshCron?: string;
}

export interface KnowledgeSettings {
  defaultVectorModel: string;
  defaultChunkSize: number;
  defaultOverlap: number;
  neo4jEnabled: boolean;
  autoSyncEnabled: boolean;
  maxRetrievalResults: number;
}

export interface RagRequest {
  query: string;
  topK?: number;
  enableHyde?: boolean;
  rerankModel?: string;
  /** PMO-B T3 — 知识导航目录过滤（null/empty = 全量，回归保证） */
  categoryIds?: string[];
  /** PMO-B T3 — 知识导航标签过滤（占位，本期不做下行 WHERE） */
  tags?: string[];
}

export interface RagResult {
  answer: string;
  /** Whether the answer is produced by LLM (vs source excerpt) — PMO-54 */
  answerGenerated?: boolean;
  sources: Array<{
    title: string;
    type?: string;
    snippet: string;
    score: number;
    page?: number;
  }>;
  tokensUsed: number;
  overallConfidence?: number;
}

export interface SyncStatus {
  objectType: string;
  synced: number;
  unsynced: number;
  total: number;
  lastSyncTime: string | null;
  enabled: boolean;
}

export interface SyncLog {
  id: string;
  timestamp: string;
  objectType: string;
  operation: string;
  status: string;
  message: string;
}

/**
 * PMO-54 — Graph build job returned by `GET /api/v1/knowledge/sync/jobs`
 */
export interface GraphBuildJob {
  jobId: string;
  type: 'FULL' | 'INCREMENTAL' | 'DRY_RUN';
  status: 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'ROLLED_BACK';
  sourceCounts?: number;
  targetCounts?: number;
  createdAt: string;
  updatedAt?: string;
  error?: string;
}

/** PMO-54 — Graph build preview payload */
export interface GraphBuildPreview {
  create: number;
  update: number;
  skip: number;
  samples?: Array<{ entityId: string; action: 'CREATE' | 'UPDATE' | 'SKIP' }>;
}

export interface RuleRepository {
  id: string;
  name: string;
  domain: string;
  status: RuleStatus;
  priority: number;
  version: number;
  description?: string;
  content?: string;
  createdBy?: string;
  createdAt?: string;
  updatedAt?: string;
}

// ── P-11 校訂 (2026-09-30): 域内枚举单源（OpenAPI 未接通前的过渡态）─────────────────
// 目标口径（PRD-04 §十一，K-64/W114）：一切 status/lifecycle 枚举应改由 OpenAPI schema
// `enum` 特性 + `openapi-typescript` 生成到 `src/pages/knowledge/generated/` ，删手写漂移。
// 当前未构造 OpenAPI 端点导出器，前端消费契约仍靠本文件（唯一手写真值源）。
// 任何子组件/tab **不得**再手写同义字符串连字 (§'DRAFT'|...)——一律从这里 import。
/** 规则状态（合规规则/画像/资产共享）。与后端 `RuleRepository.status` / `RuleStatus` 强对齐；
 * 后端一旦发布 OpenAPI enum 时，本常量改由 generate 覆盖。 */
export const RULE_STATUS_VALUES = ['DRAFT', 'IN_REVIEW', 'ACTIVE', 'DEPRECATED'] as const;
export type RuleStatus = (typeof RULE_STATUS_VALUES)[number];

/**
 * 内容来源三态（后端单源 = kb-engine `RuleContentSource`）。
 *
 * 为什么来源必须上前端契约而不止在后端日志里：Git 读回失败会退回权威库快照列，
 * 只看 `git_ref` 有值就宣称「历史已切 Git」是假绿（#147V 的判定口径）。
 */
export const RULE_CONTENT_SOURCE_VALUES = ['GIT', 'DB_IN_USE', 'DB_FALLBACK'] as const;
export type RuleContentSource = (typeof RULE_CONTENT_SOURCE_VALUES)[number];

/**
 * 合规规则版本历史行 — wire 键一律 snake_case。
 *
 * 单源 = 后端 `kb-engine-impl` 的 `RuleVersionVO`（`@JsonProperty` 逐键钉住列名）
 * 与 `ComplianceRuleVersionService#getVersions` 的 `queryForList` 行 Map。改前本类型写成
 * camelCase（`ruleId/version/changeLog/content/createdBy/createdAt`）⇒ 与后端键集**零交集**
 * （除 `id`），任何消费方按本类型取值得 `undefined` 而不报错＝静默空态（#147X）。
 */
export interface RuleVersion {
  id: string;
  rule_id: string;
  version_number: number;
  /** 规则快照原文（后端不解析；`content_source=GIT` 时为对象库原字节） */
  snapshot?: string;
  changed_by?: string;
  /** BIGINT epoch 毫秒，非 ISO 字符串（V100 列型） */
  changed_at?: number;
  change_note?: string;
  /** Git 归档引用（commit SHA，V305 列）；空 = 本行从未归档或归档失败 */
  git_ref?: string;
  /** 本行 `snapshot` 的实际来源；禁凭 `git_ref` 有值推断 */
  content_source?: RuleContentSource;
  /** 退回缘由（仅 `content_source=DB_FALLBACK` 时非空） */
  content_reason?: string;
}

// ── PMO-54 — knowledge ingestion queue ────────────────────────────────────────

export type ImportQueueStatus = 'queued' | 'parsing' | 'vectorizing' | 'done' | 'failed';

export interface ImportQueueItem {
  id: string;
  dsId: string;
  pipelineId?: string;
  label: string;
  status: ImportQueueStatus;
  progress?: number;
  errorMsg?: string;
  enrollmentAt: string;
}

// ── PMO-54 — knowledge eval ───────────────────────────────────────────────────

export interface EvalSeedQuery {
  id: string;
  question: string;
  labeledChunkIds?: string[];
}

export interface EvalReport {
  reportId: string;
  seedSetName: string;
  printedAt: string;
  recallAt5: number;
  mrrAt5: number;
  ndcgAt5: number;
  hallucinationRate?: number;
  citationRate?: number;
  degraded?: boolean;
}

// ── PMO-54 — knowledge lifecycle ──────────────────────────────────────────────

export const LIFECYCLE_STATES = ['draft', 'active', 'deprecated', 'archived'] as const;
export type LifecycleState = (typeof LIFECYCLE_STATES)[number];

export interface LifecycleAsset {
  id: string;
  name: string;
  type: string;
  state: LifecycleState;
  updatedAt: string;
  updatedBy?: string;
}

export interface LifecycleAuditEntry {
  id: string;
  assetId: string;
  from: LifecycleState;
  to: LifecycleState;
  operator: string;
  at: string;
}

// ── PMO-54 — engine config ─────────────────────────────────────────────────────

/**
 * 引擎配置 scope — 单源对齐后端 KnowledgeConfigAggregator.SCOPES。
 * knowledge/cognitive 可读写（PUT 转发到 dccheng settings / aiming cognitive-config），
 * all 只读（读侧额外并入本地 sys_config，写侧后端直接拒绝）。
 */
export type EngineConfigScope = 'knowledge' | 'cognitive' | 'all';

/** 后端 PUT 只接受这两枚 scope，all 为读侧聚合视图 */
export type WritableEngineConfigScope = Exclude<EngineConfigScope, 'all'>;

/** GET /engine-config 响应体（KnowledgeEngineConfigVO：只有 scope/config/count，无版本/时间戳） */
export interface EngineConfigResult {
  scope: EngineConfigScope;
  config: EngineConfig;
  count: number;
}

/** K1 结构化抽取临时文件上传门禁（引擎配置 extract.allow_direct_upload 驱动） */
export interface ExtractUploadGate {
  allowed: boolean;
  hint: string;
}

/** K1 结构化（映射驱动）实例抽取报告 — 与 kb EntityInstanceExtractionReportVO 对齐 */
export interface StructuredExtractReport {
  mode: string;
  dryRun: boolean;
  ontologyId: string;
  ontologyCount: number;
  entityCount: number;
  nodeCreated: number;
  nodeUpdated: number;
  edgeCreated: number;
  nodeSkipped: number;
  invalidMappings: number;
  nextWatermark: string | null;
  durationMs: number;
  issues: { code: string; message: string }[];
}

/** K1 结构化抽取作业（列表行；jobId 缺失时为 null） */
export interface StructuredExtractJob {
  jobId: string | null;
  mode: string;
  status: string;
  startedAt: string | null;
  durationMs: number | null;
}

export interface EngineConfig {
  [scope: string]: string;
}

// ── Constants ─────────────────────────────────────────────────────────────────

// P-11: 同 RULE_STATUS_VALUES 单源。保留别名以兼容既有 UI 组件 import 面（只删真重复字面值，不重写 import 句柄）。
export const RULE_STATUS_OPTIONS = RULE_STATUS_VALUES;

export const CHUNK_SIZE_OPTIONS = [256, 512, 1024, 2048] as const;

export const VECTOR_MODELS = [
  { id: 'text-embedding-3-small', dim: 1536, label: 'OpenAI Small' },
  { id: 'bge-large-zh-v1.5', dim: 1024, label: 'BGE zh-Large' },
  { id: 'text-embedding-004', dim: 256, label: 'Gemini Embedding' },
] as const;

/** PMO-54 — KB eval seed-query scoring scale (1–5) */
export const KB_EVAL_LEVELS = [1, 2, 3, 4, 5] as const;

// ── Tab structure ─────────────────────────────────────────────────────────────

/**
 * 6 组 Tab（Wave 0 重构：知识抽取/融合/存储/更新收敛进「知识管理」，
 * 存储能力上提总览概要卡，引擎配置置底）：
 *   overview → 总览（横切：图谱概要 + 向量库概要 + 引擎状态）
 *   manage   → 知识管理（数据同步 / 知识萃取 / 知识融合 / 分类体系 / 知识更新）
 *   retrieve → 知识查询（K5）
 *   govern   → 知识治理（K6）
 *   config   → 引擎配置（横切，置底）
 *
 * 注：import / upload / vector_index / graph_build 从导航撤下（路由组件保留不删），
 * 其能力上提总览概要卡或删除入口由后续 Wave 承接；
 * ontology_model 属本体工作台（金 I）职责，不在此处。
 */
export const KNOWLEDGE_TAB_GROUPS = [
  {
    id: 'overview',
    tabs: [
      { id: 'overview' as const, icon: 'LayoutDashboard' as const },
    ],
  },
  {
    id: 'manage',
    tabs: [
      { id: 'datasync'       as const, icon: 'Database'   as const },
      { id: 'streaming'      as const, icon: 'Workflow'   as const },
      { id: 'review'         as const, icon: 'ListChecks' as const },
      { id: 'classification' as const, icon: 'Tag'        as const },
      { id: 'update'         as const, icon: 'RefreshCw'  as const },
    ],
  },
  {
    id: 'retrieve',
    tabs: [
      { id: 'rag'            as const, icon: 'Zap'     as const },
      { id: 'graph_explorer' as const, icon: 'Network' as const },
    ],
  },
  {
    id: 'govern',
    tabs: [
      { id: 'rules'      as const, icon: 'ShieldCheck' as const },
      { id: 'eval'       as const, icon: 'Gauge'       as const },
      { id: 'lifecycle'  as const, icon: 'GitBranch'   as const },
      { id: 'compliance' as const, icon: 'Shield'      as const },
    ],
  },
  {
    id: 'config',
    tabs: [
      { id: 'engine_config' as const, icon: 'Settings' as const },
    ],
  },
] as const;

/** PMO-54 — Discriminated union of all tab ids — type-safe */
export type KnowledgeTabId = (typeof KNOWLEDGE_TAB_GROUPS)[number]['tabs'][number]['id'];

/** 撤下 Tab ids（路由保留，侧栏不挂）。
 * 除 engine_config 外的已撤下 Tab：deep-link 可达 + warn banner（F8）。
 * engine_config 已由 2026-09-24 菜单调整重新纳入侧栏底部，不再视为"撤下"。 */
export const DEPRECATED_TAB_IDS = [
  'rag',
  'ontology_model',
  'graph_builder',
  'glossary',
  'sync',
  'data_import',
  'vector_index',
] as const;

export type DeprecatedTabId = (typeof DEPRECATED_TAB_IDS)[number];

/** PMO-D Batch 1 — 全量路由可达 Tab id 集（含撤下 8） */
export type AnyKnowledgeTabId = KnowledgeTabId | DeprecatedTabId;

// ── PMO-D Batch 1 — 6 平铺页面侧栏数据源 ─────────────────────────────────────

/** PMO-D Batch 1 — 6 平铺页面（F1）侧栏数据源；R11 追加 rules（Rule Center 产品入口，七 Tab） */
export const ACTIVE_PAGES = ['overview', 'assets', 'extract', 'graph', 'wiki', 'govern', 'rules', 'cognitive_asset'] as const;
export type ActivePage = (typeof ACTIVE_PAGES)[number];
/**
 * TASK-010（2026-12-03）：知识工作台四业务入口分组（P2 IA 渐进调整）。
 *
 * 原则：只改侧栏组织方式与标签，路由/组件/深链参数（?page=）一字不改 ——
 * 每个 page 仍落在原 ACTIVE_PAGES 值上，旧书签全部继续可用。
 * 责任面：资产管理 / 知识生产 / 知识治理 / 知识应用（任务书建议口径）。
 */
export const KNOWLEDGE_BUSINESS_ENTRIES = [
  { id: 'asset_management', i18nKey: 'knowledge.nav.entry_asset_management', pages: ['overview', 'assets'] },
  { id: 'knowledge_production', i18nKey: 'knowledge.nav.entry_knowledge_production', pages: ['extract'] },
  { id: 'knowledge_governance', i18nKey: 'knowledge.nav.entry_knowledge_governance', pages: ['govern', 'rules', 'wiki'] },
  { id: 'knowledge_application', i18nKey: 'knowledge.nav.entry_knowledge_application', pages: ['graph', 'cognitive_asset'] },
] as const satisfies ReadonlyArray<{ id: string; i18nKey: string; pages: ReadonlyArray<ActivePage> }>;


/** PMO-D Batch 1 — i18n 前缀（zh-CN: knowledge.nav.page_overview 等） */
export const ACTIVE_PAGE_I18N_KEYS: Record<ActivePage, string> = {
  overview: 'knowledge.nav.page_overview',
  assets: 'knowledge.nav.page_assets',
  extract: 'knowledge.nav.page_extract',
  graph: 'knowledge.nav.page_graph',
  wiki: 'knowledge.nav.page_wiki',
  govern: 'knowledge.nav.page_govern',
  rules: 'knowledge.nav.page_rules',
  cognitive_asset: 'knowledge.nav.page_cognitive_asset',
};

/**
 * PMO-D Batch 1 — 6 页面 Lucide icon 映射。
 * 铁律 §4.2 lucide-only：LayoutDashboard/Database/ArrowDownUp/Network/BookOpen/ShieldCheck。
 */
export const ACTIVE_PAGE_ICONS: Record<ActivePage, LucideIcon> = {
  overview: LayoutDashboard,
  assets: Database,
  extract: ArrowDownUp,
  graph: Network,
  wiki: BookOpen,
  govern: ShieldCheck,
  rules: ScrollText,
  cognitive_asset: BrainCircuit,
};

/**
 * PMO-D Batch 1 — 撤下 8 Tab（路由保留，侧栏不挂，deep-link + warn banner 由 F8 实现）。
 * 默认导出供 KnowledgeView 内部 read-only 消费；不进 KnowledgeTabId union。
 */
export const DEPRECATED_TABS: Readonly<DeprecatedTabId[]> = DEPRECATED_TAB_IDS;

export const DEFAULT_SETTINGS: KnowledgeSettings = {
  defaultVectorModel: 'text-embedding-004',
  defaultChunkSize: 512,
  defaultOverlap: 50,
  neo4jEnabled: false,
  autoSyncEnabled: false,
  maxRetrievalResults: 5,
};

/**
 * KB 统计刷新事件名 —— 派发方 DatasyncTab / ClassificationTab，
 * 订阅方 OverviewPage / OverviewDashboard。跨文件共享同一字符串，
 * 事件名漂移 = 静默 no-op（当前订阅方缺席时 dispatch 无报错）。
 * 常量冻结：值即契约，改动须同步跨这 4 文件。
 */
export const KB_STATS_REFRESH_EVENT = 'kb:stats:refresh';
