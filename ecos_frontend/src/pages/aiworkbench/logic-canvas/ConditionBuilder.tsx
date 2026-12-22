/**
 * ConditionBuilder — condition 节点结构化构造器（2026-12-21 属性面板重构批）。
 *
 * <p>三段式「键 / 操作符 / 值」实时拼出 conditionExpr；解析闭环复用
 * {@link parseConditionExpr}（与后端正则同构）。表达式无法解析时展示行内错误并
 * 保留自由文本编辑入口，保证旧值（含手写 expr）不丢失。</p>
 * @license Apache-2.0
 */
import { useEffect, useState } from 'react';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import {
  CONDITION_OPERATORS,
  buildConditionExpr,
  parseConditionExpr,
  type ConditionOperator,
} from './conditionExpr';

export default function ConditionBuilder({
  expr,
  onChange,
}: {
  expr: string;
  onChange: (expr: string) => void;
}) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const parsed = parseConditionExpr(expr);
  const [advancedOpen, setAdvancedOpen] = useState(false);

  const inputClass = `w-full px-2 py-1.5 border ${styles.cardBorder} rounded-lg text-[10px] font-mono ${styles.inputBg} ${styles.cardText}`;
  const [key, setKey] = useState(parsed?.key ?? '');
  const [operator, setOperator] = useState<ConditionOperator>(parsed?.operator ?? '==');
  const [value, setValue] = useState(parsed?.value ?? '');

  // 外部值变更（切换节点/自由文本编辑）时同步三段
  useEffect(() => {
    const p = parseConditionExpr(expr);
    if (p) {
      setKey(p.key);
      setOperator(p.operator);
      setValue(p.value);
    }
  }, [expr]);

  const emit = (nextKey: string, nextOp: ConditionOperator, nextValue: string) => {
    setKey(nextKey);
    setOperator(nextOp);
    setValue(nextValue);
    const built = buildConditionExpr({ key: nextKey, operator: nextOp, value: nextValue });
    if (built) onChange(built);
  };

  return (
    <div className="space-y-2">
      <div className="grid grid-cols-[1fr_auto_1fr] items-center gap-1.5">
        <input
          className={inputClass}
          value={key}
          placeholder={t('aiworkbench.logic.condition.keyPlaceholder')}
          onChange={(e) => emit(e.target.value, operator, value)}
          aria-label={t('aiworkbench.logic.condition.keyPlaceholder')}
        />
        <select
          className={inputClass}
          value={operator}
          onChange={(e) => emit(key, e.target.value as ConditionOperator, value)}
          aria-label={t('aiworkbench.logic.condition.operator')}
        >
          {CONDITION_OPERATORS.map((op) => (
            <option key={op} value={op}>{op}</option>
          ))}
        </select>
        <input
          className={inputClass}
          value={value}
          placeholder={t('aiworkbench.logic.condition.valuePlaceholder')}
          onChange={(e) => emit(key, operator, e.target.value)}
          aria-label={t('aiworkbench.logic.condition.valuePlaceholder')}
        />
      </div>
      {expr && !parsed && (
        <p className={`text-[9px] ${styles.warningText}`}>{t('aiworkbench.logic.condition.invalid')}</p>
      )}
      <button
        type="button"
        onClick={() => setAdvancedOpen((v) => !v)}
        className={`text-[9px] ${styles.cardTextMuted} hover:opacity-80 cursor-pointer`}
      >
        {advancedOpen ? '▾' : '▸'} {t('aiworkbench.logic.condition.advanced')}
      </button>
      {advancedOpen && (
        <textarea
          className={`${inputClass} resize-none`}
          rows={2}
          value={expr}
          onChange={(e) => onChange(e.target.value)}
          aria-label={t('aiworkbench.logic.condition.advanced')}
        />
      )}
    </div>
  );
}
