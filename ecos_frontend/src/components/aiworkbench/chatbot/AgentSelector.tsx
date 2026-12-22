/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 *
 * AgentSelector — Enhanced Chatbot Selector (PMO-15 T7-4)
 * Supports search/filter, status indication, keyboard navigation
 */

import React, { useState, useEffect, useRef, useCallback, useMemo } from 'react';
import { AIPAgent } from '../../../types/aiworkbench';
import * as Icons from 'lucide-react';
import { useLanguage } from '../../../components/LanguageContext';

const Icon = ({ name, size, className }: { name: string; size?: number; className?: string }) => {
  const Comp = (Icons as any)[name] || (Icons as any).HelpCircle;
  return <Comp size={size} className={className} />;
};

/** 内置分组折叠态记忆键（仅记 UI 偏好，不含业务数据） */
const GROUP_COLLAPSE_KEY = 'ecos.aiworkbench.agentSelector.collapsedGroups';

interface AgentSelectorProps {
  agents: AIPAgent[];
  selectedAgentId: string;
  onSelectAgent: (id: string) => void;
  onStartCreate: () => void;
  styles: Record<string, string>;
}

export default function AgentSelector({
  agents,
  selectedAgentId,
  onSelectAgent,
  onStartCreate,
  styles,
}: AgentSelectorProps) {
  const { t } = useLanguage();
  const [searchQuery, setSearchQuery] = useState('');
  const [highlightedIndex, setHighlightedIndex] = useState(-1);
  const [showStatusFilter, setShowStatusFilter] = useState<'all' | 'active' | 'development'>('all');
  const searchRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLDivElement>(null);

  // ── Filter agents based on search + status（排序：自建在前，与渲染序一致 ⇒ 键盘导航索引不错位）──
  const filteredAgents = useMemo(() => {
    return agents
      .filter(a => {
        const matchesSearch = !searchQuery ||
          a.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
          a.role.toLowerCase().includes(searchQuery.toLowerCase()) ||
          a.modelId.toLowerCase().includes(searchQuery.toLowerCase());
        const matchesStatus = showStatusFilter === 'all' || a.status === showStatusFilter;
        return matchesSearch && matchesStatus;
      })
      .sort((x, y) => Number(!!x.isBuiltin) - Number(!!y.isBuiltin));
  }, [agents, searchQuery, showStatusFilter]);

  // ── 内置/自建分组（真值 AIPAgent.isBuiltin；组可折叠，折叠态本地记忆）──
  const [collapsedGroups, setCollapsedGroups] = useState<Record<string, boolean>>(() => {
    try {
      const raw = localStorage.getItem(GROUP_COLLAPSE_KEY);
      return raw ? JSON.parse(raw) : { builtin: false };
    } catch { return { builtin: false }; }
  });
  const toggleGroup = useCallback((key: string) => {
    setCollapsedGroups(prev => {
      const next = { ...prev, [key]: !prev[key] };
      try { localStorage.setItem(GROUP_COLLAPSE_KEY, JSON.stringify(next)); } catch { /* 私隐模式忽略 */ }
      return next;
    });
  }, []);
  const builtinAgents = useMemo(() => filteredAgents.filter(a => a.isBuiltin), [filteredAgents]);
  const customAgents = useMemo(() => filteredAgents.filter(a => !a.isBuiltin), [filteredAgents]);
  // 只要存在内置智能体就渲染分组（此前要求两组都非空，导致库里只有内置时组头与折叠按钮消失）
  const grouped = builtinAgents.length > 0;

  // ── Keyboard navigation ─────────────────────────────────────────
  // 折叠组内的条目不可见，导航面只取"可见条目"，避免高亮落到隐藏行
  const visibleAgents = useMemo(() => {
    if (!grouped) return filteredAgents;
    return [
      ...(collapsedGroups.custom === true ? [] : customAgents),
      ...(collapsedGroups.builtin ? [] : builtinAgents),
    ];
  }, [grouped, filteredAgents, customAgents, builtinAgents, collapsedGroups]);

  const handleKeyDown = useCallback((e: React.KeyboardEvent) => {
    if (visibleAgents.length === 0) return;
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setHighlightedIndex(prev => Math.min(prev + 1, visibleAgents.length - 1));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setHighlightedIndex(prev => Math.max(prev - 1, 0));
    } else if (e.key === 'Enter' && highlightedIndex >= 0) {
      e.preventDefault();
      const target = visibleAgents[highlightedIndex];
      if (target) onSelectAgent(target.id);
    } else if (e.key === 'Escape') {
      setSearchQuery('');
      setHighlightedIndex(-1);
      searchRef.current?.blur();
    }
  }, [visibleAgents, highlightedIndex, onSelectAgent]);

  // ── Scroll highlighted item into view ───────────────────────────
  useEffect(() => {
    if (highlightedIndex >= 0 && listRef.current) {
      const items = listRef.current.querySelectorAll('[data-agent-item]');
      items[highlightedIndex]?.scrollIntoView({ block: 'nearest' });
    }
  }, [highlightedIndex]);

  // ── Reset highlight when search results change ──────────────────
  useEffect(() => {
    setHighlightedIndex(-1);
  }, [searchQuery, showStatusFilter]);

  // ── Focus search on "/" ─────────────────────────────────────────
  useEffect(() => {
    const handler = (e: KeyboardEvent) => {
      if (e.key === '/' && document.activeElement?.tagName !== 'INPUT') {
        e.preventDefault();
        searchRef.current?.focus();
      }
    };
    window.addEventListener('keydown', handler);
    return () => window.removeEventListener('keydown', handler);
  }, []);

  // ── Count agents by status ─────────────────────────────────────
  const statusCounts = useMemo(() => {
    const active = agents.filter(a => a.status === 'active').length;
    const dev = agents.filter(a => a.status === 'development').length;
    return { active, dev };
  }, [agents]);

  /** 单个 Agent 卡片（分组与平铺共用同一渲染，避免两套样式漂移）。 */
  const renderAgentCard = (a: AIPAgent, idx: number) => {
    const isSelected = selectedAgentId === a.id;
    const isHighlighted = idx === highlightedIndex;
    const isActive = a.status === 'active';
    return (
      <div
        key={a.id}
        data-agent-item
        onClick={() => onSelectAgent(a.id)}
        className={`p-2.5 rounded-lg cursor-pointer transition-all flex flex-col gap-1 border ${
          isSelected
            ? `${styles.accentBg} ${styles.cardBorder} text-white shadow-xs`
            : isHighlighted
            ? `${styles.inputBg} ${styles.cardBorder} ring-1 ring-blue-500/50`
            : `${styles.cardBg} hover:${styles.inputBg} ${styles.cardBorder} ${styles.cardTextMuted}`
        }`}
      >
        <div className="flex items-center justify-between min-w-0">
          <div className="flex items-center gap-1.5 font-bold min-w-0">
            <span className={`p-1 rounded shrink-0 ${
              isSelected
                ? 'bg-blue-600 text-white'
                : isActive
                ? `${styles.inputBg} ${styles.cardTextMuted}`
                : `${styles.inputBg} text-amber-500`
            }`}>
              <Icon name={a.avatar} size={11} />
            </span>
            <span className="truncate text-[11px]">{a.name}</span>
            {a.isBuiltin && (
              <span className={`px-1 rounded-sm text-[8px] font-extrabold shrink-0 ${
                isSelected ? `${styles.cardBg} ${styles.accentText}` : `${styles.badgeBg} ${styles.accentText}`
              }`}>
                {t('aiworkbench.chatbot.agentSelectorBuiltinTag')}
              </span>
            )}
          </div>
          <span
            className={`w-2 h-2 rounded-full shrink-0 ${
              isActive ? 'bg-emerald-500 animate-pulse' : 'bg-amber-500'
            }`}
            title={isActive ? t('aiworkbench.chatbot.agentSelectorStatusActive') : t('aiworkbench.chatbot.agentSelectorStatusDev')}
          />
        </div>

        <p className={`text-[10px] line-clamp-1 leading-normal ${
          isSelected ? styles.cardText : styles.cardTextMuted
        }`}>
          {a.role}
        </p>

        <div className={`flex items-center justify-between text-[8px] pt-1 mt-1 border-t ${styles.cardBorder}/10 font-mono`}>
          <span className={styles.cardTextMuted}>
            {a.modelId.replace('-1.5-pro', '')}
          </span>
          <div className="flex items-center gap-1">
            <span className={`${styles.cardTextMuted}`} title={t('aiworkbench.chatbot.agentSelectorToolsCount').replace('{actions}', String(a.assignedTools?.actionIds?.length || 0)).replace('{functions}', String(a.assignedTools?.functionIds?.length || 0))}>
              <Icon name="Wrench" size={8} />
              {(a.assignedTools?.actionIds?.length || 0) + (a.assignedTools?.functionIds?.length || 0)}
            </span>
            <span className={`${styles.cardTextMuted}`} title={t('aiworkbench.chatbot.agentSelectorGuardrailsCount').replace('{count}', String(a.guardrailIds?.length || 0))}>
              <Icon name="Shield" size={8} />
              {a.guardrailIds?.length || 0}
            </span>
            <span className={`px-1 rounded-sm font-extrabold ${
              isSelected
                ? 'bg-blue-500/20 text-blue-300'
                : isActive
                ? 'bg-emerald-500/10 text-emerald-500'
                : 'bg-amber-500/10 text-amber-500'
            }`}>
              {isActive ? 'ACTIVE' : 'DEV'}
            </span>
          </div>
        </div>
      </div>
    );
  };

  /** 分组头（内置/我的智能体），点击折叠，计数徽标。 */
  const renderGroupHeader = (key: string, label: string, count: number) => {
    const collapsed = collapsedGroups[key];
    return (
      <button
        type="button"
        onClick={() => toggleGroup(key)}
        aria-expanded={!collapsed}
        title={collapsed ? t('aiworkbench.chatbot.agentSelectorGroupExpand') : t('aiworkbench.chatbot.agentSelectorGroupCollapse')}
        className={`w-full flex items-center gap-1.5 px-2 py-1.5 rounded-md border ${styles.cardBorder} ${styles.inputBg} text-[9px] font-extrabold uppercase tracking-wider ${styles.cardTextMuted} cursor-pointer ${styles.accentHover}`}
      >
        <Icon name={collapsed ? 'ChevronRight' : 'ChevronDown'} size={11} />
        <span>{label}</span>
        <span className={`px-1 rounded ${styles.badgeBg} ${styles.cardTextMuted} font-mono`}>{count}</span>
        <span className="ml-auto text-[8px] font-bold normal-case tracking-normal">
          {collapsed ? t('aiworkbench.chatbot.agentSelectorGroupShow') : t('aiworkbench.chatbot.agentSelectorGroupHide')}
        </span>
      </button>
    );
  };

  /** 组内列表渲染（idx 全局递增以保证键盘导航高亮一致）。 */
  const renderAgentList = (list: AIPAgent[], startIdx: number) =>
    list.map((a, i) => renderAgentCard(a, startIdx + i));

  return (
    <div
      className={`w-full md:w-60 ${styles.cardBg} border-r ${styles.cardBorder} flex flex-col h-full shrink-0`}
      onKeyDown={handleKeyDown}
    >
      {/* Header */}
      <div className={`p-3 border-b ${styles.cardBorder} ${styles.appBg} flex items-center justify-between`}>
        <div className="flex items-center gap-1.5">
          <Icon name="Bot" size={14} className={styles.accentText} />
          <span className={`font-bold ${styles.cardText} text-[11px]`}>
            {t('aiworkbench.chatbot.agentSelectorTitle')}
          </span>
          <span className={`text-[9px] font-mono ${styles.cardTextMuted} px-1 rounded ${styles.inputBg}`}>
            {agents.length}
          </span>
        </div>
        <button type="button"
          onClick={onStartCreate}
          className={`p-1 ${styles.accentText} ${styles.accentHover} hover:text-white ${styles.accentBorder} hover:border-transparent border rounded-md transition-all cursor-pointer flex items-center justify-center`}
          title={t('aiworkbench.chatbot.agentSelectorNewChatbot')}
        >
          <Icon name="Plus" size={11} />
        </button>
      </div>

      {/* Search + Status Filter (T7-4) */}
      <div className={`p-2 border-b ${styles.cardBorder} space-y-1.5`}>
        {/* Search input */}
        <div className="relative">
          <Icon
            name="Search"
            size={10}
            className={`absolute left-2 top-1/2 -translate-y-1/2 ${styles.cardTextMuted} pointer-events-none`}
          />
          <input
            ref={searchRef}
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder={t('aiworkbench.chatbot.agentSelectorSearchPlaceholder')}
            className={`w-full pl-6 pr-2 py-1 text-[9px] ${styles.inputBg} border ${styles.inputBorder} rounded-md outline-none focus:ring-1 focus:ring-blue-500 focus:border-blue-500`}
          />
          {searchQuery && (
            <button type="button"
              onClick={() => setSearchQuery('')}
              className={`absolute right-1.5 top-1/2 -translate-y-1/2 ${styles.cardTextMuted} cursor-pointer`}
            >
              <Icon name="X" size={9} />
            </button>
          )}
        </div>

        {/* Status filter pills */}
        <div className="flex gap-1 text-[8px] font-bold">
          <button type="button"
            onClick={() => setShowStatusFilter('all')}
            className={`flex-1 py-0.5 rounded-sm text-center transition-colors ${
              showStatusFilter === 'all'
                ? `${styles.accentBg} text-white`
                : `${styles.inputBg} ${styles.cardTextMuted} hover:${styles.accentBg}/20`
            }`}
          >
            {t('aiworkbench.chatbot.agentSelectorFilterAll')} ({agents.length})
          </button>
          <button type="button"
            onClick={() => setShowStatusFilter('active')}
            className={`flex-1 py-0.5 rounded-sm text-center transition-colors flex items-center justify-center gap-1 ${
              showStatusFilter === 'active'
                ? 'bg-emerald-600 text-white'
                : `${styles.inputBg} ${styles.cardTextMuted} hover:bg-emerald-600/20`
            }`}
          >
            <span className="w-1.5 h-1.5 rounded-full bg-emerald-400" />
            {statusCounts.active}
          </button>
          <button type="button"
            onClick={() => setShowStatusFilter('development')}
            className={`flex-1 py-0.5 rounded-sm text-center transition-colors flex items-center justify-center gap-1 ${
              showStatusFilter === 'development'
                ? 'bg-amber-600 text-white'
                : `${styles.inputBg} ${styles.cardTextMuted} hover:bg-amber-600/20`
            }`}
          >
            <span className="w-1.5 h-1.5 rounded-full bg-amber-400" />
            {statusCounts.dev}
          </button>
        </div>
      </div>

      {/* Chatbots list — 内置/自建分组（组可折叠；搜索命中时两组同时过滤）
          容器须为 flex 列，内置组头才能用 mt-auto 贴底对齐 */}
      <div ref={listRef} className="flex-1 overflow-y-auto p-2 flex flex-col gap-1">
        {filteredAgents.length === 0 ? (
          <div className={`p-4 text-center text-[10px] ${styles.cardTextMuted}`}>
            <Icon name="SearchX" size={14} className="mx-auto mb-1 opacity-40" />
            <p>{t('aiworkbench.chatbot.agentSelectorNoMatch')}</p>
            {searchQuery && (
              <button type="button"
                onClick={() => setSearchQuery('')}
                className={`mt-1 ${styles.accentText} font-bold`}
              >
                {t('aiworkbench.chatbot.agentSelectorClearSearch')}
              </button>
            )}
          </div>
        ) : grouped ? (
          <>
            {/* 我的智能体在上（日常操作对象），内置智能体组头沉底对齐 */}
            {customAgents.length > 0 && (
              <div className="space-y-1">
                {renderGroupHeader('custom', t('aiworkbench.chatbot.agentSelectorGroupCustom'), customAgents.length)}
                {collapsedGroups.custom !== true && renderAgentList(customAgents, 0)}
              </div>
            )}
            {customAgents.length === 0 && !searchQuery && (
              <p className={`px-2 pb-1 text-[9px] ${styles.cardTextMuted} italic`}>
                {t('aiworkbench.chatbot.agentSelectorCustomEmpty')}
              </p>
            )}
            {builtinAgents.length > 0 && (
              <div className="space-y-1 mt-auto pt-1">
                {renderGroupHeader('builtin', t('aiworkbench.chatbot.agentSelectorGroupBuiltin'), builtinAgents.length)}
                {!collapsedGroups.builtin && renderAgentList(builtinAgents, customAgents.length)}
              </div>
            )}
          </>
        ) : (
          renderAgentList(filteredAgents, 0)
        )}
      </div>

      {/* Workspace Footer Info */}
      <div className={`p-3 border-t ${styles.cardBorder} ${styles.inputBg} text-[9px] ${styles.cardTextMuted} leading-normal font-sans`}>
        <div className={`flex items-center gap-1.5 font-bold ${styles.cardTextMuted} mb-1`}>
          <Icon name="ShieldCheck" size={11} className="text-emerald-500" />
          <span>Sovereign Chatbot Agent</span>
        </div>
        <p>{t('aiworkbench.chatbot.agentSelectorFooterDesc')}</p>
        <p className={`mt-1 text-[8px] ${styles.cardTextMuted}`}>
          {t('aiworkbench.chatbot.agentSelectorShortcuts')}
        </p>
      </div>
    </div>
  );
}
