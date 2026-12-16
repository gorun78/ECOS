/**
 * proposal-changeSet-demo-isolation.test.ts — 「demo 注入绑定不得进入 changeSet 提交」门禁
 * （逐功能验证矩阵 05-本体引擎 V-ONTO-007；缺陷台账 D140）
 *
 * 背景（2026-12-16 口径更新）：此前本体工作台的「接口规范 / 共享属性 / 逻辑函数」无后端数据源，
 * 运行期用 applyEnterpriseDemoBindings() 给对象类型补 interfaces / properties[].sharedPropertyId
 * （src/data/enterpriseOntologyDemo.ts）。而提案面板 ProposalPanel 的 changeSet 是
 * 「本地草稿属性 − 后端现存属性」的差集，直接作为 payload 提交回后端并落库。
 * 两条链路若接线错误，demo 注入的假绑定会被 diff 进提案 → 假数据落库 = 假真理 P0。
 *
 * 2026-12-16 demo 数据源已整体移除（四类元素持久化上线，列表改读真实后端）。
 * 本门禁保留原来的两道防线并以新口径收口：
 *   ① 工作台 JSX 必须给 ProposalPanel 传 serverObjectTypes（后端权威数据）；
 *   ② ProposalPanel 把草稿属性转成提交体的 toPropertyBody() 不得携带 sharedPropertyId / interfaces；
 *   ③ demo 数据源模块已彻底删除，全仓不得再出现 applyEnterpriseDemoBindings 引用
 *      （防止后续把 demo 注入重新引回、绕过 ①②的隔离）。
 *
 * 判据为「正向必需 + 反向禁止」双面：只断言"存在 serverObjectTypes"会放过
 * `objectTypes={serverObjectTypes}` 与 `objectTypes={applyEnterpriseDemoBindings(...)}` 并存的情形，
 * 故另加一条"ProposalPanel 的 objectTypes 属性不得接收 demo 派生值"。
 * @license Apache-2.0
 */
// @vitest-environment node
import { describe, it, expect, vi } from 'vitest';
vi.setConfig({ testTimeout: 30_000 });
import { readFileSync, readdirSync, statSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const SRC_ROOT = fileURLToPath(new URL('..', import.meta.url));
const LAYOUT_REL = 'pages/OntologyWorkbenchLayout.tsx';
const PANEL_REL = 'pages/ontology/ProposalPanel.tsx';

const read = (rel: string) => readFileSync(`${SRC_ROOT}${rel}`, 'utf8').replace(/\r\n/g, '\n');

/** 去注释（整行 `//` / `/* *\/` 与行尾注释），避免注释里的说明文字被当真代码命中。 */
function stripComments(text: string): string {
  return text
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .split('\n')
    .map(line => {
      const idx = line.indexOf('//');
      if (idx < 0) return line;
      // 忽略出现在字符串里的 //（本文件扫描面足够窄，粗判即可）
      const before = line.slice(0, idx);
      const quotes = (before.match(/['"`]/g) || []).length;
      return quotes % 2 === 1 ? line : before;
    })
    .join('\n');
}

/** 按花括号配平取出 `const NAME = (...) => { ... }` 的函数体文本（取不到返回空串）。 */
function extractArrowBody(text: string, name: string): string {
  const marker = text.indexOf(`const ${name}`);
  if (marker < 0) return '';
  const open = text.indexOf('{', text.indexOf('=>', marker));
  if (open < 0) return '';
  let depth = 0;
  for (let i = open; i < text.length; i += 1) {
    if (text[i] === '{') depth += 1;
    else if (text[i] === '}') {
      depth -= 1;
      if (depth === 0) return text.slice(open, i + 1);
    }
  }
  return '';
}

/** 取出 `<ProposalPanel ... />` 的 JSX 属性文本。 */
function extractProposalPanelProps(text: string): string {
  const start = text.indexOf('<ProposalPanel');
  if (start < 0) return '';
  const end = text.indexOf('/>', start);
  return end < 0 ? '' : text.slice(start, end);
}

/** 递归收集 src 下全部 .ts/.tsx（跳过 node_modules/隐藏目录）。 */
function walkSources(dir: string, out: string[] = []): string[] {
  for (const e of readdirSync(dir, { withFileTypes: true })) {
    if (e.name === 'node_modules' || e.name.startsWith('.')) continue;
    const p = join(dir, e.name);
    if (e.isDirectory()) walkSources(p, out);
    else if (/\.(ts|tsx)$/.test(e.name)) out.push(p);
  }
  return out;
}

describe('V-ONTO-007 demo 注入绑定不得进入 changeSet 提交', () => {
  it('工作台把后端权威数据（serverObjectTypes）交给 ProposalPanel', () => {
    const jsx = extractProposalPanelProps(stripComments(read(LAYOUT_REL)));
    expect(jsx, `${LAYOUT_REL} 未找到 ProposalPanel`).not.toBe('');
    expect(jsx).toMatch(/objectTypes=\{serverObjectTypes\}/);
  });

  it('ProposalPanel 的 objectTypes 不得接收 demo 派生值', () => {
    const jsx = extractProposalPanelProps(stripComments(read(LAYOUT_REL)));
    const objectTypesProp = (jsx.match(/objectTypes=\{([^}]*)\}/g) || []).join(' ');
    expect(objectTypesProp).not.toBe('');
    expect(objectTypesProp).not.toMatch(/applyEnterpriseDemoBindings/);
    expect(objectTypesProp).not.toMatch(/objectTypes=\{objectTypes\}/);
  });

  it('serverObjectTypes 只能来自后端原始数据，不得被 demo 绑定覆盖', () => {
    const code = stripComments(read(LAYOUT_REL));
    const setters = code.match(/setServerObjectTypes\([^)]*\)/g) || [];
    expect(setters.length, 'serverObjectTypes 必须有赋值源').toBeGreaterThan(0);
    for (const setter of setters) {
      expect(setter, `serverObjectTypes 赋值不得经 demo 绑定: ${setter}`)
        .not.toMatch(/applyEnterpriseDemoBindings/);
    }
    // 原始列表必须原样进入（useOntologyData 回调参数 loadedObjects）
    expect(code).toMatch(/setServerObjectTypes\(\s*loadedObjects\s*\)/);
  });

  it('toPropertyBody 不得把 sharedPropertyId / interfaces 带进提交体', () => {
    const body = extractArrowBody(stripComments(read(PANEL_REL)), 'toPropertyBody');
    expect(body, `${PANEL_REL} 未找到 toPropertyBody`).not.toBe('');
    expect(body).not.toMatch(/sharedPropertyId/);
    expect(body).not.toMatch(/interfaces/);
  });

  it('⑧ demo 数据源已整体移除：模块不存在且全仓零引用（防回归）', () => {
    expect(
      existsSync(`${SRC_ROOT}data/enterpriseOntologyDemo.ts`),
      'data/enterpriseOntologyDemo.ts 必须已删除（四类元素改读真实后端）',
    ).toBe(false);

    const offenders: string[] = [];
    const self = fileURLToPath(import.meta.url);
    for (const f of walkSources(SRC_ROOT)) {
      if (f === self) continue; // 本门禁自身即含被禁标识符的正则，不能自己命中自己
      const text = stripComments(readFileSync(f, 'utf8'));
      if (/applyEnterpriseDemoBindings|DEMO_FUNCTION_TYPES|DEMO_INTERFACES|DEMO_SHARED_PROPERTIES/.test(text)) {
        offenders.push(f.slice(SRC_ROOT.length));
      }
    }
    expect(offenders, `demo 引用已回潮：\n${offenders.join('\n')}`).toEqual([]);
  });
});
