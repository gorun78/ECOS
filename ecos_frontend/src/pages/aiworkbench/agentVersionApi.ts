/**
 * agentVersionApi — Agent 版本化生命周期端点客户端（P0-05）。
 *
 * <p>发布 / 列表 / 回滚三腿；基址复用 api.ts 的 AIP_AGENTS_BASE 单源。</p>
 * @license Apache-2.0
 */
import { apiFetchData } from '../../api';
import { AIP_AGENTS_BASE } from './api';

export interface AipAgentVersion {
  versionNo: number;
  status: string;
  configHash: string;
  releaseNote?: string;
  publishedBy?: string;
  publishedAt?: string;
  rollbackFrom?: number;
}

/** 发布新版本（对当前配置生成不可变快照；旧 ACTIVE 自动 SUPERSEDED）。 */
export async function publishAgentVersion(agentId: string, releaseNote?: string): Promise<AipAgentVersion> {
  return apiFetchData<AipAgentVersion>(`${AIP_AGENTS_BASE}/${encodeURIComponent(agentId)}/versions`, {
    method: 'POST',
    body: JSON.stringify({ releaseNote }),
  });
}

/** 版本列表（新→旧）。 */
export async function fetchAgentVersions(agentId: string): Promise<AipAgentVersion[]> {
  const data = await apiFetchData<AipAgentVersion[]>(
    `${AIP_AGENTS_BASE}/${encodeURIComponent(agentId)}/versions`,
  );
  return Array.isArray(data) ? data : [];
}

/** 回滚到指定版本（配置快照逐字还原，rollback_from 留痕）。 */
export async function rollbackAgentVersion(agentId: string, versionNo: number): Promise<AipAgentVersion> {
  return apiFetchData<AipAgentVersion>(
    `${AIP_AGENTS_BASE}/${encodeURIComponent(agentId)}/versions/${versionNo}/rollback`,
    { method: 'POST' },
  );
}
