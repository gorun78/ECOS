/**
 * AssetPreviewDrawer — 绑定资产只读预览抽屉（2026-12-07 D 批，主方案 §6.2/§18.1 D）。
 *
 * <p>诚实降级边界（裁决口径）：</p>
 * <ul>
 *   <li><b>数据资产</b>（datasets）：嵌真实详情 —— `fetchFields` 字段清单（真实端点）；</li>
 *   <li><b>本体对象</b>（objectTypes）：嵌真实详情 —— `/ontology/data/objects` 摘要行；</li>
 *   <li><b>其它六类</b>（知识/规则/认知/编排/智能体/安全）：只读字段卡 + 「去来源工作台」深链，
 *       如实标注「详情请到源工作台」（不造假面板）；</li>
 *   <li>interfaces：无来源页，如实说明。</li>
 * </ul>
 * <p>壳样式复用 RetrospectiveDrawer 的右侧抽屉形态；关闭键+Esc；移动端全宽。</p>
 */
import React, { useEffect, useState } from 'react';
import { ExternalLink, X } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useTheme } from '../../../../components/ThemeContext';
import { useLanguage } from '../../../../components/LanguageContext';
import { useMediaQuery } from '../../../../hooks/useMediaQuery';
import { fetchFields } from '../../../../services/dataCatalogClient';
import { fetchOntologyDataObjects } from '../../../../services/ontology/ontologyDataApi';
import { buildContextLink } from '../../../../navigation/contextParams';
import { ASSET_SOURCE_META, type BindingGroupKey } from '../definition/bindingOptions';
import type { WorkbenchDataField } from '../../../../types/workbench';
import logger from '../../../../services/logger';

interface Props {
  group: BindingGroupKey;
  value: string;
  /** 选择器候选里带回的展示名（可缺省，缺省显示 value） */
  label?: string;
  scenarioId: string;
  onClose: () => void;
}

type DetailState =
  | { kind: 'loading' }
  | { kind: 'fields'; rows: WorkbenchDataField[] }
  | { kind: 'object'; row: Record<string, unknown> | null }
  | { kind: 'unsupported' }
  | { kind: 'error'; message: string };

export default function AssetPreviewDrawer({ group, value, label, scenarioId, onClose }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const isMobile = useMediaQuery('(max-width: 767px)');
  const [detail, setDetail] = useState<DetailState>({ kind: 'loading' });

  useEffect(() => {
    let cancelled = false;
    const run = async () => {
      setDetail({ kind: 'loading' });
      try {
        if (group === 'datasets') {
          const rows = await fetchFields(value);
          if (!cancelled) setDetail({ kind: 'fields', rows });
          return;
        }
        if (group === 'objectTypes') {
          const rows = (await fetchOntologyDataObjects()) as Array<Record<string, unknown>>;
          const hit = rows.find((r) => String(r.id ?? r.code ?? '') === value) ?? null;
          if (!cancelled) setDetail({ kind: 'object', row: hit });
          return;
        }
        if (!cancelled) setDetail({ kind: 'unsupported' });
      } catch (e) {
        logger.error('asset-preview', e);
        if (!cancelled) setDetail({ kind: 'error', message: e instanceof Error ? e.message : String(e) });
      }
    };
    void run();
    return () => { cancelled = true; };
  }, [group, value]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  const meta = ASSET_SOURCE_META[group];
  const fixLink = meta.route
    ? buildContextLink(meta.route, { scenarioId, scenarioTab: 'definition', focus: group })
    : '';

  return (
    <div className={`fixed inset-0 z-50 flex justify-end ${styles.overlayBg}`} onClick={onClose} role="presentation">
      <aside
        className={`${isMobile ? 'w-full' : 'w-[460px] max-w-[92vw]'} h-full border-l shadow-2xl flex flex-col ${styles.cardBg} ${styles.cardBorder}`}
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-label={t('workspace.preview.title')}
      >
        <div className={`px-4 py-3 border-b ${styles.cardBorder} flex items-center gap-2 shrink-0`}>
          <h3 className={`text-sm font-bold ${styles.cardText}`}>{t('workspace.preview.title')}</h3>
          <span className={`text-[10px] px-1.5 py-0.5 rounded border font-mono shrink-0 ${styles.accentText} ${styles.accentBorder} ${styles.badgeBg}`}>
            {t(meta.badgeKey)}
          </span>
          <button
            type="button"
            onClick={onClose}
            aria-label={t('workspace.preview.close')}
            className={`ml-auto p-1 rounded cursor-pointer ${styles.cardTextMuted} hover:opacity-70`}
          >
            <X size={14} />
          </button>
        </div>

        <div className="flex-1 overflow-y-auto p-4 space-y-3">
          {/* 基础字段卡（全部类型共有） */}
          <div className={`rounded border ${styles.cardBorder} p-3 space-y-1.5`}>
            <div className={`text-xs font-bold ${styles.cardText}`}>{label || value}</div>
            <div className={`text-[10px] font-mono break-all ${styles.cardTextMuted}`}>{t('workspace.preview.id')}: {value}</div>
            <div className={`text-[10px] ${styles.cardTextMuted}`}>{t('workspace.preview.kind')}: {group}</div>
          </div>

          {/* 类型化真实详情（仅数据/本体）；其余诚实降级 */}
          {detail.kind === 'loading' && (
            <p className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.preview.loading')}</p>
          )}
          {detail.kind === 'error' && (
            <p className={`text-xs ${styles.dangerText}`}>{t('workspace.preview.failed', { msg: detail.message })}</p>
          )}
          {detail.kind === 'fields' && (
            <div>
              <div className={`text-[11px] font-bold mb-1 ${styles.cardTextMuted}`}>
                {t('workspace.preview.fields', { n: detail.rows.length })}
              </div>
              {detail.rows.length === 0 ? (
                <p className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.preview.no_fields')}</p>
              ) : (
                <ul className="space-y-1 max-h-[320px] overflow-y-auto">
                  {detail.rows.map((f, i) => (
                    <li key={i} className={`text-[11px] font-mono border ${styles.cardBorder} rounded px-2 py-1 ${styles.cardText} break-all`}>
                      {String((f as unknown as Record<string, unknown>).name ?? (f as unknown as Record<string, unknown>).fieldName ?? JSON.stringify(f))}
                      <span className={`ml-1 ${styles.cardTextMuted}`}>
                        {String((f as unknown as Record<string, unknown>).type ?? (f as unknown as Record<string, unknown>).dataType ?? '')}
                      </span>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          )}
          {detail.kind === 'object' && (
            detail.row ? (
              <div className={`rounded border ${styles.cardBorder} p-3 space-y-1 text-[11px] ${styles.cardText}`}>
                {Object.entries(detail.row).slice(0, 12).map(([k, v]) => (
                  <div key={k} className="flex gap-2">
                    <span className={`font-mono shrink-0 ${styles.cardTextMuted}`}>{k}</span>
                    <span className="break-all">{typeof v === 'object' ? JSON.stringify(v) : String(v ?? '')}</span>
                  </div>
                ))}
              </div>
            ) : (
              <p className={`text-xs ${styles.cardTextMuted}`}>{t('workspace.preview.not_found')}</p>
            )
          )}
          {detail.kind === 'unsupported' && (
            <div className={`px-3 py-3 rounded border border-dashed text-xs ${styles.cardBorder} ${styles.cardTextMuted}`}>
              {t('workspace.preview.degraded')}
            </div>
          )}
        </div>

        <div className={`px-4 py-2.5 border-t ${styles.cardBorder} shrink-0`}>
          {fixLink ? (
            <Link
              to={fixLink}
              className={`inline-flex items-center gap-1 text-[11px] font-bold px-2 py-1 rounded border cursor-pointer ${styles.accentText} ${styles.accentBorder} ${styles.badgeBg}`}
            >
              <ExternalLink size={11} />
              {t('workspace.picker.goto_source', { source: t(meta.badgeKey) })}
            </Link>
          ) : (
            <span className={`text-[10px] ${styles.cardTextMuted}`}>{t('workspace.picker.no_source')}</span>
          )}
        </div>
      </aside>
    </div>
  );
}
