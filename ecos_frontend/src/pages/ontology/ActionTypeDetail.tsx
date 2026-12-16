/**
 * ActionTypeDetail — 操作类型详情视图
 *
 * 本体工作台操作定义详情页，展示参数/副作用规则/验证/表单布局。
 * Tab 内容已拆分为独立组件（见 ./action/ 目录）。
 *
 * @license Apache-2.0
 */

import React, { useState, useEffect } from 'react';
import { Save, Trash2, Zap } from 'lucide-react';

import type { ActionType, ActionParameter, ActionRule, ActionValidationRule, ObjectType, ActionParamDataType, ActionRuleType } from '../../types/ontology';
import ParametersTab from './action/ParametersTab';
import RulesTab from './action/RulesTab';
import ValidationTab from './action/ValidationTab';
import LayoutTab from './action/LayoutTab';
import { useLanguage } from '../../components/LanguageContext';
import { useTheme } from '../../components/ThemeContext';

interface ActionTypeViewProps {
  actionType: ActionType;
  objectTypes: ObjectType[];
  onUpdate: (updated: ActionType) => void;
  onDelete: (id: string) => void;
  onNavigateToObject: (objectId: string) => void;
  /** 保存到后端（draft → PUT；2026-12-16 上线 action-types 专用 CRUD） */
  onSave?: (draft: ActionType) => Promise<void>;
}

export default function ActionTypeView({ actionType, objectTypes, onUpdate, onDelete, onNavigateToObject, onSave }: ActionTypeViewProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const [activeTab, setActiveTab] = useState<'parameters' | 'rules' | 'validation' | 'layout'>('parameters');
  const [newParamName, setNewParamName] = useState('');
  const [newParamType, setNewParamType] = useState<ActionParamDataType>('string');
  const [newParamObjType, setNewParamObjType] = useState(objectTypes[0]?.id || '');
  const [newSectionTitle, setNewSectionTitle] = useState('');
  const [newValName, setNewValName] = useState('');
  const [newValExpression, setNewValExpression] = useState('');
  const [newValError, setNewValError] = useState('');
  const [draft, setDraft] = useState<ActionType>(actionType);
  const [dirty, setDirty] = useState(false);
  const [saving, setSaving] = useState(false);

  // 切换选中动作类型时重置 draft（未保存修改不跨条目携带）
  useEffect(() => {
    setDraft(actionType);
    setDirty(false);
  }, [actionType.id]);

  const handleFieldChange = (key: keyof ActionType, value: unknown) => {
    setDraft(prev => ({ ...prev, [key]: value }));
    setDirty(true);
  };

  const handleAddParam = () => {
    if (!newParamName.trim()) return;
    const paramId = newParamName.trim().replace(/\s+/g, '_').toLowerCase() + '_param';
    const newParam: ActionParameter = { id: paramId, displayName: newParamName, dataType: newParamType, isRequired: true, description: t('ow.action.paramDefaultDescription').replace('{name}', newParamName), objectTypeId: newParamType === 'object' ? newParamObjType : undefined };
    setDraft(prev => ({ ...prev, parameters: [...prev.parameters, newParam] }));
    setDirty(true);
    setNewParamName('');
  };

  const handleRemoveParam = (paramId: string) => {
    setDraft(prev => ({
      ...prev,
      parameters: prev.parameters.filter(p => p.id !== paramId),
      rules: prev.rules.filter(r => r.targetParameterId !== paramId),
    }));
    setDirty(true);
  };

  const handleParamFieldChange = (paramId: string, field: keyof ActionParameter, value: unknown) => {
    setDraft(prev => ({ ...prev, parameters: prev.parameters.map(p => p.id === paramId ? { ...p, [field]: value } : p) }));
    setDirty(true);
  };

  const handleAddRule = (type: ActionRuleType) => {
    const ruleId = `rule_${Date.now()}`;
    const newRule: ActionRule = { id: ruleId, type, targetObjectTypeId: type === 'create_object' ? objectTypes[0]?.id : undefined, targetParameterId: type !== 'create_object' ? draft.parameters.find(p => p.dataType === 'object')?.id : undefined, propertyEdits: [] };
    setDraft(prev => ({ ...prev, rules: [...prev.rules, newRule] }));
    setDirty(true);
  };

  const handleRemoveRule = (ruleId: string) => {
    setDraft(prev => ({ ...prev, rules: prev.rules.filter(r => r.id !== ruleId) }));
    setDirty(true);
  };
  const handleRuleChange = (ruleId: string, field: keyof ActionRule, value: unknown) => {
    setDraft(prev => ({ ...prev, rules: prev.rules.map(r => r.id === ruleId ? { ...r, [field]: value } : r) }));
    setDirty(true);
  };

  const handleAddPropertyEdit = (ruleId: string, propertyId: string) => {
    const rule = draft.rules.find(r => r.id === ruleId);
    if (!rule || (rule.propertyEdits || []).some(pe => pe.propertyId === propertyId)) return;
    setDraft(prev => ({ ...prev, rules: prev.rules.map(r => r.id === ruleId ? { ...r, propertyEdits: [...(r.propertyEdits || []), { propertyId, valueExpression: 'parameter.' }] } : r) }));
    setDirty(true);
  };

  const handlePropertyEditValueChange = (ruleId: string, propertyId: string, expr: string) => {
    setDraft(prev => ({ ...prev, rules: prev.rules.map(r => r.id === ruleId ? { ...r, propertyEdits: (r.propertyEdits || []).map(pe => pe.propertyId === propertyId ? { ...pe, valueExpression: expr } : pe) } : r) }));
    setDirty(true);
  };

  const handleRemovePropertyEdit = (ruleId: string, propertyId: string) => {
    setDraft(prev => ({ ...prev, rules: prev.rules.map(r => r.id === ruleId ? { ...r, propertyEdits: (r.propertyEdits || []).filter(pe => pe.propertyId !== propertyId) } : r) }));
    setDirty(true);
  };

  const handleAddValidation = () => {
    if (!newValName.trim() || !newValExpression.trim()) return;
    const newVal: ActionValidationRule = { id: `val_${Date.now()}`, displayName: newValName, expression: newValExpression, errorMessage: newValError || t('ow.action.defaultValidationError') };
    setDraft(prev => ({ ...prev, validationRules: [...prev.validationRules, newVal] }));
    setDirty(true);
    setNewValName(''); setNewValExpression(''); setNewValError('');
  };

  const handleRemoveValidation = (valId: string) => {
    setDraft(prev => ({ ...prev, validationRules: prev.validationRules.filter(v => v.id !== valId) }));
    setDirty(true);
  };

  const handleSave = async () => {
    if (!onSave || saving || !dirty) return;
    setSaving(true);
    try {
      await onSave(draft);
      onUpdate(draft);
      setDirty(false);
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className={`flex flex-col h-full ${styles.cardBg}`}>
      <div className={`px-6 py-4 border-b ${styles.cardBorder} flex justify-between items-center ${styles.appBg}`}>
        <div className="flex items-center gap-3">
          <div className="p-2.5 rounded-full border border-amber-300 bg-amber-50 text-amber-700 flex items-center justify-center"><Zap size={20} className="fill-amber-500" /></div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className={`text-lg font-semibold ${styles.cardText}`}>{draft.displayName}</h2>
              <span className={`text-xs font-mono ${styles.badgeBg} ${styles.badgeText} px-1.5 py-0.5 rounded`}>{draft.apiName}</span>
              <span className={`text-xs ${styles.badgeBg} ${styles.muted} px-2 py-0.5 rounded-full font-mono`}>{draft.rules.length} {t('ow.label.sideEffectsLabel')}</span>
            </div>
            <p className={`text-xs ${styles.muted} mt-0.5`}>{draft.description || t('ow.empty.noDescription')}</p>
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
            <Trash2 size={13} />{t('ow.btn.deleteAction')}
          </button>
        </div>
      </div>

      <div className={`flex px-6 border-b ${styles.cardBorder} ${styles.cardBg}`}>
        {(['parameters', 'rules', 'validation', 'layout'] as const).map(tab => {
          const labels: Record<string, string> = { parameters: t('ow.tab.actionParameters'), rules: t('ow.tab.actionRules'), validation: t('ow.tab.actionValidation'), layout: t('ow.tab.actionLayout') };
          return (<button type="button" key={tab} onClick={() => setActiveTab(tab)} className={`py-3 px-4 text-xs font-medium border-b-2 -mb-px transition-colors ${activeTab === tab ? `${styles.accentBorder} ${styles.accentText}` : `border-transparent ${styles.muted} hover:${styles.cardText}`}`}>{labels[tab]}</button>);
        })}
      </div>

      <div className="flex-1 overflow-y-auto p-6">
        {activeTab === 'parameters' && (
          <ParametersTab actionType={draft} objectTypes={objectTypes} newParamName={newParamName} setNewParamName={setNewParamName} newParamType={newParamType} setNewParamType={setNewParamType} newParamObjType={newParamObjType} setNewParamObjType={setNewParamObjType} handleAddParam={handleAddParam} handleRemoveParam={handleRemoveParam} handleParamFieldChange={handleParamFieldChange} onNavigateToObject={onNavigateToObject} />
        )}
        {activeTab === 'rules' && (
          <RulesTab actionType={draft} objectTypes={objectTypes} handleAddRule={handleAddRule} handleRemoveRule={handleRemoveRule} handleRuleChange={handleRuleChange} handleAddPropertyEdit={handleAddPropertyEdit} handlePropertyEditValueChange={handlePropertyEditValueChange} handleRemovePropertyEdit={handleRemovePropertyEdit} />
        )}
        {activeTab === 'validation' && (
          <ValidationTab actionType={draft} newValName={newValName} setNewValName={setNewValName} newValExpression={newValExpression} setNewValExpression={setNewValExpression} newValError={newValError} setNewValError={setNewValError} handleAddValidation={handleAddValidation} handleRemoveValidation={handleRemoveValidation} />
        )}
        {activeTab === 'layout' && (
          <LayoutTab actionType={draft} newSectionTitle={newSectionTitle} setNewSectionTitle={setNewSectionTitle} onUpdate={(updated: ActionType) => { setDraft(updated); setDirty(true); }} />
        )}
      </div>
    </div>
  );
}
