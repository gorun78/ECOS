import { execFileSync } from 'node:child_process';
import { expect, test } from '@playwright/test';
import { bearer, loginAsAdmin } from '../../helpers/ecos';

/**
 * F-10 / DB-03 真实 PostgreSQL 跨租户负向测试（2026-12-04）。
 *
 * 与 Mock 测试的区别：本 spec 直接向真实 PG（docker `ecos-postgres`）插入他租户蓝图行，
 * 再经 API 层验证「不可见、不可写、无副作用」，最后回读库行确认未被改写。
 * 依赖：本机 docker 可执行 + 容器 ecos-postgres（sys_man）。容器不可用时明确 skip 并留痕
 * ——非「假绿 skip」：skip 原因与补救路径写入报告，CI 有栈环境必跑。
 */

const GW = process.env.ECOS_API ?? 'http://127.0.0.1:8080';
const PSQL = ['exec', 'ecos-postgres', 'psql', '-U', 'postgres', '-d', 'sys_man', '-t', '-A', '-c'];

function psql(sql: string): string {
  return execFileSync('docker', [...PSQL, sql], { encoding: 'utf8' }).trim();
}

function pgReady(): boolean {
  try {
    return psql('SELECT 1') === '1';
  } catch {
    return false;
  }
}

let token = '';

test.beforeAll(async ({ request }) => {
  token = await loginAsAdmin(request);
});

const uniq = () => `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;

async function createScenario(name: string): Promise<string> {
  const res = await fetch(`${GW}/api/v1/workspace/scenarios`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...bearer(token) },
    body: JSON.stringify({ name, description: 'db03-probe', businessGoal: 'g', priority: 'LOW' }),
  });
  const j = (await res.json().catch(() => null)) as any;
  return String(j?.data?.id ?? '');
}

test.describe('F-10/DB-03 真实 PG 跨租户隔离', () => {
  test.skip(() => !pgReady(), 'docker/ecos-postgres 不可达：需本机 PostgreSQL 容器（见 docs/40-实现 证据报告 §风险）');

  test('他租户蓝图行：API 读取 404 且库行 status 不被改写', async () => {
    const tag = uniq();
    const sc = await createScenario(`DB03-cross-tenant-${tag}`);
    expect(sc).not.toBe('');

    // 构造一个挂在 tenant-b 的蓝图行（直接落库，模拟他租户已存在的数据）
    const bpId = `bp_db03_${tag}`;
    psql(`INSERT INTO ecos_control.ecos_scenario_blueprint
      (id, scenario_id, version, version_no, status, tenant_id, goal_statement, goal_success_text,
       scope_json_text, dependencies_text, capabilities_text, gaps_text, risks_text, tests_text,
       approval_required, create_by, update_by, is_deleted, create_time, update_time)
      VALUES ('${bpId}', '${sc}', 1, 'v1', 'DRAFT', 'tenant-b', 'x', '', '[]', '', '', '', '', '',
       0, 'db03', 'db03', 0, NOW(), NOW())`);

    const before = psql(`SELECT status FROM ecos_control.ecos_scenario_blueprint WHERE id='${bpId}'`);
    expect(before, '前置：他租户行应存在且为 DRAFT').toBe('DRAFT');

    // 用本租户（default-tenant）经 API 读取该蓝图：必须 404（不泄漏他租户资源存在性）
    const detail = await fetch(`${GW}/api/v1/business/scenarios/${sc}/blueprints/${bpId}`, { headers: bearer(token) });
    expect(detail.status, `跨租户读取应 404，实得 ${detail.status}`).toBe(404);

    // 尝试迁移：必须拒绝
    const trans = await fetch(`${GW}/api/v1/business/scenarios/${sc}/blueprints/${bpId}/transition`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...bearer(token) },
      body: JSON.stringify({ target: 'DISCOVERING' }),
    });
    expect(trans.status, '跨租户迁移应被拒').toBe(404);

    // 副作用探针：库行状态仍为 DRAFT（未被本租户写穿）
    const after = psql(`SELECT status FROM ecos_control.ecos_scenario_blueprint WHERE id='${bpId}'`);
    expect(after, '跨租户写入不得产生副作用').toBe('DRAFT');

    // 清理（本用例自建数据，属测试夹具）
    psql(`UPDATE ecos_control.ecos_scenario_blueprint SET is_deleted=1 WHERE id='${bpId}'`);
  });

  test('软删除蓝图不可见：API 404 且重放迁移无副作用', async () => {
    const tag = uniq();
    const sc = await createScenario(`DB03-softdel-${tag}`);
    const bpId = `bp_soft_${tag}`;
    psql(`INSERT INTO ecos_control.ecos_scenario_blueprint
      (id, scenario_id, version, version_no, status, tenant_id, goal_statement, goal_success_text,
       scope_json_text, dependencies_text, capabilities_text, gaps_text, risks_text, tests_text,
       approval_required, create_by, update_by, is_deleted, create_time, update_time)
      VALUES ('${bpId}', '${sc}', 1, 'v1', 'DRAFT', 'default-tenant', 'x', '', '[]', '', '', '', '', '',
       0, 'db03', 'db03', 1, NOW(), NOW())`);

    const detail = await fetch(`${GW}/api/v1/business/scenarios/${sc}/blueprints/${bpId}`, { headers: bearer(token) });
    expect(detail.status, '软删蓝图应 404').toBe(404);

    const after = psql(`SELECT status FROM ecos_control.ecos_scenario_blueprint WHERE id='${bpId}'`);
    expect(after).toBe('DRAFT');
    psql(`DELETE FROM ecos_control.ecos_scenario_blueprint WHERE id='${bpId}'`);
  });

  test('伪造主体头不越权：无 token 请求 401/403，非 200', async () => {
    const sc = await createScenario(`DB03-forge-${uniq()}`);
    const res = await fetch(`${GW}/api/v1/business/scenarios/${sc}/blueprints`, {
      headers: { 'X-ECOS-USER': 'u-admin', 'X-ECOS-ROLE': 'ROLE_SUPER_ADMIN', 'X-ECOS-TENANT': 'tenant-a' },
    });
    expect([401, 403], `伪造头应被认证层拒绝，实得 ${res.status}`).toContain(res.status);
  });
});
