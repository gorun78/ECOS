/**
 * AskBox — 提问框 + 快捷提示（原型 v2 区块 2）。
 *
 * 行为纪律：提交只做**意图识别并展开对应任务卡**，不直接执行。
 * 四类任务的运行都需要额外入参（预测需历史序列、对比需两个 runId、
 * 风险推演需 domain/variable），直接跑只会在多数情况下因「没给参数」失败，
 * 把真实契约缺口伪装成故障。chip 点击仅填充文本并聚焦，不自动提交。
 *
 * S6（2026-12-03）二段式提交：绑定场景（scenarioId）时，识别意图后先展示
 * 「场景/意图/问题」确认区；用户点「创建任务」才 POST /task/submit（带
 * businessRefType=SCENARIO + businessRef=scenarioId，服务端幂等），未确认不产生任务。
 *
 * @license Apache-2.0
 */
import React, { useRef, useState } from "react";
import { Search } from "lucide-react";
import { useTheme } from "../../components/ThemeContext";
import { useLanguage } from "../../components/LanguageContext";
import { showToastGlobal } from "../../components/common/Toast";
import { submitBusinessTask } from "../../services/taskCenter";
import type { TaskKind } from "./decisionTypes";

const INTENT_RULES: Array<{ re: RegExp; kind: TaskKind }> = [
  { re: /风险|异常|隐患|risk/i, kind: "risk" },
  { re: /比较|对比|方案|compare/i, kind: "compare" },
  { re: /行动|执行|跟踪|action/i, kind: "actions" },
];

/** 意图匹配：命中则返回对应任务，未命中落 forecast（与原型一致）。 */
export function matchIntent(text: string): TaskKind {
  for (const rule of INTENT_RULES) {
    if (rule.re.test(text)) return rule.kind;
  }
  return "forecast";
}

const CHIPS = ["forecast", "risk", "compare"] as const;

export interface AskBoxProps {
  onIntent: (kind: TaskKind) => void;
  /** S6：当前绑定场景（来自工作台选中场景；缺省则保持纯预览态，不展示创建入口） */
  scenarioId?: string | null;
}

export default function AskBox({ onIntent, scenarioId }: AskBoxProps) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [text, setText] = useState("");
  const [pending, setPending] = useState<{ kind: TaskKind; question: string } | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);

  const submit = () => {
    const q = text.trim();
    if (!q) {
      showToastGlobal("warning", t("platform.decision.ask.empty"));
      inputRef.current?.focus();
      return;
    }
    const kind = matchIntent(q);
    onIntent(kind);
    // 二段式：识别后进入确认区（有无场景都可预览；有场景才允许创建任务）
    setPending({ kind, question: q });
  };

  const confirmCreate = async () => {
    if (!pending || !scenarioId) return;
    setSubmitting(true);
    try {
      const resp = await submitBusinessTask({
        taskName: pending.question.slice(0, 100),
        taskType: "DECISION",
        description: pending.question,
        params: { intent: pending.kind, scenarioId },
        businessRefType: "SCENARIO",
        businessRef: scenarioId,
      });
      if (!resp) {
        showToastGlobal("error", t("platform.decision.ask.createFailed"));
        return;
      }
      // EXISTING = 服务端幂等命中，同一场景重复提交不会产生第二个任务
      showToastGlobal("success",
        resp.status === "EXISTING"
          ? t("platform.decision.ask.existing").replace("{taskId}", resp.taskId)
          : t("platform.decision.ask.created").replace("{taskId}", resp.taskId));
      setPending(null);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <section className={`rounded-2xl border p-4 md:p-5 ${styles.cardBg} ${styles.cardBorder}`}>
      <label htmlFor="decision-question" className={`block text-xs font-semibold mb-2 ${styles.cardText}`}>
        {t("platform.decision.ask.label")}
      </label>
      <div className="flex flex-col sm:flex-row gap-2">
        <div className="relative flex-1">
          <Search size={16} className={`absolute left-3 top-1/2 -translate-y-1/2 ${styles.cardTextMuted}`} />
          <input
            id="decision-question"
            ref={inputRef}
            value={text}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter") submit();
            }}
            placeholder={t("platform.decision.ask.placeholder")}
            autoComplete="off"
            className={`w-full h-11 pl-10 pr-3 rounded-xl border text-sm outline-none ${styles.inputBg} ${styles.inputText} ${styles.inputBorder} ${styles.placeholderText}`}
          />
        </div>
        <button
          type="button"
          onClick={submit}
          className={`h-11 px-5 rounded-xl text-sm font-semibold transition cursor-pointer ${styles.accentBg} ${styles.accentSolidText}`}
        >
          {t("platform.decision.ask.submit")}
        </button>
      </div>
      <div className="flex flex-wrap gap-2 mt-3">
        {CHIPS.map((k) => (
          <button
            key={k}
            type="button"
            onClick={() => {
              setText(t(`platform.decision.chip.${k}`));
              inputRef.current?.focus();
            }}
            className={`rounded-full border px-3 py-1 text-xs cursor-pointer ${styles.cardBorder} ${styles.cardTextMuted}`}
          >
            {t(`platform.decision.chip.${k}`)}
          </button>
        ))}
      </div>
      {pending && (
        <div className={`mt-3 rounded-xl border p-3 text-xs ${styles.cardBorder}`}>
          <div className={`font-semibold mb-1 ${styles.cardText}`}>
            {t("platform.decision.ask.confirmTitle")}
          </div>
          <div className={`${styles.cardTextMuted} mb-2 break-words`}>
            {t("platform.decision.ask.confirmIntent")}: {t(`platform.decision.chip.${pending.kind}`)}
            {" · "}
            {t("platform.decision.ask.confirmQuestion")}: {pending.question}
          </div>
          {scenarioId ? (
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                disabled={submitting}
                onClick={confirmCreate}
                className={`h-9 px-4 rounded-lg text-xs font-semibold cursor-pointer disabled:opacity-50 ${styles.accentBg} ${styles.accentSolidText}`}
              >
                {submitting ? t("platform.decision.ask.creating") : t("platform.decision.ask.create")}
              </button>
              <button
                type="button"
                onClick={() => setPending(null)}
                className={`h-9 px-4 rounded-lg border text-xs cursor-pointer ${styles.cardBorder} ${styles.cardTextMuted}`}
              >
                {t("platform.decision.ask.cancel")}
              </button>
            </div>
          ) : (
            <div className={`${styles.cardTextMuted}`}>{t("platform.decision.ask.needScenario")}</div>
          )}
        </div>
      )}
    </section>
  );
}
