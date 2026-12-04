/**
 * PropertyTableEditor — 可编辑属性表格
 *
 * 用于 WorkbenchRightPanel 属性列表标签页。
 * 展示当前选中实体的属性列表，支持:
 *   - 内联编辑（失焦保存）
 *   - 添加新属性
 *   - 删除属性（确认后删除）
 *
 * 数据源: useWorkbenchStore.properties, createProperty, deleteProperty, updateProperty
 *
 * @license Apache-2.0
 */

import React, { useState, useCallback, useRef, useEffect } from 'react';
import {
  Plus,
  Trash2,
  Loader2,
  SlidersHorizontal,
  Check,
  X,
} from 'lucide-react';
import { useWorkbenchStore } from '../../stores/useWorkbenchStore';
import { useTheme } from '../ThemeContext';
import { useLanguage } from '../LanguageContext';
import type { Property } from '../../types/workbench';

// ── 属性类型选项 ──────────────────────────────────────────────

const PROPERTY_TYPES: { value: string; labelKey: string }[] = [
  { value: 'STRING',   labelKey: 'ow.proptbl.type.string' },
  { value: 'NUMBER',   labelKey: 'ow.proptbl.type.number' },
  { value: 'BOOLEAN',  labelKey: 'ow.proptbl.type.boolean' },
  { value: 'DATETIME', labelKey: 'ow.proptbl.type.datetime' },
  { value: 'JSON',     labelKey: 'ow.proptbl.type.json' },
];

// ── 属性类型颜色映射 ──────────────────────────────────────────

const TYPE_COLORS: Record<string, string> = {
  STRING:   'bg-blue-500/15 text-blue-400 border-blue-500/20',
  NUMBER:   'bg-amber-500/15 text-amber-400 border-amber-500/20',
  BOOLEAN:  'bg-emerald-500/15 text-emerald-400 border-emerald-500/20',
  DATETIME: 'bg-purple-500/15 text-purple-400 border-purple-500/20',
  JSON:     'bg-slate-500/15 text-slate-400 border-slate-500/20',
};

// ════════════════════════════════════════════════════════════════
// 新建行组件
// ════════════════════════════════════════════════════════════════

interface NewRowFormProps {
  onSave: (code: string, name: string, propertyType: string) => Promise<void>;
  onCancel: () => void;
}

function NewRowForm({ onSave, onCancel }: NewRowFormProps) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [propertyType, setPropertyType] = useState('STRING');
  const [saving, setSaving] = useState(false);
  const codeInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    codeInputRef.current?.focus();
  }, []);

  const isValid = code.trim() !== '' && name.trim() !== '';

  const handleSave = async () => {
    if (!isValid || saving) return;
    setSaving(true);
    try {
      await onSave(code.trim(), name.trim(), propertyType);
    } catch {
      // error handled by store
    } finally {
      setSaving(false);
    }
  };

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === 'Enter' && isValid) handleSave();
    if (e.key === 'Escape') onCancel();
  };

  return (
    <tr className="bg-indigo-500/5" onKeyDown={handleKeyDown}>
      <td className="px-2 py-1.5">
        <input
          ref={codeInputRef}
          value={code}
          onChange={(e) => setCode(e.target.value)}
          placeholder={t('ow.proptbl.ph.code')}
          maxLength={64}
          className="w-full bg-[#0b0e14] border border-indigo-500/30 rounded px-2 py-1
              text-[11px] text-white placeholder:${styles.muted} font-mono
              focus:outline-none focus:border-indigo-500/60 transition"
        />
      </td>
      <td className="px-2 py-1.5">
        <input
          value={name}
          onChange={(e) => setName(e.target.value)}
          placeholder={t('ow.proptbl.ph.name')}
          maxLength={100}
          className="w-full bg-[#0b0e14] border border-indigo-500/30 rounded px-2 py-1
            text-[11px] text-white placeholder:${styles.muted}
            focus:outline-none focus:border-indigo-500/60 transition"
        />
      </td>
      <td className="px-2 py-1.5">
        <select
          value={propertyType}
          onChange={(e) => setPropertyType(e.target.value)}
          className="w-full bg-[#0b0e14] border border-indigo-500/30 rounded px-1.5 py-1
            text-[11px] text-white focus:outline-none focus:border-indigo-500/60 transition"
        >
          {PROPERTY_TYPES.map((pt) => (
            <option key={pt.value} value={pt.value}>{t(pt.labelKey)}</option>
          ))}
        </select>
      </td>
      <td className="px-2 py-1.5 text-center">
        <span className={`text-[10px] ${styles.cardTextMuted}`}>—</span>
      </td>
      <td className="px-2 py-1.5">
        <div className="flex items-center gap-1">
          <button
            type="button"
            onClick={handleSave}
            disabled={!isValid || saving}
            className="p-1 rounded text-emerald-400 hover:bg-emerald-500/10 transition
              disabled:opacity-30 disabled:cursor-not-allowed"
            title={t('common.save')}
          >
            {saving ? <Loader2 size={12} className="animate-spin" /> : <Check size={12} />}
          </button>
          <button
            type="button"
            onClick={onCancel}
            disabled={saving}
            className={`p-1 rounded ${styles.muted} hover:${styles.cardText} hover:bg-white/5 transition`}
            title={t('common.cancel')}
          >
            <X size={12} />
          </button>
        </div>
      </td>
    </tr>
  );
}

// ════════════════════════════════════════════════════════════════
// 行内编辑组件
// ════════════════════════════════════════════════════════════════

interface EditableRowProps {
  prop: Property;
  onSave: (propId: string, name: string, propertyType: string) => Promise<void>;
  onCancel: () => void;
  onDelete: () => void;
}

function EditableRow({ prop, onSave, onCancel, onDelete }: EditableRowProps) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [name, setName] = useState(prop.name || '');
  const [propertyType, setPropertyType] = useState(prop.propertyType || 'STRING');
  const [saving, setSaving] = useState(false);

  const isDirty = name !== (prop.name || '') || propertyType !== (prop.propertyType || 'STRING');

  const handleSave = async () => {
    if (!isDirty || saving) return;
    setSaving(true);
    try {
      await onSave(prop.id, name.trim(), propertyType);
      onCancel(); // exit edit mode
    } catch {
      // error handled by store
    } finally {
      setSaving(false);
    }
  };

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === 'Enter') handleSave();
    if (e.key === 'Escape') onCancel();
  };

  return (
    <tr className="bg-indigo-500/5" onKeyDown={handleKeyDown}>
      <td className="px-2 py-1.5">
        <span className={`text-[11px] font-mono ${styles.cardTextMuted}`}>{prop.code}</span>
      </td>
      <td className="px-2 py-1.5">
        <input
          value={name}
          onChange={(e) => setName(e.target.value)}
          maxLength={100}
          className="w-full bg-[#0b0e14] border border-indigo-500/30 rounded px-2 py-1
            text-[11px] text-white focus:outline-none focus:border-indigo-500/60 transition"
        />
      </td>
      <td className="px-2 py-1.5">
        <select
          value={propertyType}
          onChange={(e) => setPropertyType(e.target.value)}
          className="w-full bg-[#0b0e14] border border-indigo-500/30 rounded px-1.5 py-1
            text-[11px] text-white focus:outline-none focus:border-indigo-500/60 transition"
        >
          {PROPERTY_TYPES.map((pt) => (
            <option key={pt.value} value={pt.value}>{t(pt.labelKey)}</option>
          ))}
        </select>
      </td>
      <td className="px-2 py-1.5 text-center">
        {prop.requiredFlag === 1 ? (
          <span className="text-[10px] text-red-400">{t('ow.proptbl.badge.yes')}</span>
        ) : (
          <span className={`text-[10px] ${styles.muted}`}>{t('ow.proptbl.badge.no')}</span>
        )}
      </td>
      <td className="px-2 py-1.5">
        <div className="flex items-center gap-1">
          <button
            type="button"
            onClick={handleSave}
            disabled={!isDirty || saving}
            className="p-1 rounded text-emerald-400 hover:bg-emerald-500/10 transition
              disabled:opacity-30 disabled:cursor-not-allowed"
            title={t('common.save')}
          >
            {saving ? <Loader2 size={12} className="animate-spin" /> : <Check size={12} />}
          </button>
          <button
            type="button"
            onClick={onCancel}
            className={`p-1 rounded ${styles.muted} hover:${styles.cardText} hover:bg-white/5 transition`}
            title={t('ow.proptbl.title.cancelEdit')}
          >
            <X size={12} />
          </button>
        </div>
      </td>
    </tr>
  );
}

// ════════════════════════════════════════════════════════════════
// 主组件
// ════════════════════════════════════════════════════════════════

interface PropertyTableEditorProps {
  entityId: string;
}

export default function PropertyTableEditor({ entityId }: PropertyTableEditorProps) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const store = useWorkbenchStore();

  // 从 store 中读取属性列表
  const properties: Property[] = store.properties[entityId] || [];

  const [showNewRow, setShowNewRow] = useState(false);
  const [editingPropId, setEditingPropId] = useState<string | null>(null);
  const [deleting, setDeleting] = useState<string | null>(null);

  // ── 创建属性 ────────────────────────────────────────────────
  const handleCreate = useCallback(async (code: string, name: string, propertyType: string) => {
    await store.createProperty(entityId, {
      code,
      name,
      propertyType,
      requiredFlag: 0,
      searchableFlag: 1,
    });
    setShowNewRow(false);
  }, [entityId, store]);

  // ── 更新属性（失焦保存） ────────────────────────────────────
  const handleUpdate = useCallback(async (propId: string, name: string, propertyType: string) => {
    await store.updateProperty(entityId, propId, {
      name,
      propertyType,
    });
  }, [entityId, store]);

  // ── 删除属性 ────────────────────────────────────────────────
  const handleDelete = useCallback(async (propId: string) => {
    setDeleting(propId);
    try {
      await store.deleteProperty(entityId, propId);
    } catch {
      // error handled by store
    } finally {
      setDeleting(null);
    }
  }, [entityId, store]);

  // ── 双击行进入编辑 ──────────────────────────────────────────
  const handleDoubleClick = useCallback((propId: string) => {
    setShowNewRow(false);
    setEditingPropId(propId);
  }, []);

  return (
    <div>
      {/* OW-008：属性操作错误条（store.error 此前只写不渲 ⇒ 实际静默）
          配色走 useTheme danger token（§七 禁结构字面色） */}
      {store.error && (
        <div
          role="alert"
          className={`mb-2 px-2 py-1.5 rounded text-[11px] border ${styles.dangerBg} ${styles.dangerText} ${styles.dangerBorder}`}
        >
          {store.error}
        </div>
      )}
      {/* 头部操作栏 */}
      <div className="flex items-center justify-between mb-3">
        <h4 className={`text-[11px] font-semibold ${styles.text} flex items-center gap-1.5`}>
          <SlidersHorizontal size={11} className={styles.muted} />
          {t('ow.proptbl.title')}
          <span className={`text-[10px] font-normal ${styles.muted} ml-1`}>
            ({properties.length})
          </span>
        </h4>
        {!showNewRow && (
          <button
            type="button"
            onClick={() => { setShowNewRow(true); setEditingPropId(null); }}
            className="flex items-center gap-1 px-2.5 py-1 rounded-lg text-[10px]
              font-medium text-indigo-400 hover:text-indigo-300
              border border-indigo-500/20 hover:border-indigo-500/40
              bg-indigo-500/5 hover:bg-indigo-500/10 transition"
          >
            <Plus size={10} />
            {t('ow.proptbl.addBtn')}
          </button>
        )}
      </div>

      {/* 表格 */}
      <div className="overflow-x-auto">
        <table className="w-full text-[11px]">
          <thead>
            <tr className="border-b border-[#1E293B]">
              <th className={`text-left px-2 py-2 text-[10px] font-medium ${styles.muted} w-[30%]`}>{t('ow.proptbl.hdr.code')}</th>
              <th className={`text-left px-2 py-2 text-[10px] font-medium ${styles.muted} w-[30%]`}>{t('ow.proptbl.hdr.name')}</th>
              <th className={`text-left px-2 py-2 text-[10px] font-medium ${styles.muted} w-[20%]`}>{t('ow.proptbl.hdr.type')}</th>
              <th className={`text-center px-2 py-2 text-[10px] font-medium ${styles.muted} w-[10%]`}>{t('ow.proptbl.hdr.required')}</th>
              <th className={`text-center px-2 py-2 text-[10px] font-medium ${styles.muted} w-[10%]`}>{t('ow.proptbl.hdr.actions')}</th>
            </tr>
          </thead>
          <tbody>
            {/* 新增行 */}
            {showNewRow && (
              <NewRowForm
                onSave={handleCreate}
                onCancel={() => setShowNewRow(false)}
              />
            )}

            {/* 属性数据行 */}
            {properties.length === 0 && !showNewRow ? (
              <tr>
                <td colSpan={5} className="text-center py-8">
                  <SlidersHorizontal size={20} className={`mx-auto mb-1 opacity-20 ${styles.muted}`} />
                  <p className={`text-[10px] ${styles.muted}`}>{t('ow.proptbl.empty')}</p>
                </td>
              </tr>
            ) : (
              properties.map((prop) => {
                if (editingPropId === prop.id) {
                  return (
                    <EditableRow
                      key={prop.id}
                      prop={prop}
                      onSave={handleUpdate}
                      onCancel={() => setEditingPropId(null)}
                      onDelete={() => handleDelete(prop.id)}
                    />
                  );
                }

                const typeColor = TYPE_COLORS[prop.propertyType] || TYPE_COLORS.STRING;
                const isDeleting = deleting === prop.id;

                return (
                  <tr
                    key={prop.id}
                    onDoubleClick={() => handleDoubleClick(prop.id)}
                    className="border-b border-[#1E293B]/30 hover:bg-white/[0.02] transition cursor-pointer"
                  >
                    <td className="px-2 py-1.5">
                      <span className={`text-[11px] font-mono ${styles.sidebarText}`}>{prop.code}</span>
                    </td>
                    <td className="px-2 py-1.5">
                      <span className="text-[11px] text-white">{prop.name}</span>
                    </td>
                    <td className="px-2 py-1.5">
                      <span className={`text-[10px] px-1.5 py-0.5 rounded border ${typeColor}`}>
                        {prop.propertyType}
                      </span>
                    </td>
                    <td className="px-2 py-1.5 text-center">
                      {prop.requiredFlag === 1 ? (
                        <span className="text-[10px] text-red-400">{t('ow.proptbl.badge.yes')}</span>
                      ) : (
                        <span className={`text-[10px] ${styles.muted}`}>{t('ow.proptbl.badge.no')}</span>
                      )}
                    </td>
                    <td className="px-2 py-1.5">
                      <div className="flex items-center justify-center gap-1">
                        <button
                          type="button"
                          onClick={(e) => { e.stopPropagation(); handleDelete(prop.id); }}
                          disabled={isDeleting}
                          className={`p-1 rounded hover:bg-red-500/10 ${styles.muted} hover:text-red-400 transition
                            disabled:opacity-30`}
                          title={t('ow.proptbl.title.delete')}
                        >
                          {isDeleting ? (
                            <Loader2 size={11} className="animate-spin" />
                          ) : (
                            <Trash2 size={11} />
                          )}
                        </button>
                      </div>
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>

      {/* 底部提示 */}
      <p className={`text-[9px] ${styles.muted} mt-2 px-2`}>
        {t('ow.proptbl.footerHint')}
      </p>
    </div>
  );
}
