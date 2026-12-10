/**
 * 场景上下文生命周期客户端（2026-12-09 场景上下文方案批次 E）。
 *
 * 端点在 workspace 场景层（:18090 / gateway 承流）：
 *   POST /api/v1/workspace/scenarios/{id}/context/prewarm    运行前预加载到缓存
 *   POST /api/v1/workspace/scenarios/{id}/context/resolve    解析当前上下文（缓存→快照→现场）
 *
 * 失败语义直传：prewarm 不可用 → 503 错误体；resolve 不可用 → available=false（如实降级标记）。
 */
import { apiFetchData } from '../api';
import { API_BASE } from './httpClient';

const SCENARIOS_BASE = `${API_BASE}/v1/workspace/scenarios`;

export interface ContextResolveVO {
  available: boolean;
  contextDigest: string | null;
  resolvedFrom: 'CACHE' | 'SNAPSHOT' | 'LIVE' | 'UNAVAILABLE';
  definitionVersion: string;
}

export interface ContextPrewarmVO {
  scenarioId: string;
  definitionVersion: string;
  contextDigest: string;
  cacheHitBefore: boolean;
  cached: boolean;
}

export function prewarmScenarioContext(scenarioId: string, tenantId?: string): Promise<ContextPrewarmVO> {
  return apiFetchData<ContextPrewarmVO>(`${SCENARIOS_BASE}/${encodeURIComponent(scenarioId)}/context/prewarm`, {
    method: 'POST',
    body: JSON.stringify({ tenantId }),
  });
}

export function resolveScenarioContext(scenarioId: string, tenantId?: string): Promise<ContextResolveVO> {
  return apiFetchData<ContextResolveVO>(`${SCENARIOS_BASE}/${encodeURIComponent(scenarioId)}/context/resolve`, {
    method: 'POST',
    body: JSON.stringify({ tenantId }),
  });
}
