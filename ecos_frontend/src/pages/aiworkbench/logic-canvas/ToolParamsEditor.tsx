/**
 * ToolParamsEditor — tool 节点参数编辑器（2026-12-21 属性面板重构批）。
 *
 * <p>选工具后按目录里的 `parameters`（ToolSchema.ParamDef[] 数组形态）自动生成参数表单：
 * 每个参数一行 label + 控件，值序列化为 JSON **对象字符串**写回 config.parameters ——
 * 与后端 `AgentStudioService.toolNode` 的 `parseJsonObject(text(config.parameters), params)`
 * 消费形态逐字对齐（JSON 对象字符串，键 = ParamDef.name）。</p>
 *
 * <p>目录缺该工具 schema 时退回原始 JSON 文本域（保留手填能力）。</p>
 * @license Apache-2.0
 */
import { useEffect, useMemo, useState } from 'react';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import type { AgentToolCatalogItem, ToolParamDef } from '../directoryApi';

type ParamValues = Record<string, unknown>;

function parseObject(text: string): ParamValues {
  if (!text.trim()) return {};
  try {
    const parsed = JSON.parse(text);
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed as ParamValues : {};
  } catch {
    return {};
  }
}

/** 文本 → 按 ParamDef.type 收窄的类型（number/integer/boolean/object 走 JSON 解析）。 */
function coerce(def: ToolParamDef, raw: string): unknown {
  const t = (def.type ?? 'string').toLowerCase();
  if (raw === '') return undefined;
  if (t === 'number' || t === 'integer') {
    const n = Number(raw);
    return Number.isNaN(n) ? raw : n;
  }
  if (t === 'boolean') return raw === 'true';
  if (t === 'object' || t === 'array') {
    try {
      return JSON.parse(raw);
    } catch {
      return raw;
    }
  }
  return raw;
}

/** 序列化（undefined 值不落键，保持后端 args 干净）。 */
export function serializeParamValues(values: ParamValues): string {
  const out: ParamValues = {};
  for (const [k, v] of Object.entries(values)) {
    if (v !== undefined) out[k] = v;
  }
  return JSON.stringify(out);
}

/** 供测试：目录 schema + 文本值 → JSON 字符串（与组件内 emit 同构）。 */
export function buildParamsJson(parameters: ToolParamDef[] | undefined, raw: Record<string, string>): string {
  const out: ParamValues = {};
  for (const def of parameters ?? []) {
    const v = coerce(def, raw[def.name] ?? '');
    if (v !== undefined) out[def.name] = v;
  }
  return JSON.stringify(out);
}

export default function ToolParamsEditor({
  toolName,
  toolCatalog,
  value,
  onChange,
}: {
  toolName: string;
  toolCatalog: AgentToolCatalogItem[];
  value: string;
  onChange: (json: string) => void;
}) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [values, setValues] = useState<ParamValues>(() => parseObject(value));
  const [rawMode, setRawMode] = useState(false);

  const tool = useMemo(() => toolCatalog.find((c) => c.name === toolName), [toolCatalog, toolName]);
  const params = useMemo(() => tool?.parameters ?? [], [tool]);

  // 外部值变更（切工具/切节点/JSON 模式回写）时同步表单
  useEffect(() => {
    setValues(parseObject(value));
  }, [value, toolName]);

  const emit = (next: ParamValues) => {
    setValues(next);
    onChange(serializeParamValues(next));
  };

  const inputClass = `w-full px-2 py-1.5 border ${styles.cardBorder} rounded-lg text-[10px] font-mono ${styles.inputBg} ${styles.cardText}`;

  if (rawMode || params.length === 0) {
    return (
      <div className="space-y-1">
        <textarea
          className={`${inputClass} resize-none`}
          rows={5}
          value={value}
          onChange={(e) => onChange(e.target.value)}
          aria-label={t('aiworkbench.logic.config.tool.params')}
        />
        {tool && params.length === 0 && (
          <p className={`text-[9px] ${styles.cardTextMuted}`}>{t('aiworkbench.logic.tool.noSchema')}</p>
        )}
      </div>
    );
  }

  return (
    <div className="space-y-1.5">
      {params.map((def) => {
        const key = def.name;
        const current = values[key];
        const display = current == null
          ? (def.defaultValue == null ? '' : String(def.defaultValue))
          : (typeof current === 'object' ? JSON.stringify(current) : String(current));
        const id = `toolparam-${key}`;
        return (
          <div key={key} className="space-y-0.5">
            <label htmlFor={id} className={`${styles.cardTextMuted} text-[9px] block`}>
              {key}
              {def.required && <span className={`${styles.dangerText} ml-0.5`}>*</span>}
              {def.type && <span className="ml-1 opacity-60">({def.type})</span>}
            </label>
            {def.enumValues && def.enumValues.length > 0 ? (
              <select
                id={id}
                className={inputClass}
                value={display}
                onChange={(e) => emit({ ...values, [key]: coerce(def, e.target.value) })}
              >
                <option value="">{t('aiworkbench.logic.config.selectPlaceholder')}</option>
                {def.enumValues.map((v) => <option key={v} value={v}>{v}</option>)}
              </select>
            ) : (
              <input
                id={id}
                className={inputClass}
                value={display}
                placeholder={def.description ?? ''}
                onChange={(e) => emit({ ...values, [key]: coerce(def, e.target.value) })}
                aria-label={key}
              />
            )}
          </div>
        );
      })}
      <button
        type="button"
        onClick={() => setRawMode(true)}
        className={`text-[9px] ${styles.cardTextMuted} hover:opacity-80 cursor-pointer`}
      >
        {'▸'} {t('aiworkbench.logic.tool.rawJson')}
      </button>
    </div>
  );
}
