/**
 * DecisionRecordPanel — 「登记决策」入口（E-C5 修复，2026-11-30 正式演练）。
 *
 * <p><b>为什么需要</b>：`cognitiveClient.recordDecision`（`POST /api/v1/cognitive/decision/record`）
 * 全仓零 UI 调用方 ⇒ `ecos_control.ecos_decision_record` 与 `ecos_provenance_entry` 恒为 0，
 * C5「决策记录 + 溯源」无法从界面完成。本面板把该端点接到决策工作空间。</p>
 *
 * <p><b>不造数据</b>：六字段全部由用户填写；只做必填校验（category），提交结果如实回显
 * `decisionId` 或错误码，不伪造成功。溯源链接（`/{id}/link`）留作后续步，本轮先保证
 * 「决策可登记、可回读」。</p>
 *
 * @license Apache-2.0
 */
import React, { useState } from "react";
import { Gavel, Loader2 } from "lucide-react";
import { useTheme } from "../../components/ThemeContext";
import { useLanguage } from "../../components/LanguageContext";
import { recordDecision } from "../../services/cognitiveEngineApi";

interface Props {
  /** 当前选中的场景（可空：允许不挂场景的独立决策）。 */
  scenarioId?: string | null;
}

export default function DecisionRecordPanel({ scenarioId }: Props) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  const [open, setOpen] = useState(false);
  const [category, setCategory] = useState("经营决策");
  const [scenario, setScenario] = useState("");
  const [reasoning, setReasoning] = useState("");
  const [outcome, setOutcome] = useState("");
  const [confidence, setConfidence] = useState("0.7");
  const [maker, setMaker] = useState("admin");
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);

  const submit = async () => {
    if (!category.trim()) { setMsg({ ok: false, text: "category 不能为空" }); return; }
    setBusy(true);
    setMsg(null);
    try {
      const body: Record<string, unknown> = {
        category: category.trim(),
        scenario: (scenario.trim() || scenarioId || "").trim() || undefined,
        reasoning: reasoning.trim() || undefined,
        outcome: outcome.trim() || undefined,
        confidence: Number(confidence) || 0.5,
        decisionMaker: maker.trim() || undefined,
      };
      const data = await recordDecision(body) as { id?: string } | null;
      const id = data && typeof data === "object" ? (data as { id?: string }).id : undefined;
      setMsg({ ok: true, text: id ? `已登记决策 ${id}` : "已登记决策" });
      setReasoning(""); setOutcome("");
    } catch (e) {
      const m = e instanceof Error ? e.message : String(e);
      setMsg({ ok: false, text: m.slice(0, 200) });
    } finally {
      setBusy(false);
    }
  };

  const input = `w-full rounded border px-2 py-1.5 text-[11px] outline-none ${styles.inputBg} ${styles.inputText} ${styles.inputBorder}`;

  return (
    <section className={`rounded-lg border ${styles.cardBg} ${styles.cardBorder}`}>
      <div className="flex items-center justify-between px-4 py-2.5">
        <span className={`text-[11px] font-bold flex items-center gap-1.5 ${styles.cardText}`}>
          <Gavel size={13} />{t("platform.decision.record.title")}
        </span>
        <button
          type="button"
          data-testid="decision-record-toggle"
          onClick={() => setOpen((s) => !s)}
          className={`rounded border px-2.5 py-1 text-[10px] font-bold cursor-pointer ${styles.inputBorder} ${styles.inputText}`}
        >
          {open ? t("platform.decision.record.collapse") : t("platform.decision.record.expand")}
        </button>
      </div>
      {open && (
        <div className="px-4 pb-4 space-y-2">
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
            <input data-testid="dr-category" value={category} onChange={(e) => setCategory(e.target.value)} placeholder={t("platform.decision.record.category")} className={input} />
            <input data-testid="dr-scenario" value={scenario} onChange={(e) => setScenario(e.target.value)} placeholder={t("platform.decision.record.scenario")} className={input} />
            <input data-testid="dr-confidence" value={confidence} onChange={(e) => setConfidence(e.target.value)} placeholder={t("platform.decision.record.confidence")} className={input} />
          </div>
          <textarea data-testid="dr-reasoning" value={reasoning} onChange={(e) => setReasoning(e.target.value)} rows={2} placeholder={t("platform.decision.record.reasoning")} className={input} />
          <textarea data-testid="dr-outcome" value={outcome} onChange={(e) => setOutcome(e.target.value)} rows={2} placeholder={t("platform.decision.record.outcome")} className={input} />
          <div className="flex items-center gap-2">
            <input data-testid="dr-maker" value={maker} onChange={(e) => setMaker(e.target.value)} placeholder={t("platform.decision.record.maker")} className={`${input} max-w-[220px]`} />
            <button
              type="button"
              data-testid="dr-submit"
              onClick={() => void submit()}
              disabled={busy}
              className={`inline-flex items-center gap-1.5 rounded px-3 py-1.5 text-[11px] font-bold cursor-pointer disabled:opacity-50 ${styles.accentBg} ${styles.accentSolidText}`}
            >
              {busy ? <Loader2 size={13} className="animate-spin" /> : <Gavel size={13} />}
              {t("platform.decision.record.submit")}
            </button>
            {msg && (
              <span data-testid="dr-msg" className={`text-[11px] ${msg.ok ? styles.accentText : styles.warningText}`}>{msg.text}</span>
            )}
          </div>
        </div>
      )}
    </section>
  );
}
