/**
 * PipelineFlowEditor — visual drag-and-drop Pipeline DAG editor.
 * Based on @xyflow/react (v12.11.0).
 *
 * PMO-3J T3: save/load aligned with the backend PipelineNode structure.
 * Node types follow the P2-01 enumeration (SOURCE_JDBC / SOURCE_CSV /
 * SOURCE_REST / SOURCE_CDC / TRANSFORM_SQL / OUTPUT_OBJECT).
 *
 * @license Apache-2.0
 */

import React, { useState, useCallback, useRef, useEffect } from 'react';
import {
  useNodesState,
  useEdgesState,
  addEdge,
  Connection,
  Node,
  Edge,
  MarkerType,
  type NodeChange,
  type EdgeChange,
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import {
  Play, Save, GitBranch, Trash2, ArrowLeft, Bolt, LayoutTemplate, Maximize2, Minimize2,
} from 'lucide-react';
import { useTheme } from '../../components/ThemeContext';
import { useLanguage } from '../../components/LanguageContext';
import ConfirmDialog from '../../components/common/ConfirmDialog';
import { getErrorMessage } from './helpers';

// ─── Types (extracted) ─────────────────────────────────────
import type { NodeConfig, PipelineFlowEditorProps, PipelineSaveNode, PipelineSaveEdge } from './pipeline-editor/types';
import type { Breakpoint } from './pipelineDebugApi';

// ─── Extracted sub-components ──────────────────────────────
import NodePalette from './pipeline-editor/NodePalette';
import FlowCanvas from './pipeline-editor/FlowCanvas';
import PropertyPanel from './pipeline-editor/PropertyPanel';
import Toast from './pipeline-editor/Toast';
import DebugPanel from './pipeline-editor/DebugPanel';
import type { DebugState } from './pipeline-editor/DebugPanel';
import { runPreFlightCheck } from './pipeline-editor/pipelineValidation';
import MonitorPanel from './pipeline-editor/MonitorPanel';
import GitVersionPanel from './pipeline-editor/GitVersionPanel';
import TemplatePicker from './pipeline-editor/TemplatePicker';
import type { LoadedTemplateNode } from './pipeline-editor/TemplatePicker';
import { usePipelineDebugControls } from './pipeline-editor/usePipelineDebugControls';
import { usePipelineExecute } from './pipeline-editor/usePipelineExecute';
import { useFullscreen, FullscreenHost, fullscreenToggleLabel } from './pipeline-editor/useFullscreen';

// ─── Helpers: ReactFlow ↔ backend PipelineNode conversion ──
import { backendNodeToFlow } from './pipeline-editor/flowMapping';
import { derivePipelineSchemas, upstreamColumnsFor } from './pipeline-editor/schemaPropagation';

// ─── Main Component ───────────────────────────────────────

const PipelineFlowEditor: React.FC<PipelineFlowEditorProps> = ({
  connections,
  pipelines,
  onSave,
  onExecute,
  showToast,
  editingPipeline,
  onBack,
  onDirtyChange,
}) => {
  const { styles } = useTheme();
  const { t } = useLanguage();
  // ── 未保存修改跟踪（切管道/新建/清空前挽留）──
  const [dirty, setDirty] = useState(false);
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  const markDirty = useCallback(() => setDirty(true), []);
  // ── 清空画布确认门 ──
  const [clearConfirmOpen, setClearConfirmOpen] = useState(false);
  const [pipelineName, setPipelineName] = useState(editingPipeline?.name || t('dw.pipeline.editor.defaultName'));
  const [nodes, setNodes, onNodesChange] = useNodesState<Node>([]);
  const [edges, setEdges, onEdgesChange] = useEdgesState<Edge>([]);
  const [selectedNode, setSelectedNode] = useState<Node | null>(null);
  const [toast, setToast] = useState<{ type: 'success' | 'error' | 'info'; msg: string } | null>(null);
  const reactFlowWrapper = useRef<HTMLDivElement>(null);
  const [reactFlowInstance, setReactFlowInstance] = useState<unknown>(null);
  // Wave 3 (lower) T2: local pre-check failures — drives red borders on
  // the canvas + toast messages on save/execute.
  const [invalidNodeIds, setInvalidNodeIds] = useState<Set<string>>(new Set());
  // Wave 3 (lower) T3: breakpoint + debug-session state. The session itself
  // is owned by the backend in Wave3-upper; this placeholder drives the
  // UI React-side (red dots on canvas, control-bar enable/disable).
  const [breakpoints, setBreakpoints] = useState<Breakpoint[]>([]);
  const [debugState, setDebugState] = useState<DebugState>('idle');
  const [debugOpen, setDebugOpen] = useState(false);
  const [sessionId, setSessionId] = useState<string | null>(null);
  // PMO-52 T3b: Git Version History drawer state — null = unchecked, true = open,
  // false = explicitly closed by user. When !editingPipeline?.id the GitBranch
  // button is disabled with a "save first" tooltip, not the drawer.
  const [gitVersionOpen, setGitVersionOpen] = useState(false);
  const [templateOpen, setTemplateOpen] = useState(false);
  const breakpointSeq = useRef(0);

  const breakpointNodeIds = React.useMemo(
    () => new Set(breakpoints.filter((b) => b.enabled).map((b) => b.nodeId)),
    [breakpoints]
  );

  // ── Phase 3 列传播：全图 schema 推导 → 选中节点的上游可用列（属性面板列提示） ──
  const simpleEdges = React.useMemo(
    () => edges.map((e) => ({ source: e.source, target: e.target })),
    [edges]
  );
  const availableColumns = React.useMemo(() => {
    if (!selectedNode) return undefined;
    const schemas = derivePipelineSchemas(nodes, simpleEdges);
    return upstreamColumnsFor(selectedNode.id, schemas, simpleEdges);
  }, [nodes, simpleEdges, selectedNode]);

  // ── Wave 3 (lower) T3: breakpoint ops (idempotent add/remove/toggle) ──
  const addBreakpoint = useCallback((nodeId: string) => {
    setBreakpoints((prev) =>
      prev.some((b) => b.nodeId === nodeId)
        ? prev
        : [...prev, { id: `bp-${Date.now()}-${++breakpointSeq.current}`, nodeId, enabled: true }]
    );
  }, []);
  const removeBreakpoint = useCallback((id: string) => {
    setBreakpoints((prev) => prev.filter((b) => b.id !== id));
  }, []);
  const toggleBreakpoint = useCallback((id: string, enabled: boolean) => {
    setBreakpoints((prev) => prev.map((b) => (b.id === id ? { ...b, enabled } : b)));
  }, []);
  const updateBreakpointCondition = useCallback((id: string, condition: string) => {
    setBreakpoints((prev) => prev.map((b) => (b.id === id ? { ...b, condition } : b)));
  }, []);

  // ── Toast helper ──
  const showLocalToast = useCallback(
    (type: 'success' | 'error' | 'info', msg: string) => {
      setToast({ type, msg });
      setTimeout(() => setToast(null), 3000);
      showToast?.(type, msg);
    },
    [showToast]
  );

  // ── Wave 3 (lower) T3: debug control handlers — 会话控制逻辑抽至 usePipelineDebugControls
  const debugControls = usePipelineDebugControls({
    nodes, edges, breakpoints,
    definitionId: editingPipeline?.id,
    pipelineName,
    debugState, sessionId,
    setSessionId, setDebugState, setBreakpoints, setInvalidNodeIds, setNodes,
    showToast: showLocalToast, t,
  });

  // ── Sync pipelineName when the editing-pipeline identity changes ──
  // Wave 3 (lower) 缺陷③: previously guarded by `if (editingPipeline?.name)`
  // so `editingPipeline` switching to `null` (New) left the old name in the
  // input field. Now we reset to the placeholder when no pipeline is selected.
  useEffect(() => {
    const displayName = editingPipeline?.name || t('dw.pipeline.editor.defaultName');
    setPipelineName(displayName);
  }, [editingPipeline?.id, editingPipeline?.name, t]);

  // ── Load editingPipeline.nodes → canvas (T3) ──
  // Reconstruct ReactFlow nodes/edges from the backend PipelineNode[].
  //
  // 🔴 依赖必须是「定义内容签名」而不是仅 id：列表接口只返回摘要（nodes 为空），
  // 编辑器会先以摘要渲染一次、详情接口随后才带回真节点；若只依赖 id，
  // 详情到达时 id 未变 → 本效果不再执行 → 画布恒空（Wave 3 缺陷① 残留）。
  const loadedDefKey = `${editingPipeline?.id ?? ''}#${Array.isArray(editingPipeline?.nodes) ? editingPipeline.nodes.length : 0}`;
  useEffect(() => {
    const apiNodes = editingPipeline?.nodes;
    setDirty(false); // 切换定义 ⇒ 脏状态复位
    // 新建态（无 id）：清空画布，避免残留上一条管道的内容
    if (!editingPipeline?.id) {
      setNodes([]);
      setEdges([]);
      return;
    }
    if (Array.isArray(apiNodes) && apiNodes.length > 0) {
      const flowNodes: Node[] = [];
      const flowEdges: Edge[] = [];
      apiNodes.forEach((n, idx) => {
        const { node, edges: depEdges } = backendNodeToFlow(n, idx);
        flowNodes.push(node);
        depEdges.forEach((de) => {
          flowEdges.push({
            id: `e-${de.from}-${de.to}`,
            source: de.from,
            target: de.to,
            animated: true,
            style: { stroke: '#94a3b8', strokeWidth: 2 },
            markerEnd: { type: MarkerType.ArrowClosed, color: '#94a3b8', width: 16, height: 16 },
          });
        });
      });
      setNodes(flowNodes);
      setEdges(flowEdges);
    } else {
      // 所选管道确为空（或仍处摘要态）：清空，保证画布与所选管道一致
      setNodes([]);
      setEdges([]);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [loadedDefKey]);

  // ── Node counter ──
  const nodeCounter = useRef(0);
  const nextNodeId = useCallback(() => {
    nodeCounter.current += 1;
    return `node-${Date.now()}-${nodeCounter.current}`;
  }, []);

  // ── 变更跟踪包装（移动/删除节点 = 未保存修改；纯选中不算）──
  const handleNodesChange = useCallback(
    (changes: NodeChange[]) => {
      if (changes.some((c) => c.type === 'position' || c.type === 'remove' || c.type === 'replace')) markDirty();
      onNodesChange(changes);
    },
    [markDirty, onNodesChange]
  );
  const handleEdgesChange = useCallback(
    (changes: EdgeChange[]) => {
      if (changes.some((c) => c.type === 'add' || c.type === 'remove' || c.type === 'replace')) markDirty();
      onEdgesChange(changes);
    },
    [markDirty, onEdgesChange]
  );

  // ── onConnect ──
  const onConnect = useCallback(
    (connection: Connection) => {
      markDirty();
      setEdges((eds) =>
        addEdge(
          { ...connection, animated: true, style: { stroke: '#94a3b8', strokeWidth: 2 },
            markerEnd: { type: MarkerType.ArrowClosed, color: '#94a3b8', width: 16, height: 16 } },
          eds
        )
      );
    },
    [setEdges, markDirty]
  );

  // ── Drag from palette to canvas ──
  const onDragOver = useCallback((event: React.DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    event.dataTransfer.dropEffect = 'move';
  }, []);

  const onDrop = useCallback(
    (event: React.DragEvent<HTMLDivElement>) => {
      event.preventDefault();
      const paletteType = event.dataTransfer.getData('application/pipelinenodetype');
      if (!paletteType || !reactFlowWrapper.current || !reactFlowInstance) return;

      const bounds = reactFlowWrapper.current.getBoundingClientRect();
      const instance = reactFlowInstance as { screenToFlowPosition: (p: { x: number; y: number }) => { x: number; y: number } };
      const position = instance.screenToFlowPosition({
        x: event.clientX - bounds.left,
        y: event.clientY - bounds.top,
      });

      // T3: data must carry an initialised `config: {}` (P2-01 schema fields).
      const newNode: Node = {
        id: nextNodeId(),
        type: paletteType,
        position,
        data: {
          label: paletteType,
          nodeType: paletteType,
          config: {},
          nodeStatus: 'idle',
        } as unknown as Record<string, unknown>,
      };
      setNodes((nds) => [...nds, newNode]);
      markDirty();
      showLocalToast('info', t('dw.pipeline.editor.nodeAdded', { type: paletteType }));
    },
    [reactFlowInstance, nextNodeId, setNodes, showLocalToast, t, markDirty]
  );

  // ── Node click → select ──
  const onNodeClick = useCallback((_event: React.MouseEvent, node: Node) => {
    setSelectedNode(node);
  }, []);
  const onPaneClick = useCallback(() => setSelectedNode(null), []);

  // ── Update node config ──
  const updateNodeConfig = useCallback(
    (nodeId: string, partialConfig: Partial<NodeConfig>) => {
      setNodes((nds) =>
        nds.map((n) => {
          if (n.id !== nodeId) return n;
          const prev = n.data as unknown as NodeConfig;
          // Merge nested `config` object when partialConfig provides one.
          const merged: NodeConfig = { ...prev, ...partialConfig };
          if (partialConfig.config && prev.config) {
            merged.config = { ...prev.config, ...partialConfig.config };
          }
          // 类型切换：异构 config 字段无意义，清空后按新类型重填（防脏配置随保存落库）
          if (partialConfig.nodeType && prev.nodeType !== partialConfig.nodeType) {
            merged.config = { ...(partialConfig.config || {}) };
            return { ...n, type: partialConfig.nodeType, data: merged as unknown as Record<string, unknown> };
          }
          return { ...n, data: merged as unknown as Record<string, unknown> };
        })
      );
      setSelectedNode((prev) => {
        if (prev?.id === nodeId) {
          const prevData = prev.data as unknown as NodeConfig;
          const merged: NodeConfig = { ...prevData, ...partialConfig };
          if (partialConfig.nodeType && prevData.nodeType !== partialConfig.nodeType) {
            merged.config = { ...(partialConfig.config || {}) };
            return { ...prev, type: partialConfig.nodeType, data: merged as unknown as Record<string, unknown> };
          }
          if (partialConfig.config && prevData.config) {
            merged.config = { ...prevData.config, ...partialConfig.config };
          }
          return { ...prev, data: merged as unknown as Record<string, unknown> };
        }
        return prev;
      });
      markDirty();
    },
    [setNodes, markDirty]
  );

  // ── Delete node ──
  const deleteNode = useCallback(
    (nodeId: string) => {
      setNodes((nds) => nds.filter((n) => n.id !== nodeId));
      setEdges((eds) => eds.filter((e) => e.source !== nodeId && e.target !== nodeId));
      setSelectedNode(null);
      markDirty();
      showLocalToast('info', t('dw.pipeline.editor.nodeDeleted'));
    },
    [setNodes, setEdges, showLocalToast, t, markDirty]
  );

  // ── Clear canvas（危险操作：先确认，禁 window.confirm）──
  const clearCanvas = useCallback(() => {
    if (nodes.length === 0 && edges.length === 0) return;
    setClearConfirmOpen(true);
  }, [nodes, edges]);
  const doClearCanvas = useCallback(() => {
    setClearConfirmOpen(false);
    setNodes([]);
    setEdges([]);
    setSelectedNode(null);
    nodeCounter.current = 0;
    markDirty();
    showLocalToast('info', t('dw.pipeline.editor.canvasCleared'));
  }, [setNodes, setEdges, showLocalToast, t, markDirty]);

  // ── Phase 3: 模板装载 — 模板节点 → 画布节点/边（id 已由 TemplatePicker 重写） ──
  const handleLoadTemplate = useCallback((tplNodes: LoadedTemplateNode[], templateName: string) => {
    const flowNodes: Node[] = tplNodes.map((n) => ({
      id: n.nodeId,
      type: n.type,
      position: { x: n.positionX, y: n.positionY },
      data: {
        label: n.type,
        nodeType: n.type,
        config: n.config,
        nodeStatus: 'idle',
      } as unknown as Record<string, unknown>,
    }));
    const flowEdges: Edge[] = [];
    for (const n of tplNodes) {
      for (const dep of n.dependsOn) {
        flowEdges.push({
          id: `e-${dep}-${n.nodeId}`,
          source: dep,
          target: n.nodeId,
          animated: true,
          style: { stroke: '#94a3b8', strokeWidth: 2 },
          markerEnd: { type: MarkerType.ArrowClosed, color: '#94a3b8', width: 16, height: 16 },
        });
      }
    }
    setNodes(flowNodes);
    setEdges(flowEdges);
    setSelectedNode(null);
    // 新模板作为「新建」态：名称跟随模板名（仍无 id ⇒ 保存时走创建）
    setPipelineName(templateName);
    markDirty();
    showLocalToast('info', t('dw.pipeline.template.loaded', { name: templateName, n: tplNodes.length }));
  }, [setNodes, setEdges, markDirty, showLocalToast, t]);

  // ── Wave 3 (lower) T2: pre-flight validation (invalid fields, DAG cycle,
  // source→sink reachability) ──
  // Failures mark the offending node IDs in `invalidNodeIds` (canvas recolors
  // them via FlowCanvas's `danger` prop), and we toast a friendly summary.
  const runValidation = useCallback((): boolean => {
    const result = runPreFlightCheck(nodes, edges.map((e) => ({ source: e.source, target: e.target })));
    if (result.ok) {
      setInvalidNodeIds(new Set());
      return true;
    }
    setInvalidNodeIds(result.invalidNodeIds);
    // Localized summary: prefer the first issue type to keep it short.
    const cycle = result.issues.find((i) => i.key === 'cycle');
    const orphan = result.issues.find((i) => i.key === 'reachability');
    const missing = result.issues.filter((i) => i.key === 'missingConfig');
    const missingCount = missing.length;
    let msg = '';
    if (missingCount > 0) {
      msg = t('dw.pipeline.validation.missingConfigMany', { n: missingCount });
      const first = missing[0];
      const fieldName = t(`dw.pipeline.validation.field.${first.reason}`);
      msg += ` (${fieldName}: ${first.nodeId.slice(0, 12)}…)`;
    } else if (cycle) {
      msg = t('dw.pipeline.validation.cycle', { n: result.invalidNodeIds.size });
    } else if (orphan) {
      msg = t('dw.pipeline.validation.orphaned', { n: result.invalidNodeIds.size });
    } else {
      msg = t('dw.pipeline.editor.canvasEmpty');
    }
    showLocalToast('error', msg);
    return false;
  }, [nodes, edges, t, showLocalToast]);

  // ── PMO-52 T3b: Git 版本恢复 — 后端回滚端点尚未上线。
  // 无假真理：明示「不可用」，不做任何乐观状态变更。──
  const handleGitVersionRestore = useCallback(
    (): void => {
      showLocalToast('error', t('dw.pipeline.git.restoreUnavailable'));
    },
    [showLocalToast, t]
  );

  // ── Save (T3): convert ReactFlow nodes/edges → backend PipelineNode shape ──
  const handleSave = useCallback(async () => {
    if (!pipelineName.trim()) {
      showLocalToast('error', t('dw.pipeline.editor.nameRequired'));
      return;
    }
    if (!runValidation()) return;
    const saveNodes: PipelineSaveNode[] = nodes.map((n) => {
      const cfg = n.data as unknown as NodeConfig;
      return {
        id: n.id,
        nodeId: n.id,
        type: cfg.nodeType || (n.type as string) || 'TRANSFORM_SQL',
        config: (cfg.config || {}) as Record<string, unknown>,
        positionX: n.position.x,
        positionY: n.position.y,
      };
    });
    const saveEdges: PipelineSaveEdge[] = edges.map((e) => ({ from: e.source, to: e.target }));
    // 无假真理：等待父级持久化完成后再报成功；父级返回 false 视为失败。
    let ok: void | boolean = undefined;
    try {
      ok = await Promise.resolve(onSave({
        id: editingPipeline?.id,
        name: pipelineName.trim(),
        nodes: saveNodes,
        edges: saveEdges,
      }));
    } catch (e) {
      showLocalToast('error', t('dw.pipeline.editor.saveFailed', { error: getErrorMessage(e) }));
      return;
    }
    if (ok === false) return; // 父级已提示失败
    setDirty(false);
    showLocalToast('success', t('dw.pipeline.editor.saved'));
  }, [pipelineName, nodes, edges, onSave, showLocalToast, t, editingPipeline?.id, runValidation]);

  // ── Execute（逻辑抽至 usePipelineExecute hook） ──
  const { handleExecute } = usePipelineExecute({
    nodes, edges,
    pipelineId: editingPipeline?.id,
    onExecute, runValidation, setNodes,
    showToast: showLocalToast, t,
  });

  // ── 全屏（CSS 级，Esc 退出；面板/画布布局不变，仅扩视口） ──
  const { fullscreen, toggle: toggleFullscreen } = useFullscreen();

  // ── Drag start from palette ──
  const onDragStart = useCallback((event: React.DragEvent<HTMLDivElement>, nodeType: string) => {
    event.dataTransfer.setData('application/pipelinenodetype', nodeType);
    event.dataTransfer.effectAllowed = 'move';
  }, []);

  // ── Keyboard shortcuts ──
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setSelectedNode(null);
      if ((e.ctrlKey || e.metaKey) && e.key === 's') { e.preventDefault(); handleSave(); }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [handleSave]);

  // ── Render ──
  return (
    <FullscreenHost fullscreen={fullscreen} className={`flex flex-col ${styles.cardBg}`}>
      {/* ── Top Toolbar ── */}
      <div className={`flex items-center justify-between px-4 py-2 border-b shrink-0 ${styles.appBg} ${styles.appText} ${styles.appBorder}`}>
        <div className="flex items-center gap-3">
          {onBack && (
            <button type="button" onClick={onBack} className={`flex items-center gap-1 text-xs ${styles.cardTextMuted} hover:opacity-80 transition-colors`} title={t('dw.pipeline.editor.backToList')}>
              <ArrowLeft size={14} /> {t('dw.pipeline.editor.backToList')}
            </button>
          )}
          <button
            type="button"
            disabled={!editingPipeline?.id}
            onClick={() => {
              if (!editingPipeline?.id) {
                showLocalToast('info', t('dw.pipeline.git.saveFirst'));
                return;
              }
              setGitVersionOpen((v) => !v);
            }}
            title={
              editingPipeline?.id
                ? t('dw.pipeline.git.title')
                : t('dw.pipeline.git.saveFirst')
            }
            className={`p-1 rounded transition-colors ${
              gitVersionOpen
                ? styles.accentBg
                : styles.cardTextMuted
            } ${editingPipeline?.id
              ? 'hover:opacity-80 cursor-pointer'
              : 'opacity-50 cursor-not-allowed'
            }`}
          >
            <GitBranch size={18} />
          </button>
          <input
            type="text" value={pipelineName}
            onChange={(e) => { setPipelineName(e.target.value); markDirty(); }}
            className={`bg-transparent border-b ${styles.cardBorder} px-1 py-0.5 text-sm font-medium ${styles.cardText} outline-none transition-colors w-48`}
            placeholder={t('dw.pipeline.editor.namePlaceholder')}
          />
          <span className={`text-[10px] px-1.5 py-0.5 rounded-full font-medium ${
            editingPipeline ? `${styles.warningBg} ${styles.warningText} border ${styles.warningBorder}` : `${styles.successBg} ${styles.successText} border ${styles.successBorder}`
          }`}>
            {editingPipeline ? t('dw.pipeline.editor.editing') : t('dw.pipeline.editor.creating')}
          </span>
          {editingPipeline && (() => {
            // 状态徽章：未知枚举不再渲染空白徽章 ⇒ 兜底显示原始状态
            const st = editingPipeline.status as string;
            const badgeClass =
              st === 'active' || st === 'success' ? `${styles.successBg} ${styles.successText} ${styles.successBorder}` :
              st === 'draft' ? `${styles.sidebarBg} ${styles.cardTextMuted} ${styles.cardBorder}` :
              st === 'running' ? `${styles.infoBg} ${styles.infoText} ${styles.infoBorder}` :
              st === 'error' ? `${styles.dangerBg} ${styles.dangerText} ${styles.dangerBorder}` :
              `${styles.sidebarBg} ${styles.cardTextMuted} ${styles.cardBorder}`;
            const labelKeyByStatus: Record<string, string> = {
              active: 'dw.pipeline.status.active',
              draft: 'dw.pipeline.status.draft',
              running: 'dw.pipeline.status.running',
              success: 'dw.pipeline.status.success',
              error: 'dw.pipeline.status.error',
            };
            const label = labelKeyByStatus[st] ? t(labelKeyByStatus[st]) : (st || '—');
            return (
              <span className={`text-[10px] px-1.5 py-0.5 rounded-full border font-medium ${badgeClass}`}>
                {label}
              </span>
            );
          })()}
        </div>
        <div className="flex items-center gap-2">
          <button type="button" onClick={toggleFullscreen}
            className={`p-1 rounded transition-colors ${fullscreen ? `${styles.accentBg} ${styles.accentText}` : `${styles.cardTextMuted} hover:opacity-80`}`}
            title={fullscreenToggleLabel(fullscreen, t('dw.pipeline.editor.fullscreen'), t('dw.pipeline.editor.exitFullscreen'))}
            aria-label={fullscreenToggleLabel(fullscreen, t('dw.pipeline.editor.fullscreen'), t('dw.pipeline.editor.exitFullscreen'))}
            aria-pressed={fullscreen}
          >
            {fullscreen ? <Minimize2 size={14} /> : <Maximize2 size={14} />}
          </button>
          <button type="button" onClick={clearCanvas} className={`flex items-center gap-1 px-2.5 py-1 text-xs transition-colors ${styles.cardTextMuted} hover:opacity-80`} title={t('dw.pipeline.editor.clearCanvas')}>
            <Trash2 size={13} /> {t('dw.pipeline.editor.clear')}
          </button>
          <button type="button" onClick={() => setTemplateOpen((v) => !v)}
            className={`flex items-center gap-1 px-2.5 py-1 text-xs transition-colors rounded ${
              templateOpen ? `${styles.accentBg} ${styles.accentText}` : `${styles.cardTextMuted} hover:opacity-80`
            }`}
            title={t('dw.pipeline.template.title')}
          >
            <LayoutTemplate size={13} /> {t('dw.pipeline.template.button')}
          </button>
          <button type="button" onClick={() => setDebugOpen((v) => !v)}
            className={`flex items-center gap-1 px-2.5 py-1 text-xs transition-colors rounded ${
              debugOpen
                ? `${styles.accentBg} ${styles.accentText}`
                : `${styles.cardTextMuted} hover:opacity-80`
            }`}
            title={t('dw.pipeline.debug.title')}
          >
            <Bolt size={13} className={debugState === 'running' ? 'animate-pulse' : ''} />
            {breakpoints.length > 0 && (
              <span className={`text-[9px] font-mono ${debugOpen ? styles.accentText : styles.cardTextMuted}`}>{breakpoints.length}</span>
            )}
          </button>
          <button type="button" onClick={handleExecute} className={`flex items-center gap-1.5 px-3 py-1 ${styles.successBg} hover:opacity-90 ${styles.cardText} rounded-lg text-xs font-medium transition-colors`}>
            <Play size={13} /> {t('dw.pipeline.editor.execute')}
          </button>
          <button type="button" onClick={handleSave} className={`flex items-center gap-1.5 px-3 py-1 ${styles.accentBg} hover:opacity-90 ${styles.cardText} rounded-lg text-xs font-medium transition-colors`}>
            <Save size={13} /> {t('dw.pipeline.editor.save')}
          </button>
        </div>
      </div>

      {/* ── Main Content ── */}
      <div className="flex-1 flex flex-col overflow-hidden">
        <div className="flex-1 flex overflow-hidden">
          <NodePalette
            styles={styles}
            connectionsCount={connections.length}
            pipelinesCount={pipelines.length}
            onDragStart={onDragStart}
          />
          <div className="flex-1" ref={reactFlowWrapper}>
            <FlowCanvas
              nodes={nodes}
              edges={edges}
              onNodesChange={handleNodesChange}
              onEdgesChange={handleEdgesChange}
              onConnect={onConnect}
              onInit={setReactFlowInstance}
              onNodeClick={onNodeClick}
              onPaneClick={onPaneClick}
              onDragOver={onDragOver}
              onDrop={onDrop}
              styles={styles}
              invalidNodeIds={invalidNodeIds}
              breakpointNodeIds={breakpointNodeIds}
            />
          </div>
          <PropertyPanel
            node={selectedNode}
            connections={connections}
            onUpdateNode={updateNodeConfig}
            onDeleteNode={deleteNode}
            onClose={() => setSelectedNode(null)}
            availableColumns={availableColumns}
          />
          {debugOpen && (
            <div className={`w-72 shrink-0 border-l ${styles.cardBorder}`}>
              <DebugPanel
                enabled={true}
                breakpoints={breakpoints}
                state={debugState}
                currentNodeId={selectedNode?.id ?? null}
                onAddBreakpoint={addBreakpoint}
                onRemoveBreakpoint={removeBreakpoint}
                onToggleBreakpoint={toggleBreakpoint}
                onUpdateCondition={updateBreakpointCondition}
                onStart={debugControls.onStart}
                onStepOver={debugControls.onStepOver}
                onContinue={debugControls.onContinue}
                onStop={debugControls.onStop}
                onReset={debugControls.onReset}
              />
            </div>
          )}
          {gitVersionOpen && editingPipeline?.id && (
            <GitVersionPanel
              pipelineId={editingPipeline.id}
              pipelineName={pipelineName}
              onClose={() => setGitVersionOpen(false)}
              onRestore={handleGitVersionRestore}
            />
          )}
        </div>

        {/* ── Monitor Panel (画布下方停靠面板) ── */}
        <MonitorPanel>
        </MonitorPanel>
      </div>

      {/* ── Toast ── */}
      {toast && <Toast type={toast.type} message={toast.msg} onClose={() => setToast(null)} />}

      {/* ── 模板选择器（Phase 3） ── */}
      <TemplatePicker
        open={templateOpen}
        onClose={() => setTemplateOpen(false)}
        onLoad={handleLoadTemplate}
        showToast={showLocalToast}
      />

      {/* ── 清空画布确认 ── */}
      <ConfirmDialog
        visible={clearConfirmOpen}
        variant="danger"
        title={t('dw.pipeline.editor.clearCanvasConfirmTitle')}
        message={t('dw.pipeline.editor.clearCanvasConfirmMessage')}
        confirmText={t('dw.pipeline.editor.clear')}
        cancelText={t('common.cancel')}
        onConfirm={doClearCanvas}
        onCancel={() => setClearConfirmOpen(false)}
      />
    </FullscreenHost>
  );
};

export default PipelineFlowEditor;
