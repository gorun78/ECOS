// @vitest-environment node
/**
 * 详细设计-08 §九 门禁「路由表单源」冻结标识（W194/C176 / R-54 ①，M1·B）：
 *   unit: routeManifest.test.ts › devAndProdDeriveFromSameManifest
 *
 * 证明 vite.config.ts（dev 直连表）与 server.ts（BFF prod/默认承流）从同一
 * config/route-manifest.ts 派生，双表已消灭：
 *  - vite dev 表 = 迁移前 21 条基线（18 引擎直连 + /api、/datanet、/cases gateway 兜底）
 *    + 3 条迁移后新增的 gateway 宿主 knowledge 子路径（stats/engine-config/health），target 等价；
 *  - BFF 显式路由 = alwaysGateway 2 条（monitor/twins）+ 开关分支 5 条 + catch-all /api；
 *  - 构建期校验①②③通过，且变异注入（删表项/加表外项）会被校验捕获。
 */
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { describe, expect, it } from "vitest";
import {
  ROUTE_MANIFEST,
  buildViteDevProxyTable,
  resolveLocalDirectFlag,
  selectBffCatchAllEntry,
  selectBffExplicitEntries,
  validateRouteManifest,
  type RouteManifestEntry,
} from "../../config/route-manifest";

/**
 * 迁移前 vite.config.ts 的 21 条代理 key（冻结基线，逐条等价迁移）。
 * D145（2026-11-16）后 /api/v1/ecos 整根已转 gateway 宿主（见 GATEWAY_HOSTED_ECOS_ROOT_KEY），
 * 该 key 仍在此基线内（vite 表键不变），但 target 断言移至 GATEWAY_HOSTED 组。
 */
const PRE_MIGRATION_VITE_KEYS = [
  "/api/v1/agent-loop",
  "/api/v1/agent-mesh",
  "/api/v1/agent",
  "/api/v1/agent-call",
  "/api/v1/knowledge",
  "/api/v1/security",
  "/api/v1/audit",
  "/api/v1/abac",
  "/api/v1/data-masking",
  "/api/v1/data-permission",
  "/api/v1/policy-engine",
  "/api/v1/engine/data",
  "/api/v1/ecos",
  "/api/v1/workspace",
  "/api/v1/cognitive",
  "/api/v1/world-model",
  "/api/v1/rules",
  "/api/v1/kb",
  "/api",
  "/datanet",
  "/cases",
];

/** 迁移前 vite 表 target → 端口映射（冻结基线；不含已转 gateway 宿主的 /api/v1/ecos 整根与 /api/v1/world-model） */
const PRE_MIGRATION_VITE_TARGETS: Record<string, number> = {
  "/api/v1/agent-loop": 18084,
  "/api/v1/agent-mesh": 18084,
  "/api/v1/agent": 18084,
  "/api/v1/agent-call": 18084,
  "/api/v1/knowledge": 18086,
  "/api/v1/security": 18081,
  "/api/v1/audit": 18081,
  "/api/v1/abac": 18081,
  "/api/v1/data-masking": 18081,
  "/api/v1/data-permission": 18081,
  "/api/v1/policy-engine": 18081,
  "/api/v1/engine/data": 18082,
  "/api/v1/workspace": 18090,
  "/api/v1/cognitive": 18084,
  "/api/v1/rules": 18086,
  "/api/v1/kb": 18086,
  "/api": 8080,
  "/datanet": 8080,
  "/cases": 8080,
};

/**
 * 迁移后新增：knowledge 工作台的 stats/engine-config/health 三端点物理宿主在 gateway
 * （workspace-impl KnowledgeWorkbenchController，gateway fat-JAR 宿主），kb-engine :18086
 * 无这些路径 ⇒ dev 必须用更具体前缀回落 gateway，否则 404（2026-10-14 live 实证）。
 * 生产侧不受影响：BFF 默认 gateway-only，仍由 `/api` catch-all 承流。
 */
const GATEWAY_HOSTED_KNOWLEDGE_KEYS = [
  "/api/v1/knowledge/stats",
  "/api/v1/knowledge/engine-config",
  "/api/v1/knowledge/health",
  // 2026-12-18 V394 知识工作台重组：以下五键为 route-manifest 既有条目（dev 兜底 gateway）
  "/api/v1/knowledge/extract",
  "/api/v1/knowledge/extract/ontology-snapshot",
  "/api/v1/knowledge/graph/build",
  "/api/v1/knowledge/settings",
  "/api/v1/knowledge/sync/jobs",
];

// D145（2026-11-16 live 实证）：/api/v1/ecos 整根属主不唯一——gateway route-manifest.json
// 第 12 行明文「禁把整根判给单一属主」。实测该前缀下至少四类属主并存（ontology :18083 /
// sysman :18081 / data :18082 / workspace :18090），原 directInDev→:18083 使 dev :3000
// 对 world-model-graph、monitoring、dq、entity-table-mappings 等族一律 500（同路径 gateway 200）。
// 故整根条目与 knowledge 三端点同款：只生成 dev vite 兜底条目指向 gateway（Authorization 透传），
// 生产侧不变（BFF `/api` catch-all → gateway）。
const GATEWAY_HOSTED_ECOS_ROOT_KEY = "/api/v1/ecos";

// D146（2026-11-16 live 实证）：/api/v1/world-model 原 directInDev→:18089 指向 cognitive-boot
// 调试制品（start-backend.ps1 的 -boot 模块才起，7 JAR 常规启动恒不监听），dev :3000 对该前缀
// 恒 500 ECONNREFUSED，而同路径 gateway :8080 返 501 桩面。gateway route-manifest.json 第 20 行
// owner=aiming / ports.service=18084 / route=monolith，reason 明文「cognitive-boot :18089 是调试制品、
// 从未独立承流」。故与 D145 同款：只生成 dev vite 兜底条目指向 gateway（Authorization 透传），
// 生产侧不变（BFF `/api` catch-all → gateway）。
const GATEWAY_HOSTED_WORLD_MODEL_KEY = "/api/v1/world-model";

// D62（2026-11-14）：vite 前缀首中生效，/api/v1/ecos 整根已转 gateway 宿主，
// 但 objects / state-machine 子族实际属 workspace :18090（GatewayApplication 整包排除
// workspace.controller，故这两族只能走 :18090）。三条更具体的子族条目必须先于整根条目登记。
// 属主口径与 gateway route-manifest 的 workspace 条目严格一致。
const WORKSPACE_ECOS_SUBFAMILY_KEYS = [
  "/api/v1/ecos/objects",
  "/api/v1/ecos/state-machine",
  "/api/v1/ecos/statemachine",
];

const viteConfigSrc = readFileSync(resolve(__dirname, "../../vite.config.ts"), "utf8");
const serverSrc = readFileSync(resolve(__dirname, "../../server.ts"), "utf8");

describe("bff › route manifest single source (W194/C176)", () => {
  it("devAndProdDeriveFromSameManifest — vite 表与 BFF 路由均出自 route-manifest 且与迁移前基线等价", () => {
    // 0) 单源证据：两侧文件都 import config/route-manifest，且不再各自手写路由表
    expect(viteConfigSrc).toContain("./config/route-manifest");
    expect(viteConfigSrc).toContain("buildViteDevProxyTable");
    expect(serverSrc).toContain("./config/route-manifest");
    // vite 表已无手写字面量 target 指向引擎端口
    expect(viteConfigSrc).not.toMatch(/target:\s*["']http:\/\/localhost:180\d+["']/);
    // server.ts 已无手写开关分支 / 手写 catch-all 字面量注册
    expect(serverSrc).not.toMatch(/app\.use\(\s*["']\/api\/(dq|datalake|v1\/ecos\/git)["']/);

    // 1) dev 侧：vite 表 = 迁移前 21 条基线 + 3 条 gateway 宿主 knowledge 子路径
    //    + 3 条 workspace 的 ecos 子族（D62），target 逐条等价。
    //    D145 不新增 key（/api/v1/ecos 本就在基线内），只把该条的 target 从 :18083 改为 gateway。
    //    D146 同理：/api/v1/world-model 的 key 仍在基线内，target 由 :18089（调试制品）改为 gateway。
    const table = buildViteDevProxyTable({});
    expect(Object.keys(table).sort()).toEqual(
      [...PRE_MIGRATION_VITE_KEYS, ...GATEWAY_HOSTED_KNOWLEDGE_KEYS, ...WORKSPACE_ECOS_SUBFAMILY_KEYS].sort(),
    );
    for (const [prefix, port] of Object.entries(PRE_MIGRATION_VITE_TARGETS)) {
      expect(table[prefix]?.target, `vite target of ${prefix}`).toBe(`http://localhost:${port}`);
    }
    for (const prefix of GATEWAY_HOSTED_KNOWLEDGE_KEYS) {
      expect(table[prefix]?.target, `vite target of ${prefix}`).toBe("http://localhost:8080");
    }
    // D146：/api/v1/world-model 转 gateway 宿主（:18089 是 cognitive-boot 调试制品，从未独立承流）
    expect(table[GATEWAY_HOSTED_WORLD_MODEL_KEY]?.target, "D146: world-model 必须回落 gateway")
      .toBe("http://localhost:8080");
    expect(typeof table[GATEWAY_HOSTED_WORLD_MODEL_KEY]?.configure, "D146: world-model 必须保留 Authorization 透传")
      .toBe("function");
    expect(table[GATEWAY_HOSTED_WORLD_MODEL_KEY]?.headers, "D146: gateway 条目不得注入引擎信任头")
      .toBeUndefined();
    // D145：/api/v1/ecos 整根转 gateway 宿主（属主不唯一，禁判给单一引擎）
    expect(table[GATEWAY_HOSTED_ECOS_ROOT_KEY]?.target, "D145: ecos 整根必须回落 gateway")
      .toBe("http://localhost:8080");
    expect(typeof table[GATEWAY_HOSTED_ECOS_ROOT_KEY]?.configure, "D145: ecos 整根必须保留 Authorization 透传")
      .toBe("function");
    expect(table[GATEWAY_HOSTED_ECOS_ROOT_KEY]?.headers, "D145: gateway 条目不得注入引擎信任头")
      .toBeUndefined();
    for (const prefix of WORKSPACE_ECOS_SUBFAMILY_KEYS) {
      expect(table[prefix]?.target, `vite target of ${prefix}`).toBe("http://localhost:18090");
    }
    // 前缀归属不变式：更具体前缀必须排在父前缀之前（vite 按插入序首中，否则被 kb :18086 截胡）
    const prefixes = ROUTE_MANIFEST.map((e) => e.prefix);
    const knowledgeIdx = prefixes.indexOf("/api/v1/knowledge");
    for (const prefix of GATEWAY_HOSTED_KNOWLEDGE_KEYS) {
      expect(prefixes.indexOf(prefix), `${prefix} 必须早于 /api/v1/knowledge`).toBeLessThan(knowledgeIdx);
    }
    // D62/D145 同一不变式：更具体的 ecos 子族必须先于整根条目
    // （否则整根 gateway 兜底条目按首中生效会把 objects/state-machine 一并吞给 gateway）
    const ecosIdx = prefixes.indexOf(GATEWAY_HOSTED_ECOS_ROOT_KEY);
    for (const prefix of WORKSPACE_ECOS_SUBFAMILY_KEYS) {
      expect(prefixes.indexOf(prefix), `${prefix} 必须早于 /api/v1/ecos`).toBeLessThan(ecosIdx);
    }
    // aiming dev 直连仍注入信任头（F05-14/R-16 等价迁移）
    expect(table["/api/v1/agent-loop"]?.headers).toEqual({
      "X-ECOS-USER": "admin",
      "X-ECOS-TENANT": "default",
    });
    expect(table["/api/v1/cognitive"]?.headers).toBeDefined();
    // 2026-11-07：sysman/security 直连面同口径启用 header-auth（B32/P1-15），
    // 故 security 前缀与 aiming 一样注入信任头；原「headers 为 undefined」的断言已过期。
    expect(table["/api/v1/security"]?.headers).toEqual({
      "X-ECOS-USER": "admin",
      "X-ECOS-TENANT": "default",
    });
    // gateway 兜底（含替换 catch-all 的更具体前缀）一律保留 Authorization 透传 configure
    expect(typeof table["/api"]?.configure).toBe("function");
    for (const prefix of GATEWAY_HOSTED_KNOWLEDGE_KEYS) {
      expect(typeof table[prefix]?.configure, `configure of ${prefix}`).toBe("function");
    }

    // 2) prod/BFF 侧：显式路由与开关分支从同一清单派生
    const explicitFlagOff = selectBffExplicitEntries(false).map((e) => e.prefix);
    expect(explicitFlagOff).toEqual(["/api/monitor", "/api/twins"]);
    const explicitFlagOn = selectBffExplicitEntries(true).map((e) => e.prefix);
    expect(explicitFlagOn).toEqual([
      "/api/monitor",
      "/api/twins",
      "/api/v1/workspace",
      "/api/v1/cognitive",
      "/api/dq",
      "/api/v1/ecos/git",
      "/api/datalake",
    ]);
    expect(selectBffCatchAllEntry().prefix).toBe("/api");
    // 开关分支的引擎/端口与迁移前 server.ts 硬编码分支等价（datanet×3+18082 / workspace 18090 / aiming 18084）
    const byPrefix = new Map<string, RouteManifestEntry>(ROUTE_MANIFEST.map((e) => [e.prefix, e]));
    expect(byPrefix.get("/api/dq")?.port).toBe(18082);
    expect(byPrefix.get("/api/v1/ecos/git")?.port).toBe(18082);
    expect(byPrefix.get("/api/datalake")?.port).toBe(18082);
    expect(byPrefix.get("/api/v1/workspace")?.port).toBe(18090);
    expect(byPrefix.get("/api/v1/cognitive")?.port).toBe(18084);

    // 3) 构建期校验①②③：真实清单 + 真实表必须零错误
    expect(validateRouteManifest(ROUTE_MANIFEST, table)).toEqual([]);
  });

  it("validatorCatchesMutation — 破坏单源等价（删表项/表外项/越权直连）即报错", () => {
    const table = buildViteDevProxyTable({});
    // ① directInDev 项被从 vite 表摘除 ⇒ 校验失败
    const missing = { ...table };
    delete missing["/api/v1/agent-loop"];
    expect(validateRouteManifest(ROUTE_MANIFEST, missing).join("\n")).toContain("directInDev=true 但未生成 vite 表条目");
    // vite 表混入清单外前缀 ⇒ 校验失败
    expect(
      validateRouteManifest(ROUTE_MANIFEST, { ...table, "/api/rogue": { target: "http://evil:1", changeOrigin: true } }).join("\n"),
    ).toContain("清单外前缀");
    // directWhenFlag + alwaysGateway 互斥 ⇒ 校验失败
    const bad: RouteManifestEntry = {
      prefix: "/api/bad",
      engine: "data",
      port: 18082,
      directInDev: false,
      directWhenFlag: true,
      alwaysGateway: true,
      streaming: false,
    };
    expect(validateRouteManifest([...ROUTE_MANIFEST, bad]).join("\n")).toContain("互斥");
    // ③ streaming 前缀不在 /api 之下且不在表内 ⇒ 校验失败
    const orphanStream: RouteManifestEntry = {
      prefix: "/stream-orphan",
      engine: "ai",
      port: 18084,
      directInDev: false,
      directWhenFlag: false,
      alwaysGateway: false,
      streaming: true,
      viteFallback: true,
    };
    const errs = validateRouteManifest([...ROUTE_MANIFEST, orphanStream]);
    expect(errs.length).toBeGreaterThan(0);
  });

  it("prodFlagSemantics — 开关默认 false，仅非生产显式 true 才允许 directWhenFlag 生效（校验②入口）", () => {
    expect(resolveLocalDirectFlag({})).toBe(false);
    expect(resolveLocalDirectFlag({ NODE_ENV: "development", ECOS_LOCAL_DIRECT_SERVICE_PROXY: "true" })).toBe(true);
    // 生产守卫（详细项 4 / W208）：production 一律拒绝
    const errSpy: unknown[] = [];
    const orig = console.error;
    console.error = (...args: unknown[]) => { errSpy.push(args); };
    try {
      expect(resolveLocalDirectFlag({ NODE_ENV: "production", ECOS_LOCAL_DIRECT_SERVICE_PROXY: "true" })).toBe(false);
    } finally {
      console.error = orig;
    }
    expect(errSpy.length).toBe(1);
  });
});
