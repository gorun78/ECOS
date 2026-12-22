/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 *
 * PMO-19: ChatbotStudioView — 纯组合层
 *
 * §4.5（2026-10-13 全页检视报告 E 组）假真理止血：
 * - 回复：setTimeout 罐头关键词分支已删除 → 真实 POST /api/v1/agent-loop/chat；
 *   引擎未返回 content → 系统错误气泡，不合成回复/thinkingTrace/actionProposal。
 * - RAG 同步 / 发布：后端零通道（无对应端点）→ ConfigPanel 控件禁用 +
 *   「能力未上线」DemoBadge，不再 setInterval 播罐头日志后翻成功。
 * - 知识库：预置 3 条假文档（含 142 chunks）已删除；初始为空，上传仅入本地
 *   待同步暂存列表（不假装已入库）。
 * - 执行回执：假交易哈希 'TX_AOC_823901' fallback 已删除；只渲染真实 VO 字段，
 *   未上报字段显式标注「后端未上报」。
 * - CRUD：创建/编辑/删除接真实 /api/v1/agent-mesh/agents（ecos_agent_registry 持久化）。
 */
import React, { useState, useEffect, useMemo, useRef } from 'react';
import { AIPAgent, AIPModel, AIPGuardrail, AIPAuditLog } from '../../types/aiworkbench';
import { useTheme } from '../../components/ThemeContext';
import { useLanguage } from '../../components/LanguageContext';
import ConfirmDialog from '../../components/common/ConfirmDialog';
import AgentSelector from '../../components/aiworkbench/chatbot/AgentSelector';
import ConfigPanel from '../../components/aiworkbench/chatbot/ConfigPanel';
import ChatPanel from '../../components/aiworkbench/chatbot/ChatPanel';
import { AgentEditorDrawer, type AgentDraft } from '../../components/aiworkbench/chatbot/AgentEditorDrawer';
import CitationList from '../../components/common/structured/CitationList';
import DegradationBanner from '../../components/common/status/DegradationBanner';
import ErrorPanel from '../../components/common/status/ErrorPanel';
import { useAgentLoopStream, type AgentLoopRunResult } from '../../hooks/useAgentLoopStream';
import { useAgentStore } from '../../stores/agent/useAgentStore';
import type { AgentLoopStepFrame } from '../../services/sseFrames';
import {
  POLL_INTERVAL_DEFAULT_SECONDS,
  TEXT_ABSENT,
  TOKEN_UNKNOWN,
  isToolStepOp,
} from '../../services/sseFrames';
import {
  agentLoopChat, createMeshAgent, updateMeshAgent, deleteMeshAgent, executeOntologyProposal, updateGuardrailPolicy,
} from './api';
import { getUserIdentity } from '../../services/auth';

interface ChatMessage {
  id: string; sender: 'user' | 'agent' | 'system'; content: string; timestamp: string;
  thinkingTrace?: string[];
  actionProposal?: { id?: string; actionId: string; actionName: string; payload: Record<string, string>; status: 'pending' | 'approved' | 'rejected' };
}
// W204/C186：chunksCount 可选——后端/本地无真实回传时保持 undefined，界面渲染"待同步/未知"语义，禁补零禁合成
interface RAGDocument { id: string; name: string; type: string; size: string; chunksCount?: number; status: 'synced' | 'pending'; lastModified: string; }

export default function ChatbotStudioView({ agents, models, guardrails, onUpdateAgents, onUpdateGuardrails, onAddAuditLog, showToast }: {
  agents: AIPAgent[]; models: AIPModel[]; guardrails: AIPGuardrail[]; onUpdateAgents: (u: AIPAgent[]) => void; onUpdateGuardrails?: (u: AIPGuardrail[]) => void; onAddAuditLog: (l: AIPAuditLog) => void; showToast?: (t: 'success'|'info'|'error', m: string) => void;
}) {
  const { styles } = useTheme(); const { t } = useLanguage();
  // §4.5 P1：agents 异步到达前不定型 —— 空串起步，列表到达后回填首个 id
  const [selectedAgentId, setSelectedAgentId] = useState<string>('');
  useEffect(() => {
    if (!selectedAgentId && agents.length > 0) setSelectedAgentId(agents[0].id);
  }, [agents, selectedAgentId]);
  const activeChatbot = agents.find(a => a.id === selectedAgentId);
  const [activeWorkspaceTab, setActiveWorkspaceTab] = useState<'prompt'|'ontology'|'knowledge'|'guardrails'|'publish'>('prompt');
  const [chatMessages, setChatMessages] = useState<ChatMessage[]>([]);
  const [chatInput, setChatInput] = useState(''); const [isReplying, setIsReplying] = useState(false);
  // 沙箱模拟角色：默认取登录身份的任一角色（真值），无身份即空串（禁造演示角色）
  const [activeUserRole, setActiveUserRole] = useState<string>(() => getUserIdentity()?.roles?.[0] ?? '');
  const [activeContextDataset, setActiveContextDataset] = useState<string>('all_ontology');
  // 只读预览态（真值来自 activeChatbot；编辑统一走全屏抽屉）
  const [tempPrompt, setTempPrompt] = useState('');
  const [tempTemperature, setTempTemperature] = useState(0.4);
  const [tempTopP, setTempTopP] = useState(0.9);
  const [tempMaxTokens, setTempMaxTokens] = useState(2048);
  const [selectedObjects, setSelectedObjects] = useState<string[]>([]);
  const [selectedActions, setSelectedActions] = useState<string[]>([]);
  const [selectedFunctions, setSelectedFunctions] = useState<string[]>([]);
  const [selectedGuardrails, setSelectedGuardrails] = useState<string[]>([]);
  // §4.5 P0：预置假知识库文档已清除；仅承载用户本地上传的待同步暂存项（同步能力未上线）
  const [ragDocs, setRagDocs] = useState<RAGDocument[]>([]);
  const [dragOver, setDragOver] = useState(false);
  // §4.5 P0：发布无后端通道 → 版本恒为「未发布」，不再 v1.0.4→v1.0.5 硬跳
  const [publishing, setPublishing] = useState(false);
  const [chatbotVersion, setChatbotVersion] = useState<string>(() => t('aiworkbench.chatbot.versionUnpublished'));
  // 发布状态随 activeChatbot.publish（metadata 单源）派生
  useEffect(() => {
    const p = activeChatbot?.publish;
    setChatbotVersion(p && p.status === 'published'
      ? t('aiworkbench.chatbot.version').replace('{version}', String(p.version))
      : t('aiworkbench.chatbot.versionUnpublished'));
  }, [activeChatbot?.publish, t]);

  /** P1-Copilot 发布（配置级）：写 metadata.publish（版本+1），不新增发布管道 */
  const hPublish = async () => {
    if (!activeChatbot || publishing) return;
    setPublishing(true);
    try {
      const current = activeChatbot.publish ?? { status: 'draft' as const, version: 0, channel: 'workbench' };
      const updated = await updateMeshAgent(activeChatbot.id, {
        ...activeChatbot,
        publish: { status: 'published', version: (current.version || 0) + 1, channel: 'workbench' },
      });
      onUpdateAgents(agents.map(a => a.id === activeChatbot.id ? updated : a));
      showToast?.('success', t('aiworkbench.chatbot.toastPublishSuccess').replace('{name}', activeChatbot.name));
    } catch (e: unknown) {
      const msg = e instanceof Error && e.message ? e.message : String(e);
      showToast?.('error', t('aiworkbench.chatbot.toastSaveFailed').replace('{message}', msg));
    } finally {
      setPublishing(false);
    }
  };

  const [embedTab, setEmbedTab] = useState<'iframe'|'web-component'|'widget-json'>('iframe');
  const [apiLang, setApiLang] = useState<'typescript'|'curl'>('curl');
  // 全屏编辑抽屉（2026-12-21 重组）：替换原已删除弹窗遗留的 showMetadataModal 死路径
  const [editorOpen, setEditorOpen] = useState(false);
  const [isCreatingNew, setIsCreatingNew] = useState(false);
  const [isSaving, setIsSaving] = useState(false);

  useEffect(() => { if (activeChatbot) {
    // 只读预览同步（真值 metadata 单源）；编辑与保存统一在全屏抽屉
    setTempPrompt(activeChatbot.systemPrompt);
    setTempTemperature(activeChatbot.temperature ?? 0.4);
    setTempTopP(activeChatbot.topP ?? 0.9);
    setTempMaxTokens(activeChatbot.maxTokens ?? 2048);
    // 本体对象绑定读 metadata.ontologyBinding.objects（真值单源）；缺省即空，不预置演示对象
    setSelectedObjects([...(activeChatbot.ontologyBinding?.objects ?? [])]);
    setSelectedActions([...activeChatbot.assignedTools.actionIds]);
    setSelectedFunctions([...activeChatbot.assignedTools.functionIds]);
    setSelectedGuardrails([...activeChatbot.guardrailIds]);
    setChatMessages([{ id:'welcome', sender:'agent',
      content: t('aiworkbench.chatbot.welcomeMessage').replace(/\{name\}/g, activeChatbot.name).replace('{guardrailCount}', String(activeChatbot.guardrailIds.length)),
      timestamp: new Date().toLocaleTimeString('zh-CN', { hour:'2-digit', minute:'2-digit' }) }]);
  }}, [selectedAgentId]);

  const hfo = (e:React.DragEvent) => { e.preventDefault(); setDragOver(true); };
  const hfl = () => setDragOver(false);
  const hfd = (e:React.DragEvent) => { e.preventDefault(); setDragOver(false); const fs = Array.from(e.dataTransfer.files); if(fs.length) hfa(fs); };
  const hfs = (e:React.ChangeEvent<HTMLInputElement>) => { const fs = Array.from(e.target.files||[]); if(fs.length) hfa(fs); };
  const hfa = (files: File[]) => {
    // W204/C186：新加文档不预设 chunksCount（无后端回传=未知，界面走"待同步/未知"渲染分支）
    const nd: RAGDocument[] = files.map((f,i) => ({ id:`doc-add-${Date.now()}-${i}`, name:f.name,
      type:f.name.split('.').pop()?.toUpperCase()||'DOCUMENT', size:`${(f.size/(1024*1024)).toFixed(2)} MB`,
      status:'pending', lastModified:new Date().toISOString().replace('T',' ').substring(0,16) }));
    setRagDocs(p=>[...p,...nd]); showToast?.('info', t('aiworkbench.chatbot.toastFilesAddedStaged').replace('{count}', String(files.length)));
  };

  // ── 真实推理通道：POST /api/v1/agent-loop/chat（§4.5 P0：罐头回复已删除）──
  // #143/B5-3：同路径改走 SSE 七帧承流（靠 `Accept: text/event-stream` 与 JSON 端点分流）。
  // 断线累计达 §4.4 阈值后由 hook 切既有非流式 JSON 回执兜底（fallbackRunner），
  // 降级条如实显示「非实时」，禁把兜底轮渲染成流式。
  const [streamTurn, setStreamTurn] = useState<{ timestamp: string } | null>(null);
  const [streamFailure, setStreamFailure] = useState<{ reason: string; traceId: string | null } | null>(null);
  const { state: stream, run: runStream, reset: resetStream } = useAgentLoopStream({
    fallbackRunner: async (req) => {
      const data = await agentLoopChat({ agentId: req.agentId, message: req.message, sessionId: req.sessionId });
      if (!data || data.success === false || typeof data.content !== 'string' || !data.content) {
        throw new Error(data?.errorMsg || t('aiworkbench.chatbot.chat.engineFail'));
      }
      return data.content;
    },
  });
  const runContext = useAgentStore((s) => s.runContext);

  /** 思考链只来自 step 帧的 tool_call/tool_result；无上报即不展示（不合成） */
  const traceOf = (steps: AgentLoopStepFrame[]): string[] =>
    steps.filter((s) => isToolStepOp(s.op)).map((s) => `${s.op}: ${s.tool} [${s.decision}]`);
  const thinkingTrace = useMemo(() => traceOf(stream.steps), [stream.steps]);

  /** step 帧 → 时间线（帧是事后发出的既有事实，故落 done/failed 两态，不演 pending） */
  // 2026-11-23 去 wagent 化：RunProgress 卡片已删，此处 runSteps 仅用于右栏是否可见与
  // 思考链展示；步骤时间线的可视化随之取消（不再另立替代组件）。
  const runSteps = useMemo(
    () => stream.steps.map((s, i) => ({
      id: `${s.op}-${s.step}-${i}`,
      label: s.tool === TEXT_ABSENT ? s.op : `${s.op} · ${s.tool}`,
    })),
    [stream.steps],
  );

  /** 分项用量 -1（后端未上报）禁折算、禁显示 0 */
  const usageCell = (value: number | undefined): string =>
    value === undefined || value === TOKEN_UNKNOWN ? t('aiworkbench.chatbot.chat.usageAbsent') : String(value);

  /** 流式气泡：正文随 delta 帧增长（§13.4.5 禁整段覆盖），收流后由 hSend 固化进 chatMessages */
  const liveChatMessages = useMemo<ChatMessage[]>(() => {
    if (!streamTurn) return chatMessages;
    return [
      ...chatMessages,
      {
        id: 'streaming',
        sender: 'agent',
        content: stream.content,
        timestamp: streamTurn.timestamp,
        thinkingTrace: thinkingTrace.length > 0 ? thinkingTrace : undefined,
      },
    ];
  }, [chatMessages, streamTurn, stream.content, thinkingTrace]);

  /** 失败四类（transport/contract/interrupted/aborted）各给各的文案，禁折叠成「出错了」 */
  const failReason = (failure: AgentLoopRunResult['failure']): string => {
    if (!failure) return t('aiworkbench.chatbot.chat.engineFail');
    switch (failure.kind) {
      case 'transport': return `${t('aiworkbench.chatbot.chat.engineFail')}: ${failure.message}`;
      case 'contract': return `${t('aiworkbench.chatbot.chat.contractViolation')}: ${failure.detail}`;
      case 'interrupted': return t('aiworkbench.chatbot.chat.streamInterrupted');
      case 'aborted': return t('aiworkbench.chatbot.chat.streamAborted');
    }
  };

  /** traceId 缺失标记不铺界面（ErrorPanel 只在有真实追踪号时渲染该行） */
  const realTraceId = (value: string | null | undefined): string | null =>
    value && value !== TEXT_ABSENT ? value : null;

  /** 右栏只在有可如实呈现的帧事实时出现；空面板剧场不算布局 */
  const railVisible =
    stream.running ||
    runSteps.length > 0 ||
    stream.citations.length > 0 ||
    stream.usage !== null ||
    stream.doneFrame !== null ||
    streamFailure !== null ||
    stream.degradedToPoll ||
    stream.disconnectCount > 0;

  /** ErrorPanel 重试要重发同一条用户文本（chatInput 已在发送后清空） */
  const lastUserTextRef = useRef('');

  const hSend = async (txt?: string) => {
    const text = txt || chatInput;
    if (!text.trim() || isReplying || !activeChatbot) return;
    const ts = new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' });
    const um: ChatMessage = { id: `user-${Date.now()}`, sender: 'user', content: text, timestamp: ts };
    lastUserTextRef.current = text;
    setChatMessages(p => [...p, um]); setChatInput(''); setIsReplying(true);
    setStreamFailure(null); setStreamTurn({ timestamp: ts });
    try {
      const result = await runStream({ agentId: activeChatbot.id, message: text });
      // 有据正文先固化；失败分支也保留已渲染内容（§13.4.5「error 进 ErrorPanel 且保留已渲染内容」）
      if (result.content) {
        const trace = traceOf(result.steps);
        setChatMessages(p => [...p, {
          id: `agent-${Date.now()}`, sender: 'agent', content: result.content, timestamp: ts,
          thinkingTrace: trace.length > 0 ? trace : undefined,
        }]);
      }
      const failed = result.doneFrame ? !result.doneFrame.success : result.failure !== null;
      if (failed) {
        const reason = result.errorFrame?.message || failReason(result.failure);
        setStreamFailure({ reason, traceId: realTraceId(result.errorFrame?.traceId ?? result.meta?.traceId) });
        if (!result.content) showToast?.('error', reason);
      }
    } catch (e: unknown) {
      // run() 内已把失败归四类、不 throw；此分支只兜编程错误，原文只进面板不进正文
      const msg = e instanceof Error && e.message ? e.message : String(e);
      setStreamFailure({ reason: `${t('aiworkbench.chatbot.chat.engineFail')} (${msg})`, traceId: null });
    } finally {
      setStreamTurn(null);
      setIsReplying(false);
    }
  };

  // ── 提案确认：仅执行真实已注册提案；回执仅渲染后端实有字段（无假 TX 哈希）──
  const hConsent = async (mid:string, ok:boolean) => {
    const tm = chatMessages.find(m => m.id === mid);
    if (!tm?.actionProposal) return;
    if (!ok) {
      showToast?.('info', t('aiworkbench.chatbot.toastRejectAction'));
      setChatMessages(p => p.map(m => m.id===mid && m.actionProposal ? {...m, actionProposal:{...m.actionProposal, status:'rejected' as const}} : m));
      return;
    }
    const pid = tm.actionProposal.id;
    if (!pid) {
      // §4.5：'prop-1' 假 id fallback 已删除——未注册的提案不得演"执行成功"
      showToast?.('error', t('aiworkbench.chatbot.toastProposalUnregistered'));
      return;
    }
    try {
      // 操作人身份由后端 UserContext（token 链路）解析，前端不再自报角色/姓名
      const vo = await executeOntologyProposal(pid);
      setChatMessages(p => p.map(m => m.id===mid && m.actionProposal ? {...m, actionProposal:{...m.actionProposal, status:'approved' as const}} : m));
      const notReported = t('aiworkbench.chatbot.receiptNotReported');
      const ci = Array.isArray(vo.verificationMatrix) && vo.verificationMatrix.length > 0
        ? vo.verificationMatrix.map(m => t('aiworkbench.chatbot.verificationItem')
            .replace('{logicalField}', String(m.logicalField ?? '-'))
            .replace('{physicalCol}', String(m.physicalCol ?? '-'))
            .replace('{expectedValue}', String(m.expectedValue ?? '-'))
            .replace('{readbackValue}', String(m.readbackValue ?? '-'))).join('\n')
        : notReported;
      setChatMessages(p=>[...p,{ id:`sys-report-${Date.now()}`, sender:'system',
        content: t('aiworkbench.chatbot.sysReport')
          .replace('{executionDetail}', vo.executionDetail ?? notReported)
          .replace('{transactionHash}', vo.transactionHash ?? notReported)
          .replace('{checkItems}', ci),
        timestamp:new Date().toLocaleTimeString('zh-CN',{hour:'2-digit',minute:'2-digit'}) }]);
      onAddAuditLog({ id:`log-exec-${Date.now()}`, timestamp:new Date().toISOString().replace('T',' ').substring(0,19), source:'Ontology Engine',
        assetName:activeChatbot?.name||'Chatbot', user:getUserIdentity()?.username ?? t('aiworkbench.chatbot.auditUserAnonymous'), inputTokens:0, outputTokens:0, status:'allowed',
        actionTaken:t('aiworkbench.chatbot.auditReconciliationSuccess'), details:t('aiworkbench.chatbot.auditExecDetails').replace('{proposalId}', pid),
        localOrigin:true });
      showToast?.('success', t('aiworkbench.chatbot.toastWritebackSuccess'));
    } catch (e: unknown) {
      const msg = e instanceof Error && e.message ? e.message : String(e);
      showToast?.('error', t('aiworkbench.chatbot.toastExecFailed').replace('{message}', msg));
    }
  };

  // ── CRUD 真实通道：/api/v1/agent-mesh/agents（gateway 重写 → AgentMeshController）──
  // 2026-12-21：全屏编辑抽屉保存入口。草稿含 name/role/desc/model/prompt/超参/护栏/工具/本体绑定，
  // 一次性落 metadata 单源；未传键后端 PUT 浅合并不丢。
  const hSaveDraft = async (draft: AgentDraft) => {
    if (!draft.name.trim() || isSaving) return;
    const extended = activeChatbot ? {
      engine: activeChatbot.engine,
      routes: activeChatbot.routes,
      toolWhitelist: [
        ...draft.actionIds, ...draft.functionIds,
        ...(activeChatbot.toolWhitelist ?? []).filter(n => !n.startsWith('act_') && !n.startsWith('func_')),
      ],
      rag: activeChatbot.rag,
      publish: activeChatbot.publish,
    } : {};
    const payload: Partial<AIPAgent> = {
      name: draft.name.trim(), role: draft.role.trim(), description: draft.description.trim(),
      modelId: draft.modelId, systemPrompt: draft.systemPrompt.trim(),
      temperature: draft.temperature, topP: draft.topP, maxTokens: draft.maxTokens,
      guardrailIds: draft.guardrailIds,
      assignedTools: { actionIds: draft.actionIds, functionIds: draft.functionIds },
      ontologyBinding: { objects: draft.objectIds, actions: draft.actionIds, functions: draft.functionIds },
      ...extended,
    };
    setIsSaving(true);
    try {
      if (isCreatingNew) {
        const created = await createMeshAgent({ ...payload, status: 'active' });
        onUpdateAgents([...agents, created]);
        setSelectedAgentId(created.id);
        showToast?.('success', t('aiworkbench.chatbot.toastCreateSuccess'));
      } else if (activeChatbot) {
        const updated = await updateMeshAgent(activeChatbot.id, { ...payload, status: activeChatbot.status });
        onUpdateAgents(agents.map(a => a.id === activeChatbot.id ? updated : a));
        showToast?.('success', t('aiworkbench.chatbot.toastUpdateSuccess'));
      }
      setEditorOpen(false);
    } catch (e: unknown) {
      const msg = e instanceof Error && e.message ? e.message : String(e);
      showToast?.('error', t('aiworkbench.chatbot.toastSaveFailed').replace('{message}', msg));
    } finally {
      setIsSaving(false);
    }
  };

  /** 护栏参数就地编辑：真实 PUT /guardrails/policies/{id}；成功回写工作台 guardrails 状态。 */
  const hGuardrailParamChange = async (next: AIPGuardrail) => {
    try {
      const saved = await updateGuardrailPolicy(next);
      onUpdateGuardrails?.(guardrails.map(g => g.id === saved.id ? saved : g));
      showToast?.('success', t('aiworkbench.agentEditor.guardrailSaved'));
    } catch (e: unknown) {
      const msg = e instanceof Error && e.message ? e.message : String(e);
      showToast?.('error', t('aiworkbench.chatbot.toastSaveFailed').replace('{message}', msg));
    }
  };

  const hCreate = () => { setIsCreatingNew(true); setEditorOpen(true); };
  const hEditActive = () => { setIsCreatingNew(false); setEditorOpen(true); };

  const [pendingDeleteId, setPendingDeleteId] = useState<string | null>(null);

  const hDelete = (id: string) => setPendingDeleteId(id);

  const runDelete = async () => {
    const id = pendingDeleteId;
    setPendingDeleteId(null);
    if (!id) return;
    try {
      await deleteMeshAgent(id);
      const u = agents.filter(a => a.id !== id);
      onUpdateAgents(u);
      if (selectedAgentId === id) setSelectedAgentId(u[0]?.id || '');
      showToast?.('success', t('aiworkbench.chatbot.toastDeleteSuccess'));
    } catch (e: unknown) {
      const msg = e instanceof Error && e.message ? e.message : String(e);
      showToast?.('error', t('aiworkbench.chatbot.toastDeleteFailed').replace('{message}', msg));
    }
  };

  const hReset = () => { if(activeChatbot){ setChatMessages([{id:'welcome-reset',sender:'agent',content:t('aiworkbench.chatbot.resetWelcome').replace('{name}',activeChatbot.name),timestamp:new Date().toLocaleTimeString('zh-CN',{hour:'2-digit',minute:'2-digit'})}]); setStreamFailure(null); resetStream(); showToast?.('info',t('aiworkbench.chatbot.toastClearHistory')); }};

  return (
    <div className={`h-full w-full flex flex-col md:flex-row overflow-hidden ${styles.appBg} ${styles.appText} text-xs`}>
      <AgentSelector agents={agents} selectedAgentId={selectedAgentId} onSelectAgent={setSelectedAgentId} onStartCreate={hCreate} styles={styles} />
      {activeChatbot ? (
        <div className={`flex-1 flex flex-col md:flex-row overflow-hidden ${styles.inputBg}`}>
          <ConfigPanel activeChatbot={activeChatbot} chatbotVersion={chatbotVersion} activeWorkspaceTab={activeWorkspaceTab} setActiveWorkspaceTab={setActiveWorkspaceTab}
            tempPrompt={tempPrompt} setTempPrompt={setTempPrompt} tempTemperature={tempTemperature} setTempTemperature={setTempTemperature}
            tempTopP={tempTopP} setTempTopP={setTempTopP} tempMaxTokens={tempMaxTokens} setTempMaxTokens={setTempMaxTokens}
            selectedObjects={selectedObjects} setSelectedObjects={setSelectedObjects} selectedActions={selectedActions} setSelectedActions={setSelectedActions}
            selectedFunctions={selectedFunctions} setSelectedFunctions={setSelectedFunctions} selectedGuardrails={selectedGuardrails} setSelectedGuardrails={setSelectedGuardrails}
            guardrails={guardrails} handleDragOver={hfo} handleDragLeave={hfl} handleDrop={hfd} handleFileSelect={hfs}
            dragOver={dragOver} ragDocs={ragDocs} setRagDocs={setRagDocs}
            embedTab={embedTab} setEmbedTab={setEmbedTab}
            apiLang={apiLang} setApiLang={setApiLang} onEditConfig={hEditActive} onDelete={()=>hDelete(activeChatbot.id)} styles={styles}
            onPublish={() => { void hPublish(); }} publishing={publishing} />
          <ChatPanel activeChatbot={activeChatbot} chatMessages={liveChatMessages} chatInput={chatInput} setChatInput={setChatInput}
            isReplying={isReplying} onSend={hSend} onProposalConsent={hConsent} onResetChat={hReset}
            activeUserRole={activeUserRole} setActiveUserRole={setActiveUserRole} activeContextDataset={activeContextDataset} setActiveContextDataset={setActiveContextDataset}
            showToast={showToast} styles={styles} />
          {railVisible && (
            <aside
              className={`w-full md:w-72 shrink-0 flex flex-col gap-3 p-3 border-l overflow-y-auto ${styles.cardBg} ${styles.cardBorder}`}
              aria-label={t('aiworkbench.chatbot.chat.railTitle')}
            >
              <DegradationBanner
                active={stream.degradedToPoll}
                reasons={[t('aiworkbench.chatbot.chat.streamDegraded').replace('{count}', String(stream.disconnectCount))]}
                progressChannel={stream.channel}
                pollIntervalSeconds={POLL_INTERVAL_DEFAULT_SECONDS}
              />
              {stream.disconnectCount > 0 && !stream.degradedToPoll && (
                <p className={`text-[10px] leading-normal ${styles.warningText}`} role="status">
                  {t('aiworkbench.chatbot.chat.noResumeNote').replace('{count}', String(stream.disconnectCount))}
                </p>
              )}
              {streamFailure && (
                <ErrorPanel
                  reason={streamFailure.reason}
                  traceId={streamFailure.traceId}
                  onRetry={() => void hSend(lastUserTextRef.current)}
                />
              )}
              <section className={`rounded-xl border p-3 space-y-2 ${styles.cardBg} ${styles.cardBorder}`}>
                <h3 className={`text-xs font-semibold ${styles.cardText}`}>{t('common.evidence.list.title')}</h3>
                <CitationList
                  citations={stream.citations}
                  completed={stream.doneFrame !== null}
                />
              </section>
              <section className={`rounded-xl border p-3 space-y-1 ${styles.cardBg} ${styles.cardBorder}`}>
                <h3 className={`text-xs font-semibold ${styles.cardText}`}>{t('aiworkbench.chatbot.chat.usageTitle')}</h3>
                <p className={`text-[10px] font-mono ${styles.cardTextMuted}`}>
                  {t('aiworkbench.chatbot.chat.usagePrompt')}: {usageCell(stream.usage?.promptTokens)}
                </p>
                <p className={`text-[10px] font-mono ${styles.cardTextMuted}`}>
                  {t('aiworkbench.chatbot.chat.usageCompletion')}: {usageCell(stream.usage?.completionTokens)}
                </p>
                <p className={`text-[10px] font-mono ${styles.cardTextMuted}`}>
                  {t('aiworkbench.chatbot.chat.usageTotal')}: {usageCell(stream.doneFrame?.totalTokens)}
                </p>
                {stream.usage?.estimated && (
                  <p className={`text-[10px] ${styles.warningText}`}>{t('aiworkbench.chatbot.chat.usageEstimatedNote')}</p>
                )}
              </section>
              {runContext && (
                <p className={`text-[10px] font-mono break-all ${styles.cardTextMuted}`}>
                  {t('common.status.trace_id')}: {realTraceId(runContext.traceId) ?? TEXT_ABSENT}
                  <span className="block">{t('aiworkbench.chatbot.chat.runIdIsTrace')}</span>
                </p>
              )}
            </aside>
          )}
        </div>
      ) : (
        <div className={`flex-1 flex items-center justify-center ${styles.cardTextMuted} text-sm`}>
          {t('aiworkbench.chatbot.welcomeSelectAgent')}
        </div>
      )}
      <ConfirmDialog
        visible={!!pendingDeleteId}
        danger
        title={t('aiworkbench.chatbot.confirmDeleteTitle')}
        message={t('aiworkbench.chatbot.confirmDelete')}
        confirmText={t('common.confirm')}
        cancelText={t('common.cancel')}
        onConfirm={() => void runDelete()}
        onCancel={() => setPendingDeleteId(null)}
      />
      {/* 全屏编辑抽屉（新建/编辑同源；Portal 到 body，与数据管道编辑器同一全屏形态） */}
      <AgentEditorDrawer
        open={editorOpen}
        creating={isCreatingNew}
        agent={isCreatingNew ? null : (activeChatbot ?? null)}
        models={models}
        guardrails={guardrails}
        saving={isSaving}
        onClose={() => setEditorOpen(false)}
        onSave={(d) => void hSaveDraft(d)}
        onGuardrailParamChange={(g) => void hGuardrailParamChange(g)}
        styles={styles}
      />
    </div>
  );
}
