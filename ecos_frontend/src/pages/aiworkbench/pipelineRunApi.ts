/**
 * pipelineRunApi — AIP 编排运行事实源端点客户端（P0-01/P0-04）。
 *
 * <p>从 api.ts 拆出的单一职责模块：run 启动/查询/取消/列表；
 * 基址走 API_BASE 单源（禁私设 /api 字面量）。</p>
 * @license Apache-2.0
 */
import { apiFetchData } from '../../api';
// 单源（D-B5-40）：AIP 编排基址只在 api.ts 构造，本模块只消费，禁二次拼装
import { AIP_PIPELINES_BASE } from './api';

export interface AipPipelineRunView {
  runId: string;
  executionId?: string;
  pipelineId: string;
  pipelineName?: string;
  /** QUEUED | RUNNING | SUCCEEDED | FAILED | CANCELLED | TIMED_OUT | PENDING_APPROVAL | REJECTED */
  status: string;
  definitionVersion?: string;
  definitionHash?: string;
  errorCode?: string;
  errorMessage?: string;
  nodeTraces?: Record<string, {
    nodeId?: string;
    nodeName?: string;
    status?: string;
    latencyMs?: number;
    error?: string;
    output?: string;
  }>;
  approval?: { status?: string };
}

/** 异步启动运行（提交即返回 runId；同 idempotencyKey 不重复执行副作用）。 */
export async function startPipelineRun(
  pipelineId: string,
  body: Record<string, unknown> & { idempotencyKey?: string; timeoutMillis?: number },
): Promise<AipPipelineRunView> {
  return apiFetchData<AipPipelineRunView>(
    `${AIP_PIPELINES_BASE}/${encodeURIComponent(pipelineId)}/runs`,
    { method: 'POST', body: JSON.stringify(body) },
  );
}

/** 运行详情（重启后从 DB 还原）。 */
export async function fetchPipelineRun(runId: string): Promise<AipPipelineRunView> {
  return apiFetchData<AipPipelineRunView>(
    `${AIP_PIPELINES_BASE}/runs/${encodeURIComponent(runId)}`,
  );
}

/** 请求取消（终态运行返回 409，调用方按「已终态」处理）。 */
export async function cancelPipelineRun(runId: string): Promise<AipPipelineRunView> {
  return apiFetchData<AipPipelineRunView>(
    `${AIP_PIPELINES_BASE}/runs/${encodeURIComponent(runId)}/cancel`,
    { method: 'POST' },
  );
}

/** 运行列表（可选 pipelineId/status 过滤）。 */
export async function fetchPipelineRuns(params?: {
  pipelineId?: string;
  status?: string;
  limit?: number;
  offset?: number;
}): Promise<AipPipelineRunView[]> {
  const qs = new URLSearchParams();
  if (params?.pipelineId) qs.set('pipelineId', params.pipelineId);
  if (params?.status) qs.set('status', params.status);
  if (params?.limit != null) qs.set('limit', String(params.limit));
  if (params?.offset != null) qs.set('offset', String(params.offset));
  const suffix = qs.toString() ? `?${qs.toString()}` : '';
  const data = await apiFetchData<AipPipelineRunView[]>(`${AIP_PIPELINES_BASE}/run-list${suffix}`);
  return Array.isArray(data) ? data : [];
}
