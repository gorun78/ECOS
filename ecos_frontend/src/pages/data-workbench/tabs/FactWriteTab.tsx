/**
 * FactWriteTab — 业务事实登记（D 层写通道界面，2026-11-28 DIKCW 演练补齐）。
 *
 * <p>缺口来源：`POST /api/v1/datanet/write-channel` 是业务域（ecos_dw）唯一写入口
 * （ADR-14 单入口），但<b>此前没有任何前端调用方</b> ⇒ 「按 DIKCW 走界面完成业务目标」
 * 在 D 层断链，只能靠 curl。本 Tab 把该端点接到界面上。</p>
 *
 * <p>契约照抄后端 `WriteChannelRequest`（强类型，非猜）：
 * {@code layer / carrierRef / traceId / idempotencyKey} 必填；{@code rows} 是
 * <b>单个 Map</b>（不是数组——数组会 400「请求体必须为合法 JSON 格式」，
 * 这是 2026-11-28 实测踩到的坑）；{@code datasourceId} 缺省 "unknown"；
 * {@code domain / operator} 有默认值。</p>
 *
 * <p>无假真理：响应体 {@code declared=false} 或 {@code idempotentReplay=true} 必须
 * 原样显示（前者＝载体在库里查不到，后者＝同 key 重放未新增行），不得渲染成「新增成功」。</p>
 */

import React, { useState } from 'react';
import { Database, Loader2, Send, CheckCircle2, AlertTriangle, RotateCcw } from 'lucide-react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import { rawAuthedUrlFetch } from '../../../services/httpClient';
import { API_BASE } from '../../../services/httpClient';

interface WriteChannelResult {
  writeId?: string;
  idempotencyKey?: string;
  traceId?: string;
  layer?: string;
  targetTable?: string;
  declared?: boolean;
  idempotentReplay?: boolean;
}

const LAYERS = ['SOURCE', 'RAW', 'CURATED', 'SEMANTIC', 'APPLICATION'] as const;

/** 默认载体：与 DIKCW 演练目标一致（各部门年底业绩预测的事实表）。 */
const DEFAULT_CARRIER = 'ecos_dw.ecos_biz_stage_fact';

const DEFAULT_ROW_JSON = JSON.stringify(
  {
    id: '',
    project_id: '',
    department_id: '',
    period: '2026-12',
    stage: 'YEAR_END',
    fact_type: 'DEPT',
    contract_base: 0,
    amount: 0,
    currency: 'CNY',
    source_type: 'PIPELINE',
    dq_status: 'PASSED',
    version_no: '1',
    source_ref: 'enterprise_src.project_info#lead_dept',
    create_by: 'admin',
    update_by: 'admin',
  },
  null,
  2,
);

interface Props {
  showToast?: (type: string, message: string) => void;
}

export default function FactWriteTab({ showToast }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();

  // 默认 CURATED：K 层抽取只读 CURATED（KbEntityInstanceExtractionService.DW_LAYER），
  // 落 APPLICATION 的事实行 I/K 链路取不到 ⇒ 默认值与下游消费层对齐，避免误选。
  const [layer, setLayer] = useState<string>('CURATED');
  const [carrierRef, setCarrierRef] = useState(DEFAULT_CARRIER);
  const [datasourceId, setDatasourceId] = useState('');
  const [domain, setDomain] = useState('dom_proj');
  const [operator, setOperator] = useState('admin');
  const [traceId, setTraceId] = useState(`drill-${Date.now()}`);
  const [idemKey, setIdemKey] = useState(`fact-${Date.now()}`);
  const [rowsText, setRowsText] = useState(DEFAULT_ROW_JSON);
  const [submitting, setSubmitting] = useState(false);
  const [result, setResult] = useState<WriteChannelResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  /** 最近一次请求体（重放证明幂等用：同 idempotencyKey 再提交一次）。 */
  const [lastPayload, setLastPayload] = useState<string | null>(null);

  const submit = async (replay = false) => {
    setError(null);
    setResult(null);

    let rows: Record<string, unknown>;
    try {
      const parsed: unknown = JSON.parse(replay && lastPayload ? lastPayload : rowsText);
      const rowObj = replay && lastPayload ? (parsed as { rows: Record<string, unknown> }).rows : (parsed as Record<string, unknown>);
      if (!rowObj || typeof rowObj !== 'object' || Array.isArray(rowObj)) {
        setError(t('dw.factwrite.err.rowsShape'));
        return;
      }
      rows = rowObj;
    } catch (e) {
      setError(`${t('dw.factwrite.err.json')}: ${e instanceof Error ? e.message : String(e)}`);
      return;
    }

    if (!carrierRef.trim()) { setError(t('dw.factwrite.err.carrier')); return; }
    if (!traceId.trim()) { setError(t('dw.factwrite.err.trace')); return; }
    if (!idemKey.trim()) { setError(t('dw.factwrite.err.idem')); return; }

    const body: Record<string, unknown> = {
      layer,
      carrierRef: carrierRef.trim(),
      traceId: traceId.trim(),
      idempotencyKey: idemKey.trim(),
      rows,
    };
    if (datasourceId.trim()) body.datasourceId = datasourceId.trim();
    if (domain.trim()) body.domain = domain.trim();
    if (operator.trim()) body.operator = operator.trim();

    setSubmitting(true);
    try {
      const res = await rawAuthedUrlFetch(`${API_BASE}/v1/datanet/write-channel`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      });
      const text = await res.text();
      let json: { code?: number; message?: string; data?: WriteChannelResult } | null = null;
      try { json = JSON.parse(text) as typeof json; } catch { /* 非 JSON 原样展示 */ }
      if (!res.ok || (json && json.code !== 0 && json.code !== undefined)) {
        setError(`${res.status} ${json?.message || text.slice(0, 300)}`);
        showToast?.('error', `${t('dw.factwrite.failed')}: ${json?.message || res.status}`);
        return;
      }
      const data = json?.data ?? null;
      setResult(data);
      setLastPayload(JSON.stringify(body));
      showToast?.('success', t('dw.factwrite.ok'));
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
      showToast?.('error', t('dw.factwrite.failed'));
    } finally {
      setSubmitting(false);
    }
  };

  const labelCls = `text-[10px] font-semibold block mb-1 ${styles.cardTextMuted}`;
  const inputCls = `w-full text-xs rounded border px-2.5 py-1.5 ${styles.inputBg} ${styles.inputBorder} ${styles.inputText}`;

  return (
    <div className={`flex-1 overflow-y-auto p-6 ${styles.appBg}`}>
      <div className="max-w-4xl space-y-4">
        <div className="flex items-center gap-2">
          <Database size={16} className={styles.accentText} />
          <h2 className={`text-sm font-bold ${styles.cardText}`}>{t('dw.factwrite.title')}</h2>
        </div>
        <p className={`text-[11px] ${styles.cardTextMuted}`}>{t('dw.factwrite.hint')}</p>

        <div className={`border rounded-xl p-4 space-y-3 ${styles.cardBg} ${styles.cardBorder}`}>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
            <div>
              <label className={labelCls}>{t('dw.factwrite.field.layer')}</label>
              <select data-testid="fw-layer" value={layer} onChange={(e) => setLayer(e.target.value)} className={inputCls}>
                {LAYERS.map((l) => <option key={l} value={l}>{l}</option>)}
              </select>
            </div>
            <div className="md:col-span-2">
              <label className={labelCls}>{t('dw.factwrite.field.carrierRef')}</label>
              <input type="text" value={carrierRef} onChange={(e) => setCarrierRef(e.target.value)}
                placeholder="ecos_dw.ecos_biz_stage_fact" className={`${inputCls} font-mono`} />
            </div>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
            <div>
              <label className={labelCls}>{t('dw.factwrite.field.traceId')}</label>
              <input type="text" value={traceId} onChange={(e) => setTraceId(e.target.value)} className={`${inputCls} font-mono`} />
            </div>
            <div>
              <label className={labelCls}>{t('dw.factwrite.field.idempotencyKey')}</label>
              <input type="text" value={idemKey} onChange={(e) => setIdemKey(e.target.value)} className={`${inputCls} font-mono`} />
            </div>
            <div>
              <label className={labelCls}>{t('dw.factwrite.field.datasourceId')}</label>
              <input type="text" value={datasourceId} onChange={(e) => setDatasourceId(e.target.value)}
                placeholder="(可选) 数据源 ID" className={`${inputCls} font-mono`} />
            </div>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
            <div>
              <label className={labelCls}>{t('dw.factwrite.field.domain')}</label>
              <input type="text" value={domain} onChange={(e) => setDomain(e.target.value)} className={`${inputCls} font-mono`} />
            </div>
            <div>
              <label className={labelCls}>{t('dw.factwrite.field.operator')}</label>
              <input type="text" value={operator} onChange={(e) => setOperator(e.target.value)} className={`${inputCls} font-mono`} />
            </div>
          </div>

          <div>
            <label className={labelCls}>{t('dw.factwrite.field.rows')}</label>
            <textarea data-testid="fw-rows" value={rowsText} onChange={(e) => setRowsText(e.target.value)} rows={14}
              className={`${inputCls} font-mono resize-y`} spellCheck={false} />
            <p className={`text-[10px] mt-1 ${styles.cardTextMuted}`}>{t('dw.factwrite.rowsHint')}</p>
          </div>

          <div className="flex items-center gap-2 flex-wrap">
            <button type="button" onClick={() => void submit(false)} disabled={submitting}
              className={`px-3 py-1.5 text-xs font-semibold rounded flex items-center gap-1.5 ${styles.accentBg} ${styles.accentHover} ${styles.cardText} disabled:opacity-40`}>
              {submitting ? <Loader2 size={12} className="animate-spin" /> : <Send size={12} />}
              {submitting ? t('dw.factwrite.submitting') : t('dw.factwrite.submit')}
            </button>
            <button type="button" onClick={() => void submit(true)} disabled={submitting || !lastPayload}
              className={`px-3 py-1.5 text-xs rounded border flex items-center gap-1.5 ${styles.cardBorder} ${styles.cardTextMuted} disabled:opacity-40`}>
              <RotateCcw size={12} />
              {t('dw.factwrite.replay')}
            </button>
            <button type="button" onClick={() => { setIdemKey(`fact-${Date.now()}`); setTraceId(`drill-${Date.now()}`); }}
              className={`px-3 py-1.5 text-xs rounded border ${styles.cardBorder} ${styles.cardTextMuted}`}>
              {t('dw.factwrite.newKey')}
            </button>
          </div>
        </div>

        {error && (
          <div className={`border rounded-xl p-3 text-xs flex items-start gap-2 ${styles.dangerBg} ${styles.dangerText} border-current`}>
            <AlertTriangle size={13} className="mt-0.5 shrink-0" />
            <span>{error}</span>
          </div>
        )}

        {result && (
          <div className={`border rounded-xl p-4 space-y-2 ${styles.cardBg} ${styles.cardBorder}`}>
            <div className={`flex items-center gap-2 text-xs font-bold ${styles.successText}`}>
              <CheckCircle2 size={14} />
              {t('dw.factwrite.result')}
            </div>
            <dl className={`grid grid-cols-1 md:grid-cols-2 gap-x-6 gap-y-1 text-[11px] ${styles.cardText}`}>
              <div className="flex gap-2"><dt className={styles.cardTextMuted}>{t('dw.factwrite.col.writeId')}</dt><dd className="font-mono break-all">{result.writeId ?? '—'}</dd></div>
              <div className="flex gap-2"><dt className={styles.cardTextMuted}>{t('dw.factwrite.col.targetTable')}</dt><dd className="font-mono break-all">{result.targetTable ?? '—'}</dd></div>
              <div className="flex gap-2"><dt className={styles.cardTextMuted}>{t('dw.factwrite.col.layer')}</dt><dd className="font-mono">{result.layer ?? '—'}</dd></div>
              <div className="flex gap-2">
                <dt className={styles.cardTextMuted}>{t('dw.factwrite.col.declared')}</dt>
                <dd className={`font-mono font-bold ${result.declared ? styles.successText : styles.warningText}`}>{String(result.declared)}</dd>
              </div>
              <div className="flex gap-2">
                <dt className={styles.cardTextMuted}>{t('dw.factwrite.col.replay')}</dt>
                <dd className={`font-mono font-bold ${result.idempotentReplay ? styles.warningText : styles.cardText}`}>{String(result.idempotentReplay)}</dd>
              </div>
              <div className="flex gap-2"><dt className={styles.cardTextMuted}>{t('dw.factwrite.col.traceId')}</dt><dd className="font-mono break-all">{result.traceId ?? '—'}</dd></div>
            </dl>
            {result.declared === false && (
              <p className={`text-[10px] ${styles.warningText}`}>{t('dw.factwrite.declaredFalse')}</p>
            )}
            {result.idempotentReplay === true && (
              <p className={`text-[10px] ${styles.warningText}`}>{t('dw.factwrite.replayHit')}</p>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
