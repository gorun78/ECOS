/**
 * EngineConfigView — 本体引擎配置（四 Tab 容器）
 *
 * 2026-12-16 菜单合并：原侧栏左下角「术语 / 口径与指标 / Function 审计」三入口
 * 合并进本视图以 Tab 方式承载，侧栏只保留「引擎配置」单入口。
 *   - 引擎配置    → ./engineConfig/EngineSettingsTab（OntologyConfigController）
 *   - 术语        → knowledge/tabs/GlossaryTab
 *   - 口径与指标  → ./caliber
 *   - Function 审计 → ./function-audit
 *
 * 旧深链兼容：外部若仍以 selectedCategory='glossary'|'caliber'|'function_audit' 进入，
 * 布局层已改为落到本视图并置对应 Tab（见 OntologyWorkbenchLayout 的合并映射）。
 * @license Apache-2.0
 */
import React, { useState } from 'react';
import { BookOpen, Scale, ScrollText, Settings } from 'lucide-react';
import { useLanguage } from '../../components/LanguageContext';
import { useTheme } from '../../components/ThemeContext';
import EngineSettingsTab from './engineConfig/EngineSettingsTab';
import GlossaryTab from '../knowledge/tabs/GlossaryTab';
import CaliberPage from './caliber';
import FunctionAuditPage from './function-audit';

export type EngineConfigTabKey = 'settings' | 'glossary' | 'caliber' | 'function_audit';

interface Props {
  showToast?: (type: 'success' | 'info' | 'error', message: string) => void;
  /** 初始 Tab（深链/旧菜单映射用） */
  initialTab?: EngineConfigTabKey;
}

export default function EngineConfigView({ showToast, initialTab = 'settings' }: Props) {
  const { t } = useLanguage();
  const { styles } = useTheme();
  const [activeTab, setActiveTab] = useState<EngineConfigTabKey>(initialTab);

  const tabs: Array<{ key: EngineConfigTabKey; label: string; icon: React.ReactNode }> = [
    { key: 'settings', label: t('ow.sidebar.engineConfig'), icon: <Settings size={13} /> },
    { key: 'glossary', label: t('ow.nav.glossary'), icon: <BookOpen size={13} /> },
    { key: 'caliber', label: t('ow.nav.caliber'), icon: <Scale size={13} /> },
    { key: 'function_audit', label: t('ow.nav.functionAudit'), icon: <ScrollText size={13} /> },
  ];

  return (
    <div className={`flex-1 flex flex-col min-h-0 ${styles.cardBg}`}>
      {/* Header：标题 + Tab 条 */}
      <div className={`flex items-center gap-2 px-4 border-b ${styles.cardBorder} ${styles.cardBg} shrink-0`}>
        <Settings size={16} className={`${styles.cardTextMuted} shrink-0`} />
        <div className={`text-sm font-bold ${styles.cardText} shrink-0 py-2.5`}>{t('ow.engineConfig.title')}</div>
        <div className="flex items-center gap-0.5 ml-3">
          {tabs.map(tab => (
            <button
              type="button"
              key={tab.key}
              onClick={() => setActiveTab(tab.key)}
              className={`flex items-center gap-1.5 py-2.5 px-3 text-xs font-medium border-b-2 -mb-px transition-colors ${
                activeTab === tab.key
                  ? `${styles.accentBorder} ${styles.accentText}`
                  : `border-transparent ${styles.muted} hover:${styles.cardText}`
              }`}
            >
              {tab.icon}
              {tab.label}
            </button>
          ))}
        </div>
      </div>

      {/* Body：各 Tab 自带滚动与工具栏 */}
      <div className="flex-1 min-h-0 flex flex-col">
        {activeTab === 'settings' && <EngineSettingsTab showToast={showToast} />}
        {activeTab === 'glossary' && (
          // h-full + min-h-0：GlossaryManager 是 h-full flex 布局，父级不给确定高度会塌成 0
          <div className="p-4 h-full min-h-0 flex-1 overflow-hidden">
            <GlossaryTab />
          </div>
        )}
        {activeTab === 'caliber' && (
          <div className="h-full min-h-0 flex-1 overflow-hidden">
            <CaliberPage onToast={showToast} />
          </div>
        )}
        {activeTab === 'function_audit' && (
          <div className="h-full min-h-0 flex-1 overflow-hidden">
            <FunctionAuditPage onToast={showToast} />
          </div>
        )}
      </div>
    </div>
  );
}
