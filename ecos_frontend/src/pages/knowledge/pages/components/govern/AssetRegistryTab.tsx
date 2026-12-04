/**
 * AssetRegistryTab — TASK-004 / TASK-012 统一资产目录与血缘影响分析面板。
 *
 * 消费（真实后端，无 mock）：
 *   GET  /registry/assets?assetType=&domain=   资产目录（按类型/域检索）
 *   GET  /registry/assets/{id}                 详情
 *   GET  /registry/assets/{id}/impact?maxDepth 影响分析（上游/下游，多跳）
 *
 * 语义（§1.2 无假真理）：加载失败 ⇒ 显式错误 + 重试，不渲染空表冒充「没有资产」；
 * 空列表 ⇒ 显式空态。主题 token 与 i18n 键（knowledge.registry.*）约束同全局规范。
 */
import { useCallback, useEffect, useMemo, useState } from 'react';
import { AlertTriangle, GitFork, Loader2, RefreshCw, Search } from 'lucide-react';
import { useLanguage } from '../../../../../components/LanguageContext';
import { useTheme } from '../../../../../components/ThemeContext';
import { fetchAssets, fetchAssetsBySource, fetchImpact, fetchLifecycle, type AssetLifecycle, type ImpactReport, type KnowledgeAsset } from '../../../services/assetRegistry';

const TYPE_OPTIONS = ['', 'ARTICLE', 'RULE', 'DOCUMENT', 'GRAPH_NODE', 'EMBEDDING', 'DATASET', 'MODEL', 'TERM'];

export default function AssetRegistryTab() {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [assetType, setAssetType] = useState('');
  const [domain, setDomain] = useState('');
  const [assets, setAssets] = useState<KnowledgeAsset[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selected, setSelected] = useState<KnowledgeAsset | null>(null);
  const [impact, setImpact] = useState<ImpactReport | null>(null);
  const [impactBusy, setImpactBusy] = useState(false);
  const [impactError, setImpactError] = useState<string | null>(null);
  // TASK-005：生命周期（事件 + 版本）
  const [lifecycle, setLifecycle] = useState<AssetLifecycle | null>(null);
  const [lifeBusy, setLifeBusy] = useState(false);
  const [lifeError, setLifeError] = useState<string | null>(null);
  // TASK-010：按来源反查（DOCUMENT + docId → 派生资产登记行）
  const [sourceId, setSourceId] = useState('');
  const [sourceBusy, setSourceBusy] = useState(false);
  const [sourceError, setSourceError] = useState<string | null>(null);

  const searchBySource = useCallback(async () => {
    const sid = sourceId.trim();
    if (!sid) return;
    setSourceBusy(true);
    setSourceError(null);
    setLoading(true);
    setError(null);
    try {
      const data = await fetchAssetsBySource('DOCUMENT', sid);
      setAssets(Array.isArray(data) ? data : []);
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSourceBusy(false);
      setLoading(false);
    }
  }, [sourceId]);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await fetchAssets({ assetType: assetType || undefined, domain: domain || undefined, pageSize: 50 });
      setAssets(Array.isArray(data) ? data : []);
    } catch (e: unknown) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setLoading(false);
    }
  }, [assetType, domain]);

  useEffect(() => {
    void load();
  }, [load]);

  const openImpact = useCallback(async (asset: KnowledgeAsset) => {
    setSelected(asset);
    setImpact(null);
    setImpactError(null);
    setLifecycle(null);
    setLifeError(null);
    setImpactBusy(true);
    setLifeBusy(true);
    fetchImpact(asset.asset_id, 3)
      .then(setImpact)
      .catch((e: unknown) => setImpactError(e instanceof Error ? e.message : String(e)))
      .finally(() => setImpactBusy(false));
    fetchLifecycle(asset.asset_id, 50)
      .then(setLifecycle)
      .catch((e: unknown) => setLifeError(e instanceof Error ? e.message : String(e)))
      .finally(() => setLifeBusy(false));
  }, []);

  const groups = useMemo(() => {
    const m: Record<string, number> = {};
    assets.forEach((a) => { m[a.asset_type] = (m[a.asset_type] ?? 0) + 1; });
    return m;
  }, [assets]);

  return (
    <div className="space-y-3 p-1">
      <header className="flex flex-wrap items-center gap-2">
        <select
          value={assetType}
          onChange={(e) => setAssetType(e.target.value)}
          className={`text-xs rounded border px-2 py-1 bg-transparent ${styles.cardBorder} ${styles.cardText}`}
          aria-label={t('knowledge.registry.filter_type')}
        >
          {TYPE_OPTIONS.map((v) => (
            <option key={v || 'all'} value={v}>{v || t('knowledge.registry.type_all')}</option>
          ))}
        </select>
        <div className={`flex items-center gap-1 rounded border px-2 py-1 ${styles.cardBorder}`}>
          <Search className="w-3 h-3 opacity-60" />
          <input
            value={domain}
            onChange={(e) => setDomain(e.target.value)}
            placeholder={t('knowledge.registry.filter_domain')}
            className={`text-xs bg-transparent outline-none w-32 ${styles.cardText}`}
          />
        </div>
        <button
          type="button"
          onClick={() => void load()}
          className={`inline-flex items-center gap-1 px-2.5 py-1 text-xs rounded border ${styles.cardBorder} ${styles.cardText}`}
        >
          <RefreshCw className={`w-3 h-3 ${loading ? 'animate-spin' : ''}`} />
          {t('knowledge.registry.refresh')}
        </button>
        {/* TASK-010 验收②：文档 → 派生资产反查（只读） */}
        <div className={`flex items-center gap-1 rounded border px-2 py-1 ${styles.cardBorder}`}>
          <input
            value={sourceId}
            onChange={(e) => setSourceId(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter') void searchBySource(); }}
            placeholder={t('knowledge.registry.source_placeholder')}
            className={`text-xs bg-transparent outline-none w-40 ${styles.cardText}`}
            aria-label={t('knowledge.registry.source_placeholder')}
          />
          <button
            type="button"
            onClick={() => void searchBySource()}
            disabled={sourceBusy || !sourceId.trim()}
            className={`text-[11px] px-1.5 py-0.5 rounded border cursor-pointer disabled:opacity-40 ${styles.cardBorder} ${styles.cardText}`}
          >
            {sourceBusy ? <Loader2 className="w-3 h-3 animate-spin" /> : <Search className="w-3 h-3" />}
          </button>
        </div>
        {sourceError && <span className={`text-[11px] ${styles.dangerText}`}>{sourceError}</span>}
        <div className="flex flex-wrap gap-1.5 ml-auto">
          {Object.entries(groups).map(([k, n]) => (
            <span key={k} className={`px-2 py-0.5 rounded-full text-[10px] border ${styles.cardBorder} ${styles.cardTextMuted}`}>
              {k}: {n}
            </span>
          ))}
        </div>
      </header>

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-3">
        <div className="lg:col-span-2">
          {loading ? (
            <div className={`flex items-center gap-2 py-10 justify-center text-xs ${styles.cardTextMuted}`}>
              <Loader2 className="w-4 h-4 animate-spin" />
              {t('knowledge.registry.loading')}
            </div>
          ) : error ? (
            <div className={`flex items-center gap-2 rounded border px-3 py-2 text-xs ${styles.dangerBg} ${styles.dangerText} ${styles.dangerBorder}`}>
              <AlertTriangle className="w-4 h-4 shrink-0" />
              <span className="flex-1">{t('knowledge.registry.load_failed').replace('{error}', error)}</span>
              <button type="button" onClick={() => void load()} className={`rounded border px-2 py-0.5 font-semibold ${styles.dangerBorder}`}>
                {t('knowledge.registry.retry')}
              </button>
            </div>
          ) : assets.length === 0 ? (
            <div className={`rounded border px-3 py-10 text-center text-xs ${styles.cardBorder} ${styles.cardTextMuted}`}>
              {t('knowledge.registry.empty')}
            </div>
          ) : (
            <div className={`rounded-xl border overflow-x-auto ${styles.cardBorder} ${styles.cardBg}`}>
              <table className={`w-full text-xs ${styles.cardText}`}>
                <thead className={`text-[11px] ${styles.cardTextMuted}`}>
                  <tr className={`border-b ${styles.cardBorder}`}>
                    <th className="text-left px-3 py-2">{t('knowledge.registry.col_name')}</th>
                    <th className="text-left px-3 py-2">{t('knowledge.registry.col_type')}</th>
                    <th className="text-left px-3 py-2">{t('knowledge.registry.col_domain')}</th>
                    <th className="text-left px-3 py-2">{t('knowledge.registry.col_status')}</th>
                    <th className="text-left px-3 py-2">{t('knowledge.registry.col_version')}</th>
                    <th className="text-left px-3 py-2" />
                  </tr>
                </thead>
                <tbody>
                  {assets.map((a) => (
                    <tr key={a.asset_id} className={`border-b last:border-b-0 ${styles.cardBorder}`}>
                      <td className="px-3 py-2">{a.asset_name}</td>
                      <td className="px-3 py-2 font-mono">{a.asset_type}</td>
                      <td className="px-3 py-2">{a.domain}</td>
                      <td className="px-3 py-2">{a.lifecycle_status ?? '-'}</td>
                      <td className="px-3 py-2">v{a.current_version ?? '-'}</td>
                      <td className="px-3 py-2">
                        <button
                          type="button"
                          onClick={() => void openImpact(a)}
                          className={`inline-flex items-center gap-1 px-2 py-0.5 text-[11px] rounded border ${styles.cardBorder}`}
                          title={t('knowledge.registry.impact')}
                        >
                          <GitFork className="w-3 h-3" />
                          {t('knowledge.registry.impact')}
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        {/* TASK-012：影响分析（上游来源 / 下游依赖，多跳） */}
        <aside className={`rounded-xl border p-3 space-y-2 ${styles.cardBorder} ${styles.cardBg}`}>
          <h3 className={`text-xs font-semibold ${styles.cardText}`}>
            {t('knowledge.registry.impact_title')}
            {selected ? ` · ${selected.asset_name}` : ''}
          </h3>
          {!selected ? (
            <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('knowledge.registry.impact_hint')}</p>
          ) : impactBusy ? (
            <div className={`flex items-center gap-2 text-xs ${styles.cardTextMuted}`}>
              <Loader2 className="w-4 h-4 animate-spin" />
              {t('knowledge.registry.loading')}
            </div>
          ) : impactError ? (
            <p className={`text-[11px] ${styles.dangerText}`}>
              {t('knowledge.registry.load_failed').replace('{error}', impactError)}
            </p>
          ) : impact ? (
            <div className="space-y-3 text-[11px]">
              <div>
                <div className={`font-semibold mb-1 ${styles.cardText}`}>{t('knowledge.registry.upstream')} ({impact.upstream.length})</div>
                {impact.upstream.length === 0
                  ? <div className={styles.cardTextMuted}>{t('knowledge.registry.none')}</div>
                  : <ul className="space-y-1">{impact.upstream.map((n) => (
                      <li key={n.assetId} className={`flex justify-between gap-2 ${styles.cardText}`}>
                        <span className="font-mono truncate">{n.assetId}</span>
                        <span className={styles.cardTextMuted}>{n.relationType} · d{n.depth}</span>
                      </li>
                    ))}</ul>}
              </div>
              <div>
                <div className={`font-semibold mb-1 ${styles.cardText}`}>{t('knowledge.registry.downstream')} ({impact.downstream.length})</div>
                {impact.downstream.length === 0
                  ? <div className={styles.cardTextMuted}>{t('knowledge.registry.none')}</div>
                  : <ul className="space-y-1">{impact.downstream.map((n) => (
                      <li key={n.assetId} className={`flex justify-between gap-2 ${styles.cardText}`}>
                        <span className="font-mono truncate">{n.assetId}</span>
                        <span className={styles.cardTextMuted}>{n.relationType} · d{n.depth}</span>
                      </li>
                    ))}</ul>}
              </div>
            </div>
          ) : null}
          {/* TASK-005：生命周期（版本历史 + 事件流，后端倒序） */}
          {selected && (
            <div className={`border-t pt-2 space-y-1 text-[11px] ${styles.cardBorder}`}>
              <div className={`font-semibold ${styles.cardText}`}>{t('knowledge.registry.lifecycle')}</div>
              {lifeBusy ? (
                <div className={`flex items-center gap-2 ${styles.cardTextMuted}`}>
                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                  {t('knowledge.registry.loading')}
                </div>
              ) : lifeError ? (
                <div className={styles.dangerText}>{t('knowledge.registry.load_failed').replace('{error}', lifeError)}</div>
              ) : (
                <>
                  <div className={styles.cardTextMuted}>
                    {t('knowledge.registry.versions')}: {lifecycle?.versions.length ?? 0}
                  </div>
                  {(lifecycle?.versions ?? []).slice(0, 3).map((v, i) => (
                    <div key={i} className={`flex justify-between gap-2 ${styles.cardText}`}>
                      <span className="font-mono">v{String(v.version_no ?? '?')}</span>
                      <span className={`truncate ${styles.cardTextMuted}`}>{String(v.change_note ?? '')}</span>
                    </div>
                  ))}
                  <div className={styles.cardTextMuted}>
                    {t('knowledge.registry.events')}: {lifecycle?.events.length ?? 0}
                  </div>
                  {(lifecycle?.events ?? []).slice(0, 3).map((ev, i) => (
                    <div key={i} className={`flex justify-between gap-2 ${styles.cardText}`}>
                      <span className="font-mono">{String(ev.event_type ?? '')}</span>
                      <span className={`truncate ${styles.cardTextMuted}`}>
                        {String(ev.from_status ?? '—')}→{String(ev.to_status ?? '—')}
                      </span>
                    </div>
                  ))}
                </>
              )}
            </div>
          )}
        </aside>
      </div>
    </div>
  );
}
