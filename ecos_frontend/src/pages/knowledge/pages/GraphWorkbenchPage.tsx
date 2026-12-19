/**
 * GraphWorkbenchPage — 知识图谱页三段式外壳（2026-12-18 知识工作台重组）。
 *
 * 三段切换（原「知识抽取」「知识治理」页能力上收）：
 *   ① 抽取与同步：ExtractionPage（结构化抽取 + 本体映射 + 文档入库 → 图构建入口）
 *   ② 图谱浏览：GraphPage（现有全文搜索/路径/邻域/画布）
 *   ③ 质量检查：GET /knowledge/graph/quality 六项指标 + 本体版本影响
 *
 * 主题 §4.1：0 硬编码色值；i18n §4.3：0 硬编码中文；组件 ≤800 行。
 */
import React, { useCallback, useEffect, useState } from 'react';
import { AlertTriangle, Loader2, Network, RefreshCw, Sparkles, Activity } from 'lucide-react';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import { apiFetchData } from '../../../api';
import { API_BASE } from '../../../services/httpClient';
import GraphPage from './GraphPage';
import ExtractionPage from './ExtractionPage';

type GraphView = 'extract' | 'explore' | 'quality';

interface GraphQualityRow {
  name?: string;
  title?: string;
  value?: number | string;
  status?: string;
  [key: string]: unknown;
}

const QUALITY_URL = `${API_BASE}/v1/knowledge/graph/quality`;

/** GraphPage 与 ExtractionPage 都无入参 Props；统一包一层保证 key 稳定 */
export default function GraphWorkbenchPage() {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [view, setView] = useState<GraphView>('explore');

  // 质量检查段状态
  const [quality, setQuality] = useState<GraphQualityRow[]>([]);
  const [qualityLoading, setQualityLoading] = useState(false);
  const [qualityError, setQualityError] = useState<string | null>(null);

  const loadQuality = useCallback(async () => {
    setQualityLoading(true);
    setQualityError(null);
    try {
      const data = await apiFetchData<unknown>(QUALITY_URL);
      // 后端返回形态：数组 或 { metrics: [...] } 或对象键值对；如实归一，不造数
      if (Array.isArray(data)) {
        setQuality(data as GraphQualityRow[]);
      } else if (data && typeof data === 'object') {
        const maybe = data as { metrics?: unknown[] };
        if (Array.isArray(maybe.metrics)) {
          setQuality(maybe.metrics as GraphQualityRow[]);
        } else {
          setQuality(Object.entries(data as Record<string, unknown>)
            .filter(([, v]) => typeof v !== 'object')
            .map(([name, value]) => ({ name, value: value as number | string })));
        }
      } else {
        setQuality([]);
      }
    } catch (e) {
      setQualityError(e instanceof Error ? e.message : String(e));
      setQuality([]);
    } finally {
      setQualityLoading(false);
    }
  }, []);

  useEffect(() => {
    if (view === 'quality') void loadQuality();
  }, [view, loadQuality]);

  const views: Array<{ id: GraphView; icon: React.ReactNode; labelKey: string }> = [
    { id: 'extract', icon: <Sparkles className="w-3.5 h-3.5" />, labelKey: 'knowledge.graph.view_extract' },
    { id: 'explore', icon: <Network className="w-3.5 h-3.5" />, labelKey: 'knowledge.graph.view_explore' },
    { id: 'quality', icon: <Activity className="w-3.5 h-3.5" />, labelKey: 'knowledge.graph.view_quality' },
  ];

  return (
    <div className="flex flex-col flex-1 min-h-0 gap-2">
      {/* 三段切换条 */}
      <div className={`flex items-center gap-1 px-2 py-1.5 rounded-md border ${styles.cardBorder} ${styles.cardBg}`}>
        {views.map((v) => {
          const active = view === v.id;
          return (
            <button
              key={v.id}
              type="button"
              onClick={() => setView(v.id)}
              className={`inline-flex items-center gap-1.5 px-3 py-1 rounded text-[11px] font-bold cursor-pointer transition ${
                active
                  ? `${styles.accentBg} ${styles.accentText}`
                  : `${styles.cardTextMuted} hover:opacity-80`
              }`}
            >
              {v.icon}
              {t(v.labelKey)}
            </button>
          );
        })}
      </div>

      {/* 段内容 */}
      <div className="flex-1 min-h-0 flex flex-col">
        {view === 'extract' && <ExtractionPage />}
        {view === 'explore' && <GraphPage />}
        {view === 'quality' && (
          <div className={`rounded-md border p-3 flex flex-col gap-2 ${styles.cardBorder} ${styles.cardBg}`}>
            <div className="flex items-center justify-between">
              <div className={`text-xs font-bold flex items-center gap-1.5 ${styles.cardText}`}>
                <Activity className="w-3.5 h-3.5" />
                {t('knowledge.graph.quality_title')}
              </div>
              <button
                type="button"
                onClick={() => void loadQuality()}
                disabled={qualityLoading}
                className={`inline-flex items-center gap-1 px-2 py-1 rounded border text-[11px] disabled:opacity-50 ${styles.cardBorder} ${styles.cardTextMuted}`}
              >
                <RefreshCw className={`w-3 h-3 ${qualityLoading ? 'animate-spin' : ''}`} />
                {t('knowledge.graph.quality_refresh')}
              </button>
            </div>
            {qualityLoading ? (
              <div className={`flex items-center gap-2 py-8 justify-center text-xs ${styles.cardTextMuted}`}>
                <Loader2 className="w-4 h-4 animate-spin" />
              </div>
            ) : qualityError ? (
              <div className={`rounded border p-2 text-[11px] flex items-start gap-1.5 ${styles.warningBorder} ${styles.warningBg} ${styles.warningText}`}>
                <AlertTriangle className="w-3.5 h-3.5 shrink-0 mt-0.5" />
                <span>{qualityError}</span>
              </div>
            ) : quality.length === 0 ? (
              <div className={`text-xs py-8 text-center ${styles.cardTextMuted}`}>
                {t('knowledge.graph.quality_empty')}
              </div>
            ) : (
              <div className="grid grid-cols-2 md:grid-cols-3 gap-2">
                {quality.map((q, i) => (
                  <div key={`${q.name ?? q.title ?? i}`} className={`rounded border p-2 ${styles.cardBorder}`}>
                    <div className={`text-[10px] uppercase tracking-wider ${styles.cardTextMuted}`}>
                      {String(q.title ?? q.name ?? `metric-${i}`)}
                    </div>
                    <div className={`text-sm font-mono font-bold mt-0.5 ${styles.cardText}`}>
                      {String(q.value ?? '-')}
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
