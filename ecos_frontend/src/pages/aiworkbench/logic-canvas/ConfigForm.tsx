/**
 * ConfigForm — 节点属性表单（2026-12-21 属性面板重构批重写）。
 *
 * <p>由 168 行 switch 改为 Schema 驱动：字段、分组、必填、目录源全部来自
 * {@link NODE_SCHEMAS}（与后端执行器消费键逐字对齐）。condition 节点在基础字段之上
 * 附结构化构造器（键/操作符/值 → 生成 conditionExpr，与后端解析正则同构）。</p>
 * @license Apache-2.0
 */
import { useState } from 'react';
import type { Node } from '@xyflow/react';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import type {
  LogicNodeData,
  LogicNodeConfig,
  AIPModel,
} from '../../../types/aiworkbench';
import { NODE_SCHEMAS, type FieldGroup, type NodeType } from './nodeSchema';
import FieldRenderer from './FieldRenderer';
import { useDirectoryOptions } from './useDirectoryOptions';
import ConditionBuilder from './ConditionBuilder';
import ToolParamsEditor from './ToolParamsEditor';

const GROUP_ORDER: FieldGroup[] = ['basic', 'input', 'advanced'];

export default function ConfigForm({
  node,
  models,
  onUpdate,
}: {
  node: Node<LogicNodeData>;
  models: AIPModel[];
  onUpdate: (config: LogicNodeConfig) => void;
}) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const directory = useDirectoryOptions(models);
  const [collapsed, setCollapsed] = useState<Record<string, boolean>>({ input: true, advanced: true });

  const type = node.data.type as NodeType;
  const schema = NODE_SCHEMAS[type];
  if (!schema) {
    return <div className={`p-3 ${styles.cardTextMuted} text-xs`}>{t('aiworkbench.logic.unknownNode')}</div>;
  }
  const cfg = (node.data.config ?? {}) as Record<string, unknown>;

  const handleChange = (key: string, value: unknown) => {
    onUpdate({ ...cfg, [key]: value } as unknown as LogicNodeConfig);
  };

  const toggle = (g: FieldGroup) => setCollapsed((prev) => ({ ...prev, [g]: !prev[g] }));

  return (
    <div className="divide-y divide-current/10">
      {GROUP_ORDER.map((group) => {
        const fields = schema.fields.filter(
          (f) => f.group === group && (!f.visibleWhen || f.visibleWhen(cfg)),
        );
        if (fields.length === 0) return null;
        const isCollapsed = collapsed[group] === true;
        return (
          <div key={group}>
            <button
              type="button"
              onClick={() => toggle(group)}
              className={`w-full px-3 py-1.5 flex items-center justify-between ${styles.cardTextMuted} hover:opacity-80 cursor-pointer`}
            >
              <span className="text-[10px] font-bold uppercase tracking-wider">
                {t(`aiworkbench.logic.config.group.${group}`)}
              </span>
              <span className="text-[10px]">{isCollapsed ? '＋' : '－'}</span>
            </button>
            {!isCollapsed && (
              <div className="px-3 pb-3 space-y-2.5">
                {fields.map((f) => {
                  // tool.parameters：工具选定后按目录参数 schema 生成表单（缺 schema 退回 JSON 文本域）
                  if (type === 'tool' && f.key === 'parameters') {
                    return (
                      <div key={f.key} className="space-y-0.5">
                        <label className={`${styles.cardTextMuted} font-bold text-[10px] block`}>
                          {t(f.labelKey)}
                        </label>
                        <ToolParamsEditor
                          toolName={String(cfg.toolName ?? '')}
                          toolCatalog={directory.toolCatalog}
                          value={String(cfg.parameters ?? '{}')}
                          onChange={(json) => handleChange('parameters', json)}
                        />
                      </div>
                    );
                  }
                  return (
                    <FieldRenderer
                      key={f.key}
                      field={f}
                      value={cfg[f.key] ?? f.default}
                      directory={directory}
                      onChange={handleChange}
                    />
                  );
                })}
                {type === 'condition' && group === 'basic' && (
                  <ConditionBuilder
                    expr={String(cfg.conditionExpr ?? '')}
                    onChange={(expr) => handleChange('conditionExpr', expr)}
                  />
                )}
              </div>
            )}
          </div>
        );
      })}
    </div>
  );
}
