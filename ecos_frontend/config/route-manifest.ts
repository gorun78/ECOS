/**
 * config/route-manifest.ts — BFF/vite 路由表单源（详细设计-08 §4.1，W194/C176，R-54 ① 已批准）
 *
 * 唯一事实源：`vite.config.ts` 的 dev 代理表与 `server.ts` 的 Express BFF 路由
 * 必须同时从本清单派生，消灭历史上「vite 21 条 + server.ts 开关分支各写一份」的双表漂移。
 *
 * 条目形态（冻结口径，勿改字段语义）：
 *   { prefix, engine, port, directInDev, directWhenFlag, alwaysGateway, streaming }
 *
 * 构建期校验（禁运行期静默，validateRouteManifest 返回错误数组，调用方必须抛错）：
 *   ① directInDev=true 的项必须出现在 vite dev 代理表中；
 *   ② directWhenFlag 仅在 ECOS_LOCAL_DIRECT_SERVICE_PROXY=true 且非 production 时生效
 *      （ADR-10 生产守卫在 resolveLocalDirectFlag 内实现）；
 *   ③ streaming=true 的项必须能落到不缓冲分支
 *      （dev 走 vite 代理直通，或经 server.ts `/api` catch-all 的 forwardProxy
 *        text/event-stream 分支 ⇒ 前缀必须位于 `/api` 下）。
 *
 * 禁止在本文件写入任何本机绝对路径 / 凭据；端口默认值仅为本机 dev 约定（见根 AGENTS.md 端口表）。
 */

import type { ProxyOptions } from "vite";

export type EngineKey =
  | "gateway"
  | "security"
  | "data"
  | "ontology"
  | "ai"
  | "kb"
  | "workspace";

export interface RouteManifestEntry {
  /** 路由前缀（Express app.use / vite proxy key 共用） */
  prefix: string;
  /** 实际持有端点的引擎（gateway 条目 = facade 自身） */
  engine: EngineKey;
  /** 引擎内网端口（gateway=8080；见根 AGENTS.md 端口表，禁本机路径/凭据） */
  port: number;
  /** dev：进 vite 代理表直连引擎端口 */
  directInDev: boolean;
  /** dev 调试：ECOS_LOCAL_DIRECT_SERVICE_PROXY=true 时 BFF 定向直连引擎 */
  directWhenFlag: boolean;
  /** BFF 显式注册且恒走 gateway（不受开关影响；`/api` 条目即 catch-all 兜底） */
  alwaysGateway: boolean;
  /** SSE / 流式前缀：必须走不缓冲分支（校验③） */
  streaming: boolean;
  /** 在 vite 代理表中生成 gateway 兜底条目（/api、/datanet、/cases 这类非直连项） */
  viteFallback?: boolean;
  /**
   * dev 直连时的路径改写（镜像 gateway VersionPrefixRewriteFilter 的正向映射表）。
   * 仅当引擎 Controller 实际映射不带 /v1（如 AgentMeshController=@RequestMapping("/api/agent-mesh")）
   * 时才声明；否则 dev 直连会 404 而 gateway 路径 200（2026-10-11 live 实证 agent-mesh）。
   * 值为 vite ProxyOptions.rewrite 的替换对：[找到的正则, 替换串]。
   */
  devRewrite?: readonly [string, string];
}

/** 引擎 → 上游地址环境变量（与 server.ts 既有 GATEWAY_URL/DATANET_URL/WORKSPACE_URL/AIMING_URL 兼容） */
export const ENGINE_ENV_VARS: Record<EngineKey, string> = {
  gateway: "GATEWAY_URL",
  security: "SECURITY_URL",
  data: "DATANET_URL",
  ontology: "ONTOLOGY_URL",
  ai: "AIMING_URL",
  kb: "KB_URL",
  workspace: "WORKSPACE_URL",
};

/** 解析上游基址：env 优先，缺省 localhost:约定端口（无本机绝对路径） */
export function resolveUpstream(
  entry: Pick<RouteManifestEntry, "engine" | "port">,
  env: Record<string, string | undefined> = process.env,
): string {
  const fromEnv = env[ENGINE_ENV_VARS[entry.engine]];
  const fallback = `http://localhost:${entry.port}`;
  return (fromEnv ?? fallback).replace(/\/+$/, "");
}

/**
 * dev 直连 :18084（aiming）时注入的受信 dev 信任头（F05-14/R-16 口径，
 * 等价模拟 gateway 下行注入；生产无 vite 路径，未登录访问仍被拒绝）。
 */
export const AIMING_DEV_TRUST_HEADERS: Readonly<Record<string, string>> = Object.freeze({
  "X-ECOS-USER": "admin",
  "X-ECOS-TENANT": "default",
});

/**
 * 唯一事实源。条目集合 = server.ts 显式路由(2)+开关分支(5)+catch-all(1)
 * 与 vite.config.ts 代理表(19 直连 + 5 gateway 宿主的更具体前缀 + 3 兜底) 的并集，
 * 共 32 条（27 条进 vite 表）。
 * 顺序即 vite proxy 对象的 key 插入顺序（vite 按前缀匹配，首中生效 ⇒ 更具体前缀必须先于父前缀）。
 *
 * gateway 宿主的 5 条更具体前缀 = knowledge 三端点（stats/engine-config/health，:18086 无此路径）
 * + /api/v1/ecos 整根（属主不唯一，禁判给单一引擎，见下方 D145 注释）
 * + /api/v1/world-model（:18089 是 cognitive-boot 调试制品，见下方 D146 注释）。
 */
export const ROUTE_MANIFEST: readonly RouteManifestEntry[] = Object.freeze([
  // ── BFF 显式 gateway 路由（不进 vite 表：dev 下由 server.ts 先于 vite 注册）──
  { prefix: "/api/monitor", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: true, streaming: false },
  { prefix: "/api/twins", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: true, streaming: false },

  // ── vite dev 引擎直连表（19 条：旧表 18 条 − /api/v1/ecos 整根转 gateway 宿主 + D62 三条 workspace 子族 − /api/v1/world-model 转 gateway 宿主）──
  { prefix: "/api/v1/agent-loop", engine: "ai", port: 18084, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: true },
  { prefix: "/api/v1/agent-mesh", engine: "ai", port: 18084, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: true, devRewrite: ["^/api/v1/", "/api/"] },
  { prefix: "/api/v1/agent", engine: "ai", port: 18084, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: true },
  { prefix: "/api/v1/agent-call", engine: "ai", port: 18084, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: true },
  // workspace 宿主例外（dev-only）：knowledge 工作台 stats/engine-config/health 三端点由
  // gateway 宿主（workspace-impl KnowledgeWorkbenchController :89/:107/:72），kb-engine :18086
  // 无这些路径 ⇒ dev 必须用更具体前缀回落 gateway（vite 前缀匹配按插入序首中），否则 404。
  // prod 仍走 BFF `/api` catch-all → gateway，本组只生成 dev vite 表条目，不改生产路由归属。
  { prefix: "/api/v1/knowledge/stats", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  { prefix: "/api/v1/knowledge/engine-config", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  { prefix: "/api/v1/knowledge/health", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  // E57（2026-11-28 DIKCW）：本体快照重建端点在 gateway 进程内的 kb-engine；
  // 若落 `/api/v1/knowledge` 兜底会直连 :18086(dccheng) ⇒ 404。故单列更具体前缀 → gateway。
  { prefix: "/api/v1/knowledge/extract/ontology-snapshot", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  // E76（2026-11-28 DIKCW）：图谱构建/任务列表两条端点在 gateway 进程内的 kb-engine，且构建腿要
  // 在 HTTP 线程捕获调用方凭证载体后传给 @Async 工作线程（CallerCredentialSource）。若落
  // `/api/v1/knowledge` 兜底会 dev 直连 :18086 ⇒ 独立 JVM 无该凭据装配链 ⇒ 跨引擎只读恒 403、
  // 界面点「全量构建」得到 0 节点（curl 打 :8080 则正常）。故与 E57 同款单列 → gateway。
  // prod 仍走 BFF `/api` catch-all，行为不变。
  { prefix: "/api/v1/knowledge/graph/build", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  { prefix: "/api/v1/knowledge/sync/jobs", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  // E-K4b（2026-11-30 正式演练）：extract 门禁与上传、settings 读写都依赖 ISysConfigService 门面；
  // 独立 JVM dccheng(:18086) 只有 sysman-api 契约、无该实现 ⇒ 门禁恒 false（curl 打 :8080 则正常）。
  // 与 E76 同款：单列更具体前缀 → gateway（dev 直连失效点仅此二族，prod 走 BFF 不变）。
  { prefix: "/api/v1/knowledge/extract", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  { prefix: "/api/v1/knowledge/settings", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  { prefix: "/api/v1/knowledge", engine: "kb", port: 18086, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/security", engine: "security", port: 18081, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/audit", engine: "security", port: 18081, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/abac", engine: "security", port: 18081, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/data-masking", engine: "security", port: 18081, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/data-permission", engine: "security", port: 18081, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/policy-engine", engine: "security", port: 18081, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/engine/data", engine: "data", port: 18082, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  // D62（2026-11-14）：vite 前缀「首中生效」⇒ 更具体的子族必须先于 /api/v1/ecos 父前缀登记，
  // 否则对象面/状态机被整根送去 ontology :18083（该服务无此映射，返回 Spring 默认 403/404）。
  // 属主依据同 gateway route-manifest：/api/v1/ecos 整根不唯一，objects/state-machine 归 workspace。
  { prefix: "/api/v1/ecos/objects", engine: "workspace", port: 18090, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/ecos/state-machine", engine: "workspace", port: 18090, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/ecos/statemachine", engine: "workspace", port: 18090, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  // D145（2026-11-16 live 实证）：/api/v1/ecos 整根**不直接连任何单一引擎**，回落 gateway。
  // 原先 directInDev=true→:18083 违反 gateway route-manifest.json 第 12 行明文
  // 「/api/v1/ecos 整根属主不唯一 …… 禁把整根判给单一属主」——实测该前缀下并存四类属主：
  //   ontology/buszhi :18083（ontologies/entities/versions/domains/mappings/rules/actions/relationships/workflows/tasks/approvals）
  //   sysman :18081（monitoring/entity-table-mappings/world-model-graph）
  //   data :18082（dq）
  //   workspace :18090（objects/state-machine，见上方 D62 三条）
  // 单选任一端点承流都必然让其余族落空：2026-11-16 实测 dev :3000 对下列路径一律 500，
  // 而同路径 gateway :8080 全部 200 —— violations 直接来自「整根送 :18083 而它没起」。
  // 故与 knowledge 子路径同款：只生成 dev vite 兜底条目指向 gateway（Authorization 透传），
  // 生产侧不变（BFF `/api` catch-all → gateway）。
  { prefix: "/api/v1/ecos", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  // PMO-60：workspace 独立 :18090；cognitive 并入 aiming :18084。两者同时是 BFF 开关分支条目。
  { prefix: "/api/v1/workspace", engine: "workspace", port: 18090, directInDev: true, directWhenFlag: true, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/cognitive", engine: "ai", port: 18084, directInDev: true, directWhenFlag: true, alwaysGateway: false, streaming: true },
  // D146（2026-11-16 live 实证）：原 directInDev=true→:18089 指向 cognitive-boot 调试制品，
  // 该端口只在 `start-backend.ps1 -Modules cognitive-boot` 时存在（boot 端口 +1000），
  // 7 JAR 常规启动下恒不监听 ⇒ dev :3000 对该前缀恒 500（ECONNREFUSED），而同路径
  // gateway :8080 正常承流。gateway route-manifest.json 第 20 行 owner=aiming、
  // ports.service=18084、route=monolith，reason 明文「宿主=gateway+aiming（详设-05 Cg-11：
  // cognitive-boot :18089 是调试制品、从未独立承流）… 实测订正原误登 owner=buszhi/service=18089」。
  // 故按后端权威口径改为 gateway 宿主兜底（与 D145 同款）：dev 与 prod 都落 gateway，
  // 待 world-model 真正切流到 aiming service 时再改回 directInDev→:18084。
  { prefix: "/api/v1/world-model", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  { prefix: "/api/v1/rules", engine: "kb", port: 18086, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/kb", engine: "kb", port: 18086, directInDev: true, directWhenFlag: false, alwaysGateway: false, streaming: false },

  // ── BFF 开关分支（directWhenFlag，等价迁移自旧 server.ts:144-149；/api/v1/workspace、/api/v1/cognitive 见上）──
  // P3-A：Dq/Git/DataLake 路由物理迁至 datanet :18082（与网关 V1_REWRITE_MAP 同前缀）。
  { prefix: "/api/dq", engine: "data", port: 18082, directInDev: false, directWhenFlag: true, alwaysGateway: false, streaming: false },
  { prefix: "/api/v1/ecos/git", engine: "data", port: 18082, directInDev: false, directWhenFlag: true, alwaysGateway: false, streaming: false },
  { prefix: "/api/datalake", engine: "data", port: 18082, directInDev: false, directWhenFlag: true, alwaysGateway: false, streaming: false },

  // ── gateway 兜底（vite 表 3 条 + BFF catch-all /api，等价迁移自旧两表尾段）──
  { prefix: "/api", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: true, streaming: false, viteFallback: true },
  { prefix: "/datanet", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
  { prefix: "/cases", engine: "gateway", port: 8080, directInDev: false, directWhenFlag: false, alwaysGateway: false, streaming: false, viteFallback: true },
]) as readonly RouteManifestEntry[];

export const CATCH_ALL_PREFIX = "/api";

/** ADR-10 / PMO-B：ECOS_LOCAL_DIRECT_SERVICE_PROXY 开关语义解析。
 * 字符串 "true"/"1"/"yes"/"on" 视为开启；其它值一律 false。
 * 🔴 生产守卫（W208/C190）：NODE_ENV=production 时即便开关为 true 也强制回落 gateway，
 * 并 console.error 明示「拒绝直连」。返回 false 即 gateway-only。
 */
export function resolveLocalDirectFlag(
  env: Record<string, string | undefined> = process.env,
): boolean {
  const raw = (env.ECOS_LOCAL_DIRECT_SERVICE_PROXY || "").trim().toLowerCase();
  const requested = raw === "true" || raw === "1" || raw === "yes" || raw === "on";
  if (requested && env.NODE_ENV === "production") {
    console.error(
      "[BFF][ADR-10] NODE_ENV=production 时拒绝 ECOS_LOCAL_DIRECT_SERVICE_PROXY=true —— 强制回落 gateway-only（直连仅限本地调试）。",
    );
    return false;
  }
  return requested;
}

/** vite dev 代理表条目 = vite 官方 ProxyOptions（单源类型，杜绝自造子集与 vite 签名漂移；
 * target 必填——清单派生项一律给出上游地址） */
export type ViteProxyEntryLike = ProxyOptions & { target: string };

/** 由清单派生 vite dev 代理表（27 条：19 引擎直连 + 5 条 gateway 宿主的更具体前缀
 * （knowledge stats/engine-config/health 三条 + /api/v1/ecos 整根 + /api/v1/world-model）
 * + /api|/datanet|/cases gateway 兜底）。
 * gateway 兜底条目一律带 Authorization 透传 configure（等价旧 vite.config.ts:48-54 的 /api 面）。 */
export function buildViteDevProxyTable(
  env: Record<string, string | undefined> = process.env,
  manifest: readonly RouteManifestEntry[] = ROUTE_MANIFEST,
): Record<string, ViteProxyEntryLike> {
  const gatewayBase = resolveUpstream({ engine: "gateway", port: 8080 }, env);
  const table: Record<string, ViteProxyEntryLike> = {};
  for (const entry of manifest) {
    if (entry.directInDev) {
      const target = resolveUpstream(entry, env);
      const item: ViteProxyEntryLike = { target, changeOrigin: true };
      // dev 直连路径改写：镜像 gateway VersionPrefixRewriteFilter 正向映射（单源在网关侧，
      // 此处只声明例外项；如 agent-mesh Controller 映射 /api/agent-mesh，直连必须去 /v1）。
      if (entry.devRewrite) {
        const [find, replace] = entry.devRewrite;
        item.rewrite = (p) => p.replace(new RegExp(find), replace);
      }
      // dev 直连信任头注入面：凡走 runtime common-api HeaderAuthInterceptor
      // （要求 X-ECOS-USER/X-ECOS-TENANT，由 gateway 认证后注入）的引擎，
      // dev vite 直连绕开 gateway 时必须补注同款信任头，否则 :18084/:18090 一律
      // 403 ECOS-AUTH-010（2026-10-11 live 实证：workspace 场景面 L1/L2 全 403）。
      // B32：sysman 起已按同口径启用 header-auth（P1-15 修复），security 引擎直连面补注同款。
      if (entry.engine === "ai" || entry.engine === "workspace" || entry.engine === "security") {
        item.headers = { ...AIMING_DEV_TRUST_HEADERS };
      }
      table[entry.prefix] = item;
    } else if (entry.viteFallback) {
      const item: ViteProxyEntryLike = { target: gatewayBase, changeOrigin: true };
      // gateway 兜底一律透传调用方身份：/api catch-all 等价旧 vite.config.ts:48-54，
      // 更具体前缀（如 /api/v1/knowledge/stats 走 gateway 宿主）替换 catch-all 后必须保持同款透传，
      // 否则同一次页面加载会因路由归属变化而丢 Authorization。
      item.configure = (proxy) => {
        proxy.on("proxyReq", (proxyReq, req) => {
          const auth = req.headers["authorization"];
          if (auth) proxyReq.setHeader("Authorization", auth);
        });
      };
      table[entry.prefix] = item;
    }
  }
  return table;
}

/** BFF 显式路由条目（先于 vite 注册，不受 vite 截胡）：
 * - alwaysGateway 非 catch-all 条目（/api/monitor、/api/twins）→ 恒走 gateway
 * - directWhenFlag 条目（开关开启且非生产时）→ 定向直连
 * - 开关关闭时这些前缀自然落 catch-all → gateway（默认路径不变） */
export function selectBffExplicitEntries(
  directEnabled: boolean,
  manifest: readonly RouteManifestEntry[] = ROUTE_MANIFEST,
): RouteManifestEntry[] {
  return manifest.filter(
    (e) =>
      (e.alwaysGateway && e.prefix !== CATCH_ALL_PREFIX) ||
      (directEnabled && e.directWhenFlag),
  );
}

/** BFF catch-all 条目 */
export function selectBffCatchAllEntry(
  manifest: readonly RouteManifestEntry[] = ROUTE_MANIFEST,
): RouteManifestEntry {
  const e = manifest.find(
    (m) => m.prefix === CATCH_ALL_PREFIX && m.alwaysGateway,
  );
  if (!e) throw new Error("[route-manifest] 缺少 /api catch-all 条目");
  return e;
}

/** 构建期校验（禁运行期静默）：返回错误列表，空数组 = 通过。调用方（vite.config / server / 门禁测试）非空即抛。 */
export function validateRouteManifest(
  manifest: readonly RouteManifestEntry[] = ROUTE_MANIFEST,
  viteTable?: Record<string, ViteProxyEntryLike>,
): string[] {
  const errors: string[] = [];
  const table = viteTable ?? buildViteDevProxyTable(process.env, manifest);

  // 唯一前缀
  const seen = new Set<string>();
  for (const e of manifest) {
    if (seen.has(e.prefix)) errors.push(`重复前缀: ${e.prefix}`);
    seen.add(e.prefix);
    // 形态不变式
    if (e.directWhenFlag && e.alwaysGateway) {
      errors.push(`${e.prefix}: directWhenFlag 与 alwaysGateway 互斥`);
    }
    if (!e.directInDev && !e.directWhenFlag && !e.alwaysGateway && !e.viteFallback) {
      errors.push(`${e.prefix}: 无任何路由归属（dev/开关/gateway/vite 兜底均为 false）`);
    }
    // ② 开关直连条目必须能被 catch-all 兜住（开关关闭/生产守卫时回落 gateway）
    if (e.directWhenFlag && !manifest.some((m) => m.prefix === CATCH_ALL_PREFIX && m.alwaysGateway)) {
      errors.push(`${e.prefix}: directWhenFlag 但清单缺少 /api gateway catch-all 兜底`);
    }
    // ③ streaming 必须落到不缓冲分支：dev 直通（在 vite 表）或经 server.ts `/api` catch-all 的
    //    forwardProxy text/event-stream 分支 ⇒ 前缀必须位于 `/api` 之下；否则 prod 冷启动下
    //    该前缀无 BFF 归属（只会被 SPA 兜底吞掉），属于双表漂移族，构建期即拒绝。
    if (e.streaming && !e.prefix.startsWith(CATCH_ALL_PREFIX)) {
      errors.push(`${e.prefix}: streaming 前缀不在 /api 不缓冲 catch-all 之下（dev/prod 承流路径会漂移）`);
    }
    // ③b vite 兜底条目（如 /datanet、/cases）历史上即无 BFF 显式承流；
    //     新增 /api 之外的 alwaysGateway vite 兜底条目会造成 dev 有路由、prod 无路由的漂移，禁止。
    if (
      e.viteFallback &&
      e.alwaysGateway &&
      e.prefix !== CATCH_ALL_PREFIX &&
      !e.directWhenFlag
    ) {
      errors.push(`${e.prefix}: /api 之外的 vite 兜底 + alwaysGateway，但 BFF 无对应显式承流路由（单源等价破坏）`);
    }
  }

  // ① directInDev 项必须生成进 vite 表；无 env 覆写时必须指向引擎默认端口
  for (const e of manifest) {
    if (!e.directInDev) continue;
    const item = table[e.prefix];
    if (!item) {
      errors.push(`① ${e.prefix}: directInDev=true 但未生成 vite 表条目`);
      continue;
    }
    const envOverride = process.env[ENGINE_ENV_VARS[e.engine]];
    if (!envOverride && !item.target.includes(`:${e.port}`)) {
      errors.push(`① ${e.prefix}: vite 表 target=${item.target} 未指向引擎端口 ${e.port}`);
    }
  }

  // vite 表中不得混入未登记前缀
  for (const key of Object.keys(table)) {
    if (!seen.has(key)) errors.push(`vite 表存在清单外前缀: ${key}`);
  }

  return errors;
}
