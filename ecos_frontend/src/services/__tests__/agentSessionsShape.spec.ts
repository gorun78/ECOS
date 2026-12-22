/**
 * 调试台会话列表形态兼容单测（2026-12-21）。
 *
 * 回归点：后端 `GET /v1/agent-loop/sessions` 的 data 是分页对象
 * `{ total, sessions: [] }`，不是裸数组。原实现直接透传，调用方
 * `SessionList` 执行 `[...list]` 抛 "list is not iterable"，界面显示该错误文案。
 *
 * @vitest-environment node
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { fetchAgentSessions } from '../../pages/aiworkbench/api';

function stub(body: unknown) {
  vi.stubGlobal('fetch', vi.fn(async () => ({
    ok: true,
    status: 200,
    headers: { get: () => 'application/json' },
    json: async () => body,
    text: async () => JSON.stringify(body),
  })) as unknown as typeof fetch);
}

describe('fetchAgentSessions — 两种 data 形态', () => {
  beforeEach(() => { vi.restoreAllMocks(); });
  afterEach(() => { vi.unstubAllGlobals(); });

  it('data 为分页对象 { total, sessions } 时解包为数组', async () => {
    stub({ code: 0, data: { total: 2, sessions: [{ id: 's1' }, { id: 's2' }] } });
    const list = await fetchAgentSessions('agent-security');
    expect(Array.isArray(list)).toBe(true);
    expect(list.map((s) => s.id)).toEqual(['s1', 's2']);
  });

  it('空分页对象返回空数组（原缺陷即此形态触发 is not iterable）', async () => {
    stub({ code: 0, data: { total: 0, sessions: [] } });
    const list = await fetchAgentSessions('agent-security');
    expect(list).toEqual([]);
    expect(() => [...list]).not.toThrow();
  });

  it('data 为裸数组时保持兼容', async () => {
    stub({ code: 0, data: [{ id: 's1' }] });
    const list = await fetchAgentSessions();
    expect(list.map((s) => s.id)).toEqual(['s1']);
  });

  it('sessions 缺失时降级为空数组，不抛错', async () => {
    stub({ code: 0, data: { total: 0 } });
    const list = await fetchAgentSessions('agent-security');
    expect(list).toEqual([]);
  });
});
