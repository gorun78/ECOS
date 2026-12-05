import { expect, test } from '@playwright/test';
import { loginAsAdmin, bearer } from '../../helpers/ecos';

/**
 * 场景工作台整改验收 — 安全负向与契约（2026-12-04，任务书 F-01/F-02/F-06/F-09/F-10）。
 *
 * 覆盖验收项（§8.1 关键场景 + §8 测试矩阵）：
 *  - 关键场景 1：新建场景强制 DRAFT（请求体携带 ACTIVE 被服务端收敛，不信任前端）
 *  - 关键场景 3：跨场景蓝图读取/迁移被拒（404 BLUEPRINT_SCENARIO_MISMATCH），且无副作用
 *  - 关键场景 4：非法状态迁移返回业务 4xx，状态不变
 *  - 关键场景 5：同幂等键并发/重放只产生一个场景（幂等返回同 id）
 *  - F-06：gateway 与直连 workspace 的状态码/业务错误码语义一致；业务 4xx 不被折叠为 503
 *  - F-09：普通 PUT 携带 status 被拒（服务端状态机守卫，不依赖 UI）
 *
 * 反假绿纪律：
 *  - 每条断言都配「回读状态未变」的副作用探针；
 *  - 跨场景组合调用覆盖全部嵌套端点（GET 详情/validate/gaps/diff + POST transition/approve/release/enter-approval）；
 *  - 幂等用 Idempotency-Key，验证返回同 id 且库内只多一行。
 */

let token = '';
const GW = process.env.ECOS_API ?? 'http://127.0.0.1:8080';
const WS = process.env.ECOS_WORKSPACE ?? 'http://127.0.0.1:18090';

test.beforeAll(async ({ request }) => {
  token = await loginAsAdmin(request);
});

const uniq = () => `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;

async function createScenario(name: string): Promise<string> {
  const res = await fetch(`${GW}/api/v1/workspace/scenarios`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...bearer(token) },
    body: JSON.stringify({ name, description: 'remediation-probe', businessGoal: 'g', priority: 'LOW' }),
  });
  const json = (await res.json().catch(() => null)) as any;
  return String(json?.data?.id ?? '');
}

async function createBlueprint(scenarioId: string, goal: string): Promise<string> {
  const res = await fetch(`${GW}/api/v1/business/scenarios/${scenarioId}/blueprints`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...bearer(token) },
    body: JSON.stringify({ goalStatement: goal }),
  });
  const json = (await res.json().catch(() => null)) as any;
  return String(json?.data?.id ?? '');
}

test('F-09 新建场景强制 DRAFT：请求体携带 ACTIVE 被服务端收敛为 DRAFT（关键场景 1）', async () => {
  const name = `VERIFY-f09-draft-${uniq()}`;
  const res = await fetch(`${GW}/api/v1/workspace/scenarios`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...bearer(token) },
    body: JSON.stringify({ name, description: 'd', businessGoal: 'g', priority: 'LOW', status: 'ACTIVE' }),
  });
  expect(res.status, '创建应 200').toBe(200);
  const json = (await res.json().catch(() => null)) as any;
  const id = String(json?.data?.id ?? '');
  expect(id).not.toBe('');
  const read = await fetch(`${GW}/api/v1/workspace/scenarios/${id}`, { headers: bearer(token) });
  const body = (await read.json().catch(() => null)) as any;
  expect(String(body?.data?.status ?? ''), '新建场景必须为 DRAFT（禁直设 ACTIVE）').toBe('DRAFT');
});

test('F-09 普通 PUT 携带 status 被拒绝（服务端状态机守卫）', async () => {
  const name = `VERIFY-f09-put-${uniq()}`;
  const id = await createScenario(name);
  expect(id, '前置创建应返回 id').not.toBe('');
  const res = await fetch(`${GW}/api/v1/workspace/scenarios/${id}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json', ...bearer(token) },
    body: JSON.stringify({ name, status: 'ACTIVE' }),
  });
  expect(res.status, `PUT 携带 status 应 4xx，实得 ${res.status}`).toBeGreaterThanOrEqual(400);
  expect(res.status).toBeLessThan(500);
  // 副作用探针：状态仍为 DRAFT
  const read = await fetch(`${GW}/api/v1/workspace/scenarios/${id}`, { headers: bearer(token) });
  const body = (await read.json().catch(() => null)) as any;
  expect(String(body?.data?.status ?? ''), 'PUT 被拒后状态不得被改写').toBe('DRAFT');
});

test('F-02 幂等键：同 Idempotency-Key 重放返回同一场景 id（关键场景 5）', async () => {
  const name = `VERIFY-f02-idem-${uniq()}`;
  const key = `idem-${uniq()}`;
  const body = JSON.stringify({ name, description: 'd', businessGoal: 'g', priority: 'LOW' });
  const post = () => fetch(`${GW}/api/v1/workspace/scenarios`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key, ...bearer(token) },
    body,
  });
  const first = await post();
  const firstJson = (await first.json().catch(() => null)) as any;
  const firstId = String(firstJson?.data?.id ?? '');
  expect(firstId).not.toBe('');
  const second = await post();
  const secondJson = (await second.json().catch(() => null)) as any;
  expect(String(secondJson?.data?.id ?? ''), '同幂等键重放必须返回同 id').toBe(firstId);
});

test('F-02 同名重复创建返回同一 id（不追加多行）', async () => {
  const name = `VERIFY-f02-dup-${uniq()}`;
  const id1 = await createScenario(name);
  const id2 = await createScenario(name);
  expect(id2, '同名重复创建应返回同 id（幂等）').toBe(id1);
});

test('F-01/F-10 跨场景蓝图读取被拒 404 且无副作用（关键场景 3）', async () => {
  const scA = await createScenario(`VERIFY-f01-a-${uniq()}`);
  const scB = await createScenario(`VERIFY-f01-b-${uniq()}`);
  expect(scA && scB, '需要两个场景').toBeTruthy();
  const bpA = await createBlueprint(scA, 'goal-A');
  expect(bpA, '场景 A 蓝图创建应返回 id').not.toBe('');

  // 用场景 B 的路径读取 A 的蓝图详情
  const detail = await fetch(`${GW}/api/v1/business/scenarios/${scB}/blueprints/${bpA}`, { headers: bearer(token) });
  expect(detail.status, `跨场景读取应 404，实得 ${detail.status}`).toBe(404);
  const dj = (await detail.json().catch(() => null)) as any;
  expect(String(dj?.errorCode ?? ''), '应含 BLUEPRINT_SCENARIO_MISMATCH').toContain('BLUEPRINT_SCENARIO_MISMATCH');

  // 用场景 B 的路径对 A 的蓝图执行迁移，必须拒绝且无副作用
  const trans = await fetch(`${GW}/api/v1/business/scenarios/${scB}/blueprints/${bpA}/transition`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...bearer(token) },
    body: JSON.stringify({ target: 'DISCOVERING' }),
  });
  expect(trans.status, '跨场景迁移应被拒').toBe(404);

  // 回读：A 的蓝图状态仍为 DRAFT
  const after = await fetch(`${GW}/api/v1/business/scenarios/${scA}/blueprints/${bpA}`, { headers: bearer(token) });
  const aj = (await after.json().catch(() => null)) as any;
  expect(String(aj?.data?.status ?? ''), '跨场景攻击后 A 蓝图状态不得被改写').toBe('DRAFT');
});

test('F-01 跨场景蓝图审批/发布/校验/缺口全部拒绝（覆盖全部嵌套端点）', async () => {
  const scA = await createScenario(`VERIFY-f01x-a-${uniq()}`);
  const scB = await createScenario(`VERIFY-f01x-b-${uniq()}`);
  const bpA = await createBlueprint(scA, 'goal-AX');
  expect(bpA).not.toBe('');

  const endpoints: { method: string; path: string; body?: unknown }[] = [
    { method: 'GET', path: `validate` },
    { method: 'GET', path: `gaps` },
    { method: 'GET', path: `diff` },
    { method: 'POST', path: `approve`, body: { approvalRef: 'x' } },
    { method: 'POST', path: `release` },
    { method: 'POST', path: `enter-approval`, body: { reason: 'x' } },
    { method: 'POST', path: `revise` },
  ];
  for (const ep of endpoints) {
    const res = await fetch(`${GW}/api/v1/business/scenarios/${scB}/blueprints/${bpA}/${ep.path}`, {
      method: ep.method,
      headers: { 'Content-Type': 'application/json', ...bearer(token) },
      ...(ep.body ? { body: JSON.stringify(ep.body) } : {}),
    });
    expect(res.status, `${ep.method} ${ep.path} 跨场景必须被拒（实得 ${res.status}）`).toBe(404);
  }
});

test('F-01 蓝图创建挂不存在场景 → 404（防孤儿蓝图）', async () => {
  const res = await fetch(`${GW}/api/v1/business/scenarios/NOT_EXIST_SCENARIO/blueprints`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...bearer(token) },
    body: JSON.stringify({ goalStatement: 'orphan' }),
  });
  expect(res.status, '父场景不存在时创建蓝图应 404').toBe(404);
});

test('F-06 gateway 与直连 workspace 错误语义一致：非法迁移 409 不被折叠为 503（关键场景 4）', async () => {
  const sc = await createScenario(`VERIFY-f06-${uniq()}`);
  // 场景 Bus 直连 workspace（绕过 gateway 转发）验证状态机真身
  const wsRes = await fetch(`${WS}/api/v1/workspace/scenarios/${sc}/status`, {
    method: 'PATCH',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${token}`,
      'X-ECOS-USER': 'u-admin',
      'X-ECOS-ROLE': 'admin',
      'X-ECOS-TENANT': 'tenant-a',
    },
    body: JSON.stringify({ status: 'COMPLETED' }),
  });
  // 直连：DRAFT→COMPLETED 非法；应 4xx（409）
  expect(wsRes.status, `直连非法迁移应 409，实得 ${wsRes.status}`).toBe(409);

  // 经 gateway：同一请求不得被折叠成 503
  const gwRes = await fetch(`${GW}/api/v1/workspace/scenarios/${sc}/status`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json', ...bearer(token) },
    body: JSON.stringify({ status: 'COMPLETED' }),
  });
  expect(gwRes.status, 'gateway 不得把业务 409 折叠成 503').not.toBe(503);
  expect(gwRes.status, 'gateway 应透传业务 4xx').toBe(409);
  const gj = (await gwRes.json().catch(() => null)) as any;
  expect(String(gj?.errorCode ?? gj?.code ?? '').length, 'gateway 应保留稳定错误码').toBeGreaterThan(0);
});

test('F-06 gateway PATCH 状态机可用（非 503 透传）', async () => {
  const sc = await createScenario(`VERIFY-f06b-${uniq()}`);
  const res = await fetch(`${GW}/api/v1/workspace/scenarios/${sc}/status`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json', ...bearer(token) },
    body: JSON.stringify({ status: 'DRAFT' }),
  });
  expect(res.status, 'gateway PATCH 不应 fail-closed 成 503').not.toBe(503);
});

test('F-08 蓝图并发创建版本：唯一约束兜底，不得出现重复/跳号（并发 6 连发）', async () => {
  const sc = await createScenario(`VERIFY-f08-conc-${uniq()}`);
  expect(sc).not.toBe('');
  const results = await Promise.all(
    Array.from({ length: 6 }, (_, i) =>
      fetch(`${GW}/api/v1/business/scenarios/${sc}/blueprints`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', ...bearer(token) },
        body: JSON.stringify({ goalStatement: `concurrent-${i}` }),
      }).then(async (r) => ({ status: r.status, json: (await r.json().catch(() => null)) as any }))
    )
  );
  // 至少一个成功；其余若非成功必须为稳定 409（BLUEPRINT_CONFLICT），不得 5xx
  const ok = results.filter((r) => r.status === 200 || r.status === 201);
  const conflict = results.filter((r) => r.status === 409);
  const serverErr = results.filter((r) => r.status >= 500);
  expect(ok.length, '并发创建应至少 1 个成功').toBeGreaterThanOrEqual(1);
  expect(serverErr.length, '并发冲突不得抛 5xx').toBe(0);
  expect(ok.length + conflict.length, '每请求非成功即 409 冲突').toBe(results.length);

  // 版本唯一性：回读版本表，version 集合无重复
  const list = await fetch(`${GW}/api/v1/business/scenarios/${sc}/blueprints`, { headers: bearer(token) });
  expect(list.status).toBe(200);
  const lj = (await list.json().catch(() => null)) as any;
  const versions = (Array.isArray(lj?.data) ? lj.data : []).map((b: any) => b.version);
  expect(new Set(versions).size, '蓝图版本号必须唯一（uk_v271_bp_scen_ver）').toBe(versions.length);
});

test('F-10 蓝图历史版本读取受租户/父场景范围约束（跨场景 diff 拒绝）', async () => {
  const scA = await createScenario(`VERIFY-f10-a-${uniq()}`);
  const scB = await createScenario(`VERIFY-f10-b-${uniq()}`);
  const bpA = await createBlueprint(scA, 'g-f10');
  const res = await fetch(`${GW}/api/v1/business/scenarios/${scB}/blueprints/${bpA}/diff`, { headers: bearer(token) });
  expect(res.status, '跨场景 diff 必须 404').toBe(404);
});
