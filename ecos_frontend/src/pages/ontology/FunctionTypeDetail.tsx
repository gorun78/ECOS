/**
 * FunctionTypeDetail — 逻辑函数类型详情视图
 *
 * 本体工作台函数定义详情页，展示函数签名/代码/沙盒测试。
 * Tab 内容已拆分为独立组件（见 ./function/ 目录）。
 *
 * 2026-12-16 上线：函数定义持久化接通（workbench objects 通用 CRUD），
 * 增加保存（PUT）与真实删除；沙盒测试由 TestTab 自管真实执行。
 *
 * @license Apache-2.0
 */

import React, { useState, useEffect } from 'react';
import { Code, Save, Trash2 } from 'lucide-react';

import type { FunctionType, FunctionParameter, ObjectType } from '../../types/ontology';
import SignatureTab from './function/SignatureTab';
import CodeTab from './function/CodeTab';
import TestTab from './function/TestTab';
import { useLanguage } from '../../components/LanguageContext';
import { useTheme } from '../../components/ThemeContext';

interface FunctionTypeViewProps {
  func: FunctionType;
  objectTypes: ObjectType[];
  onUpdate: (updated: FunctionType) => void;
  onDelete: (id: string) => void;
  /** 保存到后端（draft → PUT） */
  onSave?: (draft: FunctionType) => Promise<void>;
}

export default function FunctionTypeView({ func, objectTypes, onUpdate, onDelete, onSave }: FunctionTypeViewProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const [activeTab, setActiveTab] = useState<'signature' | 'code' | 'test'>('code');
  const [newParamName, setNewParamName] = useState('');
  const [newParamType, setNewParamType] = useState<string>('string');
  const [newParamObjType, setNewParamObjType] = useState(objectTypes[0]?.id || '');
  const [draft, setDraft] = useState<FunctionType>(func);
  const [dirty, setDirty] = useState(false);
  const [saving, setSaving] = useState(false);

  // 切换选中函数时重置 draft（未保存修改不跨函数携带）
  useEffect(() => {
    setDraft(func);
    setDirty(false);
  }, [func.id]);

  const handleFieldChange = (key: keyof FunctionType, value: unknown) => {
    setDraft(prev => ({ ...prev, [key]: value }));
    setDirty(true);
  };

  const handleAddParam = () => {
    if (!newParamName.trim()) return;
    const name = newParamName.trim().replace(/\s+/g, '').replace(/[^a-zA-Z0-9]/g, '');
    const newParam: FunctionParameter = {
      name, dataType: newParamType, isRequired: true,
      description: t('ow.func.paramDefaultDescription').replace('{name}', name),
      objectTypeId: (newParamType === 'ObjectType' || newParamType === 'ObjectTypeSet') ? newParamObjType : undefined
    };
    setDraft(prev => ({ ...prev, parameters: [...prev.parameters, newParam] }));
    setDirty(true);
    setNewParamName('');
  };

  const handleRemoveParam = (name: string) => {
    setDraft(prev => ({ ...prev, parameters: prev.parameters.filter(p => p.name !== name) }));
    setDirty(true);
  };

  const handleParamFieldChange = (name: string, field: keyof FunctionParameter, value: unknown) => {
    setDraft(prev => ({
      ...prev,
      parameters: prev.parameters.map(p => p.name === name ? { ...p, [field]: value } : p),
    }));
    setDirty(true);
  };

  const loadTemplate = (type: 'validation' | 'default' | 'computed' | 'aggregation') => {
    const className = draft.apiName.charAt(0).toUpperCase() + draft.apiName.slice(1) + 'Class';
    const templates: Record<string, string> = {
      validation: `import { Function } from "@ecos/functions-api";\nimport { Aircraft } from "../objects";\n\nexport class ${className} {\n    @Function()\n    public async validateMaintenancePeriod(aircraft: Aircraft, safetyIntervalDays: number): Promise<boolean> {\n        if (!aircraft.lastMaintenanceDate) return false;\n        const lastMaint = new Date(aircraft.lastMaintenanceDate).getTime();\n        const now = Date.now();\n        const diffDays = (now - lastMaint) / (1000 * 60 * 60 * 24);\n        return diffDays <= safetyIntervalDays;\n    }\n}`,
      default: `import { Function, Integer } from "@ecos/functions-api";\n\nexport class ${className} {\n    @Function()\n    public getDefaultTaxiDuration(airportCode: string): Integer {\n        const busyAirports = ["ATL", "ORD", "SFO", "PEK"];\n        if (busyAirports.includes(airportCode)) return 25;\n        return 10;\n    }\n}`,
      computed: `import { Function } from "@ecos/functions-api";\nimport { Pilot } from "../objects";\n\nexport class ${className} {\n    @Function()\n    public computePilotStarLevel(pilot: Pilot): string {\n        const hours = pilot.hoursFlown || 0;\n        if (hours >= 10000) return "⭐⭐⭐⭐⭐ (金牌资深航线机长)";\n        if (hours >= 5000) return "⭐⭐⭐⭐ (资深特级机长)";\n        if (hours >= 3000) return "⭐⭐⭐ (普通一类机长)";\n        return "⭐⭐ (高级副驾驶)";\n    }\n}`,
      aggregation: `import { Function, Integer, ObjectSet } from "@ecos/functions-api";\nimport { Aircraft } from "../objects";\n\nexport class ${className} {\n    @Function()\n    public countAircraftsInMaintenance(aircrafts: ObjectSet<Aircraft>): Integer {\n        return aircrafts.filter(ac => ac.status.exactMatch("MAINTENANCE")).count();\n    }\n}`,
    };
    handleFieldChange('code', templates[type]);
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
          <div className={`p-2.5 rounded-full border ${styles.badgeBg} ${styles.badgeText} flex items-center justify-center`}>
            <Code size={20} />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <input type="text" value={draft.displayName} onChange={e => handleFieldChange('displayName', e.target.value)}
                className={`text-lg font-semibold ${styles.cardText} border-b border-transparent hover:border-blue-300 focus:border-blue-500 focus:outline-hidden py-0.5`} />
              <span className={`text-xs font-mono ${styles.badgeBg} ${styles.badgeText} px-1.5 py-0.5 rounded`}>{draft.apiName}</span>
              <span className={`text-xs ${styles.badgeBg} ${styles.muted} px-2 py-0.5 rounded-full font-mono`}>
                Returns {draft.returnType === 'ObjectTypeSet' ? `Set<${draft.returnObjectTypeId}>` : draft.returnType}
              </span>
            </div>
            <input type="text" value={draft.description} onChange={e => handleFieldChange('description', e.target.value)}
              className={`text-xs ${styles.muted} mt-1 border-b border-transparent hover:border-blue-300 focus:border-blue-500 focus:outline-hidden py-0.5 w-[500px]`}
              placeholder={t('ow.placeholder.funcDescription')} />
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
            <Trash2 size={13} />{t('ow.btn.deleteFunction')}
          </button>
        </div>
      </div>

      <div className={`flex px-6 border-b ${styles.cardBorder} ${styles.cardBg}`}>
        {(['signature', 'code', 'test'] as const).map(tab => {
          const labels: Record<string, string> = {
            signature: t('ow.tab.funcSignature'), code: t('ow.tab.funcCode'), test: t('ow.tab.funcTest')
          };
          return (
            <button type="button" key={tab} onClick={() => setActiveTab(tab)}
              className={`py-3 px-4 text-xs font-medium border-b-2 -mb-px transition-colors ${
                activeTab === tab ? `${styles.accentBorder} ${styles.accentText}` : `border-transparent ${styles.muted} hover:${styles.cardText}`
              }`}>{labels[tab]}</button>
          );
        })}
      </div>

      <div className="flex-1 overflow-hidden flex">
        {activeTab === 'signature' && (
          <SignatureTab func={draft} objectTypes={objectTypes} handleFieldChange={handleFieldChange}
            handleAddParam={handleAddParam} handleRemoveParam={handleRemoveParam}
            handleParamFieldChange={handleParamFieldChange}
            newParamName={newParamName} setNewParamName={setNewParamName}
            newParamType={newParamType} setNewParamType={setNewParamType}
            newParamObjType={newParamObjType} setNewParamObjType={setNewParamObjType} />
        )}
        {activeTab === 'code' && (
          <CodeTab func={draft} handleFieldChange={handleFieldChange} loadTemplate={loadTemplate} />
        )}
        {activeTab === 'test' && (
          <TestTab func={draft} />
        )}
      </div>
    </div>
  );
}
