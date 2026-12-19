/**
 * PMO-D Batch 1 — KnowledgeView（F1 侧栏导航重构）。
 *
 * 2026-12-18 知识工作台重组（6 平铺页）：
 * - 主侧栏：取消四业务分组，6 平铺 Page：知识总览/资产目录/知识图谱/企业知识库/规则中心/认知资产
 * - 抽取与治理去页化：ExtractionPage → graph 页内「抽取与同步」段；GovernPage 撤除
 *   （资产目录 Tab → AssetListPage；候选评审已在 CognitiveAssetPage）
 * - 旧深链兼容：?page=extract → graph、?page=govern → overview（不出现 404）
 * - 旧 Tab 深链（?tab=xxx）：仅 engine_config 保留渲染；其余统一 warn banner + 回总览
 * - 主题守护 §4.1：0 硬编码色值；i18n §4.3：0 硬编码中文
 *
 * 铁律 §4.6 ≤ 800 行。
 */
import React, { useCallback } from 'react';
import { useSearchParams } from 'react-router-dom';
import type { LucideIcon } from 'lucide-react';
import { AlertTriangle, ArrowLeft, Settings } from 'lucide-react';
import { useTheme } from '../components/ThemeContext';
import { useLanguage } from '../components/LanguageContext';
import {
  type ActivePage,
  ACTIVE_PAGES,
  LEGACY_PAGE_REDIRECTS,
  ACTIVE_PAGE_I18N_KEYS,
  ACTIVE_PAGE_ICONS,
} from './knowledge/typesAndConstants';
import OverviewPage from './knowledge/pages/OverviewPage';
import AssetListPage from './knowledge/pages/AssetListPage';
import GraphWorkbenchPage from './knowledge/pages/GraphWorkbenchPage';
import WikiPage from './knowledge/pages/WikiPage';
import RulesPage from './knowledge/pages/RulesPage';
import CognitiveAssetPage from './knowledge/pages/CognitiveAssetPage';
import EngineConfigTab from './knowledge/tabs/EngineConfigTab';

type PageOrTabComponent = React.ComponentType<{ showToast?: unknown }>;

// ── 6 平铺 Page → React 组件（graph = 三段式外壳：抽取与同步/图谱浏览/质量检查） ──
const PAGE_COMPONENTS: Record<ActivePage, PageOrTabComponent> = {
  overview: OverviewPage,
  assets: AssetListPage,
  graph: GraphWorkbenchPage,
  wiki: WikiPage,
  rules: RulesPage,
  cognitive_asset: CognitiveAssetPage,
};

interface KnowledgeViewProps {
  onBack?: () => void;
}

/** 解析当前路由：page（含旧页兜底）> 引擎配置 tab > 默认 overview */
function parseRoute(search: string): { kind: 'page' | 'engine_config' | 'legacy_tab'; id: string } {
  const sp = new URLSearchParams(search);
  const page = sp.get('page') || '';
  const tab = sp.get('tab') || '';
  if (ACTIVE_PAGES.includes(page as ActivePage)) return { kind: 'page', id: page };
  if (page && LEGACY_PAGE_REDIRECTS[page]) return { kind: 'page', id: LEGACY_PAGE_REDIRECTS[page] };
  if (tab === 'engine_config') return { kind: 'engine_config', id: tab };
  if (tab) return { kind: 'legacy_tab', id: tab };
  return { kind: 'page', id: 'overview' };
}

export default function KnowledgeView({ onBack }: KnowledgeViewProps) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [searchParams, setSearchParams] = useSearchParams();
  const route = parseRoute(searchParams.toString());

  const activePage: ActivePage = (route.kind === 'page' ? route.id : 'overview') as ActivePage;

  /** 主侧栏页切换：?page=<id> */
  const navigateToPage = useCallback((id: ActivePage) => {
    setSearchParams(params => {
      params.set('page', id);
      params.delete('tab');
      return params;
    }, { replace: false });
  }, [setSearchParams]);

  /** 旧 Tab 深链 warn banner — 关闭回总览 */
  const dismissBanner = useCallback(() => {
    setSearchParams(params => {
      params.delete('tab');
      params.set('page', 'overview');
      return params;
    });
  }, [setSearchParams]);

  // ── 主区渲染 ───────────────────────────────────────────────
  let mainContent: React.ReactNode;
  if (route.kind === 'page') {
    const Comp = PAGE_COMPONENTS[activePage] ?? OverviewPage;
    mainContent = <Comp />;
  } else if (route.kind === 'engine_config') {
    mainContent = <EngineConfigTab />;
  } else {
    // 旧 Tab 深链已下线：横幅提示 + 渲染总览页能力
    mainContent = <OverviewPage />;
  }

  const PageIcon = ACTIVE_PAGE_ICONS[activePage];

  /** 侧栏底部——引擎配置 */
  const navigateToEngineConfig = useCallback(() => {
    setSearchParams(params => {
      params.set('tab', 'engine_config');
      params.delete('page');
      return params;
    });
  }, [setSearchParams]);

  const navItemClass = (isActive: boolean) =>
    `w-full flex items-center gap-2.5 px-3 py-2 text-xs rounded-md transition-all font-semibold border-l-2 ${
      isActive
        ? `${styles.sidebarActiveBg} ${styles.sidebarActiveText} ${styles.accentBorder} font-extrabold shadow-sm`
        : `border-transparent ${styles.cardTextMuted} hover:opacity-80`
    }`;

  const sectionLabelClass = `px-3 pt-3 pb-1 text-[10px] font-bold uppercase tracking-wider ${styles.cardTextMuted}`;

  const renderPageNav = (item: ActivePage, isActive: boolean, Icon: LucideIcon) => (
    <button type="button"
      key={item}
      onClick={() => navigateToPage(item)}
      className={navItemClass(isActive)}
    >
      <Icon className={`w-3.5 h-3.5 flex-shrink-0 ${isActive ? styles.accentText : ''}`} />
      <span className="truncate">{t(ACTIVE_PAGE_I18N_KEYS[item])}</span>
    </button>
  );

  const legacyBanner = route.kind === 'legacy_tab' && (
    <div className={`flex items-center gap-3 px-4 py-2 border-b text-xs flex-shrink-0 ${styles.warningBg} ${styles.warningText} ${styles.warningBorder}`}>
      <AlertTriangle className="w-3.5 h-3.5 flex-shrink-0" />
      <span className="flex-1">
        {t('knowledge.tab.deprecated_banner', { tab: route.id })}
      </span>
      <button
        type="button"
        onClick={dismissBanner}
        className={`px-2 py-0.5 rounded border text-[10px] font-medium cursor-pointer ${styles.warningBorder} ${styles.warningText}`}
      >
        {t('knowledge.tab.deprecated_banner_back')}
      </button>
    </div>
  );

  return (
    <div className={`flex-1 min-h-0 flex flex-col ${styles.appBg} ${styles.appText}`}>
      {/* ── Desktop: left sidebar (md+) ─────────────────────────────── */}
      <div className="hidden md:flex flex-1 min-h-0">
        <aside className={`w-64 flex-shrink-0 ${styles.sidebarBg} ${styles.sidebarBorder} border-r flex flex-col h-full select-none text-xs`}>
          {/* Header */}
          <div className={`p-3 flex items-center gap-2 border-b ${styles.sidebarBorder} ${styles.cardBg}`}>
            <button type="button"
              onClick={onBack}
              className={`p-1 rounded hover:opacity-70 cursor-pointer ${styles.cardTextMuted}`}
              aria-label={t('knowledge.back')}
            >
              <ArrowLeft className="w-4 h-4" />
            </button>
            <div className="min-w-0">
              <div className={`font-semibold text-sm leading-tight ${styles.cardText}`}>
                <span className="tracking-[0.2em] uppercase">{t('knowledge.navigation.title')}</span>
              </div>
              <div className={`text-[10px] font-mono tracking-wider uppercase ${styles.cardTextMuted}`}>
                {t('knowledge.navigation.subtitle')}
              </div>
            </div>
          </div>

          {/* 6 平铺页（四类知识为入口，2026-12-18 重组：取消业务分组） */}
          <div className="flex-1 overflow-y-auto py-2 px-2 space-y-1">
            {ACTIVE_PAGES.map(page => {
              const isActive = activePage === page && route.kind === 'page';
              return renderPageNav(page, isActive, ACTIVE_PAGE_ICONS[page]);
            })}
          </div>

          {/* 侧栏底部：引擎配置 */}
          <div className={`px-2 pb-2 pt-1 border-t ${styles.cardBorder}`}>
            <div className={sectionLabelClass}>
              {t('knowledge.nav.section_config')}
            </div>
            <button type="button"
              onClick={navigateToEngineConfig}
              className={navItemClass(route.kind === 'engine_config')}
            >
              <Settings className="w-3.5 h-3.5 flex-shrink-0" />
              <span className="truncate">{t('knowledge.nav.page_engine_config')}</span>
            </button>
          </div>

          {/* 底部状态 */}
          <div className={`p-4 border-t ${styles.cardBorder} ${styles.cardBg} text-[10px] ${styles.cardTextMuted}`}>
            <div className={`flex items-center gap-1.5 font-semibold ${styles.cardText}`}>
              <span className={styles.successText}>●</span>
              <span>{t('knowledge.engine')}</span>
            </div>
          </div>
        </aside>

        <main className="flex-1 flex flex-col overflow-hidden min-w-0">
          {/* Top bar — 面包屑 */}
          <div className={`flex-shrink-0 flex items-center justify-between px-4 py-1.5 border-b ${styles.cardBorder} ${styles.cardBg}`}>
            <div className={`flex items-center gap-2 text-xs ${styles.cardText}`}>
              <PageIcon className={`w-3.5 h-3.5 ${styles.accentText}`} />
              <span className="font-medium opacity-70">ECOS</span>
              <span className="text-xs opacity-50">/</span>
              <span className="font-semibold">
                {route.kind === 'engine_config'
                  ? t('knowledge.nav.page_engine_config')
                  : t(ACTIVE_PAGE_I18N_KEYS[activePage])}
              </span>
            </div>
            <div className={`text-[10px] font-mono tracking-wider uppercase ${styles.cardTextMuted}`}>
              {t('knowledge.nav.updated_tag')}
            </div>
          </div>

          {legacyBanner}

          {/* Body */}
          <div className="flex-1 flex flex-col min-h-0 overflow-y-auto p-3">
            {mainContent}
          </div>
        </main>
      </div>

      {/* ── Mobile: horizontal scroll tab bar (below md) ───────────────── */}
      <div className="md:hidden flex flex-col h-full min-h-0">
        <div className={`flex-shrink-0 flex items-center gap-2 px-4 py-2 border-b ${styles.cardBorder} ${styles.cardBg}`}>
          <button type="button"
            onClick={onBack}
            className={`p-1 rounded hover:opacity-70 cursor-pointer ${styles.cardTextMuted}`}
            aria-label={t('knowledge.back')}
          >
            <ArrowLeft className="w-4 h-4" />
          </button>
          <div className={`font-semibold text-sm leading-tight ${styles.cardText}`}>
            <span className="tracking-[0.2em] uppercase">{t('knowledge.navigation.title')}</span>
          </div>
        </div>

        <div className={`flex-shrink-0 border-b overflow-x-auto whitespace-nowrap px-1 ${styles.cardBorder} ${styles.cardBg}`}>
          <div className="flex flex-nowrap gap-0.5 items-end pt-2">
            {ACTIVE_PAGES.map(page => {
              const isActive = activePage === page && route.kind === 'page';
              const Icon = ACTIVE_PAGE_ICONS[page];
              return (
                <button type="button"
                  key={page}
                  onClick={() => navigateToPage(page)}
                  className={`h-9 px-3 rounded-t-md border-t-2 flex items-center gap-2 text-xs font-medium whitespace-nowrap shrink-0 cursor-pointer transition ${
                    isActive
                      ? `border-t-current ${styles.sidebarActiveBg} ${styles.sidebarActiveText} font-bold`
                      : `border-transparent opacity-70 hover:opacity-100 ${styles.sidebarText}`
                  }`}
                >
                  <Icon className="w-3.5 h-3.5 shrink-0" />
                  {t(ACTIVE_PAGE_I18N_KEYS[page])}
                </button>
              );
            })}
            <button type="button"
              onClick={navigateToEngineConfig}
              className={`h-9 px-3 rounded-t-md border-t-2 flex items-center gap-2 text-xs font-medium whitespace-nowrap shrink-0 cursor-pointer transition ${
                route.kind === 'engine_config'
                  ? `border-t-current ${styles.sidebarActiveBg} ${styles.sidebarActiveText} font-bold`
                  : `border-transparent opacity-70 hover:opacity-100 ${styles.sidebarText}`
              }`}
            >
              <Settings className="w-3.5 h-3.5 shrink-0" />
              {t('knowledge.nav.page_engine_config')}
            </button>
          </div>
        </div>

        {legacyBanner}

        <main className="flex-1 flex flex-col overflow-hidden w-full min-w-0">
          <div className="flex-1 flex flex-col min-h-0 overflow-y-auto p-3">
            {mainContent}
          </div>
        </main>
      </div>
    </div>
  );
}
