/**
 * InterfaceView — 接口规范详情（可编辑 + 保存 + 删除）
 *
 * 2026-12-16 上线：接口从只读 demo 面板升级为真实持久化（workbench objects 通用 CRUD）。
 * 本组件承担字段级编辑（标题/描述/接口属性表增删改）与保存/删除动作，零字面色（走主题 token）。
 *
 * @license Apache-2.0
 */

import React, { useEffect, useState } from 'react';
import { Layers, Plus, Save, Trash2, X } from 'lucide-react';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import type { InterfaceType, InterfaceProperty, ObjectType, PropertyDataType } from '../../../types/ontology';

interface InterfaceViewProps {
  intf: InterfaceType;
  objectTypes: ObjectType[];
  onDelete: (id: string) => void;
  onNavigateToObject: (objectId: string) => void;
  /** 保存到后端（draft → PUT） */
  onSave?: (draft: InterfaceType) => Promise<void>;
}

const DATA_TYPES: PropertyDataType[] = ['string', 'integer', 'decimal', 'boolean', 'date', 'timestamp'];

export default function InterfaceView({ intf, objectTypes, onDelete, onNavigateToObject, onSave }: InterfaceViewProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const [draft, setDraft] = useState<InterfaceType>(intf);
  const [dirty, setDirty] = useState(false);
  const [saving, setSaving] = useState(false);
  const [newName, setNewName] = useState('');
  const [newApiName, setNewApiName] = useState('');
  const [newType, setNewType] = useState<PropertyDataType>('string');

  useEffect(() => {
    setDraft(intf);
    setDirty(false);
  }, [intf.id]);

  const implementingObjects = objectTypes.filter(ot => ot.interfaces?.includes(intf.id));

  const patch = (partial: Partial<InterfaceType>) => {
    setDraft(prev => ({ ...prev, ...partial }));
    setDirty(true);
  };

  const handleAddProperty = () => {
    if (!newName.trim() || !newApiName.trim()) return;
    const prop: InterfaceProperty = {
      id: `${draft.apiName}_${newApiName.trim()}`,
      displayName: newName.trim(),
      apiName: newApiName.trim(),
      dataType: newType,
      isRequired: false,
      description: '',
    };
    patch({ properties: [...draft.properties, prop] });
    setNewName(''); setNewApiName(''); setNewType('string');
  };

  const handlePropertyChange = (id: string, field: keyof InterfaceProperty, value: unknown) => {
    patch({ properties: draft.properties.map(p => p.id === id ? { ...p, [field]: value } : p) });
  };

  const handleRemoveProperty = (id: string) => {
    patch({ properties: draft.properties.filter(p => p.id !== id) });
  };

  const handleSave = async () => {
    if (!onSave || saving || !dirty) return;
    setSaving(true);
    try {
      await onSave(draft);
      setDirty(false);
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className={`flex flex-col h-full ${styles.cardBg}`}>
      <div className={`px-6 py-4 border-b ${styles.cardBorder} flex justify-between items-center ${styles.appBg}`}>
        <div className="flex items-center gap-3">
          <div className={`p-2.5 rounded-lg border ${styles.accentBorder} ${styles.badgeBg} ${styles.badgeText} flex items-center justify-center`}>
            <Layers size={20} />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <input
                type="text"
                value={draft.displayName}
                onChange={e => patch({ displayName: e.target.value })}
                className={`text-lg font-semibold ${styles.cardText} border-b border-transparent hover:${styles.accentBorder} focus:${styles.accentBorder} focus:outline-hidden py-0.5 bg-transparent`}
              />
              <span className={`text-xs font-mono ${styles.badgeBg} ${styles.badgeText} px-1.5 py-0.5 rounded font-bold`}>
                {draft.apiName}
              </span>
            </div>
            <input
              type="text"
              value={draft.description}
              onChange={e => patch({ description: e.target.value })}
              placeholder={t('ow.placeholder.noDescription')}
              className={`text-xs ${styles.muted} mt-0.5 border-b border-transparent focus:${styles.accentBorder} focus:outline-hidden py-0.5 bg-transparent w-[480px]`}
            />
          </div>
        </div>
        <div className="flex items-center gap-2">
          {onSave && (
            <button
              type="button"
              disabled={!dirty || saving}
              onClick={() => { void handleSave(); }}
              className={`text-xs px-2.5 py-1.5 rounded border inline-flex items-center gap-1.5 transition-colors ${
                !dirty || saving
                  ? `${styles.appBorder} ${styles.muted} cursor-not-allowed opacity-70`
                  : `${styles.accentBg} text-white ${styles.accentHover}`
              }`}
            >
              <Save size={13} />{saving ? t('ow.btn.saving') : t('ow.btn.save')}
            </button>
          )}
          <button
            type="button"
            onClick={() => onDelete(draft.id)}
            className={`text-xs px-2.5 py-1.5 rounded border inline-flex items-center gap-1.5 transition-colors ${styles.dangerText} ${styles.dangerBorder} ${styles.dangerBg}`}
          >
            <Trash2 size={13} />{t('ow.btn.deleteInterface')}
          </button>
        </div>
      </div>

      <div className="flex-1 overflow-y-auto p-6 space-y-6">
        <div className="space-y-3">
          <h3 className={`text-xs font-semibold ${styles.cardText}`}>{t('ow.section.interfaceProperties')}</h3>
          <p className={`text-[11px] ${styles.muted}`}>{t('ow.section.interfacePropertiesDesc')}</p>

          <div className={`border ${styles.cardBorder} rounded-lg overflow-hidden`}>
            <table className="w-full text-left border-collapse text-xs">
              <thead>
                <tr className={`${styles.appBg} border-b ${styles.cardBorder} ${styles.cardTextMuted} font-medium`}>
                  <th className="py-2.5 px-4">{t('ow.label.required')}</th>
                  <th className="py-2.5 px-4">{t('ow.label.displayName')}</th>
                  <th className="py-2.5 px-4">{t('ow.label.apiId')}</th>
                  <th className="py-2.5 px-4">{t('ow.label.prescribedDataType')}</th>
                  <th className="py-2.5 px-4">{t('ow.label.specDescription')}</th>
                  <th className="py-2.5 px-2 w-8"></th>
                </tr>
              </thead>
              <tbody className={`divide-y ${styles.divider} ${styles.cardTextMuted}`}>
                {draft.properties.map(p => (
                  <tr key={p.id} className={`${styles.sidebarHoverBg}`}>
                    <td className="py-2.5 px-4">
                      <input
                        type="checkbox"
                        checked={p.isRequired}
                        onChange={e => handlePropertyChange(p.id, 'isRequired', e.target.checked)}
                      />
                    </td>
                    <td className={`py-2.5 px-4 font-semibold ${styles.cardText}`}>
                      <input
                        type="text"
                        value={p.displayName}
                        onChange={e => handlePropertyChange(p.id, 'displayName', e.target.value)}
                        className={`bg-transparent border-b border-transparent focus:${styles.accentBorder} focus:outline-hidden py-0.5 w-full ${styles.cardText}`}
                      />
                    </td>
                    <td className={`py-2.5 px-4 font-mono ${styles.muted}`}>{p.apiName}</td>
                    <td className={`py-2.5 px-4 font-mono ${styles.cardTextMuted}`}>
                      <select
                        value={p.dataType}
                        onChange={e => handlePropertyChange(p.id, 'dataType', e.target.value)}
                        className={`bg-transparent border ${styles.cardBorder} rounded px-1.5 py-0.5 focus:${styles.accentBorder} focus:outline-hidden`}
                      >
                        {DATA_TYPES.map(dt => <option key={dt} value={dt}>{dt}</option>)}
                      </select>
                    </td>
                    <td className={`py-2.5 px-4 ${styles.muted}`}>
                      <input
                        type="text"
                        value={p.description}
                        onChange={e => handlePropertyChange(p.id, 'description', e.target.value)}
                        className={`bg-transparent border-b border-transparent focus:${styles.accentBorder} focus:outline-hidden py-0.5 w-full ${styles.muted}`}
                      />
                    </td>
                    <td className="py-2.5 px-2 text-center">
                      <button
                        type="button"
                        onClick={() => handleRemoveProperty(p.id)}
                        className={`${styles.muted} p-1 rounded ${styles.sidebarHoverBg}`}
                      >
                        <X size={13} />
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="flex items-center gap-2">
            <input
              type="text"
              value={newName}
              onChange={e => setNewName(e.target.value)}
              placeholder={t('ow.placeholder.newPropertyName')}
              className={`px-2 py-1 text-xs border ${styles.cardBorder} rounded ${styles.inputBg} ${styles.inputText}`}
            />
            <input
              type="text"
              value={newApiName}
              onChange={e => setNewApiName(e.target.value)}
              placeholder={t('ow.placeholder.enterText')}
              className={`px-2 py-1 text-xs border ${styles.cardBorder} rounded ${styles.inputBg} ${styles.inputText} font-mono`}
            />
            <select
              value={newType}
              onChange={e => setNewType(e.target.value as PropertyDataType)}
              className={`px-2 py-1 text-xs border ${styles.cardBorder} rounded ${styles.inputBg} ${styles.inputText}`}
            >
              {DATA_TYPES.map(dt => <option key={dt} value={dt}>{dt}</option>)}
            </select>
            <button
              type="button"
              onClick={handleAddProperty}
              disabled={!newName.trim() || !newApiName.trim()}
              className={`px-2.5 py-1 rounded text-xs font-semibold inline-flex items-center gap-1 ${styles.accentBg} text-white ${styles.accentHover} disabled:opacity-50`}
            >
              <Plus size={12} />{t('ow.btn.addProperty')}
            </button>
          </div>
        </div>

        <div className={`space-y-3 border-t ${styles.divider} pt-6`}>
          <h3 className={`text-xs font-semibold ${styles.cardText}`}>{t('ow.section.implementingObjects')} ({implementingObjects.length})</h3>
          {implementingObjects.length === 0 ? (
            <div className={`text-center py-6 border border-dashed ${styles.cardBorder} rounded-lg ${styles.muted} text-xs`}>
              {t('ow.empty.noImplementingObjects')}
            </div>
          ) : (
            <div className="grid grid-cols-3 gap-4">
              {implementingObjects.map(ot => (
                <button
                  type="button"
                  key={ot.id}
                  onClick={() => onNavigateToObject(ot.id)}
                  className={`p-3 rounded-lg border-2 ${styles.cardBg} flex items-center gap-3 cursor-pointer text-left ${styles.cardBorder}`}
                >
                  <Layers size={16} className={styles.muted} />
                  <div>
                    <div className="text-xs font-semibold">{ot.displayName}</div>
                    <div className={`text-[10px] opacity-80 mt-0.5 font-mono ${styles.muted}`}>{ot.apiName}</div>
                  </div>
                </button>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
