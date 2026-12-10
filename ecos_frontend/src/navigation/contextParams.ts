/**
 * contextParams — 跨工作台「拉式」上下文携带契约单源（2026-12-07 场景驱动改造 A 批）。
 *
 * <p>场景工作台跳去其它四台（知识/本体/数据/AI）修复上游缺口时，用 URL query 携带
 * 最小上下文；接收方经 {@link parseContext} 解析并渲染「返回场景」chip。
 * 单源纪律：发送方（buildContextLink）与接收方（parseContext）只走本文件，
 * 禁五个台各写一套解析。</p>
 *
 * <p>红线（主方案 §6.3 / 前端铁律）：</p>
 * <ul>
 *   <li>不用 localStorage/sessionStorage——刷新必须可复现、关页自然失效；</li>
 *   <li>白名单校验：非法值一律当作「无上下文」，不渲染 chip、不报错；</li>
 *   <li>不写敏感内容入 URL（仅场景 id 与枚举）。</li>
 * </ul>
 */

/** 允许携带上下文的发送方（当前仅场景工作台）。 */
export type ContextSource = 'workbench';

/** 回跳落点（场景 L2 的 tab 白名单）。 */
export type ContextScenarioTab = 'definition' | 'run' | 'research';

/** 绑定分组白名单（focus 高亮用；与 BindingGroupKey 同集）。 */
export const CONTEXT_FOCUS_VALUES: readonly string[] = [
  'datasets', 'objectTypes', 'knowledgeBases', 'knowledgeArticles', 'cognitiveAssets',
  'ruleSets', 'pipelines', 'aiAgents', 'securityPolicies', 'interfaces',
];

export interface WorkbenchContext {
  ctx: ContextSource;
  scenarioId: string;
  scenarioTab: ContextScenarioTab;
  focus?: string;
}

const SCENARIO_TAB_VALUES: readonly ContextScenarioTab[] = ['definition', 'run', 'research'];

/** 输入按 `URLSearchParams` 或普通对象传入均可。 */
type ParamLike = URLSearchParams | Record<string, string | null | undefined>;

function readParam(p: ParamLike, key: string): string | null {
  if (p instanceof URLSearchParams) return p.get(key);
  const v = p[key];
  return v === undefined || v === null || v === '' ? null : v;
}

/**
 * 解析上下文。合法则返回对象；任一非法/缺失返回 null（调用方不渲染 chip）。
 * 白名单：ctx 仅 `workbench`；scenarioTab 仅三值（缺省 definition）；focus 必须命中枚举。
 */
export function parseContext(params: ParamLike): WorkbenchContext | null {
  if (readParam(params, 'ctx') !== 'workbench') return null;
  const scenarioId = readParam(params, 'scenarioId');
  if (!scenarioId || !/^[\w.-]{1,64}$/.test(scenarioId)) return null;
  const rawTab = readParam(params, 'scenarioTab');
  const scenarioTab: ContextScenarioTab =
    rawTab && (SCENARIO_TAB_VALUES as readonly string[]).includes(rawTab)
      ? (rawTab as ContextScenarioTab)
      : 'definition';
  const rawFocus = readParam(params, 'focus');
  const focus = rawFocus && CONTEXT_FOCUS_VALUES.includes(rawFocus) ? rawFocus : undefined;
  return { ctx: 'workbench', scenarioId, scenarioTab, focus };
}

/** 回跳链接：返回场景工作区对应 Tab（focus 原样带回，供高亮分组）。 */
export function buildReturnLink(ctx: WorkbenchContext): string {
  const q = new URLSearchParams();
  q.set('tab', ctx.scenarioTab);
  if (ctx.focus) q.set('focus', ctx.focus);
  return `/workbench/${encodeURIComponent(ctx.scenarioId)}?${q.toString()}`;
}

/**
 * 发送侧：在目标台路由上附加上下文参数。
 * @param route 目标路由（含自身 query，如 `/knowledge_view?page=govern`）
 * @param ctx   场景侧上下文
 */
export function buildContextLink(
  route: string,
  ctx: { scenarioId: string; scenarioTab?: ContextScenarioTab; focus?: string },
): string {
  const [path, search = ''] = route.split('?');
  const q = new URLSearchParams(search);
  q.set('ctx', 'workbench');
  q.set('scenarioId', ctx.scenarioId);
  q.set('scenarioTab', ctx.scenarioTab ?? 'definition');
  if (ctx.focus) q.set('focus', ctx.focus);
  return `${path}?${q.toString()}`;
}
