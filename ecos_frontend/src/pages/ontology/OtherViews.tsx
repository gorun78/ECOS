/**
 * OtherViews — 数据集预览视图（DatasetView）
 *
 * InterfaceView / SharedPropertyView 已于 2026-12-16 迁出：
 *   - interface       → ./interface/InterfaceView.tsx（可编辑 + 持久化）
 *   - shared_property → ./sharedProperty/SharedPropertyView.tsx（可编辑 + 持久化）
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React from 'react';
import { Database, Layers, Table } from 'lucide-react';
import { useLanguage } from '../../components/LanguageContext';
import { useTheme } from '../../components/ThemeContext';

import { Dataset, ObjectType } from '../../types/ontology';

// ==========================================
// Tabular Dataset Preview View Component
// ==========================================
interface DatasetViewProps {
  dataset: Dataset;
  objectTypes: ObjectType[];
  onNavigateToObject: (objectId: string) => void;
}

export function DatasetView({ dataset, objectTypes, onNavigateToObject }: DatasetViewProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const mappedObject = objectTypes.find(ot => ot.mapping?.datasetId === dataset.id);

  return (
    <div className={`flex flex-col h-full ${styles.cardBg}`}>
      <div className={`px-6 py-4 border-b ${styles.cardBorder} flex justify-between items-center ${styles.appBg}`}>
        <div className="flex items-center gap-3">
          <div className={`p-2.5 rounded-lg border ${styles.cardBorder} ${styles.cardBg} ${styles.cardTextMuted} flex items-center justify-center shadow-3xs`}>
            <Database size={20} className={styles.muted} />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className={`text-sm font-semibold font-mono ${styles.cardText}`}>{dataset.name}</h2>
              <span className={`text-[10px] font-bold ${styles.badgeBg} ${styles.cardTextMuted} px-1.5 py-0.5 rounded font-mono uppercase`}>
                {t('ow.ds.rawDataTable')}
              </span>
            </div>
            <p className={`text-[10px] ${styles.muted} font-mono mt-0.5`}>ECOS 路径: {dataset.path}</p>
          </div>
        </div>

        {mappedObject && (
          <button
            type="button"
            onClick={() => onNavigateToObject(mappedObject.id)}
            className={`px-3 py-1.5 rounded-lg border text-xs cursor-pointer flex items-center gap-1.5 ${styles.cardBorder} ${styles.cardBg} ${styles.cardTextMuted}`}
          >
            <Layers size={13} />
            <span>{t('ow.ds.mappedToObject')}<strong>{mappedObject.displayName}</strong></span>
          </button>
        )}
      </div>

      <div className="flex-1 overflow-hidden flex flex-col p-6 space-y-6">
        {/* Schema Summary */}
        <div className="space-y-2">
          <h3 className={`text-xs font-semibold ${styles.cardText}`}>{t('ow.ds.schemaTitle')}</h3>
          <div className="flex flex-wrap gap-2">
            {dataset.columns.map(col => (
              <div key={col.name} className={`flex items-center gap-1.5 ${styles.appBg} border ${styles.cardBorder} px-2 py-1 rounded font-mono text-[10px]`}>
                <span className={`${styles.cardTextMuted} font-medium`}>{col.name}</span>
                <span className={`${styles.muted} italic`}>({col.type})</span>
              </div>
            ))}
          </div>
        </div>

        {/* Tabular Preview */}
        <div className={`flex-1 flex flex-col space-y-2 overflow-hidden border ${styles.cardBorder} rounded-lg`}>
          <div className={`${styles.appBg} px-4 py-2 text-xs font-semibold ${styles.cardTextMuted} border-b ${styles.cardBorder} flex items-center gap-1.5`}>
            <Table size={14} className={styles.muted} />
            {t('ow.ds.dataPreview')}
          </div>
          <div className={`flex-1 overflow-auto ${styles.cardBg}`}>
            <table className="w-full text-left border-collapse font-mono text-[11px]">
              <thead>
                <tr className={`${styles.appBg} border-b ${styles.cardBorder} ${styles.muted} font-medium sticky top-0 ${styles.cardBg}`}>
                  {dataset.columns.map(col => (
                    <th key={col.name} className="py-2 px-3">{col.name}</th>
                  ))}
                </tr>
              </thead>
              <tbody className={`divide-y ${styles.divider} ${styles.cardTextMuted}`}>
                {dataset.sampleData.map((row, idx) => (
                  <tr key={idx}>
                    {dataset.columns.map(col => (
                      <td key={col.name} className="py-2.5 px-3 truncate max-w-[150px]" title={String(row[col.name] ?? '')}>
                        {row[col.name] === undefined ? <span className="opacity-40">null</span> : String(row[col.name])}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      </div>
    </div>
  );
}
