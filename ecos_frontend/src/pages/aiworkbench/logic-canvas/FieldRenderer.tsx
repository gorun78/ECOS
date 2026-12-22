/**
 * FieldRenderer — 按字段 Schema 渲染单个控件（2026-12-21 属性面板重构批）。
 *
 * <p>配置面板的唯一控件出口：FieldKind 决定控件形态；optionsSource 决定下拉数据源；
 * 目录不可用（加载失败）时 select 降级为可自由输入的 text + 提示，保证仍可编辑。
 * theme token 全走 styles.*，禁硬编码色值。</p>
 * @license Apache-2.0
 */
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import type { NodeFieldSchema } from './nodeSchema';
import type { DirectoryOptions, OptionItem } from './useDirectoryOptions';

type ThemeStyles = ReturnType<typeof useTheme>['styles'];

export interface FieldRendererProps {
  field: NodeFieldSchema;
  value: unknown;
  directory: DirectoryOptions;
  onChange: (key: string, value: unknown) => void;
}

function toText(value: unknown): string {
  if (value == null) return '';
  if (typeof value === 'string') return value;
  return String(value);
}

function optionItems(field: NodeFieldSchema, directory: DirectoryOptions): OptionItem[] {
  switch (field.optionsSource) {
    case 'models': return directory.models;
    case 'tools': return directory.tools;
    case 'ontologyObjects': return directory.ontologyObjects;
    case 'ontologyDomains': return directory.ontologyDomains;
    case 'static':
    default:
      return (field.options ?? []).map((v) => ({ value: v, label: v === '' ? '—' : v }));
  }
}

/** JSON 校验：空串视为合法（占位）但提示；非法返回错误文案。 */
export function validateJson(text: string): string | null {
  if (!text.trim()) return null;
  try {
    JSON.parse(text);
    return null;
  } catch {
    return 'INVALID_JSON';
  }
}

export default function FieldRenderer({ field, value, directory, onChange }: FieldRendererProps) {
  const { styles } = useTheme();
  const { t } = useLanguage();

  const inputClass = `w-full px-2 py-1.5 border ${styles.cardBorder} rounded-lg text-[10px] font-mono ${styles.inputBg} ${styles.cardText}`;
  const label = t(field.labelKey);

  const renderControl = () => {
    switch (field.kind) {
      case 'textarea':
        return (
          <textarea
            className={`${inputClass} resize-none`}
            rows={4}
            value={toText(value)}
            onChange={(e) => onChange(field.key, e.target.value)}
            aria-label={label}
          />
        );
      case 'number':
        return (
          <input
            className={inputClass}
            type="number"
            min={field.min}
            max={field.max}
            step={field.step ?? 1}
            value={value == null ? '' : toText(value)}
            onChange={(e) => {
              const raw = e.target.value;
              onChange(field.key, raw === '' ? '' : Number(raw));
            }}
            aria-label={label}
          />
        );
      case 'range':
        return (
          <div className="flex items-center gap-2">
            <input
              className={inputClass}
              type="range"
              min={field.min ?? 0}
              max={field.max ?? 2}
              step={field.step ?? 0.1}
              value={value == null ? field.min ?? 0 : Number(value)}
              onChange={(e) => onChange(field.key, Number(e.target.value))}
              aria-label={`${label} ${value}`}
            />
            <span className={`text-[10px] font-mono ${styles.cardTextMuted}`}>{toText(value)}</span>
          </div>
        );
      case 'switch':
        return (
          <label className="inline-flex items-center gap-2 cursor-pointer">
            <input
              type="checkbox"
              checked={Boolean(value)}
              onChange={(e) => onChange(field.key, e.target.checked)}
              aria-label={label}
            />
            <span className={`text-[10px] ${styles.cardTextMuted}`}>{Boolean(value) ? t('common.yes') : t('common.no')}</span>
          </label>
        );
      case 'json': {
        const text = toText(value);
        const err = validateJson(text);
        return (
          <div className="space-y-1">
            <textarea
              className={`${inputClass} resize-none ${err ? `border ${styles.dangerBorder}` : ''}`}
              rows={5}
              value={text}
              onChange={(e) => onChange(field.key, e.target.value)}
              aria-label={label}
            />
            {err && <p className={`text-[9px] ${styles.dangerText}`}>{t('aiworkbench.logic.config.error.invalidJson')}</p>}
          </div>
        );
      }
      case 'stringList': {
        const list = Array.isArray(value) ? value.map(String) : [];
        return (
          <input
            className={inputClass}
            value={list.join(', ')}
            placeholder="a, b, c"
            onChange={(e) => {
              const parts = e.target.value.split(',').map((s) => s.trim()).filter(Boolean);
              onChange(field.key, parts);
            }}
            aria-label={label}
          />
        );
      }
      case 'select': {
        const items = optionItems(field, directory);
        // 目录拉取失败 ⇒ 降级为可自由输入的文本（仍能填值，附提示）
        if (field.optionsSource && field.optionsSource !== 'static' && directory.error) {
          return (
            <div className="space-y-1">
              <input
                className={inputClass}
                value={toText(value)}
                onChange={(e) => onChange(field.key, e.target.value)}
                placeholder={label}
                aria-label={label}
              />
              <p className={`text-[9px] ${styles.warningText}`}>{t('aiworkbench.logic.config.error.directoryFallback')}</p>
            </div>
          );
        }
        const current = toText(value);
        return (
          <select
            className={inputClass}
            value={current}
            onChange={(e) => onChange(field.key, e.target.value)}
            aria-label={label}
          >
            {!items.some((o) => o.value === current) && (
              <option value={current}>{current || t('aiworkbench.logic.config.selectPlaceholder')}</option>
            )}
            {items.map((o) => (
              <option key={o.value} value={o.value}>{o.label}</option>
            ))}
          </select>
        );
      }
      case 'text':
      default:
        return (
          <input
            className={inputClass}
            value={toText(value)}
            onChange={(e) => onChange(field.key, e.target.value)}
            aria-label={label}
          />
        );
    }
  };

  return (
    <div className="space-y-0.5">
      <label className={`${styles.cardTextMuted} font-bold text-[10px] block`}>
        {label}
        {field.required && <span className={`${styles.dangerText} ml-0.5`}>*</span>}
      </label>
      {renderControl()}
    </div>
  );
}

export type { ThemeStyles };
