/**
 * 场景定义页（2026-12-07 交互重构批）——从 431 行单列长表单重构为「三区连续编辑 + 粘性步骤轨」。
 *
 * <p>设计问题（重构前实测）：</p>
 * <ol>
 *   <li>基本信息/八组绑定/版本发布平铺成一列，滚动 400+ 行无定位锚点；</li>
 *   <li>保存与发布按钮沉在页面最底，改完上面的字段要回滚全页才能提交；</li>
 *   <li>「还差什么才能发布」完全隐含——用户只能点发布后从报错里猜。</li>
 * </ol>
 *
 * <p>重构后结构：粘性步骤轨（三区锚点 + 就绪清单 + 常驻保存/发布）
 * → 区1 目标与范围 → 区2 资源装配（三层聚类）→ 区3 版本与发布。</p>
 *
 * <p><b>不做分步向导</b>：三区为连续滚动，"跳转"只是锚点滚动，全部控件始终挂载——
 * 保证 E2E 选择器契约（组名 aria-label、保存/发布按钮名）与跨区对照阅读都不受破坏。</p>
 */
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ChevronDown, ChevronUp, GitBranch, Save, Send, Workflow } from 'lucide-react';
import { useLanguage } from '../../../../components/LanguageContext';
import { useTheme } from '../../../../components/ThemeContext';
import { useMediaQuery } from '../../../../hooks/useMediaQuery';
import type { DefinitionVO, DefinitionVersionVO } from '../../../../services/scenarioDefinitionClient';
import { saveScenarioDefinition, publishScenarioDefinition } from '../../../../services/scenarioDefinitionClient';
import { showToastGlobal } from '../../../../components/common/Toast';
import ScenarioContextBuilder from './ScenarioContextBuilder';
import { loadBindingOptions, type BindingGroupKey, type BindingOptionsState } from './bindingOptions';
import DefinitionAssetsSection from './DefinitionAssetsSection';
import DefinitionGoalSection from './DefinitionGoalSection';
import DefinitionWizardNav, { type DefZoneKey, type ReadinessItem } from './DefinitionWizardNav';
import AssetPickerDialog from './AssetPickerDialog';
import AssetPreviewDrawer from './AssetPreviewDrawer';

interface Props {
  scenarioId: string;
  definition: DefinitionVO | null;
  onSaved: (d: DefinitionVO) => void;
  onPublished: (d: DefinitionVO) => void;
}

/**
 * 场景定义页的绑定分组（2026-11-26 批次 H：恢复「智能体」绑定）。
 *
 * <p>执行载体三选一需要场景侧能声明可用的编排与智能体；仍保留 securityPolicies / interfaces
 * 的后端枚举（历史数据可读），但前端不提供入口。规则集与知识资产绑定见批次 E。</p>
 */
const GROUPS: Array<{ key: BindingGroupKey; labelKey: string; hintKey: string }> = [
  { key: 'datasets', labelKey: 'workspace.def.data.datasets', hintKey: 'workspace.def.data.datasetsHint' },
  { key: 'objectTypes', labelKey: 'workspace.def.data.objects', hintKey: 'workspace.def.data.objectsHint' },
  { key: 'knowledgeBases', labelKey: 'workspace.def.knowledge.bases', hintKey: 'workspace.def.knowledge.basesHint' },
  { key: 'knowledgeArticles', labelKey: 'workspace.def.knowledge.articles', hintKey: 'workspace.def.knowledge.articlesHint' },
  { key: 'cognitiveAssets', labelKey: 'workspace.def.knowledge.cognitive', hintKey: 'workspace.def.knowledge.cognitiveHint' },
  { key: 'ruleSets', labelKey: 'workspace.def.knowledge.rules', hintKey: 'workspace.def.knowledge.rulesHint' },
  { key: 'pipelines', labelKey: 'workspace.def.capability.pipelines', hintKey: 'workspace.def.capability.pipelinesHint' },
  { key: 'aiAgents', labelKey: 'workspace.def.capability.agents', hintKey: 'workspace.def.capability.agentsHint' },
];

function safeMap(def: DefinitionVO | null): Record<string, string[]> {
  return (def?.bindings ?? {}) as Record<string, string[]>;
}

/**
 * 上游缺失边 → 「去修复」目标页（2026-12-07 A 批，纯前端映射）。
 * 词表来源（实读后端 `ScenarioBindingLinkService.ALLOWED_LINK_TYPES`）：
 * MAPPING / EXTRACTION / COGNITION / GOVERN / EXPOSE 五值。
 * 保守原则：只给有真实修复页的三型映射，GOVERN/EXPOSE 及未知值一律不渲染链接（禁猜）。
 */
const UPSTREAM_FIX_ROUTES: Record<string, { route: string; focus: BindingGroupKey }> = {
  MAPPING: { route: '/ontology_workbench?view=object', focus: 'datasets' }, // 数据↔本体映射：本体台对象视图
  EXTRACTION: { route: '/knowledge_view?page=govern', focus: 'knowledgeBases' }, // 本体→知识抽取：知识台治理页
  COGNITION: { route: '/ai-workbench?tab=chatbotStudio', focus: 'aiAgents' }, // 知识→智能体：AI 台智能体页
};

/** 分组 key → 后端 BindingType 八值（与 ScenarioService.BINDING_ENDPOINTS 逐字对齐）。 */
const BINDING_TYPE_BY_GROUP: Record<BindingGroupKey, string> = {
  datasets: 'DATASET',
  objectTypes: 'OBJECT_TYPE',
  knowledgeBases: 'KNOWLEDGE_BASE',
  knowledgeArticles: 'KNOWLEDGE_ARTICLE',
  cognitiveAssets: 'COGNITIVE_ASSET',
  ruleSets: 'RULE_SET',
  pipelines: 'PIPELINE',
  aiAgents: 'AI_AGENT',
  securityPolicies: 'SECURITY_POLICY',
  interfaces: 'INTERFACE',
};

/**
 * 后端承认的全部八类绑定（= BINDING_TYPE_BY_GROUP 的键集）。用于保存时全量回传，
 * 保证「UI 不提供入口」不等于「把已存数据清空」。
 */
const ALL_GROUP_KEYS: BindingGroupKey[] = [
  'datasets', 'objectTypes', 'knowledgeBases', 'knowledgeArticles', 'cognitiveAssets', 'ruleSets',
  'pipelines', 'aiAgents', 'securityPolicies', 'interfaces',
];

function emptyBindingState(): Record<BindingGroupKey, string[]> {
  return {
    datasets: [],
    objectTypes: [],
    knowledgeBases: [],
    knowledgeArticles: [],
    cognitiveAssets: [],
    ruleSets: [],
    pipelines: [],
    aiAgents: [],
    securityPolicies: [],
    interfaces: [],
  };
}

function scenarioField(def: DefinitionVO | null, key: string): string {
  const v = def?.scenario?.[key];
  return v == null ? '' : String(v);
}

export default function DefinitionTab({ scenarioId, definition, onSaved, onPublished }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const isMobile = useMediaQuery('(max-width: 767px)');

  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [businessGoal, setBusinessGoal] = useState('');
  const [department, setDepartment] = useState('');
  const [priority, setPriority] = useState('MEDIUM');
  const [budget, setBudget] = useState('');
  /** 成功标准（一行一条）：发布校验与上下文 gap 生成的输入。 */
  const [criteriaText, setCriteriaText] = useState('');
  const [saving, setSaving] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [showVersions, setShowVersions] = useState(false);
  /** 绑定编辑态：与 definition 同步，保存时随定义一并提交（PUT 全量替换语义）。 */
  const [bindingState, setBindingState] = useState<Record<BindingGroupKey, string[]>>(emptyBindingState);
  /** 当前打开选择器的分组（null=未打开）。 */
  const [pickerGroup, setPickerGroup] = useState<BindingGroupKey | null>(null);
  /** 只读预览目标（分组+资产 id；null=未打开）。 */
  const [preview, setPreview] = useState<{ group: BindingGroupKey; value: string } | null>(null);
  /** 2026-12-07 重构批：步骤轨当前所在区（滚动联动）。 */
  const [activeZone, setActiveZone] = useState<DefZoneKey>('goal');
  const rootRef = useRef<HTMLDivElement>(null);

  /**
   * 八类绑定候选清单（方案 A：下拉选择取代「凭记忆手输 ID」）。
   * 全部取真实端点；某类无数据/无端点时如实给 emptyReason，不造演示项。
   */
  const [options, setOptions] = useState<Record<BindingGroupKey, BindingOptionsState> | null>(null);
  const [optionsLoading, setOptionsLoading] = useState(false);

  const reloadOptions = useCallback(() => {
    let cancelled = false;
    setOptionsLoading(true);
    loadBindingOptions(true)
      .then((next) => { if (!cancelled) setOptions(next); })
      .finally(() => { if (!cancelled) setOptionsLoading(false); });
    return () => { cancelled = true; };
  }, []);

  useEffect(() => reloadOptions(), [reloadOptions]);

  useEffect(() => {
    setName(scenarioField(definition, 'name'));
    setDescription(scenarioField(definition, 'description'));
    setBusinessGoal(scenarioField(definition, 'businessGoal'));
    setDepartment(scenarioField(definition, 'department'));
    setPriority(scenarioField(definition, 'priority') || 'MEDIUM');
    setBudget(scenarioField(definition, 'budget'));
    // 成功标准来自当前定义版本（无版本时为空）
    const versions = definition?.versions ?? [];
    const draft = versions.filter((v) => String(v.status).toUpperCase() === 'DRAFT');
    const pool = draft.length > 0 ? draft : versions;
    const latest = pool.length > 0 ? pool.reduce((a, b) => (b.version > a.version ? b : a)) : null;
    const crit = latest?.successCriteria;
    setCriteriaText(Array.isArray(crit) ? crit.join('\n') : '');
  }, [definition]);

  // 绑定回填：definition 变化（首次加载 / 保存回读 / 发布回读）时重置编辑态。
  // 保存回读是服务端真实结果，重置不会丢失用户输入（保存时已提交）。
  useEffect(() => {
    const map = safeMap(definition);
    const next = emptyBindingState();
    GROUPS.forEach((g) => {
      next[g.key] = Array.isArray(map[g.key]) ? [...map[g.key]] : [];
    });
    setBindingState(next);
  }, [definition]);

  const versions = useMemo(() => definition?.versions ?? [], [definition]);
  const currentVersion = definition?.currentVersion ?? null;
  const upstream = definition?.upstream;
  const missing = upstream?.missingEdges ?? [];

  const totalBound = useMemo(
    () => GROUPS.reduce((n, g) => n + (bindingState[g.key]?.length ?? 0), 0),
    [bindingState],
  );
  const criteriaCount = useMemo(
    () => criteriaText.split('\n').map((s) => s.trim()).filter(Boolean).length,
    [criteriaText],
  );

  /**
   * 发布就绪清单。阻断项刻意只保留「名称必填」（后端发布并不要求成功标准/绑定，
   * 若在前端硬拦会破坏正式演练 E2E 的 200 断言）；其余为建议项。
   */
  const readiness: ReadinessItem[] = useMemo(() => [
    { key: 'name', labelKey: 'workspace.def.readiness.name', done: name.trim().length > 0, blocking: true },
    { key: 'criteria', labelKey: 'workspace.def.readiness.criteria', done: criteriaCount > 0, blocking: false },
    { key: 'assets', labelKey: 'workspace.def.readiness.assets', done: totalBound > 0, blocking: false },
    { key: 'upstream', labelKey: 'workspace.def.readiness.upstream', done: missing.length === 0, blocking: false },
  ], [name, criteriaCount, totalBound, missing.length]);

  // 滚动联动：区头进入视口上部 → 高亮对应步骤（只读观察，不劫持滚动）
  useEffect(() => {
    const root = rootRef.current?.closest('[data-l2-scroll]') as Element | null;
    const sections = (['goal', 'assets', 'publish'] as DefZoneKey[])
      .map((z) => document.getElementById(`def-zone-${z}`))
      .filter(Boolean) as HTMLElement[];
    if (sections.length === 0) return;
    const io = new IntersectionObserver(
      (entries) => {
        const visible = entries.filter((e) => e.isIntersecting);
        if (visible.length === 0) return;
        const topMost = visible.reduce((a, b) => (a.boundingClientRect.top <= b.boundingClientRect.top ? a : b));
        const zone = (topMost.target.id || '').replace('def-zone-', '') as DefZoneKey;
        if (zone) setActiveZone(zone);
      },
      { root, rootMargin: '-80px 0px -60% 0px', threshold: 0 },
    );
    sections.forEach((s) => io.observe(s));
    return () => io.disconnect();
  }, []);

  const jumpToZone = (zone: DefZoneKey) => {
    setActiveZone(zone);
    document.getElementById(`def-zone-${zone}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  };

  /** 选择器确认即入绑定（同值幂等，禁重复）。 */
  const addBinding = (key: BindingGroupKey, value: string) => {
    const raw = value.trim();
    if (!raw) return;
    setBindingState((prev) => {
      if (prev[key].includes(raw)) return prev;
      return { ...prev, [key]: [...prev[key], raw] };
    });
  };

  const removeBinding = (key: BindingGroupKey, target: string) => {
    setBindingState((prev) => ({ ...prev, [key]: prev[key].filter((x) => x !== target) }));
  };

  /**
   * 定义保存体（Publish 前也复用：避免「改完绑定直接发布」丢失改动）。
   *
   * <p><b>必须提交全部八类绑定</b>（不只是可编辑的八类入口组）：后端 `bindings` 是全量替换语义，
   * 只提交 GROUPS 会把 securityPolicies/interfaces 历史绑定静默清空——
   * 那是数据丢失而非「移除入口」。UI 不提供这两类的编辑入口，但它们已存的值
   * 原样带回，保证「移除入口」不等于「删数据」。</p>
   */
  const buildPayload = () => ({
    name: name.trim(),
    description: description.trim() || undefined,
    businessGoal: businessGoal.trim() || undefined,
    department: department.trim() || undefined,
    priority,
    budget: budget.trim() || undefined,
    successCriteria: criteriaText.split('\n').map((s) => s.trim()).filter(Boolean),
    bindings: ALL_GROUP_KEYS.flatMap((key) =>
      (bindingState[key] ?? []).map((target) => ({
        bindingType: BINDING_TYPE_BY_GROUP[key],
        targetRef: target,
        targetId: target,
      })),
    ),
  });

  const save = async () => {
    setSaving(true);
    try {
      const result = await saveScenarioDefinition(scenarioId, buildPayload());
      onSaved(result);
      showToastGlobal('success', t('workspace.def.save_ok'));
    } catch (e) {
      showToastGlobal('error', e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  };

  const publish = async () => {
    setPublishing(true);
    try {
      // 先落盘再发布：发布端点只推进蓝图状态机，不写场景字段与绑定
      const saved = await saveScenarioDefinition(scenarioId, buildPayload());
      onSaved(saved);
      const result = await publishScenarioDefinition(scenarioId, { approvalRequired: false });
      onPublished(result);
      showToastGlobal('success', t('workspace.def.publish_ok', { version: result.releasedVersion ?? '' }));
    } catch (e) {
      showToastGlobal('error', e instanceof Error ? e.message : String(e));
    } finally {
      setPublishing(false);
    }
  };

  return (
    <div ref={rootRef} className="p-4 space-y-4">
      {/* 页头：标题 + 场景上下文构建（构建场景运行所需上下文包） */}
      <div className="flex items-center justify-between gap-2 flex-wrap">
        <h2 className={`text-sm font-extrabold ${styles.cardText}`}>{t('workspace.def.title')}</h2>
        <ScenarioContextBuilder scenarioId={scenarioId} definition={definition} />
      </div>

      {/* 粘性步骤轨：三区锚点 + 就绪清单 + 常驻保存/发布（重构批核心） */}
      <DefinitionWizardNav
        activeZone={activeZone}
        readiness={readiness}
        bindingCount={totalBound}
        saving={saving}
        publishing={publishing}
        onJump={jumpToZone}
        onSave={save}
        onPublish={publish}
      />

      {/* 区 1：目标与范围 */}
      <DefinitionGoalSection
        isMobile={isMobile}
        name={name}
        department={department}
        businessGoal={businessGoal}
        priority={priority}
        description={description}
        criteriaText={criteriaText}
        onChange={{
          name: setName,
          department: setDepartment,
          businessGoal: setBusinessGoal,
          priority: setPriority,
          description: setDescription,
          criteriaText: setCriteriaText,
        }}
      />

      {/* 区 2：资源装配（三层聚类 + 上游缺口先行） */}
      <DefinitionAssetsSection
        scenarioId={scenarioId}
        groups={GROUPS}
        bindingState={bindingState}
        options={options}
        optionsLoading={optionsLoading}
        missing={missing}
        fixRoutes={UPSTREAM_FIX_ROUTES}
        onOpenPicker={setPickerGroup}
        onReload={reloadOptions}
        onRemove={removeBinding}
        onPreview={(group, value) => setPreview({ group, value })}
      />

      {/* 区 3：版本与发布 */}
      <section id="def-zone-publish" className={`${styles.cardBg} border ${styles.cardBorder} rounded-lg p-4 scroll-mt-24`}>
        <div className="flex items-center justify-between mb-3">
          <h3 className={`text-sm font-bold ${styles.cardText}`}>{t('workspace.def.version.title')}</h3>
          <button
            type="button"
            onClick={() => setShowVersions((v) => !v)}
            className={`text-xs ${styles.cardTextMuted} inline-flex items-center gap-1`}
          >
            {showVersions ? <ChevronUp size={12} /> : <ChevronDown size={12} />}
            {t('workspace.def.version.toggle')}
          </button>
        </div>
        <div className="flex items-center gap-3 text-xs">
          <GitBranch size={14} className={styles.cardTextMuted} />
          <span className={styles.cardTextMuted}>{t('workspace.def.version.current')}：</span>
          <span className={`font-mono ${styles.cardText}`}>{currentVersion ?? t('workspace.def.version.none')}</span>
        </div>
        {showVersions && (
          <ul className="mt-3 space-y-2">
            {versions.map((v: DefinitionVersionVO) => (
              <li key={v.id} className={`border ${styles.cardBorder} rounded p-2 text-xs ${styles.cardText}`}>
                <div className="flex items-center justify-between">
                  <span className="font-mono">v{v.version}</span>
                  <span className={`text-[10px] px-1.5 py-0.5 rounded border ${styles.cardBorder} ${styles.cardTextMuted}`}>{v.status}</span>
                </div>
                <p className={`mt-1 ${styles.cardTextMuted}`}>{v.goalStatement ?? ''}</p>
                <p className={`mt-1 text-[10px] ${styles.cardTextMuted}`}>{v.releasedTime ?? ''}</p>
              </li>
            ))}
          </ul>
        )}
        <div className="flex gap-2 mt-4">
          <button
            type="button"
            disabled={saving || publishing}
            onClick={save}
            className={`inline-flex items-center gap-1 px-3 py-1.5 rounded border text-xs font-bold cursor-pointer ${styles.cardBg} ${styles.cardText} ${styles.cardBorder}`}
          >
            <Save size={12} />
            {saving ? t('workspace.def.saving') : t('workspace.def.save')}
          </button>
          <button
            type="button"
            disabled={saving || publishing}
            onClick={publish}
            className={`inline-flex items-center gap-1 px-3 py-1.5 rounded border text-xs font-bold cursor-pointer ${styles.accentBg} ${styles.accentSolidText} ${styles.accentBorder}`}
          >
            <Send size={12} />
            {publishing ? t('workspace.def.publishing') : t('workspace.def.publish')}
          </button>
        </div>
        <p className={`mt-2 text-[11px] ${styles.cardTextMuted}`}>
          <Workflow size={12} className="inline mr-1" />
          {t('workspace.def.publish_hint')}
        </p>
      </section>

      {/* 资产选择器（打开时挂载；候选来自 loadBindingOptions 单源） */}
      {pickerGroup && (() => {
        const g = GROUPS.find((x) => x.key === pickerGroup);
        return (
          <AssetPickerDialog
            open
            group={pickerGroup}
            title={g ? t(g.labelKey) : pickerGroup}
            scenarioId={scenarioId}
            options={options?.[pickerGroup]}
            excludeValues={bindingState[pickerGroup] ?? []}
            fullScreen={isMobile}
            onClose={() => setPickerGroup(null)}
            onPick={(value) => { addBinding(pickerGroup, value); setPreview({ group: pickerGroup, value }); }}
            onReload={reloadOptions}
          />
        );
      })()}

      {/* 已绑定资产只读预览（数据/本体真实详情；其余诚实降级+深链） */}
      {preview && (
        <AssetPreviewDrawer
          group={preview.group}
          value={preview.value}
          scenarioId={scenarioId}
          onClose={() => setPreview(null)}
        />
      )}
    </div>
  );
}
