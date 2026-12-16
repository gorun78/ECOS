/**
 * CreateElementMenu — 侧栏底部「新建元素」动作条 + 元素类型下拉
 *
 * 从 `components/ontology/Sidebar.tsx` 机械抽取（H6-T4 组件行数治理）。
 * 2026-12-16：四类元素（action/interface/shared_property/function）持久化上线，
 * 移除「能力未上线」禁用分支，六项全部可点。
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React from 'react';
import { Box, Code, GitMerge, Layers, PlusCircle, Tag, Zap } from 'lucide-react';
import { useLanguage } from '../../LanguageContext';
import { useTheme } from '../../ThemeContext';
import DynamicIcon from './SidebarDynamicIcon';

type CreateType = 'object' | 'link' | 'action' | 'interface' | 'shared_property' | 'function';

interface CreateElementMenuProps {
  showCreateDropdown: boolean;
  setShowCreateDropdown: (open: boolean) => void;
  onCreateNew: (type: CreateType) => void;
}

export default function CreateElementMenu({
  showCreateDropdown,
  setShowCreateDropdown,
  onCreateNew,
}: CreateElementMenuProps) {
  const { t } = useLanguage();
  const { styles } = useTheme();

  const items: Array<{ type: CreateType; icon: React.ReactNode; label: string }> = [
    { type: 'object', icon: <Box size={13} />, label: t('ow.btn.newObjectType') },
    { type: 'link', icon: <GitMerge size={13} />, label: t('ow.btn.newLinkType') },
    { type: 'action', icon: <Zap size={13} />, label: t('ow.btn.newActionType') },
    { type: 'interface', icon: <Layers size={13} />, label: t('ow.btn.newInterface') },
    { type: 'shared_property', icon: <Tag size={13} />, label: t('ow.btn.newSharedProperty') },
    { type: 'function', icon: <Code size={13} />, label: t('ow.btn.newFunction') },
  ];

  // Bottom Action bar — T4: 替换原来的 白底/黑底 硬编码 → theme tokens
  return (
    <div className={`p-3 border-t ${styles.appBorder} ${styles.cardBg} relative`}>
      <button type="button"
        onClick={() => setShowCreateDropdown(!showCreateDropdown)}
        className={`w-full ${styles.accentBg} text-white ${styles.accentHover} font-medium py-2 px-3 rounded-lg flex items-center justify-center gap-1.5 transition-colors shadow-xs`}
      >
        <PlusCircle size={14} />
        <span>{t('ow.btn.createNewElement')}</span>
        <DynamicIcon name={showCreateDropdown ? "ChevronDown" : "ChevronUp"} size={12} />
      </button>

      {/* Create Dropdown — 六类均有真实持久化端点（2026-12-16 上线） */}
      {showCreateDropdown && (
        <div className={`absolute bottom-14 left-3 right-3 ${styles.cardBg} border ${styles.appBorder} rounded-lg shadow-lg py-1 z-30 divide-y ${styles.divider}`}>
          {items.map(item => (
            <button
              key={item.type}
              type="button"
              onClick={() => {
                onCreateNew(item.type);
                setShowCreateDropdown(false);
              }}
              className={`w-full text-left px-3 py-2 flex items-start gap-2 transition-colors ${styles.cardText} ${styles.sidebarHoverBg}`}
            >
              <span className="mt-0.5 shrink-0">{item.icon}</span>
              <span className="block">{item.label}</span>
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
