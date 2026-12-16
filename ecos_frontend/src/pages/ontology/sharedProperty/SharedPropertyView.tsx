/**
 * SharedPropertyView — 共享属性详情（可编辑 + 保存 + 删除）
 *
 * 2026-12-16 上线：共享属性从只读 demo 面板升级为真实持久化（workbench objects 通用 CRUD）。
 * 字段最少：displayName / dataType / description（apiName 创建时固定不可改）。零字面色。
 *
 * @license Apache-2.0
 */

import React, { useEffect, useState } from 'react';
import { Save, Tag, Trash2 } from 'lucide-react';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import type { SharedProperty, ObjectType, PropertyDataType } from '../../../types/ontology';

interface SharedPropertyViewProps {
  sp: SharedProperty;
  objectTypes: ObjectType[];
  onDelete: (id: string) => void;
  onNavigateToObject: (objectId: string) => void;
  /** 保存到后端（draft → PUT） */
  onSave?: (draft: SharedProperty) => Promise<void>;
}

const DATA_TYPES: PropertyDataType[] = ['string', 'integer', 'decimal', 'boolean', 'date', 'timestamp'];

export default function SharedPropertyView({ sp, objectTypes, onDelete, onNavigateToObject, onSave }: SharedPropertyViewProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const [draft, setDraft] = useState<SharedProperty>(sp);
  const [dirty, setDirty] = useState(false);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    setDraft(sp);
    setDirty(false);
  }, [sp.id]);

  const referencedObjects = objectTypes.filter(ot =>
    ot.properties.some(prop => prop.sharedPropertyId === sp.id)
  );

  const patch = (partial: Partial<SharedProperty>) => {
    setDraft(prev => ({ ...prev, ...partial }));
    setDirty(true);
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
            <Tag size={20} />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <input
                type="text"
                value={draft.displayName}
                onChange={e => patch({ displayName: e.target.value })}
                className={`text-lg font-semibold ${styles.cardText} border-b border-transparent focus:${styles.accentBorder} focus:outline-hidden py-0.5 bg-transparent`}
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
            <Trash2 size={13} />{t('ow.btn.deleteSharedProperty')}
          </button>
        </div>
      </div>

      <div className="flex-1 overflow-y-auto p-6 space-y-6">
        <div className={`${styles.appBg} border ${styles.cardBorder} rounded-xl p-4 space-y-2`}>
          <h4 className={`text-xs font-semibold ${styles.cardText}`}>{t('ow.section.sharedPropertyMechanism')}</h4>
          <p className={`text-[11px] ${styles.cardTextMuted} leading-relaxed`}>{t('ow.section.sharedPropertyDesc1')}</p>
          <p className={`text-[11px] ${styles.cardTextMuted} leading-relaxed`}>{t('ow.section.sharedPropertyDesc2')}</p>
        </div>

        <div className="space-y-3">
          <h3 className={`text-xs font-semibold ${styles.cardText}`}>{t('ow.section.dataSpec')}</h3>
          <div className="grid grid-cols-2 gap-4">
            <div className={`p-3 border ${styles.cardBorder} rounded-lg`}>
              <span className={`text-[10px] ${styles.muted} uppercase block`}>{t('ow.label.sharedPropertyApiId')}</span>
              <span className={`font-mono text-xs font-semibold ${styles.cardText} mt-1 block`}>{draft.apiName}</span>
            </div>
            <div className={`p-3 border ${styles.cardBorder} rounded-lg`}>
              <span className={`text-[10px] ${styles.muted} uppercase block`}>{t('ow.label.standardDataType')}</span>
              <select
                value={draft.dataType}
                onChange={e => patch({ dataType: e.target.value as PropertyDataType })}
                className={`mt-1 font-mono text-xs font-semibold ${styles.badgeText} bg-transparent uppercase border ${styles.cardBorder} rounded px-1.5 py-0.5`}
              >
                {DATA_TYPES.map(dt => <option key={dt} value={dt}>{dt}</option>)}
              </select>
            </div>
          </div>
        </div>

        <div className={`space-y-3 border-t ${styles.divider} pt-6`}>
          <h3 className={`text-xs font-semibold ${styles.cardText}`}>{t('ow.section.boundObjectTypes')} ({referencedObjects.length})</h3>
          {referencedObjects.length === 0 ? (
            <div className={`text-center py-6 border border-dashed ${styles.cardBorder} rounded-lg ${styles.muted} text-xs`}>
              {t('ow.empty.noBoundObjectTypes')}
            </div>
          ) : (
            <div className="grid grid-cols-2 gap-4">
              {referencedObjects.map(ot => {
                const boundLocalProps = ot.properties.filter(p => p.sharedPropertyId === sp.id);
                return (
                  <button
                    type="button"
                    key={ot.id}
                    onClick={() => onNavigateToObject(ot.id)}
                    className={`p-4 border ${styles.cardBorder} rounded-xl cursor-pointer text-left ${styles.cardBg}`}
                  >
                    <div className="flex items-center gap-2 mb-2">
                      <span className={`p-1.5 rounded-md border ${styles.cardBorder} ${styles.muted}`}>
                        <Tag size={14} />
                      </span>
                      <span className={`text-xs font-semibold ${styles.cardText}`}>{ot.displayName}</span>
                    </div>
                    <div className={`text-[10px] ${styles.muted} space-y-1`}>
                      {boundLocalProps.map(lp => (
                        <div key={lp.id} className={`flex justify-between font-mono ${styles.appBg} p-1.5 rounded`}>
                          <span>{t('ow.label.localProperty')}{lp.displayName} ({lp.id})</span>
                          <span className={styles.muted}>{lp.dataType}</span>
                        </div>
                      ))}
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
