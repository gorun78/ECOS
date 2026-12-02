import { expect, test } from '@playwright/test';
import { loginAsAdmin, call } from '../helpers/ecos';

/**
 * T-5.4（2026-12-01）CI 冒烟子集（REQ-C6）：核心链路最小集，失败即阻断合并。
 *
 * <p>选面纪律：只选「活体实测存在且只读/幂等」的端点（2026-12-01 活体探测 200 的 6 条路径），
 * 不选依赖业务数据写入或第三方 LLM 的链路——冒烟的职责是「平台活着且核心读面通」，
 * 深水区用例仍在 tests/api 全量套件（PR 完整跑）。</p>
 *
 * <p>覆盖核心链路：认证（登录→/me）→ 平台读面（interfaces/alerts/monitor）→
 * 编排读面（pipeline node-types/definitions）→ OAG 面存在性。</p>
 */

test.describe.configure({ timeout: 60_000 });

let token = '';

test.beforeAll(async ({ request }) => {
  token = await loginAsAdmin(request);
});

test.describe('T-5.4 核心链路冒烟', () => {
  test('S1 认证链路：登录发 token，/me 回主体', async ({ request }) => {
    expect(token.length).toBeGreaterThan(20);
    const { status, json } = await call(request, 'GET', '/api/v1/auth/me', { token });
    expect(status, '/api/v1/auth/me').toBe(200);
    expect(json?.success ?? json?.code === 0).toBeTruthy();
  });

  test('S2 平台读面：interfaces 列表可达', async ({ request }) => {
    const { status } = await call(request, 'GET', '/api/v1/interfaces', { token });
    expect(status).toBe(200);
  });

  test('S3 告警读面：alerts 与 monitor/alerts 均可达', async ({ request }) => {
    const a = await call(request, 'GET', '/api/v1/alerts', { token });
    const m = await call(request, 'GET', '/api/v1/monitor/alerts', { token });
    expect(a.status).toBe(200);
    expect(m.status).toBe(200);
  });

  test('S4 编排读面：pipeline node-types 与 definitions 可达', async ({ request }) => {
    const nt = await call(request, 'GET', '/api/v1/pipeline/node-types', { token });
    const defs = await call(request, 'GET', '/api/v1/pipeline/definitions', { token });
    expect(nt.status).toBe(200);
    expect(defs.status).toBe(200);
  });

  test('S5 OAG 面存在（GET 405 即 POST 语义面在位）', async ({ request }) => {
    const { status } = await call(request, 'GET', '/api/v1/oag/health', { token });
    expect([200, 405]).toContain(status);
  });

  test('S6 未认证访问被拒（401/403，防匿名面回潮）', async ({ request }) => {
    const { status } = await call(request, 'GET', '/api/v1/auth/me', { token: '' });
    expect([401, 403]).toContain(status);
  });
});
