/**
 * PMO-D Batch 2 — F6 WikiPage（实体实现 / PRD §3.2 F6）。
 *
 * 三栏布局（220px 左 tree / 1fr 中 md 预览 / 280px 右 metadata）：
 * - 左栏 知识空间：5 固定一级（产品知识/技术知识/项目知识/行业知识/制度与规范）+ 二级 md 文件列表
 * - 中栏 md 预览（只读）：状态 badge + 版本 + 作者 + 日期 + <Markdown> 渲染 + @实体 chip 高亮
 * - 右栏 knowledge context：语义实体 chips + 相关知识 + 图谱关系 + 「查看图谱上下文」按钮
 *
 * md 导入流程（PRD F6 修订 P0-1）：
 *   1. file input 白名单只允许 .md（accept=".md"，前端校验 file.name.endsWith('.md')）
 *   2. 调 knowledgeApi.uploadDocumentChunked(file, onProgress)（分片 5MB / 走 POST /extract/upload）
 *   3. 后端 KnowledgeIngestController.docsIngest 按 Content-Type: text/markdown 走 md 分支
 *   4. 落 kb_document + 触发 TRANSFORM_DOC_PARSE → ecos_dw.doc/doc_chunk → 知识审（F7 GovernPage）
 *
 * 主题守护 §4.1：0 硬编码色值（全 useTheme().styles）
 * 图标 §4.2：仅 lucide-react
 * i18n §4.3：0 硬编码中文
 */
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertTriangle, BookOpen, FileText, Folder, FolderTree, Loader2, Tag, Upload,
  MessageSquare, Network, ListChecks, ChevronDown, ChevronRight, Trash2, History,
} from 'lucide-react';
import { useLanguage } from '../../../components/LanguageContext';
import { useTheme } from '../../../components/ThemeContext';
import { type NavProductItemVO } from '../../../services/knowledgeNavApi';
import { knowledgeApi, KbApiError } from '../services/knowledgeApi';
import {
  deleteIngestDocument, fetchDocVersions, fetchDocContent, ingestDocumentVersion, fetchIngestDocuments,
  type IngestDocumentRow,
} from '../services/extract';
import RagTab from '../tabs/RagTab';
import { renderMarkdownLite } from './components/wikiMarkdown';

/** 5 固定「知识空间」一级节点 — i18n key 1:1 对应（domain → i18n key） */
const WIKI_SPACES = [
  { id: 'product',  labelKey: 'knowledge.wiki.space_product',  domain: 'product' },
  { id: 'technical',labelKey: 'knowledge.wiki.space_technical',domain: 'technical' },
  { id: 'project',  labelKey: 'knowledge.wiki.space_project',  domain: 'project' },
  { id: 'industry', labelKey: 'knowledge.wiki.space_industry',domain: 'industry' },
  { id: 'policy',   labelKey: 'knowledge.wiki.space_policy',   domain: 'policy' },
] as const;

/** 上传白名单扩展名（V394：md 扩展为常用文档类型，与后端 ecos.kb.doc.allowed-content-types 默认对齐） */
const ALLOWED_FILE_EXTENSIONS = [
  '.md', '.markdown', '.txt', '.html', '.htm',
  '.pdf', '.doc', '.docx', '.xls', '.xlsx', '.ppt', '.pptx',
  '.png', '.jpg', '.jpeg', '.tiff',
];
const FILE_ACCEPT_ATTR = ALLOWED_FILE_EXTENSIONS.join(',');

/** 单个 wiki 文档行（与 NavProductItemVO 对齐，附加运行时高亮元） */
interface WikiDocRow {
  id: string;
  title: string;
  /** published / review / draft（来自 status 字段归一化） */
  status: 'published' | 'review' | 'draft';
  /** 后端 updatedAt；缺失时显示 — */
  updatedAt?: string;
  /** 版本号（若后端返回 major.minor，否则 v1.0） */
  version: string;
  /** 作者（后端 updatedBy 字段） */
  author?: string;
  /** 原始 md body（来自 source 或 _content 字段；预览用） */
  content?: string;
  /** 语义实体（从 source 字段提取，逗号串） */
  semanticEntities: string[];
  /** 相关知识（最多 3 个，来自 matchedTags 或推断） */
  related: string[];
  /** 图谱关系（三元组：a → verb → b） */
  graphRelations: Array<{ from: string; verb: string; to: string }>;
}

export default function WikiPage() {
  const { styles } = useTheme();
  const { t } = useLanguage();

  /** V394：文档管理 / 语义检索 双视图（语义检索 = 原 RagTab 复活为子视图） */
  const [wikiView, setWikiView] = useState<'docs' | 'search'>('docs');

  // 顶部按钮 — 上传 .md
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [isUploading, setIsUploading] = useState<number>(0); // 0 = 空闲；>0 = 当前文件进度
  const [uploadFileName, setUploadFileName] = useState<string>('');
  const [uploadError, setUploadError] = useState<string | null>(null);

  // 左栏 tree 状态
  const [expandedSpaces, setExpandedSpaces] = useState<Set<string>>(new Set(['product', 'technical']));
  // 当前 space 下的信息（按 domain 聚合的 5 类文档）
  interface SpaceDocs { loading: boolean; docs: WikiDocRow[]; error?: string; errorCode?: string; }
  const [spaceStatus, setSpaceStatus] = useState<Record<string, SpaceDocs>>({});
  /**
   * 已上传文档清单（与上传同源：GET /ingest/documents 读 kb_doc）。
   * 2026-12-21 修复：左栏原仅读 nav/products（knowledge_article），与上传写入的 kb_doc
   * 是两张从未汇合的表 ⇒ 上传成功后列表永远看不到新文档。
   */
  const [ingestList, setIngestList] = useState<{ loading: boolean; rows: IngestDocumentRow[]; total: number; error?: string }>({ loading: true, rows: [], total: 0 });

  // 选中文档
  const [selectedDocId, setSelectedDocId] = useState<string | null>(null);
  const [previewText, setPreviewText] = useState<string>('');
  const [previewStatus, setPreviewStatus] = useState<'published' | 'review' | 'draft'>('draft');
  const [previewVersion, setPreviewVersion] = useState<string>('v1.0');
  const [previewAuthor, setPreviewAuthor] = useState<string>('');
  const [previewUpdated, setPreviewUpdated] = useState<string>('');
  const [semanticEntities, setSemanticEntities] = useState<string[]>([]);
  const [relatedRefs, setRelatedRefs] = useState<string[]>([]);
  const [graphRelations, setGraphRelations] = useState<Array<{ from: string; verb: string; to: string }>>([]);
  /** 正文接口状态（GET /docs/{id}/content；真实 chunk 拼接，无则如实空态） */
  const [contentPhase, setContentPhase] = useState<'idle' | 'loading' | 'ok' | 'empty' | 'failed'>('idle');
  const [contentError, setContentError] = useState<string | null>(null);

  // V394：删除与版本历史
  const [deleting, setDeleting] = useState<boolean>(false);
  const [docVersions, setDocVersions] = useState<Record<string, unknown>[]>([]);
  const [versionsLoading, setVersionsLoading] = useState<boolean>(false);
  // V394：上传新版本（同一 docId 重发 docs/ingest）
  const versionInputRef = useRef<HTMLInputElement>(null);
  const [versionUploading, setVersionUploading] = useState<boolean>(false);

  // 检视报告行 191：kb:wiki:upload:done 全库零监听（列表不刷新）——
  //   上传成功后改为直接重拉已加载 space；ref 用于在回调里读最新已加载集合。
  const spaceStatusRef = useRef<Record<string, SpaceDocs>>({});
  spaceStatusRef.current = spaceStatus;
  const mountedRef = useRef<boolean>(true);
  // StrictMode mount→unmount→mount：body 须设回 true，否则二次挂载后 setState 永久被拦。
  useEffect(() => { mountedRef.current = true; return () => { mountedRef.current = false; }; }, []);

  /** 已上传文档清单（kb_doc 同源；上传/删除/换版后重拉） */
  const loadIngestDocs = useCallback(async () => {
    setIngestList((prev) => ({ ...prev, loading: true, error: undefined }));
    try {
      const { items, total } = await fetchIngestDocuments(1, 100);
      if (!mountedRef.current) return;
      setIngestList({ loading: false, rows: items, total });
    } catch (e) {
      if (!mountedRef.current) return;
      setIngestList({ loading: false, rows: [], total: 0, error: e instanceof Error ? e.message : String(e) });
    }
  }, []);
  // 缓存所有 space 的并发拉取
  const loadSpace = useCallback(async (space: typeof WIKI_SPACES[number]) => {
    setSpaceStatus((prev) => ({ ...prev, [space.id]: { loading: true, docs: prev[space.id]?.docs || [] } }));
    try {
      // F04-03：走 kbFetchNavProducts（kbFetchData）→ 5xx / ECOS-KB-050「nav 表不存在」
      // 抛 KbApiError → 显式故障态（禁止「暂无数据」空态，B.5 wiki 主流程）。
      const res = await knowledgeApi.kbFetchNavProducts({ domain: space.domain, pageNum: 1, pageSize: 100 });
      const vlist: NavProductItemVO[] = res?.list || [];
      const docs: WikiDocRow[] = vlist
        .filter((item) => (item.title || '').length > 0)
        .slice(0, 100)
        .map((item) => {
          // 状态归一化（与 AssetListPage.statusBadgeLabelKey 同语义）
          const normalized = (item.status || 'draft').trim().toLowerCase();
          const status: WikiDocRow['status'] =
            ['published', 'ready', 'active', 'released'].includes(normalized) ? 'published'
            : ['review', 'in_review', 'pending', 'approving'].includes(normalized) ? 'review'
            : 'draft';
          // 版本号：从 source 字段取（若有 v1.x 形式），否则默认 v1.0
          const src = item.source || '';
          const vm = src.match(/v(\d+\.\d+)/i);
          const version = vm ? `v${vm[1]}` : 'v1.0';
          // 语义实体：从 matchedTags 或 category 拼接
          const matchedTags = (item.matchedTags || []).map((tag) => `@${tag}`);
          const semanticEntities = matchedTags.length > 0 ? matchedTags : ['@default'];
          // 相关知识：取 category 字段（最多 3 个）
          const category = (item.category || '').split(/[,，;；]/).map((s) => s.trim()).filter(Boolean);
          const related = category.slice(0, 3);
          // 检视报告行 180 订正（P0 假真理）：
          //   - 图谱关系不再本地 seed 假三元组 —— kb 侧无「按文章查局部图」端点，
          //     有真实数据才渲染，否则右栏显示「图谱上下文暂不可用」（无则不装）。
          const graphRelations: Array<{ from: string; verb: string; to: string }> = [];
          //   - md 正文：NavProductItemVO 无 body/content 字段，且前端服务层无
          //     article detail 端点 → 不再本地拼装 preview_body_demo 假正文；
          //     中栏渲染「内容不可用」提示（有真实正文字段时才渲染 markdown）。
          const content = (item as { content?: string; summary?: string }).content
            || (item as { summary?: string }).summary;
          return {
            id: item.id,
            title: item.title,
            status,
            updatedAt: item.updatedAt,
            version,
            // 检视报告行 205：author 不再回落到 source（来源串≠作者）；缺则显示占位
            author: (item as { updatedBy?: string }).updatedBy,
            content,
            semanticEntities,
            related,
            graphRelations,
          };
        });
      setSpaceStatus((prev) => ({ ...prev, [space.id]: { loading: false, docs } }));
    } catch (e) {
      // F04-03 错误态分治：KbApiError（5xx / ECOS-KB-*）→ 显式故障 attr
      const msg = e instanceof Error ? e.message : String(e);
      const code = e instanceof KbApiError ? e.code : undefined;
      setSpaceStatus((prev) => ({ ...prev, [space.id]: { loading: false, docs: [], error: msg, errorCode: code } }));
    }
  }, [t]);

  // 初始拉取 2 个默认展开空间 + 已上传文档清单
  useEffect(() => {
    void loadSpace({ id: 'product', labelKey: 'knowledge.wiki.space_product', domain: 'product' });
    void loadSpace({ id: 'technical', labelKey: 'knowledge.wiki.space_technical', domain: 'technical' });
    void loadIngestDocs();
  }, [loadSpace, loadIngestDocs]);

  // 切换到右栏详情（按需从缓存找）
  useEffect(() => {
    if (!selectedDocId) return;
    // V394：选中文档时拉取版本历史（失败静默为空，不影响预览）
    setVersionsLoading(true);
    fetchDocVersions(selectedDocId)
      .then((list) => setDocVersions(list))
      .catch(() => setDocVersions([]))
      .finally(() => setVersionsLoading(false));
    // 正文：优先列表条目自带（nav 产物），否则调 /docs/{id}/content（chunk 拼接）
    setContentError(null);
    setContentPhase('loading');
    fetchDocContent(selectedDocId)
      .then((c) => {
        const text = (c?.content || '').trim();
        setPreviewText(text);
        if (c?.versionNo != null) setPreviewVersion(`v${c.versionNo}`);
        setContentPhase(text ? 'ok' : 'empty');
      })
      .catch((e) => {
        setPreviewText('');
        setContentError(e instanceof Error ? e.message : String(e));
        setContentPhase('failed');
      });
    for (const space of WIKI_SPACES) {
      const row = spaceStatus[space.id]?.docs.find((d) => d.id === selectedDocId);
      if (row) {
        setPreviewStatus(row.status);
        setPreviewAuthor(row.author || '');
        setPreviewUpdated(row.updatedAt || '');
        setSemanticEntities(row.semanticEntities);
        setRelatedRefs(row.related);
        setGraphRelations(row.graphRelations);
        return;
      }
    }
  }, [selectedDocId, spaceStatus]);

  // 顶栏上传（V394：md + pdf/doc/docx/xls/xlsx/ppt/pptx/txt/html/图片）
  const handleUploadMd = useCallback(async (file: File) => {
    setUploadError(null);
    const name = (file.name || '').toLowerCase();
    const passed = ALLOWED_FILE_EXTENSIONS.some((ext) => name.endsWith(ext));
    if (!passed) {
      setUploadError(t('knowledge.wiki.upload_invalid_extension'));
      return;
    }
    try {
      setUploadFileName(file.name);
      setIsUploading(0.02); // 文件已选
      const onProgress = (fraction: number) => setIsUploading(Math.max(0.1, fraction));
      // E-K4c（2026-11-30 正式演练）：改走 docs/ingest（整体上传 → 近源层 + kb_doc + 分片 + 向量）。
      // 原 uploadDocumentChunked 打 /extract/upload，只写 extraction_drafts、不产 kb_doc/embedding，
      // 导致「企业知识」上传后语义检索恒降级。docs/ingest 为整文件端点，故进度按「已提交」一档表示。
      onProgress(0.25);
      await knowledgeApi.ingestDocument(file, { source: 'wiki', chunkSize: 512 });
      onProgress(1);
      setIsUploading(1); // 100%
      setUploadError(null);
      // 检视报告行 191：原 `kb:wiki:upload:done` 事件全库零监听（列表永不刷新，
      // 用户被迫反复重传）→ 上传成功后直接重拉所有已加载 space + 文档清单。
      for (const space of WIKI_SPACES) {
        if (spaceStatusRef.current[space.id]) void loadSpace(space);
      }
      void loadIngestDocs();
      window.setTimeout(() => { setUploadFileName(''); setIsUploading(0); }, 1500);
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      setUploadError(msg);
      setIsUploading(0);
      setUploadFileName('');
    }
  }, [t, loadSpace, loadIngestDocs]);

  const triggerFilePick = () => { fileInputRef.current?.click(); };

  // V394：删除文档（软删；成功后刷新已加载 space 并清空选中）
  const handleDeleteDoc = useCallback(async (docId: string) => {
    if (!window.confirm(t('knowledge.wiki.delete_confirm'))) return;
    setDeleting(true);
    setUploadError(null);
    try {
      await deleteIngestDocument(docId);
      for (const space of WIKI_SPACES) {
        if (spaceStatusRef.current[space.id]) void loadSpace(space);
      }
      void loadIngestDocs();
      setSelectedDocId(null);
      setDocVersions([]);
    } catch (e) {
      setUploadError(e instanceof Error ? e.message : String(e));
    } finally {
      setDeleting(false);
    }
  }, [t, loadSpace, loadIngestDocs]);

  // V394：上传新版本（同一 docId；旧版本退位、向量按版本重建由后端 runStages 承担）
  const handleUploadVersion = useCallback(async (file: File, docId: string) => {
    setUploadError(null);
    const name = (file.name || '').toLowerCase();
    if (!ALLOWED_FILE_EXTENSIONS.some((ext) => name.endsWith(ext))) {
      setUploadError(t('knowledge.wiki.upload_invalid_extension'));
      return;
    }
    setVersionUploading(true);
    try {
      await ingestDocumentVersion(file, docId, { source: 'wiki', chunkSize: 512 });
      for (const space of WIKI_SPACES) {
        if (spaceStatusRef.current[space.id]) void loadSpace(space);
      }
      void loadIngestDocs();
      fetchDocVersions(docId)
        .then((list) => setDocVersions(list))
        .catch(() => setDocVersions([]));
    } catch (e) {
      setUploadError(e instanceof Error ? e.message : String(e));
    } finally {
      setVersionUploading(false);
    }
  }, [t, loadSpace, loadIngestDocs]);

  // 当前选中文档（中栏 top 栏使用）— 知识空间行优先，其次已上传清单（kb_doc）
  const selectedDoc = useMemo<WikiDocRow | null>(() => {
    if (!selectedDocId) return null;
    for (const space of WIKI_SPACES) {
      const row = spaceStatus[space.id]?.docs.find((d) => d.id === selectedDocId);
      if (row) return row;
    }
    const g = ingestList.rows.find((d) => d.docId === selectedDocId);
    if (!g) return null;
    const s = (g.parseStatus || '').toLowerCase();
    return {
      id: g.docId, title: g.originalFileName || g.docId,
      status: s === 'done' ? 'published' : (s === 'failed' ? 'draft' : 'review'),
      updatedAt: g.updatedAt || g.createdAt, version: 'v1.0',
      semanticEntities: [], related: [], graphRelations: [],
    };
  }, [selectedDocId, spaceStatus, ingestList.rows]);

  /** 已上传文档（kb_doc 同源）的名称/状态展示映射 */
  const ingestStatusKey = (parseStatus?: string) => {
    const s = (parseStatus || '').toLowerCase();
    if (s === 'done') return { cls: `${styles.successBg} ${styles.successText}`, label: t('knowledge.wiki.ingest_status_done') };
    if (s === 'failed') return { cls: `${styles.dangerBg} ${styles.dangerText}`, label: t('knowledge.wiki.ingest_status_failed') };
    if (s === 'queued' || s === 'parsing' || s === 'extracting') {
      return { cls: `${styles.warningBg} ${styles.warningText}`, label: t('knowledge.wiki.ingest_status_running') };
    }
    return { cls: `${styles.badgeBg} ${styles.badgeText}`, label: s || '—' };
  };

  // 状态 badge → theme 类（3 档）
  const statusChip = (status: WikiDocRow['status']) => {
    if (status === 'published') return styles.successBg ? { background: styles.successBg, color: styles.successText } : { background: 'transparent' };
    if (status === 'review') return { background: styles.warningBg, color: styles.warningText };
    return { background: styles.badgeBg, color: styles.badgeText };
  };

  const statusLabelKey = (status: WikiDocRow['status']) =>
    status === 'published' ? 'knowledge.wiki.status_published'
    : status === 'review' ? 'knowledge.wiki.status_review'
    : 'knowledge.wiki.status_draft';

  return (
    <div className={`p-2 ${styles.cardText}`}>
      <div className={`rounded-md border flex flex-col ${styles.cardBorder} ${styles.cardBg}`}>
        {/* 顶栏：标题 + 上传 .md 按钮（PRD F6 验收 6） */}
        <div className={`flex items-center justify-between px-3 py-2 border-b ${styles.cardBorder}`}>
          <div className="flex items-center gap-2 text-sm font-semibold">
            <BookOpen className="w-4 h-4" />
            <span>{t('knowledge.wiki.title')}</span>
          </div>
          <div className="flex items-center gap-2">
            {/* V394：视图切换（文档管理 / 语义检索） */}
            <div className={`flex items-center gap-0.5 p-0.5 rounded border ${styles.cardBorder}`}>
              {(['docs', 'search'] as const).map((v) => (
                <button
                  key={v}
                  type="button"
                  onClick={() => setWikiView(v)}
                  className={`px-2 py-0.5 rounded text-[10px] font-bold cursor-pointer transition ${
                    wikiView === v
                      ? `${styles.accentBg} ${styles.accentText}`
                      : `${styles.cardTextMuted} hover:opacity-80`
                  }`}
                >
                  {t(v === 'docs' ? 'knowledge.wiki.view_docs' : 'knowledge.wiki.view_search')}
                </button>
              ))}
            </div>
            <input
              ref={fileInputRef}
              type="file"
              accept={FILE_ACCEPT_ATTR}
              className="hidden"
              onChange={(e) => {
                const f = e.target.files?.[0];
                if (f) void handleUploadMd(f);
                e.target.value = '';
              }}
            />
            <button
              type="button"
              onClick={triggerFilePick}
              disabled={isUploading > 0}
              className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-md text-xs border disabled:opacity-50 ${styles.accentBorder} ${styles.accentText} ${styles.accentBg}`}
            >
              {isUploading > 0 ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Upload className="w-3.5 h-3.5" />}
              {isUploading > 0
                ? t('knowledge.wiki.uploading', { percent: Math.round(isUploading * 100), name: uploadFileName })
                : t('knowledge.wiki.upload_document_button')}
            </button>
          </div>
        </div>

        {uploadError && (
          <div className={`px-3 py-1.5 text-[11px] border-b flex items-center gap-2 ${styles.cardBorder} ${styles.dangerBg} ${styles.dangerText}`}
               >
            <MessageSquare className="w-3 h-3 flex-shrink-0" />
            <span className="truncate">{uploadError}</span>
          </div>
        )}

        {/* 三栏 — 220px / 1fr / 280px（PRD F6）
            检视报告行 205：`divide-slate-200` 裸色板类移除，列分隔走主题 cardBorder token */}
        {wikiView === 'search' ? (
          <div className="p-2">
            <RagTab />
          </div>
        ) : (
        <div className="grid grid-cols-1 md:grid-cols-[220px_1fr_280px] gap-0">
          {/* ───── 左栏 · 知识空间 tree ───── */}
          <div className={`p-3 overflow-y-auto max-h-[64vh] min-h-80 border-b ${styles.cardBorder} md:border-b-0 md:border-r`}>
            {/* 已上传文档（kb_doc 同源；上传即见于列表） */}
            <div className={`text-[10px] font-bold uppercase tracking-wider mb-2 flex items-center gap-1.5 ${styles.cardTextMuted}`}>
              <FileText className="w-3 h-3" />
              <span>{t('knowledge.wiki.ingest_title')}</span>
              {!ingestList.loading && (
                <span className={`text-[9px] font-mono ml-auto ${styles.muted}`}>{ingestList.total}</span>
              )}
            </div>
            <div className="space-y-0.5 mb-3">
              {ingestList.loading && (
                <div className={`px-2 py-1 text-[10px] flex items-center gap-1.5 ${styles.muted}`}>
                  <Loader2 className="w-3 h-3 animate-spin" />{t('knowledge.wiki.space_loading')}
                </div>
              )}
              {!ingestList.loading && ingestList.error && (
                <div className={`px-2 py-1.5 rounded text-[10px] ${styles.dangerBg} ${styles.dangerText}`} title={ingestList.error}>
                  <div className="flex items-start gap-1.5">
                    <AlertTriangle className="w-3 h-3 shrink-0 mt-0.5" />
                    <span className="min-w-0 leading-snug break-all">{t('knowledge.wiki.space_load_error')}</span>
                  </div>
                  <button type="button" onClick={() => void loadIngestDocs()}
                          className="mt-1 underline font-bold cursor-pointer">
                    {t('knowledge.common.retry')}
                  </button>
                </div>
              )}
              {!ingestList.loading && !ingestList.error && ingestList.rows.length === 0 && (
                <div className={`px-2 py-1 text-[10px] ${styles.muted}`}>{t('knowledge.wiki.ingest_empty')}</div>
              )}
              {!ingestList.loading && ingestList.rows.map((d) => {
                const st = ingestStatusKey(d.parseStatus);
                return (
                  <button
                    key={d.docId}
                    type="button"
                    onClick={() => setSelectedDocId(d.docId)}
                    className={`w-full text-left px-2 py-1 rounded flex items-center gap-1.5 text-[10px] transition hover:opacity-80 ${
                      selectedDocId === d.docId
                        ? `${styles.sidebarActiveBg} ${styles.sidebarActiveText}`
                        : styles.cardTextMuted
                    }`}
                    title={`${d.originalFileName || d.docId}${d.errorMessage ? ' · ' + d.errorMessage : ''}`}
                  >
                    <FileText className="w-3 h-3 shrink-0" />
                    <span className="truncate flex-1">{d.originalFileName || d.docId}</span>
                    <span className={`px-1 py-0.5 rounded text-[8px] font-mono font-bold shrink-0 ${st.cls}`}>{st.label}</span>
                  </button>
                );
              })}
            </div>

            <div className={`text-[10px] font-bold uppercase tracking-wider mb-2 flex items-center gap-1.5 border-t pt-2 ${styles.cardBorder} ${styles.cardTextMuted}`}
                 >
              <FolderTree className="w-3 h-3" />
              <span>{t('knowledge.wiki.spaces_title')}</span>
            </div>
            <div className="space-y-0.5">
              {WIKI_SPACES.map((space) => {
                const st = spaceStatus[space.id];
                const isExpanded = expandedSpaces.has(space.id);
                const isParentLoading = st?.loading && (st.docs.length === 0);
                return (
                  <div key={space.id}>
                    <button
                      type="button"
                      onClick={() => {
                        const next = new Set(expandedSpaces);
                        if (next.has(space.id)) next.delete(space.id);
                        else {
                          next.add(space.id);
                          if (!st || isParentLoading) void loadSpace(space);
                        }
                      }}
                      className={`w-full text-left px-2 py-1.5 rounded flex items-center gap-1.5 text-[11px] font-semibold hover:opacity-70 transition cursor-pointer ${styles.cardText} ${isExpanded ? styles.sidebarBg : ''}`}
                    >
                      {isExpanded ? <ChevronDown className="w-3 h-3 shrink-0" /> : <ChevronRight className="w-3 h-3 shrink-0" />}
                      <Folder className={`w-3.5 h-3.5 shrink-0 ${styles.infoText}`} />
                      <span className="truncate">{t(space.labelKey)}</span>
                      {isParentLoading && <Loader2 className="w-3 h-3 ml-auto animate-spin shrink-0" />}
                      {!isParentLoading && st && (
                        <span className={`text-[9px] font-mono ml-auto ${styles.muted}`}>
                          {st.docs.length}
                        </span>
                      )}
                    </button>
                    {isExpanded && (
                      <div className={`ml-4 pl-2 border-l space-y-0.5 py-1 ${styles.inputBorder}`}>
                        {/* 检视报告行 205：loading 与「暂无数据」不再同屏 —— 加载中只显示 spinner，
                            拉完（!loading）才区分 故障态 / 真空态 */}
                        {st?.docs.length === 0 && st?.loading && (
                          <div className={`px-2 py-1 text-[10px] flex items-center gap-1.5 ${styles.muted}`}>
                            <Loader2 className="w-3 h-3 animate-spin" />{t('knowledge.wiki.space_loading')}
                          </div>
                        )}
                        {st?.docs.length === 0 && !st?.loading && (
                          st?.errorCode ? (
                            /* F04-03 显式故障态：KbApiError（5xx / ECOS-KB-050 nav 表缺失）
                               —— 禁止用「暂无数据」空态替代（PRD B.5 wiki） */
                            <div className={`px-2 py-1.5 rounded flex items-start gap-1.5 ${styles.dangerBg} ${styles.dangerText}`}
                                 >
                              <AlertTriangle className="w-3 h-3 shrink-0 mt-0.5" />
                              <div className="min-w-0 leading-snug">
                                <span className="text-[10px] font-bold">{t('knowledge.wiki.unavailable')}</span>
                                <span className="text-[9px] font-mono ml-1">{st.errorCode}</span>
                              </div>
                            </div>
                          ) : (
                            <div className={`px-2 py-1 text-[10px] space-y-1 ${styles.muted}`}>
                              {st?.error ? (
                                <div>
                                  <span>{t('knowledge.wiki.space_load_error')}</span>
                                  <button type="button" onClick={() => void loadSpace(space)}
                                          className="ml-1.5 underline font-bold cursor-pointer">
                                    {t('knowledge.common.retry')}
                                  </button>
                                </div>
                              ) : t('knowledge.wiki.space_empty')}
                            </div>
                          )
                        )}
                        {st?.docs.slice(0, 50).map((d) => (
                          <button
                            key={d.id}
                            type="button"
                            onClick={() => setSelectedDocId(d.id)}
                            className={`w-full text-left px-2 py-1 rounded flex items-center gap-1.5 text-[10px] transition hover:opacity-80 ${
                              selectedDocId === d.id
                                ? `${styles.sidebarActiveBg} ${styles.sidebarActiveText}`
                                : styles.cardTextMuted
                            }`}
                            title={d.title}
                          >
                            <FileText className="w-3 h-3 shrink-0" />
                            <span className="truncate flex-1">{d.title}</span>
                            <span className="text-[9px] font-mono shrink-0 ml-1 opacity-70">{d.version}</span>
                          </button>
                        ))}
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          </div>

          {/* ───── 中栏 · md 预览（read-only） ───── */}
          <div className={`min-w-0 flex flex-col overflow-hidden md:border-l ${styles.cardBorder}`}>
            <div className={`flex items-center justify-between px-3 py-2 border-b ${styles.cardBorder}`}>
              <div className="flex items-center gap-2 min-w-0">
                <span className={`text-sm font-bold truncate ${styles.cardText}`}>
                  {selectedDoc?.title || t('knowledge.wiki.preview_empty_title')}
                </span>
                {/* 状态 badge */}
                {selectedDoc && (
                  <span className="px-2 py-0.5 rounded text-[10px] font-mono font-bold" style={statusChip(previewStatus)}>
                    {t(statusLabelKey(previewStatus))}
                  </span>
                )}
              </div>
              <div className={`text-[10px] font-mono shrink-0 flex items-center gap-2 ${styles.muted}`}>
                {previewVersion && <span>{previewVersion}</span>}
                {previewAuthor && <span className="hidden md:inline truncate max-w-32">{previewAuthor}</span>}
                {previewUpdated && <span className="hidden lg:inline">{previewUpdated}</span>}
                {selectedDoc && (
                  <>
                    <input
                      ref={versionInputRef}
                      type="file"
                      accept={FILE_ACCEPT_ATTR}
                      className="hidden"
                      onChange={(e) => {
                        const f = e.target.files?.[0];
                        if (f && selectedDoc) void handleUploadVersion(f, selectedDoc.id);
                        e.target.value = '';
                      }}
                    />
                    <button
                      type="button"
                      onClick={() => versionInputRef.current?.click()}
                      disabled={versionUploading}
                      className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded border text-[10px] disabled:opacity-50 ${styles.accentBorder} ${styles.accentText}`}
                    >
                      {versionUploading ? <Loader2 className="w-2.5 h-2.5 animate-spin" /> : <Upload className="w-2.5 h-2.5" />}
                      {t('knowledge.wiki.upload_new_version')}
                    </button>
                    <button
                      type="button"
                      onClick={() => { void handleDeleteDoc(selectedDoc.id); }}
                      disabled={deleting}
                      className={`inline-flex items-center gap-1 px-1.5 py-0.5 rounded border text-[10px] disabled:opacity-50 ${styles.dangerBorder} ${styles.dangerText}`}
                    >
                      {deleting ? <Loader2 className="w-2.5 h-2.5 animate-spin" /> : <Trash2 className="w-2.5 h-2.5" />}
                      {t('knowledge.wiki.delete_button')}
                    </button>
                  </>
                )}
              </div>
            </div>

            <div className="flex-1 overflow-y-auto px-4 py-3 max-h-[60vh]">
              {!selectedDoc ? (
                <div className={`h-full flex items-center justify-center text-xs ${styles.muted}`}>
                  <div className="text-center space-y-1.5 max-w-sm">
                    <FileText className="w-6 h-6 mx-auto opacity-40" />
                    <p>{t('knowledge.wiki.center_preview_placeholder')}</p>
                  </div>
                </div>
              ) : contentPhase === 'loading' ? (
                <div className={`h-full flex items-center justify-center text-xs gap-2 ${styles.muted}`}>
                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                  {t('knowledge.wiki.content_loading')}
                </div>
              ) : previewText ? (
                renderMarkdownLite(previewText, styles)
              ) : contentPhase === 'failed' ? (
                <div className={`h-full flex items-center justify-center text-xs ${styles.dangerText}`}>
                  <div className="text-center space-y-1.5 max-w-sm">
                    <AlertTriangle className="w-6 h-6 mx-auto opacity-60" />
                    <p className="font-bold">{t('knowledge.wiki.content_unavailable')}</p>
                    {contentError && <p className="text-[10px] font-mono break-all">{contentError}</p>}
                  </div>
                </div>
              ) : (
                <div className={`h-full flex items-center justify-center text-xs ${styles.muted}`}>
                  <div className="text-center space-y-1.5 max-w-sm">
                    <FileText className="w-6 h-6 mx-auto opacity-40" />
                    <p>{t('knowledge.wiki.content_empty')}</p>
                  </div>
                </div>
              )}
            </div>
          </div>

          {/* ───── 右栏 · Knowledge Context ───── */}
          <div className={`overflow-y-auto max-h-[64vh] min-h-80 md:border-l ${styles.cardBorder} ${styles.sidebarBg}`}>
            <div className={`px-3 py-2 border-b text-[10px] font-bold uppercase tracking-wider flex items-center gap-1.5 ${styles.cardBorder} ${styles.cardTextMuted}`}
                 >
              <ListChecks className="w-3 h-3" />
              <span>{t('knowledge.wiki.right_context')}</span>
            </div>

            {/* 语义实体 chips */}
            <div className="px-3 pt-2.5 pb-2 space-y-1.5">
              <span className={`text-[9px] font-bold uppercase ${styles.muted}`}>
                {t('knowledge.wiki.semantic_entities')}
              </span>
              <div className="flex flex-wrap gap-1">
                {semanticEntities.length === 0 ? (
                  <span className={`text-[10px] ${styles.muted}`}>{t('knowledge.wiki.no_semantic_entities')}</span>
                ) : semanticEntities.map((e, i) => (
                  <span
                    key={`${e}-${i}`}
                    className={`px-1.5 py-0.5 rounded text-[10px] font-mono font-bold inline-flex items-center gap-1 ${styles.infoBg} ${styles.infoText}`}
                  >
                    <Tag className="w-2.5 h-2.5" />
                    {e.startsWith('@') ? e.slice(1) : e}
                  </span>
                ))}
              </div>
            </div>

            {/* 相关知识链接（最多 3 个） */}
            <div className={`px-3 pt-2 pb-2 space-y-1.5 border-t ${styles.inputBorder}`}>
              <span className={`text-[9px] font-bold uppercase ${styles.muted}`}>
                {t('knowledge.wiki.related')}
              </span>
              {relatedRefs.length === 0 ? (
                <p className={`text-[10px] ${styles.muted}`}>{t('knowledge.wiki.no_related')}</p>
              ) : (
                <div className="space-y-0.5">
                  {relatedRefs.slice(0, 3).map((r, i) => (
                    <div key={`${r}-${i}`} className={`text-[10px] flex items-center gap-1.5 truncate ${styles.accentText}`}
                         >
                      <MessageSquare className="w-3 h-3 shrink-0" />
                      <span className="truncate">{r}</span>
                    </div>
                  ))}
                </div>
              )}
            </div>

            {/* 图谱关系（"项目 → 遵循 → 交付规范"式） */}
            <div className={`px-3 pt-2 pb-2 space-y-1.5 border-t ${styles.inputBorder}`}>
              <span className={`text-[9px] font-bold uppercase ${styles.muted}`}>
                {t('knowledge.wiki.graph_relations')}
              </span>
              {graphRelations.length === 0 ? (
                /* 检视报告行 180：原右栏「图谱关系」为本地 seed 假三元组，已删；
                   无真实端点数据时诚实标注不可用，不编造关系 */
                <p className={`text-[10px] ${styles.muted}`}>{t('knowledge.wiki.graph_relations_unavailable')}</p>
              ) : (
                <div className="space-y-1">
                  {graphRelations.slice(0, 3).map((rel, i) => (
                    <div key={i} className={`text-[10px] font-mono ${styles.cardText}`}>
                      <span className={styles.infoText} >{rel.from}</span>
                      <span className={`mx-1 ${styles.muted}`}>→</span>
                      <span className={`px-1 py-0.5 rounded ${styles.badgeBg} ${styles.badgeText}`}>
                        {rel.verb}
                      </span>
                      <span className={`mx-1 ${styles.muted}`}>→</span>
                      <span className={styles.infoText} >{rel.to}</span>
                    </div>
                  ))}
                </div>
              )}
            </div>

            {/* 查看图谱上下文 → 跳 #/knowledge_view?page=graph&focusEntity={id}（PRD F6 验收 5） */}
            {selectedDoc && (
              <div className="px-3 pt-3 pb-3">
                <button
                  type="button"
                  onClick={() => { window.location.hash = `#/knowledge_view?page=graph&focusEntity=${encodeURIComponent(selectedDoc.id)}`; }}
                  className={`w-full px-3 py-1.5 rounded text-[11px] font-bold flex items-center justify-center gap-1.5 transition disabled:opacity-50 cursor-pointer ${styles.accentBg} ${styles.accentSolidText}`}
                >
                  <Network className="w-3.5 h-3.5" />
                  {t('knowledge.wiki.view_graph_context')}
                </button>
              </div>
            )}

            {/* V394：版本历史（kb_doc_version；新→旧） */}
            {selectedDoc && (
              <div className={`px-3 pt-2 pb-3 space-y-1.5 border-t ${styles.inputBorder}`}>
                <span className={`text-[9px] font-bold uppercase flex items-center gap-1 ${styles.muted}`}>
                  <History className="w-3 h-3" />
                  {t('knowledge.wiki.versions_title')}
                </span>
                {versionsLoading ? (
                  <div className={`text-[10px] flex items-center gap-1 ${styles.muted}`}>
                    <Loader2 className="w-3 h-3 animate-spin" />
                  </div>
                ) : docVersions.length === 0 ? (
                  <p className={`text-[10px] ${styles.muted}`}>—</p>
                ) : (
                  <div className="space-y-1 max-h-32 overflow-y-auto">
                    {docVersions.slice(0, 10).map((v, i) => (
                      <div key={i} className={`text-[10px] font-mono flex items-center justify-between gap-2 ${styles.cardText}`}>
                        <span className="truncate">
                          v{String(v.version_no ?? v.versionNo ?? '?')}
                          {' '}
                          <span className={`${styles.muted} not-italic`}>
                            {String(v.original_file_name ?? v.originalFileName ?? '')}
                          </span>
                        </span>
                        <span className={`shrink-0 ${styles.muted}`}>
                          {String(v.create_time ?? v.createTime ?? '').slice(0, 16).replace('T', ' ')}
                        </span>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}
          </div>
        </div>
        )}
      </div>
    </div>
  );
}
