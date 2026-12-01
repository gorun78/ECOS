/**
 * Copilot slash 指令（P2-3，纯前端本地解析）。
 *
 * <p>所有指令都不发往后端：`/new` 换会话、`/export` 导出本会话、`/agent-<id>` 切智能体。
 * 解析失败时返回 `null`，由调用方按普通文本走真实对话（**不静默吞掉用户输入**）。</p>
 *
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

export type CopilotSlashCommand =
  | { kind: 'new' }
  | { kind: 'export' }
  | { kind: 'agent'; agentId: string }
  | { kind: 'unknown'; raw: string };

/**
 * 解析 slash 指令。
 * <p>仅当首字符是 `/` 且不含空格时才当指令；带空格的一律按普通提问处理
 * （用户可能真的在问 `/api/v1/...` 这类路径）。</p>
 */
export function parseSlashCommand(input: string): CopilotSlashCommand | null {
  const text = input.trim();
  if (!text.startsWith('/') || text.includes(' ')) return null;
  const cmd = text.slice(1).toLowerCase();
  if (cmd === 'new') return { kind: 'new' };
  if (cmd === 'export') return { kind: 'export' };
  if (cmd.startsWith('agent-') && cmd.length > 'agent-'.length) {
    return { kind: 'agent', agentId: `agent-${cmd.slice('agent-'.length)}` };
  }
  return { kind: 'unknown', raw: text };
}

/** 供输入区提示用的指令清单（不含参数展开）。 */
export const SLASH_HINTS = ['/new', '/export', '/agent-<id>'] as const;
