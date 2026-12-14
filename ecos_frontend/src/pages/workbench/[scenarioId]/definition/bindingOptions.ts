/**
 * 场景定义页绑定候选清单加载器（方案 A：把「手输资源 ID」换成真实下拉选择）。
 *
 * <p>设计口径：
 * <ul>
 *   <li><b>零新增 URL 站点</b>：八类候选全部复用既有导出函数/常量，本文件不自拼
 *       任何 `API_BASE` 派生串——URL 单源棘轮（urlFamilyDualFormRatchet）计数不受影响。</li>
 *   <li><b>真值优先、空即空</b>：每类只取服务端真实返回；后端无此资源时给 items=[] 与
 *       可读原因（reason），绝不造演示项。</li>
 *   <li><b>独立失败</b>：八类并行加载、各自 catch，一类挂掉不拖垮其余（Promise.allSettled）。</li>
 * </ul>
 *
 * <p>取值口径（与后端消费端对齐）：
 * <ul>
 *   <li>datasets → `resource_id`（ScenarioService 运行分析按此解析 DW 资源）</li>
 *   <li>objectTypes → 本体实体 **id**（如 ent003，非 code）。后端 Context Builder 的 ONTOLOGY
 *       reader 读 `/api/v1/ecos/ontologies/entities/{id}`，传 code 实测 404，
 *       故绑定一律存 id，label 显示 name、hint 附 code 供人辨认</li>
 *   <li>knowledgeBases → KB `id`</li>
 *   <li>pipelines → 编排 `id`（AipPipelineRunClient 直接以 target_id 调 /aip/pipelines/{id}/execute）</li>
 *   <li>aiAgents → 智能体 `id`</li>
 *   <li>securityPolicies → 护栏策略 `id`</li>
 *   <li>ruleSets / interfaces → 后端当前无列表端点，返回空 + 原因</li>
 * </ul>
 */
import { fetchDwDatasets } from '../../../../services/ontology/ontologyMappingApi';
import { fetchOntologyDataObjects } from '../../../../services/ontology/ontologyDataApi';
import { fetchKnowledgeBases } from '../../../../services/agentConfig';
import { fetchPipelineDefinitions, fetchManagedAgents } from '../../../aiworkbench/api';
import { fetchGuardrailPolicies } from '../../../../services/cognitiveEngineApi';
import { fetchScenarioRuleOptions } from '../../../../services/scenarioRulesClient';
import {
  fetchCognitiveAssetOptions,
  fetchKnowledgeArticleOptions,
} from '../../../../services/scenarioContextAssetsClient';

export type BindingGroupKey =
  | 'datasets'
  | 'objectTypes'
  | 'knowledgeBases'
  | 'knowledgeArticles'
  | 'cognitiveAssets'
  | 'ruleSets'
  | 'pipelines'
  | 'aiAgents'
  | 'securityPolicies'
  | 'interfaces';

/**
 * 分组 key → 后端 BindingType 十值（与 ScenarioService.BINDING_ENDPOINTS 逐字对齐）。
 * 2026-12-11 从 DefinitionTab 移入此处作单源：定义页与新建向导共用，禁第二套映射。
 */
export const BINDING_TYPE_BY_GROUP: Record<BindingGroupKey, string> = {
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
 * 后端承认的全部绑定类别（= BINDING_TYPE_BY_GROUP 的键集）。用于保存时全量回传，
 * 保证「UI 不提供入口」不等于「把已存数据清空」。
 */
export const ALL_GROUP_KEYS: readonly BindingGroupKey[] = [
  'datasets', 'objectTypes', 'knowledgeBases', 'knowledgeArticles', 'cognitiveAssets', 'ruleSets',
  'pipelines', 'aiAgents', 'securityPolicies', 'interfaces',
];

/** 空绑定状态（向导/定义页共用初始值）。 */
export function emptyBindingState(): Record<BindingGroupKey, string[]> {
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

/**
 * 每个绑定组「来源工作台」元数据（2026-12-07 B 批）：
 * badge 显示该组资产由哪个工作台供给；route 为「去来源工作台」拉式深链目标
 * （携带 ctx 上下文由 contextParams.buildContextLink 统一附加）。
 * 纯前端静态映射，不改任何取数逻辑；route='' 表示无真实来源页（interfaces）。
 */
export interface AssetSourceMeta {
  /** 来源徽标的 i18n key（workspace.picker.source.*） */
  badgeKey: string;
  /** 来源工作台路由（不含 ctx 参数；空串=无来源页，不渲染深链） */
  route: string;
}

export const ASSET_SOURCE_META: Record<BindingGroupKey, AssetSourceMeta> = {
  datasets: { badgeKey: 'workspace.picker.source.data', route: '/data-workbench?tab=data-assets' },
  objectTypes: { badgeKey: 'workspace.picker.source.ontology', route: '/ontology_workbench' },
  knowledgeBases: { badgeKey: 'workspace.picker.source.knowledge', route: '/knowledge_view?page=assets' },
  knowledgeArticles: { badgeKey: 'workspace.picker.source.knowledge', route: '/knowledge_view?page=assets' },
  cognitiveAssets: { badgeKey: 'workspace.picker.source.knowledge', route: '/knowledge_view?page=cognitive_asset' },
  ruleSets: { badgeKey: 'workspace.picker.source.knowledge', route: '/knowledge_view?page=rules' },
  pipelines: { badgeKey: 'workspace.picker.source.ai', route: '/ai-workbench?tab=orchestration' },
  aiAgents: { badgeKey: 'workspace.picker.source.ai', route: '/ai-workbench?tab=chatbotStudio' },
  securityPolicies: { badgeKey: 'workspace.picker.source.security', route: '/security-center' },
  interfaces: { badgeKey: 'workspace.picker.source.none', route: '' },
};

/** 单个候选：value 是入库的 targetId，label 是用户看到的名字。 */
export interface BindingOption {
  value: string;
  label: string;
  hint?: string;
}

/** 一类绑定的候选状态。 */
export interface BindingOptionsState {
  items: BindingOption[];
  loading: boolean;
  /** 加载失败的后端 message（原样透出，不美化） */
  error: string | null;
  /**
   * items 为空且非加载中/非错误时的人类可读原因
   * （后端无此端点 / 该域暂无数据），供 UI 如实呈现。
   */
  emptyReason: string | null;
}

const EMPTY = (loading = false): BindingOptionsState => ({
  items: [],
  loading,
  error: null,
  emptyReason: null,
});

function asArray(v: unknown): any[] {
  return Array.isArray(v) ? (v as any[]) : [];
}

/**
 * 并行加载八类候选。返回的每个 key 都有确定状态（不会缺键）。
 * @param enabled false 时不发请求（页面未就绪）。
 */
export async function loadBindingOptions(enabled: boolean): Promise<Record<BindingGroupKey, BindingOptionsState>> {
  if (!enabled) {
    const idle: Record<string, BindingOptionsState> = {};
    (['datasets', 'objectTypes', 'knowledgeBases', 'knowledgeArticles', 'cognitiveAssets',
      'ruleSets', 'pipelines', 'aiAgents', 'securityPolicies', 'interfaces'] as BindingGroupKey[])
      .forEach((k) => { idle[k] = EMPTY(false); });
    return idle as Record<BindingGroupKey, BindingOptionsState>;
  }

  const wrap = async (
    loader: () => Promise<BindingOption[]>,
    emptyReason: string | null,
  ): Promise<BindingOptionsState> => {
    try {
      const items = await loader();
      return {
        items,
        loading: false,
        error: null,
        emptyReason: items.length === 0 ? emptyReason : null,
      };
    } catch (e) {
      return {
        items: [],
        loading: false,
        error: e instanceof Error && e.message ? e.message : String(e),
        emptyReason: null,
      };
    }
  };

  const [
    datasets,
    objectTypes,
    knowledgeBases,
    knowledgeArticles,
    cognitiveAssets,
    ruleSets,
    pipelines,
    aiAgents,
    securityPolicies,
    interfaces,
  ] = await Promise.all([
    wrap(async () => {
      const rows = await fetchDwDatasets();
      return asArray(rows).map((r): BindingOption => ({
        value: String(r.id),
        label: String(r.name || r.id),
        hint: r.path ? String(r.path) : undefined,
      }));
    }, 'DW 近源/汇聚层暂无可用数据对象'),

    wrap(async () => {
      const rows = await fetchOntologyDataObjects();
      // 关键：value 必须是实体 **id**（ent003）而非 code（ENT_CASE）。
      // 后端 Context Builder 的 ONTOLOGY reader 读 /api/v1/ecos/ontologies/entities/{id}，
      // 传 code 实测 404（"ONT-001: Entity 'ENT_CASE' not found"）⇒ 绑定存 id 才能被上下文构建解析。
      return asArray(rows).map((r): BindingOption => ({
        value: String(r.id),
        label: String(r.name || r.code || r.id),
        hint: r.code ? String(r.code) : (r.entityType ? String(r.entityType) : undefined),
      }));
    }, '本体库暂无对象类型'),

    wrap(async () => {
      const rows = await fetchKnowledgeBases();
      return asArray(rows).map((r): BindingOption => ({
        value: String(r.id),
        label: String(r.name || r.id),
      }));
    }, '暂无知识库'),

    wrap(async () => {
      const rows = await fetchKnowledgeArticleOptions();
      return asArray(rows).map((r): BindingOption => ({
        value: String(r.id),
        label: String(r.name || r.id),
      }));
    }, '暂无知识文章'),

    wrap(async () => {
      const rows = await fetchCognitiveAssetOptions();
      return asArray(rows).map((r): BindingOption => ({
        value: String(r.id),
        label: String(r.name || r.id),
        hint: r.type ? String(r.type) : undefined,
      }));
    }, '暂无认知资产'),

    wrap(async () => {
      // 规则集：V367 批次 E 起由 workspace 代理 buszhi 规则中心（单一通道，不直写 /ecos/rules）
      const rows = await fetchScenarioRuleOptions();
      return asArray(rows).map((r): BindingOption => ({
        value: String(r.id),
        label: String(r.name || r.code || r.id),
        hint: r.ruleType ? String(r.ruleType) : undefined,
      }));
    }, '规则库暂无规则集'),

    wrap(async () => {
      const rows = await fetchPipelineDefinitions();
      return asArray(rows).map((r): BindingOption => ({
        value: String(r.id),
        label: String(r.name || r.id),
      }));
    }, '暂无逻辑编排'),

    wrap(async () => {
      const rows = await fetchManagedAgents();
      return asArray(rows).map((r): BindingOption => ({
        value: String(r.id),
        label: String(r.name || r.id),
        hint: r.role ? String(r.role) : undefined,
      }));
    }, '暂无已注册智能体'),

    wrap(async () => {
      const raw = await fetchGuardrailPolicies();
      const rows = asArray(raw);
      return rows.map((r): BindingOption => ({
        value: String(r.id ?? r.policyId),
        label: String(r.name ?? r.policyName ?? r.id),
      })).filter((o) => o.value && o.value !== 'undefined');
    }, '暂无安全策略'),

    wrap(async () => {
      // 接口绑定：后端集成元数据无 interfaces 列表（GET /api/v1/integration/interfaces = 404），
      // 此处刻意返回空并给出原因，不伪装成「可用但无数据」。
      return [];
    }, '后端暂无接口注册端点，无法选择接口绑定'),
  ]);

  return {
    datasets, objectTypes, knowledgeBases, knowledgeArticles, cognitiveAssets,
    ruleSets, pipelines, aiAgents, securityPolicies, interfaces,
  };
}
