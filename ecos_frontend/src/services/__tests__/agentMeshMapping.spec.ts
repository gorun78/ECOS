/**
 * agentMeshMapping — 内置标记与超参映射单测（2026-12-21 智能体界面重组批）。
 *
 * 钉住三件事：
 *  1. role='builtin' → isBuiltin=true（分组真值），普通 role → false；
 *  2. metadata.temperature/topP/maxTokens 有值才映射，缺省为 undefined（不合成默认值）；
 *  3. toMeshAgentEntity 仅当调用方显式给出超参时才写 metadata（未编辑不污染既有值）。
 *
 * @vitest-environment node
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { convertMeshAgentToAIP, toMeshAgentEntity, type AgentMeshAgentRaw } from '../agentMeshMapping';
import { fetchGuardrailPolicies } from '../../pages/aiworkbench/api';

function raw(over: Partial<AgentMeshAgentRaw> = {}): AgentMeshAgentRaw {
  return {
    id: 'a1',
    name: '测试智能体',
    role: 'assistant',
    description: '',
    systemPrompt: '',
    status: 'ACTIVE',
    metadata: '{}',
    ...over,
  };
}

describe('agentMeshMapping — 内置分组与超参', () => {
  it('role=builtin ⇒ isBuiltin=true；普通 role ⇒ false', () => {
    expect(convertMeshAgentToAIP(raw({ role: 'builtin' })).isBuiltin).toBe(true);
    expect(convertMeshAgentToAIP(raw({ role: 'BUILTIN' })).isBuiltin).toBe(true);
    expect(convertMeshAgentToAIP(raw({ role: 'assistant' })).isBuiltin).toBe(false);
  });

  it('metadata 超参有值才映射，缺省 undefined（禁合成）', () => {
    const withParams = convertMeshAgentToAIP(raw({
      metadata: JSON.stringify({ temperature: 0.7, topP: 0.85, maxTokens: 4096 }),
    }));
    expect(withParams.temperature).toBe(0.7);
    expect(withParams.topP).toBe(0.85);
    expect(withParams.maxTokens).toBe(4096);

    const withoutParams = convertMeshAgentToAIP(raw());
    expect(withoutParams.temperature).toBeUndefined();
    expect(withoutParams.topP).toBeUndefined();
    expect(withoutParams.maxTokens).toBeUndefined();
  });

  it('toMeshAgentEntity 仅在显式给出超参时写 metadata（未编辑不覆盖既有值）', () => {
    const noParams = JSON.parse(String(toMeshAgentEntity({ id: 'a1', name: 'x' }).metadata));
    expect('temperature' in noParams).toBe(false);
    expect('topP' in noParams).toBe(false);
    expect('maxTokens' in noParams).toBe(false);

    const withParams = JSON.parse(String(toMeshAgentEntity({
      id: 'a1', name: 'x', temperature: 0.2, topP: 0.8, maxTokens: 1024,
    }).metadata));
    expect(withParams.temperature).toBe(0.2);
    expect(withParams.topP).toBe(0.8);
    expect(withParams.maxTokens).toBe(1024);
  });
});

// ── 护栏启用态三形态解析（同一批修复的连带回归）──
describe('convertPolicyToGuardrail — isEnabled 三形态', () => {
  const stub = (rows: unknown[]) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      headers: { get: () => 'application/json' },
      json: async () => ({ code: 200, data: rows }),
      text: async () => JSON.stringify({ code: 200, data: rows }),
    }) as unknown as typeof fetch);
  };
  beforeEach(() => { vi.restoreAllMocks(); });
  afterEach(() => { vi.unstubAllGlobals(); });

  it('服务层回执 isEnabled / DB 列 is_enabled / 历史 enabled 均能解析', async () => {
    stub([
      { id: 'g1', name: 'A', isEnabled: false },
      { id: 'g2', name: 'B', is_enabled: false },
      { id: 'g3', name: 'C', enabled: false },
      { id: 'g4', name: 'D' },
    ]);
    const list = await fetchGuardrailPolicies();
    expect(list.map((g) => g.isEnabled)).toEqual([false, false, false, true]);
  });
});
