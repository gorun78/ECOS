/**
 * RulesPage — 知识工作台「规则中心」（R11 / §6.2.6⑥ 裁决；#147I）。
 *
 * 2026-12-18 重组（6 平铺页）：单一事实源不变，本页升级为统一列表——
 * 并行聚合三来源：
 *   本体规则 GET /api/v1/ecos/rules（ontology-engine，只读）
 *   专家规则 GET /api/v1/knowledge/rules（kb，可执行/可编辑）
 *   合规规则 GET /api/v1/knowledge/compliance-rules（kb，抽取入规则产物）
 * 来源筛选 + 五层筛选；详情抽屉含执行统计（GET /knowledge/rules/stats，V394）。
 *
 * 主题 §4.1：0 硬编码色值（useTheme().styles）；i18n §4.3：0 硬编码中文。
 */
import { useCallback, useEffect, useMemo, useState } from 'react';
import { AlertTriangle, Eye, Loader2, Play, RefreshCw, ScrollText, X } from 'lucide-react';
import { apiFetchData } from '../../../api';
import { API_BASE } from '../../../services/httpClient';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import EmptyState from '../../../components/common/EmptyState';
import { COMPLIANCE_RULES_BASE, fetchRuleExecutionStats, type RuleExecutionStat } from '../services/wiki';

/** 统一规则行（三来源归一） */
type RuleSource = 'ONTOLOGY' | 'EXPERT' | 'COMPLIANCE';

interface UnifiedRuleVO {
  id: string;
  source: RuleSource;
  code?: string;
  name?: string;
  description?: string;
  ruleType?: string;
  ruleCarrier?: string;
  ruleLayer?: string;
  scope?: string;
  versionNo?: string;
  gitRef?: string;
  status?: string;
  enabled?: number;
  /** 专家规则可执行（ontology/compliance 只读或走各自通道） */
  executable: boolean;
}

interface OntologyRuleVO {
  id: string;
  entityId?: string;
  code?: string;
  name?: string;
  ruleType?: string;
  ruleCarrier?: string;
  ruleLayer?: string;
  scope?: string;
  versionNo?: string;
  gitRef?: string;
  status?: string;
  enabled?: number;
  /** 主体内容：本体规则表达式 / 专家·合规规则条件 */
  expression?: string;
  condition?: string;
  action?: string;
  description?: string;
  domain?: string;
  priority?: number;
  /** 合规规则扩展 */
  requiredFactList?: string;
  extractedRuleId?: string;
  approvedBy?: string;
  [key: string]: unknown;
}

/** 后端执行/执行记录端点（TASK-002⑥ / TASK-008） */
interface ExecutionRecordVO {
  executionId?: string;
  ruleId?: string;
  ruleVersion?: string;
  fired?: boolean;
  matched?: boolean;
  status?: string;
  errorCode?: string;
  errorMessage?: string;
  elapsedMs?: number;
  executedAt?: string;
  [key: string]: unknown;
}

// 基址单源（C1/B5-25）：只允许 `${API_BASE}` 派生态，禁私设 "/api..." 字面量
const RULES_URL = `${API_BASE}/v1/ecos/rules`;
const EXPERT_RULES_URL = `${API_BASE}/v1/knowledge/rules`;
// #145/B6-7：compliance-rules 族体唯一书写点在 services/wiki.ts（棘轮在册），此处只消费

/** TASK-008：执行请求契约（纯函数，node 环境可测；UI 层只做调用）。
 *  按来源分通道（2026-12-18 UI 优化批）：
 *   - EXPERT     → POST /api/v1/knowledge/rules/{id}/execute（带上下文 JSON）
 *   - ONTOLOGY   → POST /api/v1/ecos/rules/{id}/test（ontology-engine，无上下文入参）
 *   - COMPLIANCE → 无执行端点（返回 null，调用方禁用入口并说明）
 */
export function buildExecuteRequest(ruleId: string, ctxJson: string, source: RuleSource = 'EXPERT'): { url: string; init: RequestInit } | null {
  if (source === 'COMPLIANCE') return null;
  if (source === 'ONTOLOGY') {
    return {
      url: `${RULES_URL}/${encodeURIComponent(ruleId)}/test`,
      init: { method: 'POST', headers: { 'Content-Type': 'application/json' } },
    };
  }
  let parsed: Record<string, unknown> = {};
  try {
    parsed = JSON.parse(ctxJson || '{}');
  } catch {
    throw new Error('invalid-context-json');
  }
  return {
    url: `${EXPERT_RULES_URL}/${encodeURIComponent(ruleId)}/execute`,
    init: {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(parsed),
    },
  };
}

/** 执行记录查询：仅专家规则有 /executions 端点；其余来源返回 null（入口禁用）。 */
export function buildExecutionsUrl(ruleId: string, limit = 20): string {
  return `${EXPERT_RULES_URL}/${encodeURIComponent(ruleId)}/executions?limit=${limit}`;
}

/** 规则是否可执行（按来源）；不可执行来源在 UI 层禁用并给 i18n 说明。 */
export function isRuleExecutable(source: RuleSource): boolean {
  return source === 'EXPERT' || source === 'ONTOLOGY';
}

/** 规则是否有执行记录通道（仅专家规则）。 */
export function hasExecutionRecords(source: RuleSource): boolean {
  return source === 'EXPERT';
}

/** 规则详情 URL（三来源各自详情端点，均有 live 数据）：
 *   ONTOLOGY   → GET /api/v1/ecos/rules/{id}
 *   EXPERT     → GET /api/v1/knowledge/rules/{id}
 *   COMPLIANCE → GET /api/v1/knowledge/compliance-rules/{id}
 */
export function buildRuleDetailUrl(ruleId: string, source: RuleSource): string {
  const base = source === 'ONTOLOGY' ? RULES_URL
    : source === 'COMPLIANCE' ? COMPLIANCE_RULES_BASE
    : EXPERT_RULES_URL;
  return `${base}/${encodeURIComponent(ruleId)}`;
}

/** 详情视图（列表行 + 详情端点字段，全部可选消费） */
interface RuleDetailVO extends UnifiedRuleVO {
  entityId?: string;
  expression?: string;
  condition?: string;
  action?: string;
  domain?: string;
  priority?: number;
  requiredFactList?: string;
  extractedRuleId?: string;
  approvedBy?: string;
}

const LAYER_ORDER = ['STRUCTURAL', 'VALIDATION', 'BUSINESS', 'POLICY', 'COGNITIVE'] as const;

export default function RulesPage() {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [rules, setRules] = useState<UnifiedRuleVO[]>([]);
  const [loading, setLoading] = useState(true);
  const [unavailable, setUnavailable] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // V394：来源筛选（ALL / 本体 / 专家 / 合规）
  const [sourceFilter, setSourceFilter] = useState<'ALL' | RuleSource>('ALL');
  // V394：执行统计（按 ruleId 索引）
  const [stats, setStats] = useState<Record<string, RuleExecutionStat>>({});

  // TASK-008：执行 / 执行记录（真实后端，不经接口工具即可闭环）
  const [execTarget, setExecTarget] = useState<UnifiedRuleVO | null>(null);
  const [execCtx, setExecCtx] = useState('{}');
  const [execBusy, setExecBusy] = useState(false);
  const [execResult, setExecResult] = useState<string | null>(null);
  const [execError, setExecError] = useState<string | null>(null);
  const [recordsFor, setRecordsFor] = useState<UnifiedRuleVO | null>(null);
  const [records, setRecords] = useState<ExecutionRecordVO[]>([]);
  const [recordsBusy, setRecordsBusy] = useState(false);
  const [recordsError, setRecordsError] = useState<string | null>(null);

  // 规则浏览：详情抽屉（GET 各来源详情端点，展示主体内容）
  const [detailFor, setDetailFor] = useState<UnifiedRuleVO | null>(null);
  /** 详情抽屉数据：列表行回填 + 详情端点覆盖 */
  const [detail, setDetail] = useState<RuleDetailVO | null>(null);
  const [detailBusy, setDetailBusy] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    setUnavailable(false);
    // V394：三来源并行聚合；任一来源失败不拖垮其余（各来源自身空/错误面如实呈现）
    const [onto, expert, compliance, statRows] = await Promise.allSettled([
      apiFetchData<OntologyRuleVO[]>(RULES_URL),
      apiFetchData<OntologyRuleVO[]>(EXPERT_RULES_URL),
      apiFetchData<OntologyRuleVO[]>(COMPLIANCE_RULES_BASE),
      fetchRuleExecutionStats(),
    ]);
    const merged: UnifiedRuleVO[] = [];
    let ontologyUnavailable = false;
    if (onto.status === 'fulfilled') {
      const data = onto.value;
      if (Array.isArray(data)) {
        data.forEach((r) => merged.push({
          ...r, source: 'ONTOLOGY', executable: true,
        }));
      } else {
        const maybe = data as unknown as { status?: string; reason?: string };
        if (maybe?.status === 'not_available') {
          ontologyUnavailable = true;
          setError(maybe.reason ?? null);
        }
      }
    } else {
      const msg = onto.reason instanceof Error ? onto.reason.message : String(onto.reason);
      if (msg.includes('not_available') || msg.includes('不可用')) {
        ontologyUnavailable = true;
      }
      setError(msg);
    }
    if (expert.status === 'fulfilled' && Array.isArray(expert.value)) {
      expert.value.forEach((r) => merged.push({ ...r, source: 'EXPERT', executable: true }));
    }
    if (compliance.status === 'fulfilled' && Array.isArray(compliance.value)) {
      compliance.value.forEach((r) => merged.push({ ...r, source: 'COMPLIANCE', executable: true }));
    }
    // 全来源皆空且本体不可用 ⇒ 整页不可用态；否则按合并列表渲染（不伪造）
    setUnavailable(ontologyUnavailable && merged.length === 0);
    setRules(merged);
    if (statRows.status === 'fulfilled') {
      const map: Record<string, RuleExecutionStat> = {};
      for (const s of statRows.value) {
        const id = String(s.ruleId ?? s.rule_id ?? '');
        if (id) map[id] = s;
      }
      setStats(map);
    }
    setLoading(false);
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const runExecute = useCallback(async () => {
    if (!execTarget) return;
    let req: { url: string; init: RequestInit } | null;
    try {
      req = buildExecuteRequest(execTarget.id, execCtx, execTarget.source);
    } catch {
      setExecError(t('knowledge.rules.exec_ctx_invalid'));
      return;
    }
    if (!req) {
      setExecError(t('knowledge.rules.exec_unavailable_source'));
      return;
    }
    setExecBusy(true);
    setExecError(null);
    setExecResult(null);
    try {
      const res = await apiFetchData<Record<string, unknown>>(req.url, req.init);
      setExecResult(JSON.stringify(res, null, 2));
    } catch (e: unknown) {
      setExecError(e instanceof Error ? e.message : String(e));
    } finally {
      setExecBusy(false);
    }
  }, [execTarget, execCtx, t]);

  const openRecords = useCallback(async (rule: UnifiedRuleVO) => {
    setRecordsFor(rule);
    setRecordsBusy(true);
    setRecordsError(null);
    try {
      const data = await apiFetchData<ExecutionRecordVO[]>(
        buildExecutionsUrl(rule.id)
      );
      setRecords(Array.isArray(data) ? data : []);
    } catch (e: unknown) {
      setRecordsError(e instanceof Error ? e.message : String(e));
      setRecords([]);
    } finally {
      setRecordsBusy(false);
    }
  }, []);

  /** 查看规则主体内容（详情端点；列表载荷已带部分字段，先回填再以详情为准） */
  const openDetail = useCallback(async (rule: UnifiedRuleVO) => {
    setDetailFor(rule);
    setDetail({ ...rule });
    setDetailBusy(true);
    setDetailError(null);
    try {
      const data = await apiFetchData<Partial<RuleDetailVO>>(buildRuleDetailUrl(rule.id, rule.source));
      if (data && typeof data === 'object') setDetail({ ...rule, ...data });
    } catch (e: unknown) {
      setDetailError(e instanceof Error ? e.message : String(e));
    } finally {
      setDetailBusy(false);
    }
  }, []);

  const layerBuckets = useMemo(() => {
    const map: Record<string, number> = {};
    rules.forEach((r) => {
      const key = r.ruleLayer ?? '';
      map[key] = (map[key] ?? 0) + 1;
    });
    return map;
  }, [rules]);

  const filteredRules = useMemo(
    () => (sourceFilter === 'ALL' ? rules : rules.filter((r) => r.source === sourceFilter)),
    [rules, sourceFilter],
  );

  const sourceLabel = (src: RuleSource) =>
    src === 'ONTOLOGY' ? t('knowledge.rules.source_ontology')
    : src === 'EXPERT' ? t('knowledge.rules.source_expert')
    : t('knowledge.rules.source_compliance');

  return (
    <div className="space-y-4">
      <header className="flex items-center justify-between gap-4">
        <h2 className={`text-base font-bold ${styles.cardText}`}>{t('knowledge.rules.title')}</h2>
        <button
          type="button"
          onClick={() => void load()}
          className={`inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-semibold rounded-lg border ${styles.cardBorder} ${styles.cardText} hover:opacity-90`}
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
          {t('knowledge.rules.refresh')}
        </button>
      </header>

      {/* V394：来源筛选（单页统一列表，来源可筛选） */}
      <div className="flex flex-wrap gap-1.5">
        {(['ALL', 'ONTOLOGY', 'EXPERT', 'COMPLIANCE'] as const).map((src) => {
          const active = sourceFilter === src;
          const count = src === 'ALL' ? rules.length : rules.filter((r) => r.source === src).length;
          return (
            <button
              key={src}
              type="button"
              onClick={() => setSourceFilter(src)}
              className={`px-2.5 py-1 rounded-full text-[11px] font-semibold border transition ${
                active
                  ? `${styles.accentBorder} ${styles.accentText} ${styles.accentBg}`
                  : `${styles.cardBorder} ${styles.cardTextMuted} hover:opacity-90`
              }`}
            >
              {src === 'ALL' ? t('knowledge.rules.source_all') : sourceLabel(src)}: {count}
            </button>
          );
        })}
      </div>

      <div className="flex flex-wrap gap-2">
        {LAYER_ORDER.map((layer) => (
          <span
            key={layer}
            className={`px-2.5 py-1 rounded-full text-[11px] font-semibold border ${styles.cardBorder} ${styles.cardTextMuted}`}
          >
            {layer}: {layerBuckets[layer] ?? 0}
          </span>
        ))}
      </div>

      {loading ? (
        <div className={`flex items-center gap-2 py-16 justify-center ${styles.cardTextMuted}`}>
          <Loader2 className="w-4 h-4 animate-spin" />
          <span className="text-xs">{t('knowledge.rules.loading')}</span>
        </div>
      ) : unavailable ? (
        <EmptyState
          icon={<AlertTriangle className="w-10 h-10 opacity-50" />}
          title={t('knowledge.rules.not_available_title')}
          description={error ?? t('knowledge.rules.not_available_desc')}
        />
      ) : filteredRules.length === 0 ? (
        <EmptyState icon={<ScrollText className="w-10 h-10 opacity-40" />} title={t('knowledge.rules.empty_title')} description={t('knowledge.rules.empty_desc')} />
      ) : (
        <div className={`rounded-xl border overflow-x-auto ${styles.cardBorder} ${styles.cardBg}`}>
          <table className={`w-full text-xs ${styles.cardText}`}>
            <thead className={`text-[11px] ${styles.cardTextMuted}`}>
              <tr className={`border-b ${styles.cardBorder}`}>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_source')}</th>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_code')}</th>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_name')}</th>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_layer')}</th>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_carrier')}</th>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_scope')}</th>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_version')}</th>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_git_ref')}</th>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_status')}</th>
                <th className="text-left px-3 py-2 font-semibold">{t('knowledge.rules.col_actions')}</th>
              </tr>
            </thead>
            <tbody>
              {filteredRules.map((r) => (
                <tr key={`${r.source}-${r.id}`} className={`border-b last:border-b-0 ${styles.cardBorder}`}>
                  <td className="px-3 py-2">
                    <span className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${styles.badgeBg} ${styles.badgeText}`}>
                      {sourceLabel(r.source)}
                    </span>
                  </td>
                  <td className="px-3 py-2 font-mono">{r.code || r.id}</td>
                  <td className="px-3 py-2">
                    <button
                      type="button"
                      onClick={() => void openDetail(r)}
                      className={`text-left hover:underline cursor-pointer ${styles.accentText}`}
                      title={t('knowledge.rules.action_view')}
                    >
                      {r.name || t('knowledge.rules.name_unavailable')}
                    </button>
                  </td>
                  <td className="px-3 py-2">{r.ruleLayer || t('knowledge.rules.trace_not_available')}</td>
                  <td className="px-3 py-2">{r.ruleCarrier || t('knowledge.rules.trace_not_available')}</td>
                  <td className="px-3 py-2">{r.scope || t('knowledge.rules.trace_not_available')}</td>
                  <td className="px-3 py-2">{r.versionNo || t('knowledge.rules.trace_not_available')}</td>
                  <td className="px-3 py-2 font-mono">{r.gitRef ? r.gitRef.slice(0, 12) : t('knowledge.rules.trace_not_available')}</td>
                  <td className="px-3 py-2">{r.status || '-'}</td>
                  <td className="px-3 py-2">
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        onClick={() => void openDetail(r)}
                        className={`inline-flex items-center gap-1 px-2 py-1 text-[11px] rounded border cursor-pointer ${styles.cardBorder} hover:opacity-90`}
                        title={t('knowledge.rules.action_view')}
                      >
                        <Eye className="w-3 h-3" />
                        {t('knowledge.rules.action_view')}
                      </button>
                      <button
                        type="button"
                        disabled={!isRuleExecutable(r.source)}
                        onClick={() => { setExecTarget(r); setExecResult(null); setExecError(null); }}
                        className={`inline-flex items-center gap-1 px-2 py-1 text-[11px] rounded border disabled:opacity-40 disabled:cursor-not-allowed ${styles.cardBorder} hover:opacity-90`}
                        title={isRuleExecutable(r.source) ? t('knowledge.rules.action_test') : t('knowledge.rules.exec_unavailable_source')}
                      >
                        <Play className="w-3 h-3" />
                        {t('knowledge.rules.action_test')}
                      </button>
                      <button
                        type="button"
                        disabled={!hasExecutionRecords(r.source)}
                        onClick={() => void openRecords(r)}
                        className={`inline-flex items-center gap-1 px-2 py-1 text-[11px] rounded border disabled:opacity-40 disabled:cursor-not-allowed ${styles.cardBorder} hover:opacity-90`}
                        title={hasExecutionRecords(r.source) ? t('knowledge.rules.action_records') : t('knowledge.rules.records_unavailable_source')}
                      >
                        <ScrollText className="w-3 h-3" />
                        {t('knowledge.rules.action_records')}
                      </button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {/* 规则详情抽屉：展示主体内容（条件/表达式/动作），三来源同一形态 */}
      {detailFor && (
        <div className="fixed inset-0 z-50 flex justify-end bg-black/30" role="dialog" aria-modal="true">
          <aside className={`w-full max-w-md h-full overflow-y-auto p-4 space-y-3 ${styles.cardBg}`}>
            <div className="flex items-center justify-between">
              <h3 className={`text-sm font-semibold ${styles.cardText}`}>
                {t('knowledge.rules.detail_title')}: {detail?.name || detailFor.name || detailFor.id}
              </h3>
              <button type="button" onClick={() => setDetailFor(null)} className={styles.cardTextMuted} aria-label="close">
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="flex items-center gap-2 flex-wrap">
              <span className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${styles.badgeBg} ${styles.badgeText}`}>
                {sourceLabel(detailFor.source)}
              </span>
              {detail?.ruleType && (
                <span className={`px-1.5 py-0.5 rounded text-[10px] font-mono border ${styles.cardBorder} ${styles.cardTextMuted}`}>
                  {detail.ruleType}
                </span>
              )}
              {detail?.status && (
                <span className={`px-1.5 py-0.5 rounded text-[10px] font-mono border ${styles.cardBorder} ${styles.cardTextMuted}`}>
                  {detail.status}
                </span>
              )}
            </div>
            {detailBusy ? (
              <div className={`flex items-center gap-2 text-xs ${styles.cardTextMuted}`}>
                <Loader2 className="w-4 h-4 animate-spin" />
                {t('knowledge.rules.loading')}
              </div>
            ) : (
              <>
                {detailError && (
                  <div className={`text-[11px] ${styles.dangerText}`}>
                    {t('knowledge.rules.detail_fetch_failed')}: {detailError}
                  </div>
                )}
                <dl className={`rounded-lg border p-2 space-y-2 text-[11px] ${styles.cardBorder} ${styles.cardText}`}>
                  <div>
                    <dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.detail_id')}</dt>
                    <dd className="font-mono break-all">{detail?.id || detailFor.id}</dd>
                  </div>
                  {detail?.description && (
                    <div>
                      <dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.detail_description')}</dt>
                      <dd className="whitespace-pre-wrap">{detail.description}</dd>
                    </div>
                  )}
                  {/* 主体：本体规则用 expression，专家/合规用 condition */}
                  {(detail?.expression || detail?.condition) && (
                    <div>
                      <dt className={`text-[10px] ${styles.cardTextMuted}`}>
                        {detail?.expression ? t('knowledge.rules.detail_expression') : t('knowledge.rules.detail_condition')}
                      </dt>
                      <dd className={`font-mono whitespace-pre-wrap rounded p-1.5 ${styles.sidebarBg}`}>
                        {detail?.expression || detail?.condition}
                      </dd>
                    </div>
                  )}
                  {detail?.action && (
                    <div>
                      <dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.detail_action')}</dt>
                      <dd className="font-mono">{detail.action}</dd>
                    </div>
                  )}
                  {detail?.requiredFactList && (
                    <div>
                      <dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.detail_required_facts')}</dt>
                      <dd className="font-mono whitespace-pre-wrap">{detail.requiredFactList}</dd>
                    </div>
                  )}
                  <div className="grid grid-cols-2 gap-2">
                    {detail?.ruleLayer && (
                      <div><dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.col_layer')}</dt><dd>{detail.ruleLayer}</dd></div>
                    )}
                    {detail?.ruleCarrier && (
                      <div><dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.col_carrier')}</dt><dd>{detail.ruleCarrier}</dd></div>
                    )}
                    {detail?.scope && (
                      <div><dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.col_scope')}</dt><dd>{detail.scope}</dd></div>
                    )}
                    {detail?.versionNo && (
                      <div><dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.col_version')}</dt><dd className="font-mono">{detail.versionNo}</dd></div>
                    )}
                    {detail?.gitRef && (
                      <div className="col-span-2"><dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.col_git_ref')}</dt><dd className="font-mono break-all">{detail.gitRef}</dd></div>
                    )}
                    {detail?.domain && (
                      <div><dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.detail_domain')}</dt><dd className="font-mono">{detail.domain}</dd></div>
                    )}
                    {typeof detail?.priority === 'number' && (
                      <div><dt className={`text-[10px] ${styles.cardTextMuted}`}>{t('knowledge.rules.detail_priority')}</dt><dd className="font-mono">{detail.priority}</dd></div>
                    )}
                  </div>
                </dl>
                {/* 详情抽屉内直达执行 / 执行记录（来源许可时） */}
                <div className="flex items-center gap-2 justify-end">
                  {isRuleExecutable(detailFor.source) && (
                    <button
                      type="button"
                      onClick={() => { setExecTarget(detailFor); setExecResult(null); setExecError(null); }}
                      className={`inline-flex items-center gap-1 px-3 py-1.5 text-xs rounded-lg border ${styles.cardBorder} ${styles.cardText}`}
                    >
                      <Play className="w-3.5 h-3.5" />
                      {t('knowledge.rules.action_test')}
                    </button>
                  )}
                  {hasExecutionRecords(detailFor.source) && (
                    <button
                      type="button"
                      onClick={() => void openRecords(detailFor)}
                      className={`inline-flex items-center gap-1 px-3 py-1.5 text-xs rounded-lg border ${styles.cardBorder} ${styles.cardText}`}
                    >
                      <ScrollText className="w-3.5 h-3.5" />
                      {t('knowledge.rules.action_records')}
                    </button>
                  )}
                </div>
              </>
            )}
          </aside>
        </div>
      )}

      {/* TASK-008：规则测试与模拟执行（真实 POST /execute） */}
      {execTarget && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40" role="dialog" aria-modal="true">
          <div className={`w-full max-w-lg rounded-xl border p-4 space-y-3 ${styles.cardBg} ${styles.cardBorder}`}>
            <div className="flex items-center justify-between">
              <h3 className={`text-sm font-semibold ${styles.cardText}`}>
                {t('knowledge.rules.exec_title')}: {execTarget.code || execTarget.id}
              </h3>
              <button type="button" onClick={() => setExecTarget(null)} className={styles.cardTextMuted} aria-label="close">
                <X className="w-4 h-4" />
              </button>
            </div>
            {/* 上下文仅专家规则消费；本体规则 /test 无入参 */}
            {execTarget.source === 'EXPERT' && (
              <>
                <label className={`block text-[11px] ${styles.cardTextMuted}`}>{t('knowledge.rules.exec_ctx_label')}</label>
                <textarea
                  value={execCtx}
                  onChange={(e) => setExecCtx(e.target.value)}
                  rows={4}
                  spellCheck={false}
                  className={`w-full font-mono text-[11px] p-2 rounded border bg-transparent ${styles.cardBorder} ${styles.cardText}`}
                />
              </>
            )}
            <div className="flex items-center gap-2 justify-end">
              <button
                type="button"
                disabled={execBusy}
                onClick={() => void runExecute()}
                className={`inline-flex items-center gap-1 px-3 py-1.5 text-xs rounded-lg border ${styles.cardBorder} ${styles.cardText} disabled:opacity-50`}
              >
                {execBusy ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Play className="w-3.5 h-3.5" />}
                {t('knowledge.rules.exec_run')}
              </button>
            </div>
            {execError && (
              <div className={`text-[11px] whitespace-pre-wrap ${styles.dangerText}`}>{execError}</div>
            )}
            {execResult && (
              <pre className={`max-h-64 overflow-auto text-[11px] p-2 rounded ${styles.cardBg} ${styles.cardText}`}>{execResult}</pre>
            )}
          </div>
        </div>
      )}

      {/* TASK-008：执行记录（真实 GET /executions，失败显式提示不伪装空） */}
      {recordsFor && (
        <div className="fixed inset-0 z-50 flex justify-end bg-black/30" role="dialog" aria-modal="true">
          <aside className={`w-full max-w-md h-full overflow-y-auto p-4 space-y-3 ${styles.cardBg}`}>
            <div className="flex items-center justify-between">
              <h3 className={`text-sm font-semibold ${styles.cardText}`}>
                {t('knowledge.rules.records_title')}: {recordsFor.code || recordsFor.id}
              </h3>
              <button type="button" onClick={() => setRecordsFor(null)} className={styles.cardTextMuted} aria-label="close">
                <X className="w-4 h-4" />
              </button>
            </div>
            {/* V394：执行统计（次数/命中/平均耗时/最近执行） */}
            {(() => {
              const st = stats[recordsFor.id];
              if (!st) return null;
              const execCount = st.execCount ?? st.exec_count ?? 0;
              const firedCount = st.firedCount ?? st.fired_count ?? 0;
              const avg = st.avgElapsedMs ?? st.avg_elapsed_ms ?? '-';
              const last = String(st.lastExecutedAt ?? st.last_executed_at ?? '-');
              return (
                <div className={`grid grid-cols-4 gap-2 rounded-lg border p-2 text-[10px] ${styles.cardBorder}`}>
                  <div>
                    <div className={styles.cardTextMuted}>{t('knowledge.rules.stat_exec_count')}</div>
                    <div className="font-mono font-bold">{execCount}</div>
                  </div>
                  <div>
                    <div className={styles.cardTextMuted}>{t('knowledge.rules.stat_fired_count')}</div>
                    <div className="font-mono font-bold">{firedCount}</div>
                  </div>
                  <div>
                    <div className={styles.cardTextMuted}>{t('knowledge.rules.stat_avg_ms')}</div>
                    <div className="font-mono font-bold">{avg}</div>
                  </div>
                  <div>
                    <div className={styles.cardTextMuted}>{t('knowledge.rules.stat_last')}</div>
                    <div className="font-mono truncate">{last.slice(0, 16).replace('T', ' ')}</div>
                  </div>
                </div>
              );
            })()}
            {recordsBusy ? (
              <div className={`flex items-center gap-2 text-xs ${styles.cardTextMuted}`}>
                <Loader2 className="w-4 h-4 animate-spin" />
                {t('knowledge.rules.loading')}
              </div>
            ) : recordsError ? (
              <div className={`text-[11px] ${styles.dangerText}`}>{t('knowledge.rules.records_error')}: {recordsError}</div>
            ) : records.length === 0 ? (
              <div className={`text-xs ${styles.cardTextMuted}`}>{t('knowledge.rules.records_empty')}</div>
            ) : (
              <ul className="space-y-2">
                {records.map((rec, idx) => (
                  <li key={rec.executionId ?? idx} className={`rounded-lg border p-2 text-[11px] space-y-1 ${styles.cardBorder} ${styles.cardText}`}>
                    <div className="flex items-center justify-between">
                      <span className="font-mono">{rec.executionId ?? `#${idx + 1}`}</span>
                      <span>
                        {(rec.fired ?? rec.matched) ? t('knowledge.rules.record_hit') : t('knowledge.rules.record_miss')}
                      </span>
                    </div>
                    <div className={styles.cardTextMuted}>
                      v{rec.ruleVersion ?? t('knowledge.rules.trace_not_available')} · {rec.elapsedMs ?? '-'}ms · {rec.executedAt ?? '-'}
                    </div>
                    {rec.errorMessage && <div className={styles.dangerText}>{rec.errorCode}: {rec.errorMessage}</div>}
                  </li>
                ))}
              </ul>
            )}
          </aside>
        </div>
      )}
    </div>
  );
}
