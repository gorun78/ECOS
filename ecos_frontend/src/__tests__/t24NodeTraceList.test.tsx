import React from 'react';
import { describe, it, expect, afterEach } from 'vitest';
import { render, cleanup, screen } from '@testing-library/react';
import NodeTraceList from '../pages/workbench/[scenarioId]/run/NodeTraceList';
import { ThemeProvider } from '../components/ThemeContext';
import { LanguageProvider } from '../components/LanguageContext';
import type { NodeTrace } from '../services/scenarioQuestionRunClient';

/**
 * T-2.4 验收（2026-12-01）：节点级轨迹渲染。
 *
 * 附件断言：A1 运行页可见每个节点及其状态；A2 失败节点可定位；
 * A3 无 nodeTraces 时降级为「未返回轨迹」而非空白。
 */
function renderTrace(nodeTraces?: NodeTrace[] | null) {
  return render(
    <LanguageProvider>
      <ThemeProvider>
        <NodeTraceList nodeTraces={nodeTraces} />
      </ThemeProvider>
    </LanguageProvider>,
  );
}

afterEach(() => {
  cleanup();
});

describe('T-2.4 NodeTraceList', () => {
  it('A1: 每个节点渲染标签/耗时/状态摘要', () => {
    const { container } = renderTrace([
      { nodeId: 'n_trigger', label: '手动触发', status: 'success', elapsedMs: 12 },
      { nodeId: 'n_facts', label: '事实装载', status: 'success', elapsedMs: 830, outputSummary: '已整理 3 条事实' },
    ]);
    // 标签
    expect(screen.getByText('手动触发')).toBeTruthy();
    expect(screen.getByText('事实装载')).toBeTruthy();
    // 耗时
    expect(screen.getByText('12ms')).toBeTruthy();
    expect(screen.getByText('830ms')).toBeTruthy();
    // 输出摘要
    expect(screen.getByText('已整理 3 条事实')).toBeTruthy();
    // 节点数徽标（"2 nodes" / "2 节点"）
    expect(container.textContent).toMatch(/\b2\s*(nodes|节点)/);
  });

  it('A2: 失败节点渲染其状态摘要（可定位）', () => {
    renderTrace([
      { nodeId: 'n_llm', label: '结论成型', status: 'failed', elapsedMs: 1500, outputSummary: 'LLM 调用失败: 超时' },
    ]);
    expect(screen.getByText('结论成型')).toBeTruthy();
    expect(screen.getByText('LLM 调用失败: 超时')).toBeTruthy();
  });

  it('A3: 无轨迹时降级文案而非空白', () => {
    const { container } = renderTrace(null);
    expect(container.textContent).not.toBe('');
    // 中英文任一（测试环境默认语言依 provider 实现）
    expect(container.textContent).toMatch(/未返回节点轨迹|No node trace/);
  });

  it('A3\': 空数组同样走降级文案', () => {
    const { container } = renderTrace([]);
    expect(container.textContent).toMatch(/未返回节点轨迹|No node trace/);
  });
});
