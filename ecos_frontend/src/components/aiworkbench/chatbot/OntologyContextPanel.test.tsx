/**
 * OntologyContextPanel 折叠默认态冻结（2026-12-22 用户裁决）：
 * 智能体页右侧「绑定动作」「绑定函数」两段默认收起，组头可点开；
 * 切换智能体须复位为收起，不得沿用上一智能体的展开态。
 */
import { describe, it, expect, afterEach } from 'vitest';
import React from 'react';
import { render, cleanup, screen, fireEvent } from '@testing-library/react';
import { LanguageProvider } from '../../LanguageContext';
import OntologyContextPanel from './OntologyContextPanel';
import type { AIPAgent } from '../../../types/aiworkbench';

const testGlobal = globalThis as unknown as { __ecos_test_locale?: 'zh' | 'en' };

const styles: Record<string, string> = new Proxy({}, { get: () => '' });

function makeAgent(id: string, actionIds: string[], functionIds: string[]): AIPAgent {
  return {
    id,
    name: `agent-${id}`,
    avatar: 'Bot',
    role: 'test',
    description: '',
    modelId: 'm1',
    systemPrompt: '',
    assignedTools: { actionIds, functionIds },
    guardrailIds: [],
    status: 'active',
    lastModified: '',
    ontologyBinding: { objects: [] },
  } as AIPAgent;
}

function renderPanel(agent: AIPAgent) {
  testGlobal.__ecos_test_locale = 'zh';
  return render(
    <LanguageProvider>
      <OntologyContextPanel activeChatbot={agent} styles={styles} compact />
    </LanguageProvider>,
  );
}

afterEach(() => {
  cleanup();
  delete testGlobal.__ecos_test_locale;
});

describe('OntologyContextPanel — 绑定动作/函数默认收起', () => {
  it('初始渲染两段组头均 aria-expanded=false，且条目不渲染', () => {
    renderPanel(makeAgent('a1', ['act-1'], ['func-1', 'func-2']));
    expect(screen.getByRole('button', { name: /绑定动作/ }).getAttribute('aria-expanded')).toBe('false');
    expect(screen.getByRole('button', { name: /绑定函数/ }).getAttribute('aria-expanded')).toBe('false');
    expect(screen.queryByText('act-1')).toBeNull();
    expect(screen.queryByText('func-1')).toBeNull();
  });

  it('点击组头展开后才渲染条目', () => {
    renderPanel(makeAgent('a2', ['act-1'], ['func-1']));
    fireEvent.click(screen.getByRole('button', { name: /绑定动作/ }));
    expect(screen.getByRole('button', { name: /绑定动作/ }).getAttribute('aria-expanded')).toBe('true');
    expect(screen.getAllByText('act-1').length).toBeGreaterThan(0);
    fireEvent.click(screen.getByRole('button', { name: /绑定函数/ }));
    expect(screen.getAllByText('func-1').length).toBeGreaterThan(0);
  });

  it('切换智能体复位为收起', () => {
    const { rerender } = renderPanel(makeAgent('a3', ['act-1'], ['func-1']));
    fireEvent.click(screen.getByRole('button', { name: /绑定函数/ }));
    expect(screen.getByRole('button', { name: /绑定函数/ }).getAttribute('aria-expanded')).toBe('true');

    rerender(
      <LanguageProvider>
        <OntologyContextPanel activeChatbot={makeAgent('a4', ['act-2'], ['func-2'])} styles={styles} compact />
      </LanguageProvider>,
    );
    expect(screen.getByRole('button', { name: /绑定函数/ }).getAttribute('aria-expanded')).toBe('false');
    expect(screen.queryByText('func-2')).toBeNull();
  });
});
