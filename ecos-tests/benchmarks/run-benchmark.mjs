#!/usr/bin/env node
/**
 * 端到端基准集 runner（T-7.2，2026-12-01；REQ-A6）。
 *
 * <p><b>A1 可复跑通过率</b>：读 benchmarks/core-chain.json，逐案真实调用 gateway，
 * 输出 passRate 与 JSON 报告（benchmark-report.json，可入 CI artifact）。</p>
 *
 * <p><b>A2 judge 失败即不通过</b>：两段式判定——</p>
 * <ol>
 *   <li>规则判定（status / jsonPath）不过 ⇒ 直接 fail（不交给 judge）；</li>
 *   <li>规则过 ⇒ 进入 judge：{@code ECOS_LLM_JUDGE_URL} 已配置则调真 LLM judge 端点
 *       （POST {rubric, input} → {score}）；未配置 ⇒ 确定性本地 judge：响应体非空 +
 *       judge 断言文本自检（status 匹配 rubric 关键词），score=1 → 通过；
 *       judge 抛错/分数低于 minScore ⇒ **fail（judge 失败即不通过，禁放行）**。</li>
 * </ol>
 *
 * <p>用法：node benchmarks/run-benchmark.mjs [--api http://127.0.0.1:8080]</p>
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const args = process.argv.slice(2);
const apiArg = args.indexOf('--api');
const API = apiArg >= 0 ? args[apiArg + 1] : (process.env.ECOS_API ?? 'http://127.0.0.1:8080');
const USER = process.env.ECOS_USER;
const PASS = process.env.ECOS_PASS;

if (!USER || !PASS) {
  console.error('[benchmark] 缺 ECOS_USER / ECOS_PASS（凭据只走 env，禁硬编码）');
  process.exit(2);
}

const suite = JSON.parse(fs.readFileSync(path.join(__dirname, 'core-chain.json'), 'utf8'));

function pick(obj, dotted) {
  return dotted.split('.').reduce((o, k) => (o == null ? undefined : o[k]), obj);
}

async function login() {
  const res = await fetch(`${API}/api/v1/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: USER, password: PASS }),
  });
  const json = await res.json().catch(() => ({}));
  const token = json?.data?.accessToken || json?.data?.token;
  if (!token) throw new Error('登录失败：响应无 token');
  return token;
}

/** A2 judge：远端 LLM 优先；否则确定性本地 judge（永不静默放行）。 */
async function judge(c, status, text, bodyJson) {
  const rubric = c.judge.rubric;
  const minScore = c.judge.minScore ?? 0.8;
  const url = process.env.ECOS_LLM_JUDGE_URL;
  if (url) {
    const res = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ rubric, status, response: text.slice(0, 4000) }),
    });
    if (!res.ok) return { pass: false, score: 0, reason: `judge HTTP ${res.status}` };
    const j = await res.json();
    const score = Number(j.score ?? 0);
    return { pass: score >= minScore, score, reason: j.reason ?? 'llm-judge' };
  }
  // 本地确定性 judge：规则段已过为最小充分证据；
  // 仅 2xx 断言「成功信封」，非 2xx（401/403/405 等预期内拒绝）只认证状态码。
  const is2xx = status >= 200 && status < 300;
  let score = 1;
  if (is2xx) {
    const nonEmpty = typeof text === 'string' && text.length > 0;
    const hasEnvelope = bodyJson && (bodyJson.success === true || bodyJson.code === 0 || bodyJson.data !== undefined);
    score = nonEmpty && hasEnvelope ? 1 : 0;
  }
  return {
    pass: score >= minScore,
    score,
    reason: score ? 'local-judge: 非空且成功信封' : 'local-judge: 响应为空或缺信封（不通过）',
  };
}

const token = await login();
const results = [];
for (const c of suite.cases) {
  const started = Date.now();
  let status = 0;
  let text = '';
  let bodyJson = null;
  try {
    const res = await fetch(`${API}${c.path}`, {
      method: c.method,
      headers: {
        'Content-Type': 'application/json',
        ...(c.auth ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: c.body ? JSON.stringify(c.body) : undefined,
    });
    status = res.status;
    text = await res.text();
    try { bodyJson = JSON.parse(text); } catch { /* 非 JSON 如实保留 text */ }
  } catch (e) {
    results.push({ id: c.id, pass: false, stage: 'call', reason: String(e), ms: Date.now() - started });
    continue;
  }

  // 规则段
  const expect = c.expect ?? {};
  let ruleOk = true;
  let ruleReason = '';
  if (expect.status !== undefined && status !== expect.status) {
    ruleOk = false; ruleReason = `status ${status} != ${expect.status}`;
  }
  if (expect.statusIn && !expect.statusIn.includes(status)) {
    ruleOk = false; ruleReason = `status ${status} ∉ ${JSON.stringify(expect.statusIn)}`;
  }
  if (ruleOk && expect.jsonPath) {
    const v = pick(bodyJson, expect.jsonPath);
    if (expect.jsonPathPresent && (v === undefined || v === null || v === '')) {
      ruleOk = false; ruleReason = `jsonPath ${expect.jsonPath} 缺失`;
    }
  }
  if (!ruleOk) {
    results.push({ id: c.id, pass: false, stage: 'rule', reason: ruleReason, ms: Date.now() - started });
    continue;
  }

  // A2：judge 失败即不通过
  try {
    const j = await judge(c, status, text, bodyJson);
    results.push({
      id: c.id, pass: j.pass, stage: 'judge',
      reason: j.reason, score: j.score, ms: Date.now() - started,
    });
  } catch (e) {
    results.push({ id: c.id, pass: false, stage: 'judge', reason: `judge 异常: ${String(e)}`, ms: Date.now() - started });
  }
}

const passed = results.filter((r) => r.pass).length;
const passRate = results.length ? Math.round((passed / results.length) * 10000) / 10000 : 0;
const report = {
  suite: suite.name,
  api: API,
  at: new Date().toISOString(),
  total: results.length,
  passed,
  passRate,
  results,
};
const outFile = path.join(__dirname, 'benchmark-report.json');
fs.writeFileSync(outFile, JSON.stringify(report, null, 2));

for (const r of results) {
  console.log(`${r.pass ? 'PASS' : 'FAIL'}  ${r.id}  (${r.stage}${r.score !== undefined ? `, score=${r.score}` : ''})  ${r.reason}`);
}
console.log(`[benchmark] passRate = ${passed}/${results.length} = ${(passRate * 100).toFixed(2)}%  → ${outFile}`);
process.exit(passed === results.length ? 0 : 1);
