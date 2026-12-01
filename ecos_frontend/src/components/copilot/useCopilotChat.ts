/**
 * Copilot 对话承流 hook（P1）。
 *
 * <p>职责：把 `useAgentLoopStream` 的七帧结果落成一条结构化 Copilot 消息，并处理
 * 四类失败、降级、停止。**不合成任何后端未上报的数据**。</p>
 *
 * <p>传输选择（2026-11-30 用户裁决「切 SSE，保留 JSON 兜底」）：</p>
 * <ol>
 *   <li>默认走 `POST /api/v1/agent-loop/chat`（SSE，`Accept: text/event-stream`）；</li>
 *   <li>环境变量 `VITE_COPILOT_TRANSPORT=json` 时直接走既有
 *       `copilotAgentChat`（一次性 JSON），用于 LLM 网关未就绪或排障；</li>
 *   <li>SSE 连续断线达阈值后，hook 内部自动降级为 fallbackRunner（同样是 JSON），
 *       并通过 `degradedToPoll` 如实告知调用方 —— 禁渲染成流式。</li>
 * </ol>
 *
 * <p>会话写库边界（已核实，禁夸大）：`/agent-loop/chat` 的 SSE 分支不落库，
 * 写库只在 `POST /agent-loop/sessions/{id}/chat`（非流式）。因此本 hook 产出的消息
 * `persisted` 恒为 false，UI 不得声称「已保存/可回看」。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import { useCallback, useMemo } from 'react';
import { useLanguage } from '../LanguageContext';
import { useAgentLoopStream } from '../../hooks/useAgentLoopStream';
import { isCitationUsable } from '../../services/sseFrames';
import { copilotAgentChat } from '../../services/copilotApi';
import { logger } from '../../services/logger';
import type { CopilotCitationItem, CopilotMessage } from './copilotTypes';

/** 传输开关（默认 sse）。非 sse/json 的脏值按 sse 处理，避免静默禁用流式。 */
export function readTransportMode(): 'sse' | 'json' {
  const raw = (import.meta as unknown as { env?: Record<string, string | undefined> }).env?.VITE_COPILOT_TRANSPORT;
  return raw === 'json' ? 'json' : 'sse';
}

interface UseCopilotChatOptions {
  /** 生成气泡 id（调用方负责时间戳格式，保持既有 UI 一致） */
  makeId: (prefix: string) => string;
  /** 当前时间显示串 */
  now: () => string;
}

export interface CopilotRunInput {
  agentId: string;
  message: string;
  sessionId: string;
  /** 追加到 systemPrompt 的上下文（后端 buildConfig 真实读取；未传则不发送该键） */
  systemPrompt?: string;
}

export function useCopilotChat({ makeId, now }: UseCopilotChatOptions) {
  const { t } = useLanguage();
  const transport = readTransportMode();

  const stream = useAgentLoopStream({
    // 兜底：SSE 断线降级后（或强制 json 模式）走既有一次性 JSON 通道，只取正文。
    // 契约要求返回纯文本（tools/用量由 JSON 通道自身已知缺失，不在此拼接）。
    fallbackRunner: async (req) => {
      const res = await copilotAgentChat({
        agentId: req.agentId,
        message: req.message,
        sessionId: req.sessionId ?? '',
      });
      if (res.success === false) {
        throw new Error(`${res.errorCode ?? 'AGENT_FAIL'}${res.answer ? `: ${res.answer}` : ''}`);
      }
      return res.answer ?? '';
    },
  });

  const { state, run, abort } = stream;

  /** 把一轮承流结果转成一条 agent 消息（失败也落消息，保留已渲染正文）。 */
  const toMessage = useCallback((content: string, traceId?: string, status?: CopilotMessage['status'], errorReason?: string): CopilotMessage => {
    const citations: CopilotCitationItem[] = state.citations
      .filter((c) => isCitationUsable(c))
      .map((frame, i) => ({ index: i + 1, frame }));
    return {
      id: makeId('agent-qa'),
      sender: 'agent',
      text: content,
      timestamp: now(),
      steps: state.steps.length > 0 ? state.steps : undefined,
      citations: citations.length > 0 ? citations : undefined,
      usage: state.usage,
      traceId: traceId ?? state.meta?.traceId ?? null ?? undefined,
      status: status ?? (state.failure ? 'error' : 'done'),
      errorFrame: state.errorFrame,
      errorReason,
      degraded: state.channel === 'poll' || state.degradedToPoll,
      persisted: false,
    };
  }, [state, makeId, now]);

  /**
   * 执行一轮对话。返回可直接 append 的消息；调用方负责把用户消息先入列。
   * <p>失败时仍返回消息（`status='error'`，正文保留已承流内容），由 UI 用 ErrorPanel 呈现。</p>
   */
  const ask = useCallback(async (input: CopilotRunInput): Promise<CopilotMessage> => {
    if (transport === 'json') {
      // 强制 JSON：走同一条 fallback 语义（run 已显式降级为 poll 通道）
      const res = await copilotAgentChat({ agentId: input.agentId, message: input.message, sessionId: input.sessionId });
      const tools = (res.toolCalls ?? []).map((tc) => tc.toolName).filter((n): n is string => !!n);
      let text = res.answer?.trim() ? res.answer : '';
      if (tools.length > 0) text += `\n\n> ${tools.join(', ')}`;
      return {
        id: makeId('agent-qa'),
        sender: 'agent',
        text,
        timestamp: now(),
        // JSON 通道只回总量，不回分项；不构造假的分项对象（显示为「未上报」由 UI 决定）
        usage: null,
        traceId: res.traceId,
        status: res.success === false ? 'error' : 'done',
        errorReason: res.success === false ? `${res.errorCode ?? ''} ${res.answer ?? ''}`.trim() : undefined,
        degraded: true,
        persisted: false,
      };
    }

    const result = await run({
      agentId: input.agentId,
      message: input.message,
      sessionId: input.sessionId,
      thread: 'main',
      // P2-2：上下文注入（后端 buildConfig 会读 systemPrompt）。未提供时不下发空键。
      ...(input.systemPrompt ? { systemPrompt: input.systemPrompt } : {}),
    });

    // 失败四分类 → 如实文案（禁合并成「出错了」）。文案一律走 i18n，禁硬编码中文。
    const failure = result.failure;
    let errorReason: string | undefined;
    let status: CopilotMessage['status'] = 'done';
    if (failure) {
      status = failure.kind === 'aborted' ? 'aborted' : 'error';
      switch (failure.kind) {
        case 'transport':
          errorReason = failure.status === null
            ? t('copilot.err.transportNoStatus', { detail: failure.message })
            : t('copilot.err.transportStatus', { status: failure.status, detail: failure.message });
          break;
        case 'contract':
          errorReason = t('copilot.err.contract', { detail: failure.detail });
          break;
        case 'interrupted':
          errorReason = t('copilot.err.interrupted', { detail: failure.detail });
          break;
        case 'aborted':
          errorReason = t('copilot.err.aborted');
          break;
      }
    }
    if (result.errorFrame) {
      status = 'error';
      errorReason = errorReason ?? `${result.errorFrame.errorCode} · ${result.errorFrame.message}`;
    }

    logger.debug('[copilot] turn finished', {
      channel: result.channel,
      frames: result.outcome?.frames.length ?? 0,
      status,
      hasFailure: !!failure,
    });

    const retryable = failure ? (failure.kind === 'transport' || failure.kind === 'interrupted') : false;
    const msg = toMessage(result.content, result.doneFrame?.traceId, status, errorReason);
    // 用本轮真实 steps/citations/usage 覆盖（toMessage 读的是 hook state，
    // 在同步返回路径上 state 可能还没回流，这里以 run() 的返回值兜底）。
    const citations: CopilotCitationItem[] = result.citations
      .filter((c) => isCitationUsable(c))
      .map((frame, i) => ({ index: i + 1, frame }));
    return {
      ...msg,
      steps: result.steps.length > 0 ? result.steps : undefined,
      citations: citations.length > 0 ? citations : undefined,
      usage: result.usage,
      traceId: result.doneFrame?.traceId ?? result.meta?.traceId ?? msg.traceId,
      retryable: retryable || (result.errorFrame?.retryable ?? false),
      degraded: result.channel === 'poll' || result.failure !== null && result.failure.kind === 'transport',
    };
  }, [transport, run, toMessage, makeId, now, t]);

  /** 停止本地接收（如实：不断言服务端已取消） */
  const stop = useCallback(() => {
    abort();
  }, [abort]);

  const meta = useMemo(() => ({
    transport,
    running: state.running,
    degradedToPoll: state.degradedToPoll,
    disconnectCount: state.disconnectCount,
    channel: state.channel,
    liveContent: state.content,
    liveSteps: state.steps,
    traceId: state.meta?.traceId ?? null,
  }), [transport, state]);

  return { ask, stop, reset: stream.reset, meta };
}
