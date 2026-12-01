/**
 * Copilot 消息模型（单源）。
 *
 * <p>2026-11-30 P1 落地：抽屉从「一次性 JSON + 纯文本」升级为「SSE 七帧 + 结构化消息」。
 * 消息体新增 steps / citations / usage / traceId / status 五组字段，全部来自
 * `hooks/useAgentLoopStream` 的真实承流结果（禁前端合成）。</p>
 *
 * <p>**token 语义**：`AgentLoopTokenFrame` 的分项在后端当前恒为 -1（`AgentLoopController`
 * 明写「分项用量未随结果传播」）。取值为 `TOKEN_UNKNOWN(-1)` 时 UI 必须显示
 * 「后端未上报」，**禁折算成 0**。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import type {
  AgentLoopCitationFrame,
  AgentLoopErrorFrame,
  AgentLoopStepFrame,
  AgentLoopTokenFrame,
} from '../../services/sseFrames';

/** 一轮消息的终态。`aborted` 表示用户主动停止本地接收（服务端可能已执行）。 */
export type CopilotTurnStatus = 'idle' | 'streaming' | 'done' | 'error' | 'aborted';

export interface CopilotCitationItem {
  /** 序号（1 起），用于正文角标 [n] 与列表对齐 */
  index: number;
  frame: AgentLoopCitationFrame;
}

export interface CopilotMessage {
  id: string;
  sender: 'user' | 'agent';
  text: string;
  timestamp: string;
  /** 自动化场景仍在执行（既有 4 条安全场景） */
  isExecuting?: boolean;
  executionStep?: string;
  completed?: boolean;
  /** 工具步骤（SSE step 帧，按到达顺序） */
  steps?: AgentLoopStepFrame[];
  /** 引用（SSE citation 帧；四要素不齐的帧由选择器过滤） */
  citations?: CopilotCitationItem[];
  /** 分项用量；字段可能为 -1（未上报） */
  usage?: AgentLoopTokenFrame | null;
  /** 承流快照 traceId（成功态也常显，便于追溯） */
  traceId?: string;
  /** 本轮终态 */
  status?: CopilotTurnStatus;
  /** 失败帧（四类失败中的 contract/interrupted/transport 由 choice 层归并） */
  errorFrame?: AgentLoopErrorFrame | null;
  /** 失败原因文本（供 ErrorPanel 的 reason） */
  errorReason?: string;
  /** 该失败是否可重试（重试＝本地重发同一问题，非「重新生成」） */
  retryable?: boolean;
  /**
   * 是否已落库。
   * <p>当前传输通道（`/agent-loop/chat` SSE）**不写库**，写库只在
   * `POST /agent-loop/sessions/{id}/chat`（且非流式）⇒ 本字段本期恒 false。
   * 保留字段是为了让 UI 不误称「已保存」。</p>
   */
  persisted?: boolean;
  /** 是否降级（channel=poll），用于气泡角标 */
  degraded?: boolean;
}
