/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

export interface AIPLogicBlock {
  id: string;
  type: 'input' | 'query_ontology' | 'llm' | 'ontology_action' | 'output';
  name: string;
  config: {
    variableName?: string;
    dataType?: string;
    queryTarget?: string;
    queryFilter?: string;
    modelId?: string;
    systemPrompt?: string;
    userPromptTemplate?: string;
    temperature?: number;
    actionTypeId?: string;
    actionMapping?: Record<string, string>;
    outputSchema?: string;
  };
}

export interface AIPLogicPipeline {
  id: string;
  name: string;
  description: string;
  status: 'active' | 'draft' | 'deprecated';
  creator: string;
  lastUpdated: string;
  inputs: Array<{ name: string; type: string; placeholder?: string }>;
  blocks: AIPLogicBlock[];
  testInputs?: Record<string, string>;
  /** V329：画布快照（存在即优先用于还原画布；缺省时回落 blocks → 旧形态） */
  graph?: AipPipelineGraph;
  /**
   * 来源真相（真值 = 后端 template_ref）：以 `builtin/` 开头的为内置模板实例化管线。
   * 2026-12-21 起由列表/详情接口返回，前端据此分组（内置默认收起）。
   */
  templateRef?: string;
}

export interface AIPAgent {
  id: string;
  name: string;
  avatar: string; // Lucide icon name
  role: string;
  description: string;
  modelId: string;
  systemPrompt: string;
  assignedTools: {
    actionIds: string[];
    functionIds: string[];
  };
  guardrailIds: string[];
  status: 'active' | 'development';
  lastModified: string;
  /** 内置智能体标记（真值 = 后端 role='builtin'）；内置项禁删，前端据此分组 */
  isBuiltin?: boolean;
  /** 生成超参（真值 = metadata.temperature/topP/maxTokens；缺省未配置） */
  temperature?: number;
  topP?: number;
  maxTokens?: number;
  // ── Copilot 内置智能体扩展（metadata 单源；非内置智能体为空/未定义） ──
  /** 所属引擎（data-engine/ontology-engine/kb-engine/ai-engine/workspace/security-engine） */
  engine?: string;
  /** 页面路由前缀（Copilot 按当前界面自动切换） */
  routes?: string[];
  /** 引擎工具白名单（真值 = metadata.toolWhitelist；空数组 = 未配置） */
  toolWhitelist?: string[];
  /**
   * 本体绑定（真值 = metadata.ontologyBinding；后端种子缺省为空数组，禁合成）。
   * objects = 授权读取的本体对象类型 code/id 集合；
   * actions/functions 与工具白名单同源冗余落此，便于整包读写。
   */
  ontologyBinding?: { objects: string[]; actions: string[]; functions: string[] };
  /** RAG 知识库绑定 {docIds, categories, topK} */
  rag?: { docIds: string[]; categories: string[]; topK: number };
  /** 发布与嵌入 {status, version, channel} */
  publish?: { status: 'draft' | 'published'; version: number; channel?: string };
}

export interface AIPModel {
  id: string;
  displayName: string;
  /** 历史/兼容字段（displayName 的别名） */
  name?: string;
  provider: 'Google' | 'Anthropic' | 'OpenAI' | 'Meta' | 'On-Premises';
  type: 'language' | 'vision' | 'embedding' | 'audio';
  status: 'connected' | 'testing' | 'offline';
  /** 后端未提供时保持 undefined，UI 显示「未知」，禁止合成默认值（无假真理） */
  maxContext?: string;
  latencyMs?: number;
  costPerMillion?: string;
  inputCost?: string;
  outputCost?: string;
  healthRate?: number;
  temperature?: number;
}

export interface AIPGuardrail {
  id: string;
  name: string;
  type: 'pii_redaction' | 'hallucination_check' | 'human_approval' | 'harm_filter' | 'compliance_eval';
  description: string;
  isEnabled: boolean;
  severity: 'block' | 'warn' | 'audit_only';
  parameters: {
    piiTypes?: string[];
    confidenceThreshold?: number;
    requiredActionIds?: string[];
    toxicThreshold?: number;
  };
}

export interface AIPAuditLog {
  id: string;
  timestamp: string;
  source: string; // e.g., 'Agent Studio', 'Logic Pipeline'
  assetName: string;
  user: string;
  inputTokens: number;
  outputTokens: number;
  status: 'allowed' | 'blocked' | 'flagged' | 'pending_approval';
  actionTaken?: string;
  details: string;
  /** true = 前端本地乐观追加（尚未持久化）；仅用于 UI 标注，永不冒充后端数据 */
  localOrigin?: boolean;
}

export interface AIPPostAction {
  type: string;
  params: Record<string, string>;
}

export interface AIPActionType {
  id: string;
  name: string;
  objectTypeId: string;
  objectTypeName: string;
  preconditions: Record<string, unknown>[];
  postActions: AIPPostAction[];
  auditEnabled: boolean;
  enabled: boolean;
  createdAt?: string;
  updatedAt?: string;
}

export interface ExecuteActionResult {
  success: boolean;
  auditId?: string;
  preconditionResults: Array<{ key: string; passed: boolean; message: string }>;
  changes: Array<{ field: string; before: string; after: string }>;
  postActionStatuses: Array<{ type: string; status: 'success' | 'failed'; message: string }>;
}

// ── Evaluation Types ────────────────────────────────────────────

export interface EvaluationQuestion {
  id: string;
  question: string;
  category: string;
}

export interface EvaluationQuestionSet {
  id: string;
  name: string;
  description: string;
  questions: EvaluationQuestion[];
}

export interface EvaluationResult {
  questionId: string;
  question: string;
  category: string;
  /** 引擎加权综合分（1-5 制，原样呈现，禁换算成百分制假分） */
  score: number;
  status: 'pending' | 'running' | 'completed' | 'failed';
  response?: string;
  latency?: number;
  /** 引擎裁判理由（真实返回） */
  judgeReason?: string;
}

export interface EvaluationSession {
  id: string;
  agentId: string;
  questionSetId: string;
  status: 'idle' | 'running' | 'completed';
  progress: number;
  results: EvaluationResult[];
  radarScores: Record<string, number>;
}

// ── Agent Platform Types (PMO-17) ────────────────────────────

export interface AIPAgentTemplate {
  id: string;
  name: string;
  icon: string;
  description: string;
  model: string;
  temperature: number;
  maxIterations: number;
  category: 'chat' | 'workflow' | 'retrieval' | 'codegen' | 'vision' | 'data';
  isInstantiated: boolean;
}

export interface AIPAgentMetrics {
  agentId: string;
  agentName: string;
  totalCalls: number;
  successRate: number;
  avgLatencyMs: number;
  p99LatencyMs: number;
  // 24h/7d/30d trend data points
  trend24h: number[];
  trend7d: number[];
  trend30d: number[];
  lastUpdated: string;
}

export interface AIPAgentError {
  id: string;
  timestamp: string;
  agentId: string;
  agentName: string;
  errorMessage: string;
  traceId: string;
  status: 'unresolved' | 'investigating' | 'resolved';
}

export interface AIPAgentVersion {
  id: string;
  agentId: string;
  version: number;
  config: string; // JSON string of the full agent config
  createdAt: string;
}

// ── Logic Canvas Types (PMO-18) ────────────────────────────

export type LogicNodeType = 'llm' | 'tool' | 'ontology' | 'approval' | 'condition' | 'trigger';

export type LogicNodeStatus = 'idle' | 'running' | 'success' | 'error';

export interface LogicLLMConfig {
  model: string;
  temperature: number;
  maxTokens: number;
  systemPrompt: string;
}

export interface LogicToolConfig {
  toolName: string;
  parameters: string; // JSON string
}

export interface LogicOntologyConfig {
  objectType: string;
  queryType: 'get' | 'list' | 'search' | 'query';
  filter: string;
}

export interface LogicApprovalConfig {
  approver: string;
  timeout: number; // seconds
}

export interface LogicConditionConfig {
  conditionExpr: string; // JSONPath
  thenBranch: string;
  elseBranch: string;
}

export interface LogicTriggerConfig {
  cronExpr: string;
  timezone: string;
}

export type LogicNodeConfig =
  | LogicLLMConfig
  | LogicToolConfig
  | LogicOntologyConfig
  | LogicApprovalConfig
  | LogicConditionConfig
  | LogicTriggerConfig;

export interface LogicNodeData {
  type: LogicNodeType;
  label: string;
  status: LogicNodeStatus;
  duration?: number;
  config: LogicNodeConfig;
}

export interface LogicEdgeData {
  condition?: string;
}

// ── AIP Pipeline Persistence (V329) ───────────────────────────

/**
 * 画布持久化定义（V329 `ecos_aip_pipeline.definition_json` 的前端形态）。
 * 与 `AIPLogicPipeline.blocks`（legacy 块模型）并存：blocks 保持旧语义透传，
 * graph 为画布真身（nodes/edges 完整快照，含坐标）。
 */
export interface AipPipelineGraphNode {
  id: string;
  type: LogicNodeType;
  position: { x: number; y: number };
  data: LogicNodeData;
}

export interface AipPipelineGraphEdge {
  id: string;
  source: string;
  target: string;
  data?: LogicEdgeData;
}

export interface AipPipelineGraph {
  nodes: AipPipelineGraphNode[];
  edges: AipPipelineGraphEdge[];
  /**
   * 执行模式（2026-12-21 属性面板重构批补齐）：`graph` = 按边路由（condition 选分支、
   * approval 可阻塞）；缺省/`linear` = 存量顺序执行。后端 AipPipelineExecutionService
   * 只对 `graph` 透传 edges —— 此前前端从不写该键，画布图能力实际恒关。
   */
  executionMode?: 'graph' | 'linear';
}

/** 后端 AipPipelineVO（snake→camel 由后端出参完成；键序 id/name/description/steps/status/createAt/updatedAt[/lastExecutedAt]） */
export interface AipPipelineRow {
  id: string;
  name: string;
  description: string;
  steps: unknown;
  status: string;
  createdAt: string;
  updatedAt: string;
  lastExecutedAt?: string;
}

/** 模板来源（批 2：Wagent Playbook 目录项） */
export interface AipPipelineTemplate {
  /** 模板引用键 = playbookGitRef（instantiate 路径参数） */
  ref: string;
  name: string;
  version: string;
  summary?: string;
  domain?: string;
  /** 来源种类：BUILTIN（内置典型模板，八意图确定性骨架）/ PLAYBOOK（Playbook 目录）/ CANDIDATE（已发布候选，批 3） */
  source: 'BUILTIN' | 'PLAYBOOK' | 'CANDIDATE';
}

/** 模板来源徽标文案键（三值单源，禁在组件内拼字面量） */
export const TEMPLATE_SOURCE_LABEL_KEYS: Record<AipPipelineTemplate['source'], string> = {
  BUILTIN: 'aiworkbench.logic.template.source.builtin',
  PLAYBOOK: 'aiworkbench.logic.template.source.playbook',
  CANDIDATE: 'aiworkbench.logic.template.source.candidate',
};

/** 模板实例化回执 */
export interface AipPipelineInstantiateResult {
  pipelineId: string;
  conversionReport: { mapped: number; unmapped: string[] };
}


// ── OAG Playground (SSE) Types (2026-09-12) ───────────────────

/** OAG 步骤事件（event:node）载荷结构；后端可能追加字段，故保留索引签名 */
export interface OagStepEvent {
  node?: string;
  status?: 'RUNNING' | 'DONE';
  nodeElapsedMs?: number;
  traceId?: string;
  intent?: string;
  securityPassed?: boolean;
  message?: string;
  // 后端追加字段
  [k: string]: unknown;
}

/** 已保存的 Agent 会话（来自后端 AgentSessionService） */
export interface AgentSessionSaved {
  id: string;
  agentId?: string;
  userId: string;
  tenantId?: string;
  status: 'ACTIVE' | 'EXPIRED';
  messageCount: number;
  createdAt: string;
  lastActiveAt: string;
}

// ── Evals (AIP) Types (2026-09-12) ─────────────────────────────

/** Agent 评估结果（AIP evals 维度评分） */
export interface AgentEvalResult {
  agentId: string;
  accuracy: number;
  safety: number;
  latencyScore: number;
  hallucinationRate: number;
  toolCallAccuracy: number;
  overallScore: number;
  details: Array<{ question: string; score: number; expected: string; actual: string }>;
}
