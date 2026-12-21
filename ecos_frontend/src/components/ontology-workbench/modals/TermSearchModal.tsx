/**
 * TermSearchModal — 术语搜索与关联弹窗
 *
 * 用于在本体工作台中搜索术语库并关联到实体/属性。
 * 功能:
 *   - 搜索框: 按术语名称/编码模糊搜索
 *   - 域筛选: 下拉选择域
 *   - 状态筛选: 下拉选择状态
 *   - 术语候选列表: 勾选待关联的术语
 *   - 确认关联: 调用 onSelect(termIds)
 *
 * Props: { open, onClose, onSelect(termIds), alreadyBoundIds? }
 *
 * @license Apache-2.0
 */

import React, { useState, useEffect, useCallback, useMemo } from "react";
import { X, Search, Filter, BookOpen, Loader2, Check } from "lucide-react";
import { fetchTerms } from "../../../services/glossary";
import { useTheme } from "../../ThemeContext";
import { useLanguage } from "../../LanguageContext";
import type { GlossaryTerm, GlossaryFilter } from "../../../types/workbench";
import { termStatusClass } from "../panels/glossaryTermDisplay";

// ── 状态选项 ──────────────────────────────────────────────────

const STATUS_OPTIONS: { value: string; key: string }[] = [
  { value: "", key: "ow.term.status.all" },
  { value: "PUBLISHED", key: "ow.term.status.published" },
  { value: "DRAFT", key: "ow.term.status.draft" },
  { value: "DEPRECATED", key: "ow.term.status.deprecated" },
  { value: "ARCHIVED", key: "ow.term.status.archived" },
];

function getStatusLabel(status: string): string {
  const key: Record<string, string> = {
    active: "ow.term.status.published",
    PUBLISHED: "ow.term.status.published",
    DRAFT: "ow.term.status.draft",
    DEPRECATED: "ow.term.status.deprecated",
    ARCHIVED: "ow.term.status.archived",
  };
  return key[status] || status;
}

// ── 组件接口 ──────────────────────────────────────────────────

interface TermSearchModalProps {
  /** 是否打开 */
  open: boolean;
  /** 关闭回调 */
  onClose: () => void;
  /** 确认选择回调，返回选中的术语 ID 列表 */
  onSelect: (termIds: string[]) => void;
  /** 已绑定的术语 ID 集合（用于默认勾选和禁用） */
  alreadyBoundIds?: Set<string>;
}

// ════════════════════════════════════════════════════════════════
// 主组件
// ════════════════════════════════════════════════════════════════

export default function TermSearchModal({
  open,
  onClose,
  onSelect,
  alreadyBoundIds,
}: TermSearchModalProps) {
  const { styles } = useTheme();
  const { t } = useLanguage();
  // ── 数据 ────────────────────────────────────────────────────
  const [allTerms, setAllTerms] = useState<GlossaryTerm[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  // ── 筛选状态 ─────────────────────────────────────────────────
  const [searchKeyword, setSearchKeyword] = useState("");
  const [domainFilter, setDomainFilter] = useState("");
  // 默认「全部状态」：后端新建词条强制 DRAFT，若默认按 PUBLISHED 过滤，
  // 草稿词条会被隐藏的筛选条件全部吞掉，表现为「未接通术语库」
  const [statusFilter, setStatusFilter] = useState("");
  const [showFilters, setShowFilters] = useState(false);

  // ── 选中状态 ─────────────────────────────────────────────────
  const [selectedIds, setSelectedIds] = useState<Set<string>>(new Set());

  // ── 域选项（从术语中动态提取） ──────────────────────────────────
  const domainOptions: string[] = useMemo(() => {
    const domains = new Set<string>();
    allTerms.forEach((t) => {
      if (t.domain) domains.add(t.domain);
    });
    return Array.from(domains).sort();
  }, [allTerms]);

  // ── 加载术语 ──────────────────────────────────────────────────
  const loadTerms = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const filters: GlossaryFilter = {};
      if (domainFilter) filters.domain = domainFilter;
      if (statusFilter) filters.status = statusFilter;

      const terms = await fetchTerms(filters);
      setAllTerms(terms);
    } catch (err: unknown) {
      const msg = (err as { message?: string } | undefined)?.message;
      setError(msg || t("ow.term.err.loadFailed", "获取术语列表失败"));
    } finally {
      setLoading(false);
    }
  }, [domainFilter, statusFilter]);

  // 打开弹窗 / 筛选变化时加载
  useEffect(() => {
    if (open) {
      loadTerms();
    }
  }, [open, loadTerms]);

  // 打开时重置本地状态
  useEffect(() => {
    if (open) {
      setSearchKeyword("");
      setDomainFilter("");
      setStatusFilter("");
      setShowFilters(false);
      setError("");

      // 初始化已选为已绑定的术语
      if (alreadyBoundIds && alreadyBoundIds.size > 0) {
        setSelectedIds(new Set(alreadyBoundIds));
      } else {
        setSelectedIds(new Set());
      }
    }
  }, [open, alreadyBoundIds]);

  // ── 前端搜索过滤 ─────────────────────────────────────────────
  const filteredTerms: GlossaryTerm[] = useMemo(() => {
    if (!searchKeyword.trim()) return allTerms;

    const kw = searchKeyword.toLowerCase();
    return allTerms.filter(
      (t) =>
        t.name.toLowerCase().includes(kw) ||
        (t.code && t.code.toLowerCase().includes(kw))
    );
  }, [allTerms, searchKeyword]);

  /** 是否存在生效的筛选条件（决定空态文案：筛选无结果 vs 术语库真空） */
  const hasActiveFilter =
    searchKeyword.trim() !== "" || domainFilter !== "" || statusFilter !== "";

  // ── 勾选/取消勾选 ────────────────────────────────────────────
  const toggleTerm = useCallback(
    (termId: string) => {
      // 已绑定的术语不允许取消勾选
      if (alreadyBoundIds?.has(termId)) return;

      setSelectedIds((prev) => {
        const next = new Set(prev);
        if (next.has(termId)) {
          next.delete(termId);
        } else {
          next.add(termId);
        }
        return next;
      });
    },
    [alreadyBoundIds]
  );

  // ── 确认 ────────────────────────────────────────────────────
  const handleConfirm = useCallback(() => {
    // 只传递新增的术语 ID（排除已绑定的）
    const boundSet = alreadyBoundIds || new Set<string>();
    const newIds = Array.from(selectedIds).filter((id) => !boundSet.has(id));
    if (newIds.length > 0) {
      onSelect(newIds);
    } else {
      onClose();
    }
  }, [selectedIds, alreadyBoundIds, onSelect, onClose]);

  // ── 键盘支持 ─────────────────────────────────────────────────
  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === "Escape") onClose();
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      handleConfirm();
    }
  };

  if (!open) return null;

  return (
    <div
      className={`fixed inset-0 z-50 flex items-center justify-center backdrop-blur-sm ${styles.overlayBg}`}
      onKeyDown={handleKeyDown}
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div
        className={`rounded-xl shadow-2xl w-full max-w-[520px] mx-4 border
          animate-in zoom-in-95 duration-200 max-h-[85vh] flex flex-col
          ${styles.cardBg} ${styles.cardBorder}`}
      >
        {/* ── 标题栏 ── */}
        <div className={`flex items-center justify-between px-5 py-4 border-b shrink-0 ${styles.cardBorder}`}>
          <div className="flex items-center gap-2.5">
            <div className={`p-1.5 rounded-lg ${styles.badgeBg}`}>
              <BookOpen size={16} className={styles.accentText} />
            </div>
            <div>
              <h3 className={`text-sm font-semibold ${styles.cardText}`}>{t("ow.term.title", "关联术语")}</h3>
              <p className={`text-[10px] ${styles.muted}`}>
                {t("ow.term.subtitle", "从术语库中选择术语进行关联")}
              </p>
            </div>
          </div>
          <button type="button"
            onClick={onClose}
            className={`p-1.5 rounded-lg ${styles.cardTextMuted} hover:${styles.cardText} ${styles.sidebarHoverBg} transition`}
          >
            <X size={16} />
          </button>
        </div>

        {/* ── 搜索与筛选栏 ── */}
        <div className={`px-5 py-3 border-b shrink-0 space-y-2 ${styles.cardBorder}`}>
          {/* 搜索框 */}
          <div className="flex items-center gap-2">
            <div className="relative flex-1">
              <Search
                size={13}
                className={`absolute left-3 top-1/2 -translate-y-1/2 ${styles.muted}`}
              />
              <input
                value={searchKeyword}
                onChange={(e) => setSearchKeyword(e.target.value)}
                placeholder={t("ow.term.searchPlaceholder", "搜索术语名称或编码...")}
                className={`w-full rounded-lg pl-9 pr-3 py-2 text-xs transition
                  ${styles.inputBg} ${styles.inputBorder} ${styles.inputText} ${styles.placeholderText}
                  border focus:outline-none ${styles.accentRing} focus:ring-1`}
              />
            </div>
            <button type="button"
              onClick={() => setShowFilters(!showFilters)}
              className={`p-2 rounded-lg border transition ${
                showFilters
                  ? `${styles.badgeBg} ${styles.accentBorder} ${styles.accentText}`
                  : `${styles.inputBg} ${styles.cardBorder} ${styles.muted} hover:${styles.cardText}`
              }`}
              title={t("ow.term.filter", "筛选")}
            >
              <Filter size={13} />
            </button>
          </div>

          {/* 筛选面板 */}
          {showFilters && (
            <div className="flex items-center gap-3 pt-1 animate-in slide-in-from-top-1 duration-150">
              {/* 域筛选 */}
              <div className="flex-1">
                <label className={`block text-[10px] ${styles.muted} mb-1`}>
                  {t("ow.term.domain", "域")}
                </label>
                <select
                  value={domainFilter}
                  onChange={(e) => setDomainFilter(e.target.value)}
                  className={`w-full rounded-lg px-2.5 py-1.5 text-xs border
                    ${styles.inputBg} ${styles.inputBorder} ${styles.inputText}
                    focus:outline-none ${styles.accentRing} focus:ring-1 transition`}
                >
                  <option value="">{t("ow.term.domain.all", "全部域")}</option>
                  {domainOptions.map((d) => (
                    <option key={d} value={d}>
                      {d}
                    </option>
                  ))}
                </select>
              </div>

              {/* 状态筛选 */}
              <div className="flex-1">
                <label className={`block text-[10px] ${styles.muted} mb-1`}>
                  {t("ow.term.status", "状态")}
                </label>
                <select
                  value={statusFilter}
                  onChange={(e) => setStatusFilter(e.target.value)}
                  className={`w-full rounded-lg px-2.5 py-1.5 text-xs border
                    ${styles.inputBg} ${styles.inputBorder} ${styles.inputText}
                    focus:outline-none ${styles.accentRing} focus:ring-1 transition`}
                >
                  {STATUS_OPTIONS.map((s) => (
                    <option key={s.value} value={s.value}>
                      {t(s.key)}
                    </option>
                  ))}
                </select>
              </div>
            </div>
          )}
        </div>

        {/* ── 术语列表 ── */}
        <div className="flex-1 overflow-y-auto px-5 py-3 min-h-[200px]">
          {loading ? (
            <div className={`flex items-center justify-center py-12 ${styles.muted}`}>
              <Loader2 size={18} className="animate-spin mr-2" />
              <span className="text-xs">{t("ow.term.loading", "加载术语中...")}</span>
            </div>
          ) : error ? (
            <div className={`flex flex-col items-center justify-center py-12 ${styles.muted}`}>
              <p className={`text-xs ${styles.dangerText}`}>{error}</p>
              <button type="button"
                onClick={loadTerms}
                className={`mt-2 text-[10px] ${styles.accentText} transition`}
              >
                {t("ow.term.retry", "点击重试")}
              </button>
            </div>
          ) : filteredTerms.length === 0 ? (
            <div className={`flex flex-col items-center justify-center py-12 ${styles.muted}`}>
              <BookOpen size={28} className="mb-2 opacity-20" />
              <p className="text-xs">
                {hasActiveFilter ? t("ow.term.empty.noMatch", "无匹配结果") : t("ow.term.empty.noTerms", "暂无术语")}
              </p>
              <p className="text-[10px] mt-0.5 opacity-50">
                {hasActiveFilter
                  ? t("ow.term.empty.adjustFilters", "尝试调整筛选条件")
                  : t("ow.term.empty.addHint", "请在术语管理页面添加术语")}
              </p>
            </div>
          ) : (
            <div className="space-y-1">
              {filteredTerms.map((term) => {
                const isSelected = selectedIds.has(term.id);
                const isBound = alreadyBoundIds?.has(term.id);
                const statusColor = termStatusClass(term.status, styles);

                return (
                  <label
                    key={term.id}
                    onClick={() => toggleTerm(term.id)}
                    className={`flex items-center gap-3 px-3 py-2.5 rounded-lg border cursor-pointer transition ${
                      isSelected
                        ? `${styles.accentBorder} ${styles.badgeBg}`
                        : `${styles.cardBorder} ${styles.sidebarHoverBg}`
                    } ${isBound ? "opacity-60" : ""}`}
                  >
                    {/* 复选框 */}
                    <div
                      className={`w-4 h-4 rounded border-2 flex items-center justify-center shrink-0 transition ${
                        isSelected || isBound
                          ? `${styles.accentBg} ${styles.accentBorder}`
                          : `${styles.inputBorder} ${styles.inputBg}`
                      }`}
                    >
                      {(isSelected || isBound) && (
                        <Check size={10} className={styles.accentSolidText} />
                      )}
                    </div>

                    {/* 术语信息 */}
                    <div className="flex-1 min-w-0">
                      <div className="flex items-center gap-2">
                        <span className={`text-xs ${styles.cardText} truncate`}>
                          {term.name}
                        </span>
                        <span
                          className={`text-[9px] px-1.5 py-0.5 rounded border ${statusColor} shrink-0`}
                        >
                          {t(getStatusLabel(term.status))}
                        </span>
                      </div>
                      {term.domain && (
                        <p className={`text-[10px] ${styles.muted} mt-0.5 truncate`}>
                          {term.domain}
                        </p>
                      )}
                    </div>

                    {/* 已绑定标识 */}
                    {isBound && (
                      <span className={`text-[9px] ${styles.muted} shrink-0`}>
                        {t("ow.term.bound", "已关联")}
                      </span>
                    )}
                  </label>
                );
              })}
            </div>
          )}
        </div>

        {/* ── 底部操作栏 ── */}
        <div className={`flex items-center justify-between px-5 py-3 border-t shrink-0 ${styles.cardBorder}`}>
          {/* 选中计数 */}
          <span className={`text-[10px] ${styles.muted}`}>
            {alreadyBoundIds
              ? t("ow.term.count", {
                  bound: alreadyBoundIds.size,
                  n: Array.from(selectedIds).filter(
                    (id) => !alreadyBoundIds.has(id)
                  ).length
                })
              : t("ow.term.selected", { count: selectedIds.size })}
          </span>

          <div className="flex items-center gap-2.5">
            <button
              type="button"
              onClick={onClose}
              className={`px-4 py-2 rounded-lg text-xs font-medium border transition
                ${styles.cardBorder} ${styles.sidebarHoverBg} ${styles.cardText}`}
            >
              {t("common.cancel", "取消")}
            </button>
            <button
              type="button"
              onClick={handleConfirm}
              disabled={loading}
              className={`px-5 py-2 rounded-lg text-xs font-semibold transition flex items-center gap-2
                ${styles.accentBg} ${styles.accentHover} ${styles.accentSolidText}
                disabled:opacity-40 disabled:cursor-not-allowed`}
            >
              {loading && <Loader2 size={13} className="animate-spin" />}
              {t("ow.term.confirm", "确认关联")}
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
