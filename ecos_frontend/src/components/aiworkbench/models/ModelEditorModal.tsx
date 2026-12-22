/**
 * ModelEditorModal — 模型目录新建/编辑弹窗（2026-12-21 补 CRUD）。
 *
 * 契约对齐后端 AIPModelController：name（必填）/provider/modelType/description/endpoint/apiKeyRef/status。
 * 后端为内存 store（重启回落到内置 5 条默认模型），本组件不合成任何默认值，
 * 未填字段留空由后端取缺省。
 * @license Apache-2.0
 */
import React, { useEffect, useState } from 'react';
import { X, Save, Loader2 } from 'lucide-react';
import { useTheme } from '../../ThemeContext';
import { useLanguage } from '../../LanguageContext';
import { createAgentModel, updateAgentModel, type AipModelWriteInput } from '../../../pages/aiworkbench/api';
import type { AIPModel } from '../../../types/aiworkbench';

export interface ModelEditorInitial {
  /** 编辑态：被编辑模型；新建态为 null */
  model: AIPModel | null;
}

export default function ModelEditorModal({
  initial,
  onClose,
  onSaved,
  showToast,
}: {
  initial: ModelEditorInitial;
  onClose: () => void;
  onSaved: () => void;
  showToast?: (type: 'success' | 'info' | 'error', msg: string) => void;
}) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const isEdit = !!initial.model;

  const [name, setName] = useState(initial.model?.displayName ?? '');
  const [provider, setProvider] = useState(initial.model?.provider ?? '');
  const [modelType, setModelType] = useState('chat');
  const [description, setDescription] = useState('');
  const [endpoint, setEndpoint] = useState('');
  const [apiKeyRef, setApiKeyRef] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape' && !saving) onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose, saving]);

  const submit = async () => {
    const trimmed = name.trim();
    if (!trimmed) { setError(t('aiworkbench.model.editor.nameRequired')); return; }
    setSaving(true);
    setError('');
    const payload: AipModelWriteInput = {
      name: trimmed,
      ...(provider.trim() ? { provider: provider.trim() } : {}),
      modelType,
      ...(description.trim() ? { description: description.trim() } : {}),
      ...(endpoint.trim() ? { endpoint: endpoint.trim() } : {}),
      ...(apiKeyRef.trim() ? { apiKeyRef: apiKeyRef.trim() } : {}),
    };
    try {
      if (isEdit && initial.model) {
        await updateAgentModel(initial.model.id, payload);
        showToast?.('success', t('aiworkbench.model.editor.updated'));
      } else {
        await createAgentModel(payload);
        showToast?.('success', t('aiworkbench.model.editor.created'));
      }
      onSaved();
      onClose();
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      setError(msg || t('aiworkbench.model.editor.saveFailed'));
      showToast?.('error', msg || t('aiworkbench.model.editor.saveFailed'));
    } finally {
      setSaving(false);
    }
  };

  const field = (label: string, node: React.ReactNode) => (
    <label className="flex flex-col gap-1">
      <span className={`text-[10px] font-bold ${styles.cardTextMuted}`}>{label}</span>
      {node}
    </label>
  );
  const inputCls = `px-2 py-1.5 rounded-md border ${styles.inputBorder} ${styles.inputBg} ${styles.cardText} text-[11px] outline-none focus:ring-1 ${styles.accentRing}`;

  return (
    <div className="fixed inset-0 z-[100] flex items-center justify-center bg-black/50" onClick={() => { if (!saving) onClose(); }}>
      <div
        className={`w-[440px] max-w-[92vw] ${styles.cardBg} border ${styles.cardBorder} rounded-xl shadow-xl flex flex-col`}
        onClick={(e) => e.stopPropagation()}
      >
        <div className={`px-4 py-3 border-b ${styles.cardBorder} flex items-center justify-between`}>
          <h3 className={`text-sm font-black ${styles.cardText}`}>
            {isEdit ? t('aiworkbench.model.editor.editTitle') : t('aiworkbench.model.editor.createTitle')}
          </h3>
          <button type="button" onClick={onClose} disabled={saving}
            className={`p-1 rounded ${styles.cardTextMuted} hover:opacity-70 cursor-pointer disabled:opacity-40`}>
            <X size={14} />
          </button>
        </div>

        <div className="p-4 space-y-3">
          {field(t('aiworkbench.model.editor.fieldName'), (
            <input value={name} onChange={(e) => setName(e.target.value)} className={inputCls}
              placeholder={t('aiworkbench.model.editor.namePlaceholder')} autoFocus />
          ))}
          <div className="grid grid-cols-2 gap-3">
            {field(t('aiworkbench.model.editor.fieldProvider'), (
              <input value={provider} onChange={(e) => setProvider(e.target.value)} className={inputCls}
                placeholder="deepseek / openai / anthropic" />
            ))}
            {field(t('aiworkbench.model.editor.fieldType'), (
              <select value={modelType} onChange={(e) => setModelType(e.target.value)} className={inputCls}>
                <option value="chat">chat</option>
                <option value="embedding">embedding</option>
                <option value="vision">vision</option>
                <option value="audio">audio</option>
              </select>
            ))}
          </div>
          {field(t('aiworkbench.model.editor.fieldEndpoint'), (
            <input value={endpoint} onChange={(e) => setEndpoint(e.target.value)} className={inputCls}
              placeholder="https://api.example.com/v1" />
          ))}
          {field(t('aiworkbench.model.editor.fieldApiKeyRef'), (
            <input value={apiKeyRef} onChange={(e) => setApiKeyRef(e.target.value)} className={inputCls}
              placeholder={t('aiworkbench.model.editor.apiKeyRefPlaceholder')} />
          ))}
          {field(t('aiworkbench.model.editor.fieldDescription'), (
            <textarea value={description} onChange={(e) => setDescription(e.target.value)} rows={2}
              className={`${inputCls} resize-none`} />
          ))}
          {error && (
            <p className={`text-[10px] ${styles.dangerText} leading-relaxed`} role="alert">{error}</p>
          )}
          {isEdit && (
            <p className={`text-[9px] ${styles.cardTextMuted} leading-relaxed`}>
              {t('aiworkbench.model.editor.memoryStoreHint')}
            </p>
          )}
        </div>

        <div className={`px-4 py-3 border-t ${styles.cardBorder} flex items-center justify-end gap-2`}>
          <button type="button" onClick={onClose} disabled={saving}
            className={`px-3 py-1.5 rounded-md border ${styles.cardBorder} ${styles.cardTextMuted} text-[11px] font-bold cursor-pointer disabled:opacity-40`}>
            {t('aiworkbench.agentEditor.cancel')}
          </button>
          <button type="button" onClick={submit} disabled={saving}
            className={`px-3 py-1.5 rounded-md ${styles.accentBg} text-white text-[11px] font-bold cursor-pointer disabled:opacity-50 flex items-center gap-1.5`}>
            {saving ? <Loader2 size={11} className="animate-spin" /> : <Save size={11} />}
            {saving ? t('aiworkbench.agentEditor.saving') : t('aiworkbench.agentEditor.save')}
          </button>
        </div>
      </div>
    </div>
  );
}
