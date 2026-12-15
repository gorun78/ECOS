/**
 * TemplatePicker — 「从模板新建」下拉面板。
 *
 * Phase 3 (管道模板): lists static templates from
 * GET /api/v1/pipeline/templates and asks the caller to load one onto the
 * canvas. Loading rewrites template node ids to fresh canvas ids and keeps
 * dependsOn wiring consistent.
 *
 * @license Apache-2.0
 */

import React, { useState } from 'react';
import { LayoutTemplate, X } from 'lucide-react';
import { useTheme } from '../../../components/ThemeContext';
import { useLanguage } from '../../../components/LanguageContext';
import { fetchPipelineTemplates } from '../api/pipeline';
import type { PipelineTemplate } from '../api/pipeline';

export interface LoadedTemplateNode {
  nodeId: string;
  type: string;
  config: Record<string, unknown>;
  dependsOn: string[];
  positionX: number;
  positionY: number;
}

interface TemplatePickerProps {
  open: boolean;
  onClose: () => void;
  onLoad: (nodes: LoadedTemplateNode[], templateName: string) => void;
  showToast?: (type: 'success' | 'error' | 'info', msg: string) => void;
}

const TemplatePicker: React.FC<TemplatePickerProps> = ({ open, onClose, onLoad, showToast }) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [templates, setTemplates] = useState<PipelineTemplate[] | null>(null);
  const [loading, setLoading] = useState(false);

  React.useEffect(() => {
    if (!open || templates !== null) return;
    setLoading(true);
    fetchPipelineTemplates()
      .then((list) => setTemplates(list))
      .catch((e) => {
        console.warn('[pipeline-template] fetch failed:', e);
        setTemplates([]);
        showToast?.('error', t('dw.pipeline.template.fetchFailed'));
      })
      .finally(() => setLoading(false));
  }, [open, templates, showToast, t]);

  if (!open) return null;

  const handleLoad = (tpl: PipelineTemplate) => {
    if (!tpl.nodes || tpl.nodes.length === 0) return;
    // Rewrite template-internal ids → fresh canvas ids, keeping dependsOn wiring.
    const stamp = Date.now();
    const idMap = new Map<string, string>();
    tpl.nodes.forEach((n, i) => idMap.set(n.nodeId, `tpl-${stamp}-${i}`));
    const loaded: LoadedTemplateNode[] = tpl.nodes.map((n) => ({
      nodeId: idMap.get(n.nodeId)!,
      type: n.type,
      config: n.config || {},
      dependsOn: (n.dependsOn || [])
        .map((d) => idMap.get(d))
        .filter((d): d is string => Boolean(d)),
      positionX: n.positionX ?? 0,
      positionY: n.positionY ?? 0,
    }));
    onLoad(loaded, tpl.name);
    onClose();
  };

  return (
    <div className={`absolute right-4 top-12 z-20 w-80 rounded-lg border shadow-xl ${styles.cardBg} ${styles.cardBorder}`}>
      <div className={`flex items-center justify-between px-3 py-2 border-b ${styles.cardBorder}`}>
        <span className={`flex items-center gap-1.5 text-xs font-bold ${styles.cardText}`}>
          <LayoutTemplate size={13} /> {t('dw.pipeline.template.title')}
        </span>
        <button type="button" onClick={onClose} className={`p-1 rounded ${styles.cardTextMuted} hover:opacity-80`}>
          <X size={13} />
        </button>
      </div>
      <div className="max-h-80 overflow-y-auto p-2 space-y-2">
        {loading && <div className={`text-xs ${styles.cardTextMuted} p-2`}>{t('common.loading')}</div>}
        {!loading && templates !== null && templates.length === 0 && (
          <div className={`text-xs ${styles.cardTextMuted} p-2`}>{t('dw.pipeline.template.empty')}</div>
        )}
        {(templates || []).map((tpl) => (
          <button
            key={tpl.id}
            type="button"
            onClick={() => handleLoad(tpl)}
            className={`w-full text-left p-2 rounded border transition-colors ${styles.cardBorder} hover:opacity-90 ${styles.sidebarBg}`}
          >
            <div className="flex items-center justify-between">
              <span className={`text-xs font-medium ${styles.cardText}`}>{tpl.name}</span>
              <span className={`text-[10px] px-1.5 py-0.5 rounded-full ${styles.infoBg} ${styles.infoText}`}>
                {tpl.targetLayer}
              </span>
            </div>
            <div className={`text-[11px] mt-1 leading-snug ${styles.cardTextMuted}`}>{tpl.description}</div>
            <div className={`text-[10px] mt-1 ${styles.cardTextMuted}`}>
              {t('dw.pipeline.template.nodeCount', { n: tpl.nodes.length })}
            </div>
          </button>
        ))}
      </div>
    </div>
  );
};

export default TemplatePicker;
