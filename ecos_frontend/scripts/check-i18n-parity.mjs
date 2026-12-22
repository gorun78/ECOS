#!/usr/bin/env node
/**
 * scripts/check-i18n-parity.mjs — i18n 双语平行度检查。
 *
 * 默认扫描 `src/locales/` 下**全部 namespace**（每个子目录的 zh-CN.json 与 en.json），
 * 对二者求差集（zh 有而 en 无 + en 有而 zh 无）。可传 namespace 名只看单个：
 *   node scripts/check-i18n-parity.mjs            # 全部 namespace
 *   node scripts/check-i18n-parity.mjs knowledge  # 只看 knowledge
 *
 * 排除 `_depr.*` 前缀的元 key（F9 废弃标记，不参与业务消费，i18next 不读取）。
 * 差集非空 → exit 1，输出缺失 key 明细；差集为空 → exit 0。
 *
 * 用途：`i18n-literal-keys-global.test.ts` 只校验「已提交且无本地改动」的文件
 * （不变式是提交面零裸键），因此在途改动需在提交前自行跑本脚本核对新增键。
 */
import { readFileSync, readdirSync, statSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const localesRoot = path.resolve(__dirname, '../src/locales');

/** F9 `_depr.{key}: true` 元 key 前缀 — 不参与平行度判定 */
const DEPR_PREFIX = '_depr.';

const onlyNs = process.argv[2];

/** 解析 JSON 对象（顶层 key → value 的映射） */
function loadJson(file) {
  return JSON.parse(readFileSync(file, 'utf8'));
}

/** 过滤 `_depr.*` 元 key 后的有效 key 集合 */
function activeKeys(obj) {
  return Object.keys(obj).filter((k) => !k.startsWith(DEPR_PREFIX));
}

function checkNamespace(ns) {
  const dir = path.join(localesRoot, ns);
  const zhPath = path.join(dir, 'zh-CN.json');
  const enPath = path.join(dir, 'en.json');
  if (!existsSync(zhPath) || !existsSync(enPath)) {
    return { ns, skipped: true, reason: '缺少 zh-CN.json 或 en.json' };
  }
  const zhActive = new Set(activeKeys(loadJson(zhPath)));
  const enActive = new Set(activeKeys(loadJson(enPath)));
  const zhOnly = [...zhActive].filter((k) => !enActive.has(k));
  const enOnly = [...enActive].filter((k) => !zhActive.has(k));
  return { ns, skipped: false, zhActive, enActive, zhOnly, enOnly };
}

const namespaces = readdirSync(localesRoot)
  .filter((n) => statSync(path.join(localesRoot, n)).isDirectory())
  .filter((n) => !onlyNs || n === onlyNs)
  .sort();

if (namespaces.length === 0) {
  console.error(`[check-i18n-parity] FAIL — 未找到 namespace${onlyNs ? `: ${onlyNs}` : ''}`);
  process.exit(1);
}

const failures = [];
let checked = 0;
let totalZh = 0;
let totalEn = 0;

for (const ns of namespaces) {
  const r = checkNamespace(ns);
  if (r.skipped) {
    failures.push(`[${ns}] ${r.reason}`);
    continue;
  }
  checked += 1;
  totalZh += r.zhActive.size;
  totalEn += r.enActive.size;
  if (r.zhOnly.length > 0) {
    failures.push(`[${ns}] zh-CN 有而 en 无（${r.zhOnly.length} 个）：`);
    r.zhOnly.forEach((k) => failures.push(`  en 缺失: ${k}`));
  }
  if (r.enOnly.length > 0) {
    failures.push(`[${ns}] en 有而 zh-CN 无（${r.enOnly.length} 个）：`);
    r.enOnly.forEach((k) => failures.push(`  zh 缺失: ${k}`));
  }
}

if (failures.length > 0) {
  console.error('[check-i18n-parity] FAIL — 双语平行度差集非空：');
  failures.forEach((line) => console.error(line));
  console.error(`[check-i18n-parity] namespace=${checked} zh 有效 key=${totalZh} en 有效 key=${totalEn}`);
  console.error('[check-i18n-parity] （_depr.* 元 key 已排除）');
  process.exit(1);
}

console.log(`[check-i18n-parity] OK — ${checked} 个 namespace 双语平行（zh ${totalZh} / en ${totalEn} 有效 key，_depr.* 已排除）`);
process.exit(0);
