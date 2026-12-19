/**
 * wiki.ts — 知识导航 / 治理词条 / 检索设置 契约（B.9 / F04-17）。
 *
 * 覆盖 Tab：`wiki` + `govern/retrieval`（RAG 调试）
 * base 单源：
 *   - KNOWLEDGE_BASE = /api/v1/knowledge
 *   - ONTOLOGY_GLOSSARY_BASE = /api/v1/ontology/glossary（族属主 services/glossary.ts，#145/B6-6 上收）
 *   - COMPLIANCE_RULES_BASE = /api/v1/knowledge/compliance-rules
 *     （#145/B6-7 族单源：本文件即该族属主，声明导出供
 *      `pages/components/govern/RuleRepoTable.tsx` 引用；方向＝页面引服务，不成环）
 *
 * 错误态语义（F04-03）：
 *   - wiki 主数据源（nav taxon / settings）走 `kbFetchData` → 5xx 或 `ECOS-KB-*`
 *     抛 `KbApiError`，WikiPage catch 分支据此渲染「导航表缺失 / 不可用」故障态
 *     （K-55 / ECOS-KB-050），不再静默吞 500 → 空态。
 *   - 一般 RAG 查询走 `apiFetchData`（Tab 侧 `runRAGQuerySSE` 已有降级路径）。
 */
import { apiFetchData } from '../../../api';
import { kbFetchData } from './kbFetch';
import { KNOWLEDGE_BASE } from '../../../api/knowledgeClient';
// #145/B6-6：query/rag/glossary 三族基址上收至各族属主，本域只 import 取值（旧私设声明删除）
import { KNOWLEDGE_QUERY_BASE, KNOWLEDGE_RAG_BASE } from '../../../services/knowledgeQueryApi';
import { ONTOLOGY_GLOSSARY_BASE } from '../../../services/glossary';
import { API_BASE, encodeQueryString } from '../../../services/httpClient';
import type {
  NavProductQuery,
  NavProductPage,
  NavCategoryVO,
} from '../../../services/knowledgeNavApi';
import type {
  KnowledgeSettings,
  GlossaryTerm,
  RuleRepository,
  RuleVersion,
  RagRequest,
  RagResult,
} from '../typesAndConstants';

const KB_V1 = KNOWLEDGE_BASE;
/** #145/B6-7：`/v1/knowledge/compliance-rules` 族单源声明（全仓唯一族体书写点，棘轮在册）。 */
export const COMPLIANCE_RULES_BASE = `${API_BASE}/v1/knowledge/compliance-rules`;

// ── KB Workbench settings（检索参数：vector/chunk/overlap/maxRetrieval） ─────────

export async function getSettings(): Promise<KnowledgeSettings> {
  try {
    const data = await apiFetchData<KnowledgeSettings>(`${KNOWLEDGE_BASE}/settings`);
    return data || {
      defaultVectorModel: 'text-embedding-004',
      defaultChunkSize: 512,
      defaultOverlap: 50,
      neo4jEnabled: false,
      autoSyncEnabled: false,
      maxRetrievalResults: 5,
    };
  } catch {
    return {
      defaultVectorModel: 'text-embedding-004',
      defaultChunkSize: 512,
      defaultOverlap: 50,
      neo4jEnabled: false,
      autoSyncEnabled: false,
      maxRetrievalResults: 5,
    };
  }
}

export async function updateSettings(data: Partial<KnowledgeSettings>) {
  return apiFetchData(`${KNOWLEDGE_BASE}/settings`, {
    method: 'PUT',
    body: JSON.stringify(data),
  });
}

// ── Glossary（术语表 / nav taxon，K5 知识导航主数据源） ─────────────────────────

/** k5 术语表；5xx / ECOS-KB-*（含 ECOS-KB-050「nav 表不存在」）抛 KbApiError */
export async function kbFetchGlossaryTerms(
  params?: { domain?: string; status?: string },
  limit = 200,
): Promise<GlossaryTerm[]> {
  const qs = new URLSearchParams();
  if (params?.domain) qs.set('domain', params.domain);
  if (params?.status) qs.set('status', params.status);
  qs.set('limit', String(limit));
  const url = `${ONTOLOGY_GLOSSARY_BASE}/terms?${qs.toString()}`;
  return kbFetchData<GlossaryTerm[]>(url);
}

/** 通用 lexicon CRUD（拿 KbApiError 供 Tab 判定 error/empty 分治） */
export async function kbCreateGlossaryTerm(data: { name: string; definition: string; domain?: string }) {
  return kbFetchData(`${ONTOLOGY_GLOSSARY_BASE}/terms`, { method: 'POST', body: JSON.stringify(data) });
}

export async function kbUpdateGlossaryTerm(id: string, data: Record<string, unknown>) {
  return kbFetchData(`${ONTOLOGY_GLOSSARY_BASE}/terms/${id}`, { method: 'PUT', body: JSON.stringify(data) });
}

export async function kbDeleteGlossaryTerm(id: string) {
  return kbFetchData(`${ONTOLOGY_GLOSSARY_BASE}/terms/${id}`, { method: 'DELETE' });
}

// 兼容：保留旧 silent 版（旧 Tab 不 catch KbApiError 时不会崩）
export async function fetchGlossaryTerms(
  params?: { domain?: string; status?: string },
): Promise<GlossaryTerm[]> {
  try {
    const data = await apiFetchData<GlossaryTerm[]>(
      (() => {
        const qs = new URLSearchParams();
        if (params?.domain) qs.set('domain', params.domain);
        if (params?.status) qs.set('status', params.status);
        const q = qs.toString();
        return q ? `${ONTOLOGY_GLOSSARY_BASE}/terms?${q}` : `${ONTOLOGY_GLOSSARY_BASE}/terms`;
      })(),
    );
    return Array.isArray(data) ? data : [];
  } catch {
    return [];
  }
}

export async function createGlossaryTerm(data: { name: string; definition: string; domain?: string }) {
  return apiFetchData(`${ONTOLOGY_GLOSSARY_BASE}/terms`, { method: 'POST', body: JSON.stringify(data) });
}

export async function updateGlossaryTerm(id: string, data: Record<string, unknown>) {
  return apiFetchData(`${ONTOLOGY_GLOSSARY_BASE}/terms/${id}`, { method: 'PUT', body: JSON.stringify(data) });
}

export async function deleteGlossaryTerm(id: string) {
  return apiFetchData(`${ONTOLOGY_GLOSSARY_BASE}/terms/${id}`, { method: 'DELETE' });
}

// ── RAG / retrieval（govern/retrieval Tab） ─────────────────────────────────────

export async function runRAGQuery(req: RagRequest): Promise<RagResult> {
  try {
    const data = await apiFetchData<RagResult>(KNOWLEDGE_RAG_BASE, {
      method: 'POST',
      body: JSON.stringify(req),
    });
    return data || { answer: '', sources: [], tokensUsed: 0 };
  } catch {
    return { answer: '', sources: [], tokensUsed: 0 };
  }
}

/**
 * 显式 Rpc 版本 — 供 govern/retrieval Tab 走 KbApiError 判定 error 态。
 * `RagResult.vectorDegraded?` 由 govern/retrieval Tab 展示「向量降级」横幅。
 */
export async function kbRunRAGQuery(req: RagRequest): Promise<RagResult> {
  return kbFetchData<RagResult>(KNOWLEDGE_RAG_BASE, {
    method: 'POST',
    body: JSON.stringify(req),
  });
}

export async function runKnowledgeQuery(query: string) {
  try {
    return await apiFetchData(KNOWLEDGE_QUERY_BASE, {
      method: 'POST',
      body: JSON.stringify({ query }),
    });
  } catch {
    return [];
  }
}

// ── RuleRepository（K6 治理规则库，兼容旧 import surface） ─────────────────────

/**
 * KbApiError 版知识导航资产列表（F04-03）。
 * 走 kbFetchData → 5xx / ECOS-KB-050「nav 表不存在」抛 KbApiError，
 * WikiPage 据此渲染显式故障态（而非「暂无数据」空态）。
 */
export async function kbFetchNavProducts(query: NavProductQuery): Promise<NavProductPage> {
  const params = new URLSearchParams();
  if (query.keyword) params.set('keyword', query.keyword);
  if (query.domain) params.set('domain', query.domain);
  if (query.categoryIds && query.categoryIds.length > 0) {
    query.categoryIds.forEach((cid) => params.append('categoryIds', cid));
  }
  if (query.tags && query.tags.length > 0) {
    query.tags.forEach((t) => params.append('tags', t));
  }
  params.set('pageNum', String(query.pageNum ?? 1));
  params.set('pageSize', String(query.pageSize ?? 20));
  const url = encodeQueryString(`${API_BASE}/v1/knowledge/nav/products?${params.toString()}`);
  return kbFetchData<NavProductPage>(url);
}

/** KbApiError 版知识导航分类树（F04-03，供 wiki 分类树懒加载显式故障态） */
export async function kbFetchNavCategories(domain: string, parentId?: string | null, search?: string): Promise<NavCategoryVO[]> {
  const params = new URLSearchParams();
  params.set('domain', domain);
  if (parentId) params.set('parentId', parentId);
  if (search) params.set('search', search);
  return kbFetchData<NavCategoryVO[]>(`${API_BASE}/v1/knowledge/nav/categories?${params.toString()}`);
}

export async function fetchRules(
  params?: { domain?: string; status?: string; keyword?: string },
): Promise<RuleRepository[]> {
  const qs = new URLSearchParams();
  if (params?.domain) qs.set('domain', params.domain);
  if (params?.status) qs.set('status', params.status);
  if (params?.keyword) qs.set('keyword', params.keyword);
  const query = qs.toString();
  const url = query ? `${COMPLIANCE_RULES_BASE}?${query}` : COMPLIANCE_RULES_BASE;
  try {
    const data = await apiFetchData<RuleRepository[]>(url);
    return Array.isArray(data) ? data : [];
  } catch {
    return [];
  }
}

export async function kbFetchRules(
  params?: { domain?: string; status?: string; keyword?: string },
): Promise<RuleRepository[]> {
  const qs = new URLSearchParams();
  if (params?.domain) qs.set('domain', params.domain);
  if (params?.status) qs.set('status', params.status);
  if (params?.keyword) qs.set('keyword', params.keyword);
  const query = qs.toString();
  const url = query ? `${COMPLIANCE_RULES_BASE}?${query}` : COMPLIANCE_RULES_BASE;
  return kbFetchData<RuleRepository[]>(url);
}

export async function createRule(data: Partial<RuleRepository>) {
  return apiFetchData<RuleRepository>(COMPLIANCE_RULES_BASE, { method: 'POST', body: JSON.stringify(data) });
}

export async function updateRule(id: string, data: Partial<RuleRepository>) {
  return apiFetchData<RuleRepository>(`${COMPLIANCE_RULES_BASE}/${id}`, { method: 'PUT', body: JSON.stringify(data) });
}

export async function deleteRule(id: string) {
  return apiFetchData(`${COMPLIANCE_RULES_BASE}/${id}`, { method: 'DELETE' });
}

export async function fetchRuleVersions(ruleId: string): Promise<RuleVersion[]> {
  try {
    const data = await apiFetchData<RuleVersion[]>(`${COMPLIANCE_RULES_BASE}/${ruleId}/versions`);
    return Array.isArray(data) ? data : [];
  } catch {
    return [];
  }
}

export async function kbFetchRuleVersions(ruleId: string): Promise<RuleVersion[]> {
  return kbFetchData<RuleVersion[]>(`${COMPLIANCE_RULES_BASE}/${ruleId}/versions`);
}

/** V394：专家规则执行统计（规则中心列表消费；失败返回空表，不造数）。 */
export interface RuleExecutionStat {
  ruleId?: string;
  rule_id?: string;
  execCount?: number;
  exec_count?: number;
  firedCount?: number;
  fired_count?: number;
  avgElapsedMs?: number;
  avg_elapsed_ms?: number;
  lastExecutedAt?: string;
  last_executed_at?: string;
}

export async function fetchRuleExecutionStats(limit = 100): Promise<RuleExecutionStat[]> {
  try {
    const data = await apiFetchData<RuleExecutionStat[]>(
      `${API_BASE}/v1/knowledge/rules/stats?limit=${limit}`);
    return Array.isArray(data) ? data : [];
  } catch {
    return [];
  }
}
