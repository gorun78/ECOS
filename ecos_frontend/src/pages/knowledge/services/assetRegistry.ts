/**
 * assetRegistry.ts — TASK-004/012 统一知识资产注册与血缘前端契约。
 *
 * 后端（kb-engine）：`/api/v1/knowledge/registry/*`
 *   POST /assets                          注册（幂等）
 *   GET  /assets?assetType=&domain=       分页列表
 *   GET  /assets/{assetId}                详情
 *   POST /assets/{assetId}/links          登记血缘（downstreamId + relationType）
 *   GET  /assets/{assetId}/impact?maxDepth 影响分析（上游/下游多跳）
 *
 * base 单源：`KNOWLEDGE_BASE`（/api/v1/knowledge），禁字面量 `/api`。
 */
import { KNOWLEDGE_BASE } from '../../../api/knowledgeClient';
import { kbFetchData } from './kbFetch';

const REGISTRY_BASE = `${KNOWLEDGE_BASE}/registry`;

/**
 * TASK-010 验收②：按来源反查派生资产（DOCUMENT + docId → 派生图谱/规则/认知资产登记行）。
 * 只读；空表如实返回空列表（不伪造派生关系）。
 */
export async function fetchAssetsBySource(sourceType: string, sourceId: string): Promise<KnowledgeAsset[]> {
  const q = new URLSearchParams({ sourceType, sourceId }).toString();
  return kbFetchData<KnowledgeAsset[]>(`${REGISTRY_BASE}/assets/by-source?${q}`);
}

export interface KnowledgeAsset {
  asset_id: string;
  asset_type: string;
  asset_name: string;
  domain: string;
  source_type?: string | null;
  source_id?: string | null;
  current_version?: number;
  lifecycle_status?: string;
  quality_status?: string;
  publish_status?: string;
  owner_id?: string | null;
  create_time?: string;
  update_time?: string;
  [key: string]: unknown;
}

export interface ImpactNode {
  assetId: string;
  relationType: string;
  depth: number;
}

export interface ImpactReport {
  assetId: string;
  maxDepth: number;
  upstream: ImpactNode[];
  downstream: ImpactNode[];
}

export async function fetchAssets(params: {
  assetType?: string;
  domain?: string;
  pageNum?: number;
  pageSize?: number;
} = {}): Promise<KnowledgeAsset[]> {
  const q = new URLSearchParams();
  if (params.assetType) q.set('assetType', params.assetType);
  if (params.domain) q.set('domain', params.domain);
  q.set('pageNum', String(params.pageNum ?? 1));
  q.set('pageSize', String(params.pageSize ?? 20));
  return kbFetchData<KnowledgeAsset[]>(`${REGISTRY_BASE}/assets?${q.toString()}`);
}

export async function fetchAsset(assetId: string): Promise<KnowledgeAsset> {
  return kbFetchData<KnowledgeAsset>(`${REGISTRY_BASE}/assets/${encodeURIComponent(assetId)}`);
}

export async function registerAsset(body: {
  assetType: string;
  assetName: string;
  domain?: string;
  sourceType?: string;
  sourceId?: string;
  ownerId?: string;
}): Promise<KnowledgeAsset> {
  return kbFetchData<KnowledgeAsset>(`${REGISTRY_BASE}/assets`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}

export async function linkAsset(
  upstreamAssetId: string,
  downstreamId: string,
  relationType: 'DERIVED_FROM' | 'REFERENCES' | 'DEPENDS_ON',
): Promise<{ upstreamId: string; downstreamId: string; relationType: string }> {
  return kbFetchData(`${REGISTRY_BASE}/assets/${encodeURIComponent(upstreamAssetId)}/links`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ downstreamId, relationType }),
  });
}

export async function fetchImpact(assetId: string, maxDepth = 3): Promise<ImpactReport> {
  return kbFetchData<ImpactReport>(
    `${REGISTRY_BASE}/assets/${encodeURIComponent(assetId)}/impact?maxDepth=${maxDepth}`,
  );
}

export interface AssetLifecycle {
  assetId: string;
  events: Array<Record<string, unknown>>;
  versions: Array<Record<string, unknown>>;
}

/** TASK-005：资产生命周期（事件流 + 历史版本，后端倒序返回）。 */
export async function fetchLifecycle(assetId: string, limit = 50): Promise<AssetLifecycle> {
  return kbFetchData<AssetLifecycle>(
    `${REGISTRY_BASE}/assets/${encodeURIComponent(assetId)}/lifecycle?limit=${limit}`,
  );
}
